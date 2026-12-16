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

import io.opentelemetry.api.trace.Span;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.logging.Logger;
import net.openan.observability.Observability;
import net.openan.observability.ObservationSpan;
import org.a2aproject.sdk.server.requesthandlers.RequestHandler;

/** Adds application-supplied attributes to the official server's active entry span. */
public final class A2AServerSpanEnricher {
    private static final Logger LOG = Logger.getLogger(A2AServerSpanEnricher.class.getName());

    private A2AServerSpanEnricher() { }

    /**
     * Wrap the request handler with this adapter, then wrap the result with the official
     * OpenTelemetry handler. The attributes callback must not contain side effects.
     * This adapter neither creates spans nor records metrics; it does not observe later stream events.
     */
    public static RequestHandler wrap(RequestHandler delegate, Observability observe,
            BiFunction<String, Object, Map<String, ?>> attributes) {
        return wrap(delegate, observe, attributes, null);
    }

    /** Also reports synchronous responses while the official server span is current. */
    public static RequestHandler wrap(RequestHandler delegate, Observability observe,
            BiFunction<String, Object, Map<String, ?>> attributes,
            ObservedClientTransport.ResponseObserver responseObserver) {
        Objects.requireNonNull(delegate, "delegate");
        Objects.requireNonNull(observe, "observe");
        Objects.requireNonNull(attributes, "attributes");
        return (RequestHandler) Proxy.newProxyInstance(RequestHandler.class.getClassLoader(),
                new Class<?>[] {RequestHandler.class}, (proxy, method, args) -> {
                    String operation = switch (method.getName()) {
                        case "onMessageSend" -> "SendMessage";
                        case "onMessageSendStream" -> "SendStreamingMessage";
                        default -> null;
                    };
                    ObservationSpan borrowed = null;
                    if (operation != null && args != null && args.length > 0) {
                        try {
                            Map<String, ?> values = attributes.apply(operation, args[0]);
                            Span current = Span.current();
                            observe.enrichA2ASpan(current, operation, values);
                            borrowed = observe.borrowA2ASpan(current, operation, values);
                        } catch (RuntimeException error) {
                            LOG.warning("A2A span enrichment failed");
                        }
                    }
                    try (var scope = borrowed == null ? null : ObservedRequestHandler.bindServerSpan(borrowed)) {
                        Object response = method.invoke(delegate, args);
                        if ("SendMessage".equals(operation) && borrowed != null && responseObserver != null) {
                            try { responseObserver.onResponse(operation, args[0], response, borrowed); }
                            catch (RuntimeException error) { LOG.warning("A2A response enrichment failed"); }
                        }
                        return response;
                    } catch (InvocationTargetException error) {
                        throw error.getCause();
                    }
                });
    }
}
