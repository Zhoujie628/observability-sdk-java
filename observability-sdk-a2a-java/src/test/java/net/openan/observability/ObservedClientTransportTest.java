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
package net.openan.observability;

import static org.junit.jupiter.api.Assertions.*;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.openan.observability.a2a.ObservedClientTransport;
import org.a2aproject.sdk.client.transport.spi.ClientTransport;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DeleteTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.GetExtendedAgentCardParams;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsParams;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.a2aproject.sdk.spec.TextPart;
import org.junit.jupiter.api.Test;

class ObservedClientTransportTest {
    @Test void enrichesSynchronousResponseWithinOfficialSpan() {
        try (var fixture = new Fixture()) {
            var request = request();
            var client = net.openan.observability.a2a.A2AClientSpanEnricher.wrap(
                transport((method, args) -> request.message()), fixture.observe, (operation, payload) -> Map.of(),
                (operation, payload, response, span) -> { span.attributes(Map.of("response", "synthetic")); span.close(); });
            var official = fixture.sdk.getTracer("official").spanBuilder("SendMessage").startSpan();
            try (var scope = official.makeCurrent()) { assertSame(request.message(), client.sendMessage(request, null)); }
            assertTrue(official.isRecording());
            official.end();
            assertEquals("synthetic", fixture.span("SendMessage").getAttributes()
                .get(AttributeKey.stringKey("gen_ai.agent.a2a.response")));
        }
    }
    @Test void enrichesOfficialEntryWithoutCreatingOrEndingSpan() {
        try (var fixture = new Fixture()) {
            var request = request();
            var delegate = transport((method, args) -> request.message());
            var client = net.openan.observability.a2a.A2AClientSpanEnricher.wrap(delegate, fixture.observe,
                (operation, payload) -> Map.of("extension.name", "task-t", "task.type", "diagnosis"));
            var span = fixture.sdk.getTracer("official-a2a").spanBuilder("SendMessage").startSpan();
            try (var scope = span.makeCurrent()) {
                assertSame(request.message(), client.sendMessage(request, null));
                assertTrue(span.isRecording());
                assertEquals(0, fixture.spans.getFinishedSpanItems().size());
            }
            span.end();
            assertEquals(1, fixture.spans.getFinishedSpanItems().size());
            assertEquals("diagnosis", fixture.span("SendMessage").getAttributes()
                .get(AttributeKey.stringKey("gen_ai.agent.a2at.task.type")));
        }
    }

    @Test void enrichmentFailureDoesNotBlockTransport() {
        try (var fixture = new Fixture()) {
            var request = request();
            var client = net.openan.observability.a2a.A2AClientSpanEnricher.wrap(
                transport((method, args) -> request.message()), fixture.observe,
                (operation, payload) -> { throw new IllegalStateException("synthetic"); });
            assertSame(request.message(), client.sendMessage(request, null));
            assertTrue(fixture.spans.getFinishedSpanItems().isEmpty());
        }
    }
    @Test void capturesUnaryRequestDurationAndPropagatesParentWithoutMutatingHeaders() {
        try (var fixture = new Fixture()) {
            var received = new AtomicReference<ClientCallContext>();
            MessageSendParams request = request();
            ClientTransport delegate = transport((method, args) -> {
                assertEquals("sendMessage", method);
                received.set((ClientCallContext) args[1]);
                assertTrue(Span.current().getSpanContext().isValid());
                return request.message();
            });
            var callbacks = new ArrayList<String>();
            var client = new ObservedClientTransport(delegate, fixture.observe,
                (operation, payload) -> Map.of("extension.name", "task-t", "task.type", "diagnosis"),
                (operation, payload, response, span) -> callbacks.add(Span.current().getSpanContext().getSpanId()));
            var original = new ClientCallContext(Map.of("key", "value"), Map.of("Authorization", "synthetic"));
            try (var root = fixture.observe.trace("workflow", SignalKind.INTERNAL,
                    Map.of("workflow.id", "run-1", "workflow.type", "diagnosis", "workflow.status", "running"));
                    var scope = root.makeCurrent()) {
                assertSame(request.message(), client.sendMessage(request, original));
                assertFalse(original.getHeaders().containsKey("traceparent"));
                assertEquals("synthetic", received.get().getHeaders().get("Authorization"));
                assertTrue(received.get().getHeaders().get("traceparent").startsWith("00-"));
                assertSame(original.getState(), received.get().getState());
            }
            SpanData clientSpan = fixture.span("SendMessage");
            assertEquals(fixture.span("workflow").getSpanId(), clientSpan.getParentSpanId());
            assertEquals(List.of(clientSpan.getSpanId()), callbacks);
            assertEquals("message-1", clientSpan.getAttributes().get(AttributeKey.stringKey("gen_ai.agent.a2a.message_id")));
            assertEquals("diagnosis", clientSpan.getAttributes().get(AttributeKey.stringKey("gen_ai.agent.a2at.task.type")));
            assertEquals(1, fixture.count("gen_ai.client.operation.duration"));
        }
    }

