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
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TaskTraceContextTest {
    @Test void restoresPersistedTraceWithoutInheritingWorkerContext(@TempDir Path directory) throws Exception {
        var parent = Span.wrap(SpanContext.create("0123456789abcdef0123456789abcdef", "0123456789abcdef",
            TraceFlags.getSampled(), TraceState.getDefault()));
        var saved = TaskTraceContext.capture(Context.root().with(parent)).orElseThrow();
        assertEquals(1, saved.headers().size());
        var file = directory.resolve("carrier.properties");
        var output = new Properties();
        output.putAll(saved.headers());
        try (var stream = Files.newOutputStream(file)) { output.store(stream, "synthetic task trace"); }
        var input = new Properties();
        try (var stream = Files.newInputStream(file)) { input.load(stream); }
        var restored = TaskTraceContext.fromHeaders(Map.of("traceparent", input.getProperty("traceparent"),
            "authorization", "synthetic-secret")).orElseThrow();
        assertFalse(restored.headers().toString().contains("synthetic-secret"));
        var span = Span.fromContext(restored.restore()).getSpanContext();
        assertEquals(parent.getSpanContext().getTraceId(), span.getTraceId());
        assertEquals(parent.getSpanContext().getSpanId(), span.getSpanId());
        assertTrue(span.isRemote());
        assertThrows(UnsupportedOperationException.class, () -> restored.headers().put("other", "value"));
    }

    @Test void restoresParentAcrossIndependentJvmProcesses(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("task.properties");
        assertEquals(0, worker("save", file, "task-1"));
        var saved = new Properties();
        try (var input = Files.newInputStream(file)) { saved.load(input); }
        assertNotNull(saved.getProperty("traceparent"));
        assertEquals(0, worker("restore", file, "task-1"));
        assertEquals(2, worker("restore", file, "other-task"));
        saved.setProperty("traceparent", "invalid");
        try (var output = Files.newOutputStream(file)) { saved.store(output, "test only"); }
        assertEquals(3, worker("restore", file, "task-1"));
    }

    private static int worker(String action, Path file, String taskId) throws Exception {
        String executable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var process = new ProcessBuilder(executable, "-cp", classpath, Worker.class.getName(), action,
            file.toString(), taskId).redirectErrorStream(true).start();
        if (!process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor();
            fail("child JVM timed out");
        }
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(output.contains("Exception"), output);
        return process.exitValue();
    }

    /** Synthetic task storage for cross-process validation, not a production task store. */
    public static class Worker {
        public static void main(String[] args) throws Exception {
            Path file = Path.of(args[1]);
            String taskId = args[2];
            var exporter = io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter.create();
            try (var provider = io.opentelemetry.sdk.trace.SdkTracerProvider.builder()
                    .addSpanProcessor(io.opentelemetry.sdk.trace.export.SimpleSpanProcessor.create(exporter)).build();
                    var otel = io.opentelemetry.sdk.OpenTelemetrySdk.builder().setTracerProvider(provider).build()) {
                var observe = new Observability(otel);
                var attributes = Map.of("workflow.id", taskId, "workflow.type", "test", "workflow.status", "running");
                if (args[0].equals("save")) {
                    try (var span = observe.trace("workflow", SignalKind.INTERNAL, attributes);
                            var scope = span.makeCurrent()) {
                        var carrier = TaskTraceContext.capture(Context.current()).orElseThrow();
                        var properties = new Properties();
                        properties.putAll(carrier.headers());
                        properties.setProperty("task.id", taskId);
                        try (var output = Files.newOutputStream(file)) { properties.store(output, "test only"); }
                    }
                } else {
                    var stored = new Properties();
                    try (var input = Files.newInputStream(file)) { stored.load(input); }
                    if (!taskId.equals(stored.getProperty("task.id"))) { System.exit(2); }
                    var carrier = TaskTraceContext.fromHeaders(Map.of("traceparent", stored.getProperty("traceparent")));
                    if (carrier.isEmpty()) { System.exit(3); }
                    var remote = Span.fromContext(carrier.orElseThrow().restore()).getSpanContext();
                    try (var scope = carrier.orElseThrow().restore().makeCurrent();
                            var span = observe.trace("workflow", SignalKind.INTERNAL, attributes)) { }
                    var child = exporter.getFinishedSpanItems().get(0);
                    if (!child.getTraceId().equals(remote.getTraceId()) || !child.getParentSpanId().equals(remote.getSpanId())
                            || !remote.isRemote()) throw new IllegalStateException("context mismatch");
                }
            }
        }
    }

    @Test void missingOrInvalidCarrierDoesNotInventParent() {
        assertTrue(TaskTraceContext.capture(Context.root()).isEmpty());
        assertTrue(TaskTraceContext.fromHeaders(Map.of()).isEmpty());
        assertTrue(TaskTraceContext.fromHeaders(Map.of("traceparent", "invalid")).isEmpty());
    }
}
