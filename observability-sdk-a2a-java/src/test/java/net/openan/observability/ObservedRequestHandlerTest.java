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
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;
import net.openan.observability.a2a.ObservedRequestHandler;
import net.openan.observability.a2a.A2AServerSpanEnricher;
import org.a2aproject.sdk.server.requesthandlers.RequestHandler;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.junit.jupiter.api.Test;

class ObservedRequestHandlerTest {
    @Test void serverResponseCanEnrichBorrowedOfficialSpan() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var handler = A2AServerSpanEnricher.wrap(delegate((method, args) -> null), new Observability(sdk),
                (name, request) -> Map.of(), (name, request, response, span) -> span.attributes(Map.of("task_id", "task-1")));
            var span = sdk.getTracer("official").spanBuilder("SendMessage").setSpanKind(SpanKind.SERVER).startSpan();
            try (var scope = span.makeCurrent()) { handler.onMessageSend(null, null); }
            span.end();
            assertEquals("task-1", exporter.getFinishedSpanItems().get(0).getAttributes()
                .get(AttributeKey.stringKey("gen_ai.agent.a2a.task_id")));
        }
    }
    @Test void synchronousCompletionDuringCancelIsRecordedAsCancellation() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var subscription = new AtomicReference<Flow.Subscription>();
            Flow.Publisher<org.a2aproject.sdk.spec.StreamingEventKind> publisher = subscriber ->
                subscriber.onSubscribe(new Flow.Subscription() {
                    public void request(long n) { }
                    public void cancel() { subscriber.onComplete(); }
                });
            var handler = ObservedRequestHandler.wrap(delegate((method, args) -> publisher), new Observability(sdk), null);
            handler.onMessageSendStream(null, null).subscribe(new Flow.Subscriber<>() {
                public void onSubscribe(Flow.Subscription value) { subscription.set(value); }
                public void onNext(org.a2aproject.sdk.spec.StreamingEventKind value) { }
                public void onError(Throwable error) { }
                public void onComplete() { }
            });
            subscription.get().cancel();
            var end = exporter.getFinishedSpanItems().stream()
                .filter(s -> s.getName().equals("SendStreamingMessage-end")).findFirst().orElseThrow();
            assertEquals(StatusCode.ERROR, end.getStatus().getStatusCode());
            assertEquals(java.util.concurrent.CancellationException.class.getName(),
                end.getAttributes().get(AttributeKey.stringKey("error.type")));
            assertEquals(2, exporter.getFinishedSpanItems().size());
        }
    }

    @Test void enrichesOfficialServerEntryWithoutOwningItsLifetime() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var operation = new AtomicReference<String>();
            var handler = A2AServerSpanEnricher.wrap(delegate((method, args) -> {
                assertNotNull(ObservedRequestHandler.currentServerSpan());
                ObservedRequestHandler.currentServerSpan().close();
                return null;
            }), observe,
                (name, request) -> { operation.set(name); return Map.of("extension.name", "task-t"); });
            var official = sdk.getTracer("official").spanBuilder("SendStreamingMessage")
                .setSpanKind(SpanKind.SERVER).startSpan();
            try (var scope = official.makeCurrent()) {
                handler.onMessageSendStream(null, null);
                assertTrue(exporter.getFinishedSpanItems().isEmpty());
            }
            official.end();
            assertNull(ObservedRequestHandler.currentServerSpan());
            assertEquals("SendStreamingMessage", operation.get());
            assertEquals(1, exporter.getFinishedSpanItems().size());
            assertEquals("task-t", exporter.getFinishedSpanItems().get(0).getAttributes()
                .get(AttributeKey.stringKey("gen_ai.agent.a2at.extension.name")));
        }
    }

    @Test void serverEnrichmentFailureDoesNotPreventTheRequest() {
        try (var sdk = OpenTelemetrySdk.builder().build()) {
            var called = new java.util.concurrent.atomic.AtomicBoolean();
            var handler = A2AServerSpanEnricher.wrap(delegate((method, args) -> { called.set(true); return null; }),
                new Observability(sdk), (name, request) -> { throw new IllegalStateException("synthetic"); });
            handler.onMessageSendStream(null, null);
            assertTrue(called.get());
        }
    }
    @Test void handlerSpanIsAvailableToWrappedAsyncExecutor() throws Exception {
        var exporter = InMemorySpanExporter.create();
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var captured = new java.util.concurrent.CompletableFuture<String>();
            var delegate = delegate((method, args) -> {
                TraceContextPropagation.wrap(executor).execute(() -> {
                    assertNotNull(ObservedRequestHandler.currentServerSpan());
                    captured.complete(Span.current().getSpanContext().getSpanId());
                });
                return null;
            });
            var handler = ObservedRequestHandler.wrap(delegate, observe, null);
            handler.onGetTask(new TaskQueryParams("task-1"), null);
            assertEquals(exporter.getFinishedSpanItems().get(0).getSpanId(), captured.get(2, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(executor.submit(() -> Span.current().getSpanContext().isValid()).get());
        } finally { executor.shutdownNow(); }
    }

    @Test void missingRemoteHeadersDoNotInheritAnUnrelatedWorkerSpan() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var handler = ObservedRequestHandler.wrap(delegate((method, args) -> null), observe, ignored -> Map.of());
            var unrelated = observe.trace("GetTask", SignalKind.CLIENT, Map.of("operation.name", "GetTask"));
            try (var scope = unrelated.makeCurrent()) { handler.onGetTask(new TaskQueryParams("other-task"), null); }
            unrelated.end();
            var server = exporter.getFinishedSpanItems().stream().filter(s -> s.getKind() == SpanKind.SERVER).findFirst().orElseThrow();
            assertFalse(server.getParentSpanContext().isValid());
        }
    }

    @Test void linksRemoteParentAndExtractsRequestId() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var current = new AtomicReference<String>();
            var delegate = delegate((method, args) -> { current.set(Span.current().getSpanContext().getSpanId()); return null; });
            var headers = new LinkedHashMap<String, String>();
            var client = observe.trace("GetTask", SignalKind.CLIENT, Map.of("operation.name", "GetTask"));
            try (var scope = client.makeCurrent()) { TraceContextPropagation.inject(headers, Map::put); }
            var handler = ObservedRequestHandler.wrap(delegate, observe, ignored -> headers);
            assertNull(handler.onGetTask(new TaskQueryParams("task-1"), null));
            assertThrows(IllegalArgumentException.class, () -> ObservedRequestHandler.wrap(handler, observe, null));
            client.end();
            var server = exporter.getFinishedSpanItems().stream().filter(s -> s.getKind() == SpanKind.SERVER).findFirst().orElseThrow();
            var outbound = exporter.getFinishedSpanItems().stream().filter(s -> s.getKind() == SpanKind.CLIENT).findFirst().orElseThrow();
            assertEquals(outbound.getSpanId(), server.getParentSpanId());
            assertEquals(outbound.getTraceId(), server.getTraceId());
            assertEquals(server.getSpanId(), current.get());
            assertEquals("task-1", server.getAttributes().get(AttributeKey.stringKey("gen_ai.agent.a2a.task_id")));
            assertEquals(StatusCode.UNSET, server.getStatus().getStatusCode());
        }
    }

    @Test void preservesExceptionAndDoesNotExportUnsubscribedStream() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var failure = new IllegalStateException("password=synthetic-secret");
            Flow.Publisher<?> publisher = subscriber -> { };
            var delegate = delegate((method, args) -> { if (method.equals("onMessageSendStream")) return publisher; throw failure; });
            var handler = ObservedRequestHandler.wrap(delegate, observe, null);
            assertSame(failure, assertThrows(IllegalStateException.class, () -> handler.onGetTask(new TaskQueryParams("x"), null)));
            assertNotSame(publisher, handler.onMessageSendStream(null, null));
            var spans = exporter.getFinishedSpanItems();
            assertEquals(1, spans.size());
            assertEquals(StatusCode.ERROR, spans.get(0).getStatus().getStatusCode());
            assertFalse(spans.get(0).toString().contains("synthetic-secret"));
        }
    }

    @Test void streamEventsAreChildrenUntilActualCompletion() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var upstream = new AtomicReference<Flow.Subscriber<? super org.a2aproject.sdk.spec.StreamingEventKind>>();
            Flow.Publisher<org.a2aproject.sdk.spec.StreamingEventKind> publisher = subscriber -> {
                upstream.set(subscriber);
                subscriber.onSubscribe(new Flow.Subscription() { public void request(long n) { } public void cancel() { } });
            };
            var handler = ObservedRequestHandler.wrap(delegate((method, args) -> publisher), observe, null,
                (operation, request) -> Map.of("gen_ai.agent.name", "transport"),
                (operation, request, response, span) -> span.attributes(Map.of("response", "{\"source\":\"test\"}")));
            var stream = handler.onMessageSendStream(null, null);
            var values = new java.util.ArrayList<org.a2aproject.sdk.spec.StreamingEventKind>();
            stream.subscribe(new Flow.Subscriber<>() {
                public void onSubscribe(Flow.Subscription s) { s.request(1); }
                public void onNext(org.a2aproject.sdk.spec.StreamingEventKind value) { values.add(value); }
                public void onError(Throwable error) { fail(error); }
                public void onComplete() { }
            });
            assertTrue(exporter.getFinishedSpanItems().isEmpty());
            var event = new org.a2aproject.sdk.spec.TaskStatusUpdateEvent("task-1",
                new org.a2aproject.sdk.spec.TaskStatus(org.a2aproject.sdk.spec.TaskState.TASK_STATE_WORKING), "context-1", Map.of());
            upstream.get().onNext(event);
            assertEquals(java.util.List.of(event), values);
            upstream.get().onComplete();
            var spans = exporter.getFinishedSpanItems();
            assertEquals(3, spans.size());
            var streamSpan = spans.stream().filter(s -> s.getName().equals("SendStreamingMessage")).findFirst().orElseThrow();
            var itemSpan = spans.stream().filter(s -> s.getName().equals("SendStreamingMessage-event")).findFirst().orElseThrow();
            assertEquals("task-1", itemSpan.getAttributes().get(AttributeKey.stringKey("gen_ai.agent.a2a.task_id")));
            assertEquals("transport", itemSpan.getAttributes().get(AttributeKey.stringKey("gen_ai.agent.name")));
            assertNotNull(itemSpan.getAttributes().get(AttributeKey.stringKey("gen_ai.agent.a2a.response")));
            var end = spans.stream().filter(s -> s.getName().equals("SendStreamingMessage-end")).findFirst().orElseThrow();
            assertNotNull(end.getAttributes().get(AttributeKey.stringKey("gen_ai.agent.a2a.response")));
            for (var child : spans.stream().filter(s -> !s.getName().equals("SendStreamingMessage")).toList()) {
                assertEquals(streamSpan.getSpanId(), child.getParentSpanId());
                assertEquals(streamSpan.getTraceId(), child.getTraceId());
            }
        }
    }

    @Test void streamCancellationClosesOnceAndPropagatesCancellation() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var cancelled = new java.util.concurrent.atomic.AtomicInteger();
            var downstreamSubscription = new AtomicReference<Flow.Subscription>();
            Flow.Publisher<org.a2aproject.sdk.spec.StreamingEventKind> publisher = subscriber -> subscriber.onSubscribe(
                new Flow.Subscription() { public void request(long n) { } public void cancel() { cancelled.incrementAndGet(); } });
            var handler = ObservedRequestHandler.wrap(delegate((method, args) -> publisher), observe, null);
            handler.onMessageSendStream(null, null).subscribe(new Flow.Subscriber<>() {
                public void onSubscribe(Flow.Subscription value) { downstreamSubscription.set(value); }
                public void onNext(org.a2aproject.sdk.spec.StreamingEventKind value) { }
                public void onError(Throwable error) { }
                public void onComplete() { }
            });
            downstreamSubscription.get().cancel();
            assertEquals(1, cancelled.get());
            var spans = exporter.getFinishedSpanItems();
            assertEquals(2, spans.size());
            assertTrue(spans.stream().allMatch(s -> s.getStatus().getStatusCode() == StatusCode.ERROR));
        }
    }

    @Test void streamFailurePreservesErrorWithoutExportingMessage() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var failure = new IllegalStateException("token=synthetic-secret");
            var delivered = new AtomicReference<Throwable>();
            Flow.Publisher<org.a2aproject.sdk.spec.StreamingEventKind> publisher = subscriber -> {
                subscriber.onSubscribe(new Flow.Subscription() { public void request(long n) { } public void cancel() { } });
                subscriber.onError(failure);
            };
            var handler = ObservedRequestHandler.wrap(delegate((method, args) -> publisher), observe, null);
            handler.onMessageSendStream(null, null).subscribe(new Flow.Subscriber<>() {
                public void onSubscribe(Flow.Subscription value) { value.request(1); }
                public void onNext(org.a2aproject.sdk.spec.StreamingEventKind value) { }
                public void onError(Throwable error) { delivered.set(error); }
                public void onComplete() { }
            });
            assertSame(failure, delivered.get());
            var spans = exporter.getFinishedSpanItems();
            assertEquals(2, spans.size());
            assertTrue(spans.stream().allMatch(s -> s.getStatus().getStatusCode() == StatusCode.ERROR));
            assertFalse(spans.toString().contains("synthetic-secret"));
        }
    }

    private static RequestHandler delegate(Invocation invocation) {
        return (RequestHandler) Proxy.newProxyInstance(RequestHandler.class.getClassLoader(),
            new Class<?>[] {RequestHandler.class}, (proxy, method, args) -> invocation.invoke(method.getName(), args));
    }
    @FunctionalInterface private interface Invocation { Object invoke(String method, Object[] args); }
}
