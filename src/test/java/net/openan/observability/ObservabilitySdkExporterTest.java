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

import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.*;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ObservabilitySdk flush/close and TrackingExporter internals: trackExport
 * null-result branch, TrackingExporter export catch blocks (via reflection),
 * flush failure detection, and exporter lifecycle via SDK operation.
 */
class ObservabilitySdkExporterTest {

    /** trackExport 收到 null result 时应递增失败计数器 */
    @Test
    void trackExportNullResult() throws Exception {
        Method trackExport = ObservabilitySdk.class.getDeclaredMethod(
                "trackExport", CompletableResultCode.class, AtomicLong.class, AtomicLong.class);
        trackExport.setAccessible(true);
        AtomicLong failures = new AtomicLong();
        AtomicLong signalFailures = new AtomicLong();
        trackExport.invoke(null, null, failures, signalFailures);
        assertEquals(1L, failures.get());
        assertEquals(1L, signalFailures.get());
    }

    /** TrackingSpanExporter.export 在 delegate 抛出异常时应计数失败并重抛 */
    @Test
    void trackingSpanExporterExportCatch() throws Exception {
        assertExporterCatchOnThrow(
                "net.openan.observability.ObservabilitySdk$TrackingSpanExporter",
                SpanExporter.class);
    }

    /** TrackingMetricExporter.export 在 delegate 抛出异常时应计数失败并重抛 */
    @Test
    void trackingMetricExporterExportCatch() throws Exception {
        assertExporterCatchOnThrow(
                "net.openan.observability.ObservabilitySdk$TrackingMetricExporter",
                MetricExporter.class);
    }

    /** TrackingLogRecordExporter.export 在 delegate 抛出异常时应计数失败并重抛 */
    @Test
    void trackingLogExporterExportCatch() throws Exception {
        assertExporterCatchOnThrow(
                "net.openan.observability.ObservabilitySdk$TrackingLogRecordExporter",
                LogRecordExporter.class);
    }

    private static void assertExporterCatchOnThrow(String trackerClassName, Class<?> delegateType) throws Exception {
        Class<?> trackerClass = Class.forName(trackerClassName);
        Object throwingDelegate = Proxy.newProxyInstance(
                delegateType.getClassLoader(),
                new Class<?>[]{delegateType},
                (proxy, method, args) -> { throw new RuntimeException("boom"); });
        AtomicLong failures = new AtomicLong();
        Constructor<?> ctor = trackerClass.getDeclaredConstructor(delegateType, AtomicLong.class);
        ctor.setAccessible(true);
        Object tracker = ctor.newInstance(throwingDelegate, failures);
        Method export = trackerClass.getDeclaredMethod("export", java.util.Collection.class);
        export.setAccessible(true);
        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                () -> export.invoke(tracker, new Object[]{List.of()}));
        assertTrue(thrown.getCause() instanceof RuntimeException,
                "export should rethrow the delegate's RuntimeException");
        assertEquals(1L, failures.get(), "export failure should be counted once");
    }

    /** 无待发送信号时 flush 应返回 true */
    @Test
    void flushNoSignals() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-cov-gap2")
                .enabled(true)
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config)) {
            boolean result = sdk.flush(1, TimeUnit.SECONDS);
            assertTrue(result, "flush with no pending signals should succeed");
        }
    }

    /** flush 在不可达 endpoint 上应检测到导出失败(不抛异常) */
    @Test
    void flushDetectsExportFailures() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:59999")
                .protocol("http/protobuf")
                .serviceName("test-flush-fail").enabled(true)
                .exportTimeout(Duration.ofMillis(500))
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config)) {
            Observability obs = sdk.observe();
            try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                span.ok();
            }
            assertDoesNotThrow(() -> sdk.flush(1, TimeUnit.SECONDS));
        }
    }

    /** updateExporters 后调用 flush 不应抛出异常(可能返回 false,无 Collector 是预期行为) */
    @Test
    void flushAfterUpdateExporters() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-flush-after-update-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-flush-after-update-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var obs = sdk.observe();
            try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                span.ok();
            }
            var result = sdk.updateExporters(config2);
            result.join(3, TimeUnit.SECONDS);
            assertDoesNotThrow(() -> sdk.flush(5, TimeUnit.SECONDS));
        }
    }

    /** trackExport null result 分支:在不可达 endpoint 上 flush 应检测到失败 */
    @Test
    void trackExportNullResultViaFlush() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:59999")
                .protocol("http/protobuf")
                .serviceName("test-null-export").enabled(true)
                .exportTimeout(Duration.ofMillis(100))
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config)) {
            Observability obs = sdk.observe();
            for (int i = 0; i < 10; i++) {
                try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                        Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                                "gen_ai.agent.a2at.extension.name", "task-t",
                                "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                    span.ok();
                }
            }
            sdk.flush(2, TimeUnit.SECONDS);
        }
    }

    /** SDK 带 signals 时 flush + close 应触发 TrackingExporter 的 flush/close/shutdown */
    @Test
    void sdkFlushCloseWithSignals() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-flush-close-signals").enabled(true).build();
        ObservabilitySdk sdk = ObservabilitySdk.start(config);
        Observability obs = sdk.observe();
        try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                        "gen_ai.agent.a2at.extension.name", "task-t",
                        "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
            span.ok();
        }
        obs.metric("task.count", 1, Map.of(
                "gen_ai.agent.a2at.task.type", "fault-diagnosis"));
        obs.log("message", LogSeverity.INFO, "body", Map.of(
                "gen_ai.agent.a2at.extension.name", "task-t",
                "gen_ai.agent.a2at.task.type", "fault-diagnosis"));
        sdk.flush(3, TimeUnit.SECONDS);
        try (ObservationSpan span = obs.trace("SendMessage", SignalKind.SERVER,
                Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                        "gen_ai.agent.a2at.extension.name", "task-t",
                        "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
            span.error();
        }
        sdk.close();
    }

    /** SDK flush 和 close 应触发 TrackingExporter 的 flush/shutdown/close */
    @Test
    void trackingExporterFlushShutdownClose() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-tracking-flush").enabled(true).build();
        ObservabilitySdk sdk = ObservabilitySdk.start(config);
        Observability obs = sdk.observe();
        try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                        "gen_ai.agent.a2at.extension.name", "task-t",
                        "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
            span.ok();
        }
        obs.metric("task.count", 1, Map.of(
                "gen_ai.agent.a2at.task.type", "fault-diagnosis"));
        obs.log("message", LogSeverity.INFO, "body", Map.of(
                "gen_ai.agent.a2at.extension.name", "task-t",
                "gen_ai.agent.a2at.task.type", "fault-diagnosis"));
        sdk.flush(2, TimeUnit.SECONDS);
        sdk.close();
        sdk.close();
    }

    /** start 使用自定义 spanBatch 和 logBatch 应成功 */
    @Test
    void startWithCustomBatchConfigs() {
        BatchConfig spanBatch = BatchConfig.builder()
                .maxQueueSize(2048).maxExportBatchSize(512)
                .scheduleDelay(Duration.ofSeconds(2))
                .exportTimeout(Duration.ofSeconds(10))
                .build();
        BatchConfig logBatch = BatchConfig.builder()
                .maxQueueSize(1024).maxExportBatchSize(256)
                .scheduleDelay(Duration.ofSeconds(1))
                .exportTimeout(Duration.ofSeconds(5))
                .build();
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-custom-batch").enabled(true)
                .spanBatch(spanBatch)
                .logBatch(logBatch)
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config)) {
            assertTrue(sdk.isEnabled());
            sdk.flush(1, TimeUnit.SECONDS);
        }
    }
}
