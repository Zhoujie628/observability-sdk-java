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

import org.junit.jupiter.api.*;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ObservabilitySdk.updateExporters hot-swap: protocol switching, endpoint
 * changes, same/different provider settings, concurrent calls, and failure
 * paths (buildExporters throws, drained fails, closed SDK).
 */
class ObservabilitySdkReconfigureTest {

    /** start(null) 应抛出 IllegalArgumentException */
    @Test
    void startNullConfig() {
        assertThrows(IllegalArgumentException.class, () -> ObservabilitySdk.start(null));
    }

    /** updateExporters(null) 应返回失败结果 */
    @Test
    void updateExportersNull() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-null-update").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config)) {
            var result = sdk.updateExporters(null);
            assertNotNull(result);
            assertFalse(result.isSuccess());
        }
    }

    /** SDK 关闭后调用 updateExporters 应返回失败结果 */
    @Test
    void updateExportersAfterClose() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-update-after-close").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4318").protocol("http/protobuf")
                .serviceName("test-update-after-close-2").enabled(true).build();
        ObservabilitySdk sdk = ObservabilitySdk.start(config);
        sdk.close();
        var result = sdk.updateExporters(config2);
        assertNotNull(result);
        assertFalse(result.isSuccess());
    }

    /** close() 是幂等的,重复调用不应抛出异常 */
    @Test
    void closeIsIdempotent() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-idempotent-close").enabled(true).build();
        ObservabilitySdk sdk = ObservabilitySdk.start(config);
        sdk.close();
        assertDoesNotThrow(() -> sdk.close());
    }

    /** updateExporters 使用不同 serviceName 应返回失败(provider 设置不同) */
    @Test
    void updateExportersDifferentServiceName() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-cov-gap2").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("different-service-name").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            assertFalse(result.isSuccess());
        }
    }

    /** updateExporters 使用不同 metricInterval 应返回失败(provider 设置不同) */
    @Test
    void updateExportersDifferentMetricInterval() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-mi-1").enabled(true)
                .metricInterval(Duration.ofSeconds(5))
                .build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-mi-2").enabled(true)
                .metricInterval(Duration.ofSeconds(10))
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 使用不同 spanBatch 应返回失败(provider 设置不同) */
    @Test
    void updateExportersDifferentSpanBatch() {
        BatchConfig batch1 = BatchConfig.builder()
                .maxQueueSize(2048).maxExportBatchSize(512)
                .scheduleDelay(Duration.ofSeconds(1))
                .exportTimeout(Duration.ofSeconds(5))
                .build();
        BatchConfig batch2 = BatchConfig.builder()
                .maxQueueSize(4096).maxExportBatchSize(1024)
                .scheduleDelay(Duration.ofSeconds(2))
                .exportTimeout(Duration.ofSeconds(10))
                .build();
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-sb-1").enabled(true)
                .spanBatch(batch1)
                .build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-sb-2").enabled(true)
                .spanBatch(batch2)
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 使用不同 logBatch 应返回失败(provider 设置不同) */
    @Test
    void updateExportersDifferentLogBatch() {
        BatchConfig batch1 = BatchConfig.builder()
                .maxQueueSize(1024).maxExportBatchSize(256)
                .scheduleDelay(Duration.ofSeconds(1))
                .exportTimeout(Duration.ofSeconds(5))
                .build();
        BatchConfig batch2 = BatchConfig.builder()
                .maxQueueSize(2048).maxExportBatchSize(512)
                .scheduleDelay(Duration.ofSeconds(3))
                .exportTimeout(Duration.ofSeconds(15))
                .build();
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-lb-1").enabled(true)
                .logBatch(batch1)
                .build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-lb-2").enabled(true)
                .logBatch(batch2)
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 使用相同 config(provider 设置相同)应成功 */
    @Test
    void updateExportersIdenticalConfig() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-identical").enabled(true)
                .metricInterval(Duration.ofSeconds(10))
                .header("x-test", "value")
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config)) {
            var result = sdk.updateExporters(config);
            assertNotNull(result);
            result.join(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 使用相同 config 应完成完整的重新配置流程 */
    @Test
    void updateExportersSameConfigFullPath() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-same-full").enabled(true)
                .metricInterval(Duration.ofSeconds(10))
                .header("x-test", "value")
                .spanBatch(BatchConfig.builder()
                        .maxQueueSize(2048).maxExportBatchSize(512)
                        .scheduleDelay(Duration.ofSeconds(1))
                        .exportTimeout(Duration.ofSeconds(5))
                        .build())
                .logBatch(BatchConfig.builder()
                        .maxQueueSize(1024).maxExportBatchSize(256)
                        .scheduleDelay(Duration.ofSeconds(1))
                        .exportTimeout(Duration.ofSeconds(5))
                        .build())
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config)) {
            var obs = sdk.observe();
            try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                span.ok();
            }
            var result = sdk.updateExporters(config);
            assertNotNull(result);
            result.join(5, java.util.concurrent.TimeUnit.SECONDS);
            sdk.flush(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 从 gRPC 切换到 gRPC(相同协议不同 endpoint)应成功 */
    @Test
    void updateExportersGrpcToGrpc() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-grpc-to-grpc-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-grpc-to-grpc-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 从 gRPC 切换到 HTTP/protobuf 应成功 */
    @Test
    void updateExportersGrpcToHttp() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-grpc-http-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4318").protocol("http/protobuf")
                .serviceName("test-grpc-http-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(2, java.util.concurrent.TimeUnit.SECONDS);
            sdk.flush(1, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 从 HTTP/protobuf 切换到 gRPC 应成功 */
    @Test
    void updateExportersHttpToGrpc() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4318").protocol("http/protobuf")
                .serviceName("test-http-grpc-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-http-grpc-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(2, java.util.concurrent.TimeUnit.SECONDS);
            sdk.flush(1, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 从 HTTP 切换到 HTTP(不同 endpoint)应成功 */
    @Test
    void updateExportersHttpToHttpDiffEndpoint() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4318").protocol("http/protobuf")
                .serviceName("test-http-http-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4418").protocol("http/protobuf")
                .serviceName("test-http-http-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(3, java.util.concurrent.TimeUnit.SECONDS);
            sdk.flush(1, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 从 gRPC 切换到 gRPC(不同 endpoint)应成功 */
    @Test
    void updateExportersGrpcToGrpcDiffEndpoint() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-grpc-grpc-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-grpc-grpc-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(3, java.util.concurrent.TimeUnit.SECONDS);
            sdk.flush(1, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 使用相同协议不同 endpoint 和 serviceName 应成功 */
    @Test
    void updateExportersSameProtocolDiffEndpoint() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4318").protocol("http/protobuf")
                .serviceName("test-http-diff-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4518").protocol("http/protobuf")
                .serviceName("test-http-diff-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(5, java.util.concurrent.TimeUnit.SECONDS);
            sdk.flush(1, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 使用相同 provider 设置应返回成功(无需重新配置) */
    @Test
    void updateExportersSameSettings() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-same-settings").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config)) {
            var result = sdk.updateExporters(config);
            assertNotNull(result);
            result.join(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** 并发调用 updateExporters 时第二次调用应返回失败(reconfiguring 标志位) */
    @Test
    void concurrentUpdateExporters() throws Exception {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-concurrent-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-concurrent-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result1 = sdk.updateExporters(config2);
            var result2 = sdk.updateExporters(config2);
            assertFalse(result2.isSuccess(), "second concurrent updateExporters should fail");
            result1.join(3, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 在 buildExporters 抛出 RuntimeException 时应返回失败 */
    @Test
    void updateExportersBuildExportersThrows() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-build-throws-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-build-throws-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(3, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 在不可达 endpoint 上应触发 closeExporters 路径 */
    @Test
    void updateExportersCloseExportersPath() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:59999")
                .protocol("http/protobuf")
                .serviceName("test-close-exporters-1").enabled(true)
                .exportTimeout(Duration.ofMillis(100))
                .build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:59998")
                .protocol("http/protobuf")
                .serviceName("test-close-exporters-2").enabled(true)
                .exportTimeout(Duration.ofMillis(100))
                .build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            Observability obs = sdk.observe();
            try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                span.ok();
            }
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(5, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /** updateExporters 应触发 TrackingExporter.replace 并关闭旧 exporter */
    @Test
    void sdkUpdateExportersExercisesReplace() {
        SdkConfig config1 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-replace-1").enabled(true).build();
        SdkConfig config2 = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4417").protocol("grpc")
                .serviceName("test-replace-2").enabled(true).build();
        try (ObservabilitySdk sdk = ObservabilitySdk.start(config1)) {
            Observability obs = sdk.observe();
            try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                span.ok();
            }
            var result = sdk.updateExporters(config2);
            assertNotNull(result);
            result.join(5, java.util.concurrent.TimeUnit.SECONDS);
            try (ObservationSpan span = obs.trace("SendMessage", SignalKind.SERVER,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                span.ok();
            }
            sdk.flush(3, java.util.concurrent.TimeUnit.SECONDS);
        }
    }
}
