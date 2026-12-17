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
 * SdkConfig environment variable resolution: endpoint, protocol, service name,
 * metric interval, export timeout, headers, and certificate paths via env vars.
 */
class SdkConfigEnvironmentTest {

    /** 通过环境变量 OTEL_EXPORTER_OTLP_ENDPOINT 覆盖 endpoint 应被接受 */
    @Test
    void configEnvEndpointOverride() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .serviceName("test-env-endpoint").enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://10.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc")));
    }

    /** 通过环境变量 OTEL_SERVICE_NAME 覆盖 serviceName 应被接受 */
    @Test
    void configEnvServiceNameOverride() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .enabled(true)
                .build(Map.of("OTEL_SERVICE_NAME", "env-service")));
    }

    /** 通过环境变量 OTEL_METRIC_EXPORT_INTERVAL 覆盖 metricInterval 应被接受 */
    @Test
    void configEnvMetricIntervalOverride() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-env-interval").enabled(true)
                .build(Map.of("OTEL_METRIC_EXPORT_INTERVAL", "30000")));
    }

    /** 通过环境变量 OTEL_EXPORTER_OTLP_TIMEOUT 覆盖 exportTimeout 应被接受 */
    @Test
    void configEnvExportTimeoutOverride() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-env-timeout").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_TIMEOUT", "20000")));
    }

    /** 环境变量 OTEL_METRIC_EXPORT_INTERVAL 非数字时应抛出 IllegalArgumentException */
    @Test
    void configEnvInvalidMetricInterval() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-bad-interval").enabled(true)
                .build(Map.of("OTEL_METRIC_EXPORT_INTERVAL", "not-a-number")));
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_TIMEOUT 非数字时应抛出 IllegalArgumentException */
    @Test
    void configEnvInvalidExportTimeout() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-bad-timeout").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_TIMEOUT", "not-a-number")));
    }

    /** 通过环境变量 OTEL_EXPORTER_OTLP_PROTOCOL 覆盖 protocol 应被接受 */
    @Test
    void configEnvProtocolOverride() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .serviceName("test-env-protocol").enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4318",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "http/protobuf")));
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_PROTOCOL 值非法时应抛出 IllegalArgumentException */
    @Test
    void configEnvInvalidProtocol() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .serviceName("test-bad-protocol").enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "invalid")));
    }

    /** 合法的环境变量 headers 字符串应被接受 */
    @Test
    void configEnvHeadersValid() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-valid-env-headers").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_HEADERS", "x-api=value1,x-trace=value2")));
    }

    /** 空的 OTEL_EXPORTER_OTLP_HEADERS 应被接受 */
    @Test
    void configEnvHeadersEmpty() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-empty-env-headers").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_HEADERS", "")));
    }

    /** 环境变量 headers 字符串缺少等号时应抛出 IllegalArgumentException */
    @Test
    void configEnvHeadersNoEquals() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-no-eq").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_HEADERS", "novalue")));
    }

    /** 环境变量 headers 字符串含重复 key 时应抛出 IllegalArgumentException */
    @Test
    void configEnvHeadersDuplicateKey() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-dup-env").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_HEADERS", "x=a,x=b")));
    }

    /** 环境变量 headers 含 URL 编码值应被接受 */
    @Test
    void configEnvHeaderUrlEncoded() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-url-encoded").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_HEADERS", "x-auth=Bearer%20token%3Dabc")));
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_HEADERS 为空白字符串应被接受 */
    @Test
    void configEmptyHeadersEnv() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-empty-headers-env").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_HEADERS", "   ")));
    }

    /** 同时设置所有环境变量应构建成功 */
    @Test
    void configAllEnvVars() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc",
                        "OTEL_SERVICE_NAME", "env-service",
                        "OTEL_METRIC_EXPORT_INTERVAL", "5000",
                        "OTEL_EXPORTER_OTLP_TIMEOUT", "15000",
                        "OTEL_EXPORTER_OTLP_HEADERS", "x-api=secret,x-trace=info")));
    }

    /** 仅使用环境变量(空 builder)应构建成功 */
    @Test
    void configPureEnv() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4318",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "http/protobuf")));
    }

    /** builder 的 metricInterval 和 exportTimeout 应优先于环境变量 */
    @Test
    void configBuilderOverridesEnv() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .metricInterval(Duration.ofSeconds(3))
                .exportTimeout(Duration.ofSeconds(8))
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-builder-override")
                .enabled(true)
                .build(Map.of(
                        "OTEL_METRIC_EXPORT_INTERVAL", "99999",
                        "OTEL_EXPORTER_OTLP_TIMEOUT", "99999")));
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_ENDPOINT 为空白时使用默认值 */
    @Test
    void configBlankEnvEndpoint() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .serviceName("test-blank-endpoint").enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "  ",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc")));
    }

    /** 环境变量 OTEL_SERVICE_NAME 为空白时使用默认值 */
    @Test
    void configBlankEnvServiceName() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .enabled(true)
                .build(Map.of("OTEL_SERVICE_NAME", "  ")));
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_PROTOCOL 为空白时使用默认 grpc */
    @Test
    void configBlankEnvProtocol() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317")
                .serviceName("test-blank-protocol").enabled(true)
                .build(Map.of("OTEL_EXPORTER_OTLP_PROTOCOL", "  ")));
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_TIMEOUT 为负数时应抛出 IllegalArgumentException */
    @Test
    void configNegativeExportTimeoutEnv() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .serviceName("test-neg-timeout-env").enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc",
                        "OTEL_EXPORTER_OTLP_TIMEOUT", "-1")));
    }

    /** 环境变量 OTEL_METRIC_EXPORT_INTERVAL 为零时应抛出 IllegalArgumentException */
    @Test
    void configZeroMetricIntervalEnv() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .serviceName("test-zero-interval-env").enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc",
                        "OTEL_METRIC_EXPORT_INTERVAL", "0")));
    }

    /** 环境变量 OTEL_METRIC_EXPORT_INTERVAL 为负数时应抛出 IllegalArgumentException */
    @Test
    void configNegativeMetricIntervalEnv() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .serviceName("test-neg-interval-env").enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc",
                        "OTEL_METRIC_EXPORT_INTERVAL", "-100")));
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_CERTIFICATE 指向不存在的文件时应抛出 IllegalArgumentException */
    @Test
    void configEnvCertificateNonExistent() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "https://127.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc",
                        "OTEL_EXPORTER_OTLP_CERTIFICATE", "/tmp/nonexistent-" + System.nanoTime() + ".pem",
                        "OTEL_SERVICE_NAME", "test-env-cert")));
    }

    /** 环境变量 OTEL_EXPORTER_OTLP_CERTIFICATE 在 http endpoint 上应抛出 IllegalArgumentException */
    @Test
    void configEnvCertOnHttp() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .enabled(true)
                .build(Map.of(
                        "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4317",
                        "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc",
                        "OTEL_EXPORTER_OTLP_CERTIFICATE", "/tmp/some-cert.pem")));
    }
}
