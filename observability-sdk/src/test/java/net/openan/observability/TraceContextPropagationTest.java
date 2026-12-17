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

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TraceContextPropagationTest {
    @Test void callbacksRestoreWorkerContextAfterSuccessAndFailure() throws Exception {
        var exporter = InMemorySpanExporter.create();
        var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var root = observe.trace("SendMessage", SignalKind.CLIENT, Map.of());
            io.opentelemetry.context.Context captured;
            try (var scope = root.makeCurrent()) { captured = TraceContextPropagation.capture(); }
            var result = new java.util.concurrent.CompletableFuture<String>();
            var callback = TraceContextPropagation.<String, Throwable>wrapBiConsumer(captured, (value, error) -> {
                observe.trace("SendMessage", SignalKind.SERVER, Map.of()).end();
                result.complete(value);
            });
            worker.submit(() -> callback.accept("ok", null)).get();
            assertEquals("ok", result.get());
            var failing = TraceContextPropagation.<String>wrapConsumer(captured, value -> { throw new IllegalStateException(); });
            assertThrows(java.util.concurrent.ExecutionException.class, () -> worker.submit(() -> failing.accept("x")).get());
            assertFalse(worker.submit(() -> Span.current().getSpanContext().isValid()).get());
            root.end();
            var spans = exporter.getFinishedSpanItems();
            assertEquals(spans.get(1).getSpanId(), spans.get(0).getParentSpanId());
        } finally { worker.shutdownNow(); }
    }
    @Test void propagatesAcrossExecutorAndPersistedHeadersWithoutLeakingWorkerContext() throws Exception {
        var exporter = InMemorySpanExporter.create();
        var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var headers = new LinkedHashMap<String, String>();
            var parent = observe.trace("SendMessage", SignalKind.CLIENT, Map.of());
            io.opentelemetry.context.Context captured;
            try (var scope = parent.makeCurrent()) { captured = TraceContextPropagation.capture(); }
            worker.submit(TraceContextPropagation.wrap(captured, () -> {
                TraceContextPropagation.inject(headers, Map::put);
                observe.trace("SendMessage", SignalKind.SERVER, Map.of()).end();
            })).get();
            assertFalse(worker.submit(() -> Span.current().getSpanContext().isValid()).get());
            var getter = new TraceContextPropagation.Getter<Map<String, String>>() {
                @Override public Iterable<String> keys(Map<String, String> carrier) { return carrier.keySet(); }
                @Override public String get(Map<String, String> carrier, String key) { return carrier.get(key); }
            };
            try (var scope = TraceContextPropagation.extract(headers, getter).makeCurrent()) {
                observe.trace("SendMessage", SignalKind.SERVER, Map.of()).end();
            }
            parent.end();
            var spans = exporter.getFinishedSpanItems();
            assertEquals(3, spans.size());
            assertEquals(spans.get(2).getSpanId(), spans.get(0).getParentSpanId());
            assertEquals(spans.get(2).getSpanId(), spans.get(1).getParentSpanId());
            assertEquals(spans.get(2).getTraceId(), spans.get(1).getTraceId());
        } finally { worker.shutdownNow(); }
    }
    @Test void injectsAndExtractsW3cContextForSdkSpans() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var observe = new Observability(sdk);
            var carrier = new LinkedHashMap<String, String>();
            var client = observe.trace("SendMessage", SignalKind.CLIENT, Map.of());
            try (var scope = client.makeCurrent()) {
                TraceContextPropagation.inject(carrier, Map::put);
            }
            assertTrue(carrier.containsKey("traceparent"));
            try (var scope = TraceContextPropagation.extractToCurrent(carrier, new TraceContextPropagation.Getter<Map<String, String>>() {
                @Override public Iterable<String> keys(Map<String, String> headers) { return headers.keySet(); }
                @Override public String get(Map<String, String> headers, String key) { return headers.get(key); }
            })) {
                assertTrue(Span.current().getSpanContext().isValid());
                observe.trace("SendMessage", SignalKind.SERVER, Map.of()).end();
            }
            client.end();
            var server = exporter.getFinishedSpanItems().get(0);
            var clientData = exporter.getFinishedSpanItems().get(1);
            assertEquals(clientData.getTraceId(), server.getTraceId());
            assertEquals(clientData.getSpanId(), server.getParentSpanContext().getSpanId());
        }
    }

    @Test void recordsThrowableAndMarksSpanAsError() {
        var exporter = InMemorySpanExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()).build()) {
            var span = new Observability(sdk, new java.util.concurrent.atomic.AtomicBoolean(true), true, true).trace("SendMessage", SignalKind.CLIENT, Map.of());
            span.error(new IllegalStateException("password=synthetic-secret"));
            span.end();
            var data = exporter.getFinishedSpanItems().get(0);
            assertEquals(io.opentelemetry.api.trace.StatusCode.ERROR, data.getStatus().getStatusCode());
            assertEquals("exception", data.getEvents().get(0).getName());
            assertFalse(data.getEvents().get(0).getAttributes().toString().contains("synthetic-secret"));
            assertNull(data.getEvents().get(0).getAttributes().get(io.opentelemetry.api.common.AttributeKey.stringKey("exception.stacktrace")));
            assertThrows(NullPointerException.class, () -> span.error(null));
        }
    }
}
