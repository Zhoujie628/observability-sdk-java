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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.sdk.metrics.data.MetricDataType;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricExporter;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.nio.file.Files;

class RuntimeConfigurationTest {
    @TempDir Path tempDir;

    @Test
    void runtimeStatusAndDefinitionVersionsAreLocalImmutableSnapshots() throws Exception {
        try (Receiver receiver = Receiver.start()) {
            var sdk = ObservabilitySdk.start(config(receiver.endpoint()).build());
            try {
                assertEquals(Map.of("enabled", true, "closed", false, "reconfiguring", false), sdk.runtimeStatus());
                assertEquals("unknown", sdk.diagnosticSummary().get("sdkVersion"));
                assertEquals(Map.of("a2at", "1.0.0", "agent", "1.0.0", "workflow", "1.0.0"), sdk.signalDefinitionVersions());
                assertThrows(UnsupportedOperationException.class, () -> sdk.signalDefinitionVersions().put("agent", "wrong"));
                sdk.setEnabled(false);
                assertFalse(sdk.runtimeStatus().get("enabled"));
                sdk.close();
                assertTrue(sdk.runtimeStatus().get("closed"));
            } finally {
                sdk.close();
            }
        }
    }

    @Test
    void histogramAggregationControlsExportAndCannotChangeOnRunningProvider() throws Exception {
        String key = "OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION";
        var classic = SdkConfig.builder().build(Map.of());
        var exponential = SdkConfig.builder().build(Map.of(key, "base2_exponential_bucket_histogram"));
        for (var config : java.util.List.of(classic, exponential)) {
            try (var sdk = ObservabilitySdk.start(config)) {
                var field = ObservabilitySdk.class.getDeclaredField("metricExporter");
                field.setAccessible(true);
                Object tracking = field.get(sdk);
                var replace = tracking.getClass().getDeclaredMethod("replace", io.opentelemetry.sdk.metrics.export.MetricExporter.class);
                replace.setAccessible(true);
                var exporter = InMemoryMetricExporter.create();
                replace.invoke(tracking, exporter);
                sdk.observe().metric("task.duration", 0.042, Map.of("task.type", "diagnosis", "task.object", "demo"));
                assertTrue(sdk.flush(5, TimeUnit.SECONDS));
                var metric = exporter.getFinishedMetricItems().stream()
                    .filter(item -> item.getName().endsWith("task.duration")).findFirst().orElseThrow();
                assertEquals(config == classic ? MetricDataType.HISTOGRAM : MetricDataType.EXPONENTIAL_HISTOGRAM,
                    metric.getType());
                assertEquals("s", metric.getUnit());
                if (config == classic) {
                    var point = metric.getHistogramData().getPoints().iterator().next();
                    assertEquals(0.042, point.getSum());
                    assertTrue(point.getBoundaries().contains(0.05));
                }
                var update = sdk.updateExporters(config == classic ? exponential : classic);
                update.join(5, TimeUnit.SECONDS);
                assertFalse(update.isSuccess());
            }
        }
    }

    @Test
    void disableSkipsNewSignalsAndEnableResumesRecording() throws Exception {
        try (Receiver receiver = Receiver.start()) {
            var config = config(receiver.endpoint()).enabled(false).build();
            try (var sdk = ObservabilitySdk.start(config)) {
                record(sdk);
                assertTrue(sdk.flush(3, TimeUnit.SECONDS));
                assertTrue(receiver.paths.isEmpty());
                sdk.setEnabled(true);
                record(sdk);
                assertTrue(sdk.flush(5, TimeUnit.SECONDS));
            }
            assertTrue(receiver.paths.contains("/v1/traces"));
            assertTrue(receiver.paths.contains("/v1/metrics"));
            assertTrue(receiver.paths.contains("/v1/logs"));
        }
    }