    @Test void recordsFailureWithoutChangingOrExportingExceptionMessage() {
        try (var fixture = new Fixture()) {
            var failure = new A2AClientException("token=synthetic-secret");
            var client = new ObservedClientTransport(transport((method, args) -> { throw failure; }), fixture.observe);
            assertSame(failure, assertThrows(A2AClientException.class, () -> client.sendMessage(request(), null)));
            var span = fixture.span("SendMessage");
            assertEquals(StatusCode.ERROR, span.getStatus().getStatusCode());
            assertEquals("A2AClientException", span.getAttributes().get(AttributeKey.stringKey("error.type")));
            assertTrue(span.getEvents().isEmpty());
            assertEquals(1, fixture.count("gen_ai.client.operation.duration"));
        }
    }

    @Test void recordsEachSupportedUnaryOperationAndDoesNotExtractNotificationSecrets() {
        try (var fixture = new Fixture()) {
            var client = new ObservedClientTransport(transport((method, args) -> null), fixture.observe);
            client.getTask(new TaskQueryParams("task-1"), null);
            client.cancelTask(new CancelTaskParams("task-1"), null);
            client.listTasks(new ListTasksParams(), null);
            client.createTaskPushNotificationConfiguration(new TaskPushNotificationConfig(
                "config-1", "task-1", "https://example.test/", "synthetic-token", null, null), null);
            client.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams("task-1", "config-1"), null);
            client.listTaskPushNotificationConfigurations(new ListTaskPushNotificationConfigsParams("task-1"), null);
            client.deleteTaskPushNotificationConfigurations(new DeleteTaskPushNotificationConfigParams("task-1", "config-1"), null);
            client.getExtendedAgentCard(new GetExtendedAgentCardParams(null), null);
            var names = fixture.spans.getFinishedSpanItems().stream().map(SpanData::getName).toList();
            assertEquals(List.of("GetTask", "CancelTask", "ListTasks", "CreateTaskPushNotificationConfig",
                "GetTaskPushNotificationConfig", "ListTaskPushNotificationConfigs", "DeleteTaskPushNotificationConfig",
                "GetExtendedAgentCard"), names);
            assertEquals("task-1", fixture.span("GetTask").getAttributes().get(AttributeKey.stringKey("gen_ai.agent.a2a.task_id")));
            assertFalse(fixture.span("CreateTaskPushNotificationConfig").getAttributes().toString().contains("synthetic-token"));
            assertEquals(8, fixture.count("gen_ai.client.operation.duration"));
        }
    }

    @Test void tracksStreamingEventsUntilTransportCompletionAndRecordsOneEnd() {
        try (var fixture = new Fixture()) {
            var eventHandler = new AtomicReference<Consumer<StreamingEventKind>>();
            var errorHandler = new AtomicReference<Consumer<Throwable>>();
            ClientTransport delegate = transport((method, args) -> {
                eventHandler.set((Consumer<StreamingEventKind>) args[1]);
                errorHandler.set((Consumer<Throwable>) args[2]);
                return null;
            });
            var client = new ObservedClientTransport(delegate, fixture.observe);
            var completion = new CompletableFuture<Void>();
            var events = new ArrayList<StreamingEventKind>();
            var eventContext = new AtomicReference<String>();
            client.sendMessageStreaming(request(), event -> {
                events.add(event);
                eventContext.set(Span.current().getSpanContext().getSpanId());
            }, error -> { }, null, completion);
            assertTrue(fixture.spans.getFinishedSpanItems().isEmpty(), "the stream must remain open after setup returns");
            var update = new TaskStatusUpdateEvent("task-1", new TaskStatus(TaskState.TASK_STATE_WORKING), "context-1", Map.of());
            eventHandler.get().accept(update);
            assertEquals(List.of(update), events);
            assertEquals(fixture.span("SendStreamingMessage-event").getSpanId(), eventContext.get());
            assertTrue(fixture.spans.getFinishedSpanItems().stream().noneMatch(s -> s.getName().equals("SendStreamingMessage")));
            completion.complete(null);
            SpanData stream = fixture.span("SendStreamingMessage");
            SpanData event = fixture.span("SendStreamingMessage-event");
            SpanData end = fixture.span("SendStreamingMessage-end");
            assertEquals(stream.getSpanId(), event.getParentSpanId());
            assertEquals(stream.getSpanId(), end.getParentSpanId());
            assertEquals("working", event.getAttributes().get(AttributeKey.stringKey("gen_ai.agent.a2a.task.status.state")));
            assertEquals(1, fixture.count("gen_ai.client.operation.duration"));
            assertEquals(1, fixture.count("gen_ai.agent.a2a.streaming.duration"));
            eventHandler.get().accept(update);
            assertEquals(2, events.size(), "late events must still reach the caller");
            assertEquals(1, fixture.spans.getFinishedSpanItems().stream().filter(s -> s.getName().equals("SendStreamingMessage-event")).count());
            errorHandler.get().accept(new IllegalStateException("late error"));
            assertEquals(1, fixture.spans.getFinishedSpanItems().stream().filter(s -> s.getName().equals("SendStreamingMessage-end")).count());
        }
    }

    @Test void recordsOneStreamingFailureAndPreservesCallback() {
        try (var fixture = new Fixture()) {
            var errors = new AtomicReference<Consumer<Throwable>>();
            var client = new ObservedClientTransport(transport((method, args) -> {
                errors.set((Consumer<Throwable>) args[2]);
                return null;
            }), fixture.observe);
            var completion = new CompletableFuture<Void>();
            var delivered = new AtomicReference<Throwable>();
            client.sendMessageStreaming(request(), event -> { }, delivered::set, null, completion);
            var failure = new IllegalStateException("token=synthetic-secret");
            errors.get().accept(failure);
            completion.completeExceptionally(failure);
            assertSame(failure, delivered.get());
            assertEquals(StatusCode.ERROR, fixture.span("SendStreamingMessage").getStatus().getStatusCode());
            assertEquals(StatusCode.ERROR, fixture.span("SendStreamingMessage-end").getStatus().getStatusCode());
            assertTrue(fixture.span("SendStreamingMessage").getEvents().isEmpty());
            assertEquals(1, fixture.count("gen_ai.client.operation.duration"));
            assertEquals(1, fixture.count("gen_ai.agent.a2a.streaming.duration"));
        }
    }

    @Test void plainStreamingMethodDelegatesWithoutClaimingCompletion() {
        try (var fixture = new Fixture()) {
            var invoked = new AtomicReference<String>();
            var client = new ObservedClientTransport(transport((method, args) -> { invoked.set(method); return null; }), fixture.observe);
            client.sendMessageStreaming(request(), event -> { }, error -> { }, null);
            assertEquals("sendMessageStreaming", invoked.get());
            assertTrue(fixture.spans.getFinishedSpanItems().isEmpty());
        }
    }

    private static MessageSendParams request() {
        var message = new Message(Message.Role.ROLE_USER, List.of(new TextPart("synthetic")), "message-1", "context-1",
            "task-1", List.of(), Map.of(), List.of());
        return new MessageSendParams(message, null, Map.of());
    }

    private static ClientTransport transport(Invocation invocation) {
        return (ClientTransport) Proxy.newProxyInstance(ClientTransport.class.getClassLoader(),
            new Class<?>[] {ClientTransport.class}, (proxy, method, args) -> invocation.invoke(method.getName(), args));
    }

    @FunctionalInterface private interface Invocation { Object invoke(String method, Object[] args); }

    private static final class Fixture implements AutoCloseable {
        final InMemorySpanExporter spans = InMemorySpanExporter.create();
        final InMemoryMetricReader metrics = InMemoryMetricReader.create();
        final OpenTelemetrySdk sdk = OpenTelemetrySdk.builder()
            .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build())
            .setMeterProvider(SdkMeterProvider.builder().registerMetricReader(metrics).build()).build();
        final Observability observe = new Observability(sdk);
        SpanData span(String name) { return spans.getFinishedSpanItems().stream().filter(s -> s.getName().equals(name)).findFirst().orElseThrow(); }
        long count(String name) {
            return metrics.collectAllMetrics().stream().filter(m -> m.getName().equals(name)).findFirst().orElseThrow()
                .getHistogramData().getPoints().stream().mapToLong(p -> p.getCount()).sum();
        }
        @Override public void close() { sdk.close(); }
    }
}
