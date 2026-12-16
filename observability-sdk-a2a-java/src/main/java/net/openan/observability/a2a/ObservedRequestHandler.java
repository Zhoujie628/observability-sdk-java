/*
 * Copyright (c) 2026 Huawei Technologies Co., Ltd.
 * All Rights Reserved.
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 *    Licensed under the Apache License, Version 2.0 (the License); you may
 *    not use this file except in compliance with the License. You may obtain
 *    a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an AS IS BASIS, WITHOUT
 *    WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 *    License for the specific language governing permissions and limitations
 *    under the License.
 */
package net.openan.observability.a2a;

import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Flow;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.openan.observability.Observability;
import net.openan.observability.ObservationSpan;
import net.openan.observability.SignalKind;
import net.openan.observability.TraceContextPropagation;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.requesthandlers.RequestHandler;
import org.a2aproject.sdk.spec.StreamingEventKind;

/** Observes A2A Java request handler calls and response streams. */
public final class ObservedRequestHandler implements InvocationHandler {
    private static final ContextKey<ObservationSpan> SERVER_SPAN = ContextKey.named("openan.a2a.server.span");
    private static final Map<String, String> OPERATIONS = Map.of(
        "onGetTask", "GetTask", "onListTasks", "ListTasks", "onCancelTask", "CancelTask",
        "onMessageSend", "SendMessage", "onCreateTaskPushNotificationConfig", "CreateTaskPushNotificationConfig",
        "onGetTaskPushNotificationConfig", "GetTaskPushNotificationConfig",
        "onListTaskPushNotificationConfigs", "ListTaskPushNotificationConfigs",
        "onDeleteTaskPushNotificationConfig", "DeleteTaskPushNotificationConfig");
    private static final TraceContextPropagation.Getter<Map<String, String>> HEADERS = new TraceContextPropagation.Getter<>() {
        @Override public Iterable<String> keys(Map<String, String> headers) { return headers.keySet(); }
        @Override public String get(Map<String, String> headers, String key) {
            return headers.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(key))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        }
    };
    private final RequestHandler delegate;
    private final Observability observe;
    private final Function<ServerCallContext, Map<String, String>> headers;
    private final BiFunction<String, Object, Map<String, ?>> extraAttributes;
    private final ObservedClientTransport.ResponseObserver responseObserver;

    /** The active A2A server span, for enriching an already instrumented request without creating another span. */
    public static ObservationSpan currentServerSpan() { return Context.current().get(SERVER_SPAN); }

    static io.opentelemetry.context.Scope bindServerSpan(ObservationSpan span) {
        return Context.current().with(SERVER_SPAN, span).makeCurrent();
    }

    private ObservedRequestHandler(RequestHandler delegate, Observability observe,
            Function<ServerCallContext, Map<String, String>> headers, BiFunction<String, Object, Map<String, ?>> extraAttributes,
            ObservedClientTransport.ResponseObserver responseObserver) {
        this.delegate = delegate;
        this.observe = observe;
        this.headers = headers;
        this.extraAttributes = extraAttributes;
        this.responseObserver = responseObserver;
    }

    /**
     * Wraps the handler once. The optional extractor must return the actual incoming transport
     * headers; when omitted the host's current context is used. Authorization checks pass through.
     * Unary spans measure handler invocation; the first stream span covers invocation through
     * response termination. Subsequent subscriptions have separate spans.
     * Neither duration implies task completion.
     */
    public static RequestHandler wrap(RequestHandler delegate, Observability observe,
            Function<ServerCallContext, Map<String, String>> headers) {
        return wrap(delegate, observe, headers, null);
    }

    /** Supplies known A2A-T attributes before span creation, in addition to incoming headers. */
    public static RequestHandler wrap(RequestHandler delegate, Observability observe,
            Function<ServerCallContext, Map<String, String>> headers,
            BiFunction<String, Object, Map<String, ?>> extraAttributes) {
        return wrap(delegate, observe, headers, extraAttributes, null);
    }

    /** Adds optional response enrichment to synchronous calls and streaming events. */
    public static RequestHandler wrap(RequestHandler delegate, Observability observe,
            Function<ServerCallContext, Map<String, String>> headers,
            BiFunction<String, Object, Map<String, ?>> extraAttributes,
            ObservedClientTransport.ResponseObserver responseObserver) {
        Objects.requireNonNull(delegate, "delegate");
        Objects.requireNonNull(observe, "observe");
        if (Proxy.isProxyClass(delegate.getClass()) && Proxy.getInvocationHandler(delegate) instanceof ObservedRequestHandler)
            throw new IllegalArgumentException("handler is already instrumented");
        return (RequestHandler) Proxy.newProxyInstance(RequestHandler.class.getClassLoader(),
            new Class<?>[] {RequestHandler.class}, new ObservedRequestHandler(delegate, observe, headers, extraAttributes, responseObserver));
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String streamOperation = switch (method.getName()) {
            case "onMessageSendStream" -> "SendStreamingMessage";
            case "onSubscribeToTask" -> "SubscribeToTask";
            default -> null;
        };
        if (streamOperation != null) {
            Context parent = parent((ServerCallContext) args[1]);
            Map<String, Object> attributes = attributes(streamOperation, args[0]);
            try (var scope = parent.makeCurrent()) {
                var span = observe.trace(streamOperation, SignalKind.SERVER, attributes);
                try (var spanScope = span.makeCurrent(); var marker = Context.current().with(SERVER_SPAN, span).makeCurrent()) {
                    try {
                        @SuppressWarnings("unchecked")
                        Flow.Publisher<StreamingEventKind> publisher = (Flow.Publisher<StreamingEventKind>) call(method, args);
                        if (publisher == null) { span.close(); return null; }
                        return new ObservedServerPublisher(publisher, observe, parent, streamOperation, attributes, span, args[0], responseObserver);
                    } catch (Throwable failure) {
                        span.attributes(Map.of("error.type", failure.getClass().getName()));
                        span.error();
                        span.close();
                        throw failure;
                    }
                }
            }
        }
        String operation = OPERATIONS.get(method.getName());
        if (operation == null) return call(method, args);
        Context parent = parent((ServerCallContext) args[1]);
        Map<String, Object> attributes = attributes(operation, args[0]);
        try (var parentScope = parent.makeCurrent();
                var span = observe.trace(operation, SignalKind.SERVER, attributes);
                var scope = span.makeCurrent();
                var marker = Context.current().with(SERVER_SPAN, span).makeCurrent()) {
            try {
                Object response = call(method, args);
                if (responseObserver != null) {
                    try { responseObserver.onResponse(operation, args[0], response, span); }
                    catch (RuntimeException ignored) { /* Do not alter protocol handling. */ }
                }
                return response;
            }
            catch (Throwable failure) {
                span.attributes(Map.of("error.type", failure.getClass().getName()));
                span.error();
                throw failure;
            }
        }
    }

    private Object call(Method method, Object[] args) throws Throwable {
        try { return method.invoke(delegate, args); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }

    private Map<String, Object> attributes(String operation, Object request) {
        Map<String, Object> values = new LinkedHashMap<>(ObservedClientTransport.protocolAttributes(request));
        if (extraAttributes != null) {
            try { var extra = extraAttributes.apply(operation, request); if (extra != null) values.putAll(extra); }
            catch (RuntimeException ignored) { /* Observability must not alter protocol handling. */ }
        }
        values.put("operation.name", operation);
        return values;
    }

    private Context parent(ServerCallContext call) {
        if (headers == null) return Context.current();
        try {
            Map<String, String> carrier = headers.apply(call);
            return carrier == null ? Context.root() : TraceContextPropagation.extract(carrier, HEADERS);
        } catch (RuntimeException ignored) { return Context.root(); }
    }
}