    @Test
    void exportFailureCountsDistinguishSignalsAndSurviveRecovery() throws Exception {
        var rejectTrace = new java.util.concurrent.atomic.AtomicBoolean(true);
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            int status = rejectTrace.get() && exchange.getRequestURI().getPath().equals("/v1/traces") ? 400 : 200;
            exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        try (var sdk = ObservabilitySdk.start(config("http://localhost:" + server.getAddress().getPort()).build())) {
            assertEquals(Map.of("trace", 0L, "metric", 0L, "log", 0L), sdk.exportFailureCounts());
            record(sdk);
            assertFalse(sdk.flush(5, TimeUnit.SECONDS));
            var failed = sdk.exportFailureCounts();
            assertTrue(failed.get("trace") > 0);
            assertEquals(0L, failed.get("metric"));
            assertEquals(0L, failed.get("log"));
            assertThrows(UnsupportedOperationException.class, () -> failed.put("trace", 0L));
            rejectTrace.set(false);
            record(sdk);
            assertTrue(sdk.flush(5, TimeUnit.SECONDS));
            assertEquals(failed, sdk.exportFailureCounts());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void updateExportersRoutesSubsequentBatchesToNewEndpoint() throws Exception {
        try (Receiver first = Receiver.start(); Receiver second = Receiver.start()) {
            try (var sdk = ObservabilitySdk.start(config(first.endpoint()).header("x-target", "first").build())) {
                record(sdk);
                assertTrue(sdk.flush(5, TimeUnit.SECONDS));
                assertEquals(first.endpoint(), sdk.diagnosticSummary().get("endpointOrigin"));
                var update = sdk.updateExporters(config(second.endpoint()).header("x-target", "second").build());
                update.join(5, TimeUnit.SECONDS);
                assertTrue(update.isSuccess());
                assertEquals(second.endpoint(), sdk.diagnosticSummary().get("endpointOrigin"));
                record(sdk);
                assertTrue(sdk.flush(5, TimeUnit.SECONDS));
            }
            assertTrue(first.headers.stream().allMatch("first"::equals));
            assertTrue(second.headers.stream().allMatch("second"::equals));
            assertTrue(second.paths.contains("/v1/traces"));
            assertTrue(second.paths.contains("/v1/metrics"));
            assertTrue(second.paths.contains("/v1/logs"));
        }
    }

    @Test
    void closeDuringExporterUpdateDoesNotInstallReplacement() throws Exception {
        var traceStarted = new java.util.concurrent.CountDownLatch(1);
        var releaseTrace = new java.util.concurrent.CountDownLatch(1);
        var serverExecutor = java.util.concurrent.Executors.newCachedThreadPool();
        var closeExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(serverExecutor);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestURI().getPath().equals("/v1/traces")) {
                traceStarted.countDown();
                try { releaseTrace.await(10, TimeUnit.SECONDS); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            }
            exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try (Receiver replacement = Receiver.start()) {
            String initial = "http://localhost:" + server.getAddress().getPort();
            var sdk = ObservabilitySdk.start(config(initial).exportTimeout(Duration.ofSeconds(10)).build());
            try {
                record(sdk);
                var update = sdk.updateExporters(config(replacement.endpoint()).exportTimeout(Duration.ofSeconds(10)).build());
                assertTrue(traceStarted.await(5, TimeUnit.SECONDS));
                var close = closeExecutor.submit(sdk::close);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!sdk.runtimeStatus().get("closed") && System.nanoTime() < deadline) Thread.onSpinWait();
                assertTrue(sdk.runtimeStatus().get("closed"));
                releaseTrace.countDown();
                update.join(10, TimeUnit.SECONDS);
                close.get(10, TimeUnit.SECONDS);
                assertFalse(update.isSuccess());
                assertEquals(initial, sdk.diagnosticSummary().get("endpointOrigin"));
                assertFalse(sdk.runtimeStatus().get("reconfiguring"));
                assertTrue(replacement.paths.isEmpty());
            } finally {
                releaseTrace.countDown();
                sdk.close();
            }
        } finally {
            server.stop(0);
            serverExecutor.shutdownNow();
            closeExecutor.shutdownNow();
        }
    }

    @Test
    void redactionSettingControlsActualOtlpExports() throws Exception {
        var bodies = new ConcurrentLinkedQueue<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1));
            exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            for (boolean redact : new boolean[] {false, true}) {
                bodies.clear();
                var builder = config("http://localhost:" + server.getAddress().getPort());
                if (redact) builder.redactSensitiveData(true);
                try (var sdk = ObservabilitySdk.start(builder.build())) {
                    assertEquals(Boolean.toString(redact), sdk.diagnosticSummary().get("redactSensitiveData"));
                    var attrs = Map.of("extension.name", "task-t", "task.type", "test",
                        "request", "password=synthetic-request");
                    try (var span = sdk.observe().trace("SendMessage", SignalKind.CLIENT, attrs)) {
                        span.attributes(Map.of("response", "token=synthetic-response"));
                        span.error(new IllegalStateException("password=synthetic-exception"));
                        sdk.observe().logRecord(LogSeverity.INFO, "password=synthetic-body",
                            Map.of("api_key", "synthetic-key"));
                    }
                    assertTrue(sdk.flush(5, TimeUnit.SECONDS));
                    String exported = String.join("", bodies);
                    for (String secret : java.util.List.of("synthetic-request", "synthetic-response",
                            "synthetic-exception", "synthetic-body", "synthetic-key")) {
                        assertEquals(!redact, exported.contains(secret), secret);
                    }
                    if (redact) assertTrue(exported.contains("[REDACTED]"));
                }
            }
        } finally { server.stop(0); }
    }

    @Test
    void payloadPolicyIsAppliedToActualOtlpExports() throws Exception {
        var bodies = new ConcurrentLinkedQueue<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1));
            exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try (var sdk = ObservabilitySdk.start(config("http://localhost:" + server.getAddress().getPort())
                .captureA2aPayloads(false).build())) {
            assertEquals("false", sdk.diagnosticSummary().get("captureA2aPayloads"));
            var attrs = Map.of("extension.name", "task-t", "task.type", "policy-test", "request", "request-secret");
            try (var span = sdk.observe().trace("SendMessage", SignalKind.CLIENT, attrs)) {
                span.attributes(Map.of("response", "response-secret"));
                sdk.observe().log("message", LogSeverity.INFO, "message-secret",
                    Map.of("extension.name", "task-t", "task.type", "policy-test"), span);
            }
            assertTrue(sdk.flush(5, TimeUnit.SECONDS));
            String exported = String.join("", bodies);
            assertTrue(exported.contains("policy-test"));
            assertTrue(exported.contains("[REDACTED]"));
            assertFalse(exported.contains("request-secret"));
            assertFalse(exported.contains("response-secret"));
            assertFalse(exported.contains("message-secret"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void payloadPolicyCannotChangeThroughExporterReplacement() throws Exception {
        try (Receiver receiver = Receiver.start(); var sdk = ObservabilitySdk.start(config(receiver.endpoint())
                .captureA2aPayloads(false).build())) {
            var update = sdk.updateExporters(config(receiver.endpoint()).captureA2aPayloads(true).build());
            update.join(5, TimeUnit.SECONDS);
            assertFalse(update.isSuccess());
        }
    }

    @Test
    void rejectsIncompleteMutualTlsAndInvalidBatchSettings() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
            .endpoint("https://localhost:4318").clientCertificate(tempDir.resolve("client.pem")).build());
        assertThrows(IllegalArgumentException.class, () -> BatchConfig.builder()
            .maxQueueSize(10).maxExportBatchSize(11).build());
        assertThrows(IllegalArgumentException.class, () -> BatchConfig.builder()
            .scheduleDelay(Duration.ofMillis(-1)).build());
    }

    @Test
    void rejectsInvalidMutualTlsFiles() throws Exception {
        Path certificate = Files.writeString(tempDir.resolve("client.pem"), "not a certificate");
        Path privateKey = Files.writeString(tempDir.resolve("client-key.pem"), "not a private key");
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
            .endpoint("https://localhost:4318").clientCertificate(certificate).clientPrivateKey(privateKey).build());
    }

    private SdkConfig.Builder config(String endpoint) {
        return SdkConfig.builder().endpoint(endpoint).protocol("http/protobuf").serviceName("runtime-test")
            .metricInterval(Duration.ofHours(1)).exportTimeout(Duration.ofSeconds(2));
    }

    private static void record(ObservabilitySdk sdk) {
        var attributes = Map.<String, Object>of("workflow.id", "wf", "workflow.type", "test", "workflow.status", "ok");
        try (var span = sdk.observe().trace("workflow", SignalKind.INTERNAL, attributes)) {
            sdk.observe().log("workflow", LogSeverity.INFO, "recorded", attributes, span);
            sdk.observe().metric("workflow.count", 1, Map.of("workflow.type", "test", "workflow.status", "ok"));
            span.ok();
        }
    }

    private static final class Receiver implements AutoCloseable {
        private final HttpServer server;
        private final ConcurrentLinkedQueue<String> paths = new ConcurrentLinkedQueue<>();
        private final ConcurrentLinkedQueue<String> headers = new ConcurrentLinkedQueue<>();

        private Receiver(HttpServer server) { this.server = server; }

        static Receiver start() throws Exception {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            Receiver receiver = new Receiver(server);
            server.createContext("/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                receiver.paths.add(exchange.getRequestURI().getPath());
                String target = exchange.getRequestHeaders().getFirst("x-target");
                receiver.headers.add(target == null ? "" : target);
                exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            return receiver;
        }

        String endpoint() { return "http://localhost:" + server.getAddress().getPort(); }

        @Override public void close() { server.stop(0); }
    }
}
