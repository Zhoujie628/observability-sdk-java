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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SdkConfig validation: builder null checks, endpoint/protocol/header rules,
 * BatchConfig validation, and metricInterval/exportTimeout edge cases.
 */
class SdkConfigValidationTest {

    // === Builder null/blank validation ===

    /** Builder 的 serviceName 为 null 时应抛出 IllegalArgumentException */
    @Test
    void builderServiceNameNull() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().serviceName(null));
    }

    /** Builder 的 serviceName 为空白时应抛出 IllegalArgumentException */
    @Test
    void builderServiceNameBlank() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().serviceName("  "));
    }

    /** Builder 的 headers 为 null 时应抛出 IllegalArgumentException */
    @Test
    void builderHeadersNull() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().headers(null));
    }

    /** Builder 的 exportTimeout 为 null 时应抛出 IllegalArgumentException */
    @Test
    void builderExportTimeoutNull() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().exportTimeout(null));
    }

    /** Builder 的 trustedCertificate 为 null 时应抛出 IllegalArgumentException */
    @Test
    void builderTrustedCertNull() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().trustedCertificate(null));
    }

    /** Builder 的 clientCertificate 为 null 时应抛出 IllegalArgumentException */
    @Test
    void builderClientCertNull() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().clientCertificate(null));
    }

    /** Builder 的 clientPrivateKey 为 null 时应抛出 IllegalArgumentException */
    @Test
    void builderClientKeyNull() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().clientPrivateKey(null));
    }

    /** Builder 的 spanBatch 为 null 时应抛出 IllegalArgumentException */
    @Test
    void builderSpanBatchNull() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().spanBatch(null));
    }

    /** Builder 的 logBatch 为 null 时应抛出 IllegalArgumentException */
    @Test
    void builderLogBatchNull() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder().logBatch(null));
    }

    // === Endpoint validation ===

    /** 非 http/https scheme 的 endpoint 应抛出 IllegalArgumentException */
    @Test
    void configNonHttpScheme() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().endpoint("ftp://localhost:4317").build());
    }

    /** endpoint 无 host 时应抛出 IllegalArgumentException */
    @Test
    void configNullHost() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().endpoint("http:///path").build());
    }

    /** endpoint 含 query 时应抛出 IllegalArgumentException */
    @Test
    void configQueryInEndpoint() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().endpoint("http://localhost:4317?x=1").build());
    }

    /** endpoint 含 fragment 时应抛出 IllegalArgumentException */
    @Test
    void configFragmentInEndpoint() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().endpoint("http://localhost:4317#frag").build());
    }

    /** endpoint 含 userInfo 时应抛出 IllegalArgumentException */
    @Test
    void configEndpointWithUserInfo() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("http://user:pass@127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-userinfo")
                .enabled(true)
                .build());
    }

    /** 格式错误的 endpoint URI 应抛出 IllegalArgumentException */
    @Test
    void configMalformedEndpoint() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("ht!tp://invalid")
                .protocol("grpc")
                .serviceName("test-malformed").enabled(true)
                .build());
    }

    // === metricInterval validation ===

    /** 负的 metricInterval 应抛出 IllegalArgumentException */
    @Test
    void configNegativeMetricInterval() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().metricInterval(Duration.ofMillis(-1)).build());
    }

    /** 零 metricInterval 应抛出 IllegalArgumentException */
    @Test
    void configZeroMetricInterval() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().metricInterval(Duration.ofNanos(1)).build());
    }

    /** 极大的 metricInterval(不溢出 toMillis)应被接受 */
    @Test
    void configLargeMetricInterval() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .metricInterval(Duration.ofMillis(Long.MAX_VALUE))
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-large-interval")
                .enabled(true)
                .build());
    }

    /** metricInterval 溢出 toMillis 时应抛出 IllegalArgumentException(ArithmeticException 被包装) */
    @Test
    void configMetricIntervalOverflow() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .metricInterval(Duration.ofSeconds(Long.MAX_VALUE, 999999999))
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-overflow").enabled(true)
                .build());
    }

    // === exportTimeout validation ===

    /** 负的 exportTimeout(通过 builder)应抛出 IllegalArgumentException */
    @Test
    void configNegativeExportTimeout() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().exportTimeout(Duration.ofMillis(-100)).build());
    }

    /** 极大的 exportTimeout 应被接受 */
    @Test
    void configLargeExportTimeout() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .exportTimeout(Duration.ofNanos(Long.MAX_VALUE))
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-large-timeout")
                .enabled(true)
                .build());
    }

    /** exportTimeout 为零应被接受(表示无导出截止时间) */
    @Test
    void configZeroExportTimeout() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .exportTimeout(Duration.ZERO)
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-zero-timeout")
                .enabled(true)
                .build());
    }

    // === Header validation ===

    /** header 值为 null 时应抛出 IllegalArgumentException */
    @Test
    void configHeaderNullValue() {
        Map<String, String> headers = new HashMap<>();
        headers.put("X-Test", null);
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().headers(headers).build());
    }

    /** header 值含换行符时应抛出 IllegalArgumentException */
    @Test
    void configHeaderNewlineValue() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().header("X-Test", "value\nwith\nnewline").build());
    }

    /** header 名含空格时应抛出 IllegalArgumentException */
    @Test
    void configHeaderInvalidName() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().header("X Test", "value").build());
    }

    /** header 名大小写归一化后重复时应抛出 IllegalArgumentException */
    @Test
    void configHeaderDuplicateAfterNormalization() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Test", "first");
        headers.put("x-test", "second");
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().headers(headers).build());
    }

    /** header 值含 null 字符时应抛出 IllegalArgumentException */
    @Test
    void configHeaderNullCharValue() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().header("X-Test", "value\0null").build());
    }

    /** header 值含回车符时应抛出 IllegalArgumentException */
    @Test
    void configHeaderCrValue() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().header("X-Test", "value\rtest").build());
    }

    /** header 值含 DEL 字符(0x7f)时应抛出 IllegalArgumentException */
    @Test
    void configHeaderDelChar() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().header("X-Test", "value\u007F").build());
    }

    /** header 名含前导空格时应抛出 IllegalArgumentException */
    @Test
    void configHeaderLeadingSpace() {
        assertThrows(IllegalArgumentException.class, () ->
                SdkConfig.builder().header(" X-Test", "value").build());
    }

    /** header 名中间含空格时应抛出 IllegalArgumentException */
    @Test
    void configHeaderSpaceInName() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .header("X Test", "value")
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-space-name").enabled(true)
                .build());
    }

    /** header 名以数字开头是合法的(符合 RFC 模式) */
    @Test
    void configHeaderNameDigit() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .header("1st-header", "value")
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-digit-header")
                .enabled(true)
                .build());
    }

    /** header 值含制表符应被接受(允许的可见字符) */
    @Test
    void configHeaderTabValue() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .header("X-Test", "value\ttab")
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-tab-value")
                .enabled(true)
                .build());
    }

    /** builder 重复添加同名 header 不应抛出异常(后者覆盖前者) */
    @Test
    void configEnvHeaderDuplicate() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .header("X-Test", "first")
                .header("X-Test", "second")
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-dup-header")
                .enabled(true)
                .build());
    }

    /** 通过 builder 添加多个合法 header 应被接受 */
    @Test
    void configMultipleValidHeaders() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .header("authorization", "Bearer token123")
                .header("x-api-key", "key456")
                .header("x-trace-id", "trace789")
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-multi-headers").enabled(true)
                .build());
    }

    /** 通过 Map 方式设置 headers 应被接受 */
    @Test
    void configHeadersViaMap() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("authorization", "Bearer token");
        headers.put("x-custom", "value");
        assertDoesNotThrow(() -> SdkConfig.builder()
                .headers(headers)
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-headers-map").enabled(true)
                .build());
    }

    /** builder 添加单个 header 后构建应被接受(非空 headers map) */
    @Test
    void configEmptyHeadersMap() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .header("X-Ok", "value")
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-empty-headers")
                .enabled(true)
                .build());
    }

    // === BatchConfig validation ===

    /** BatchConfig 的 exportTimeout 为负时应抛出 IllegalArgumentException */
    @Test
    void batchConfigNegativeExportTimeout() {
        assertThrows(IllegalArgumentException.class, () ->
                BatchConfig.builder().exportTimeout(Duration.ofMillis(-1)).build());
    }

    /** BatchConfig 的 scheduleDelay 为 null 时应抛出 IllegalArgumentException */
    @Test
    void batchConfigNullScheduleDelay() {
        assertThrows(IllegalArgumentException.class, () ->
                BatchConfig.builder().scheduleDelay(null).build());
    }

    /** BatchConfig 的 exportTimeout 为 null 时应抛出 IllegalArgumentException */
    @Test
    void batchConfigNullExportTimeout() {
        assertThrows(IllegalArgumentException.class, () ->
                BatchConfig.builder().exportTimeout(null).build());
    }

    /** BatchConfig 默认 builder 应构建成功 */
    @Test
    void batchConfigDefaultBuilder() {
        assertDoesNotThrow(() -> BatchConfig.builder().build());
    }

    /** BatchConfig 设置全部字段后应构建成功 */
    @Test
    void batchConfigFullBuilder() {
        assertDoesNotThrow(() -> BatchConfig.builder()
                .maxQueueSize(1024)
                .maxExportBatchSize(512)
                .scheduleDelay(Duration.ofSeconds(5))
                .exportTimeout(Duration.ofSeconds(30))
                .build());
    }

    /** BatchConfig 的 maxQueueSize 小于 maxExportBatchSize 时应抛出 IllegalArgumentException */
    @Test
    void batchConfigQueueLessThanBatch() {
        assertThrows(IllegalArgumentException.class, () -> BatchConfig.builder()
                .maxQueueSize(100)
                .maxExportBatchSize(200)
                .build());
    }

    // === Protocol validation ===

    /** protocol 值为 "http" 别名(非 "http/protobuf")应抛出 IllegalArgumentException */
    @Test
    void configHttpAlias() {
        assertThrows(IllegalArgumentException.class, () -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4318")
                .protocol("http")
                .serviceName("test-http-alias").enabled(true)
                .build());
    }

    /** https endpoint 不配置证书应被接受 */
    @Test
    void configHttpsNoCert() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("https://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-https-no-cert").enabled(true)
                .build());
    }

    /** 不显式设置 protocol 时默认使用 grpc */
    @Test
    void configDefaultProtocol() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317")
                .serviceName("test-default-protocol")
                .enabled(true)
                .build());
    }

    /** 不显式设置 endpoint 时默认使用 localhost:4317(grpc) */
    @Test
    void configDefaultEndpoint() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .serviceName("test-default-endpoint")
                .enabled(true)
                .build(Map.of()));
    }

    /** 不显式设置 serviceName 时默认使用 unknown_service */
    @Test
    void configDefaultServiceName() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .enabled(true)
                .build(Map.of()));
    }

    /** 仅设置 endpoint+protocol+serviceName+enabled 的最小构建应成功 */
    @Test
    void configMinimalBuild() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-minimal")
                .enabled(true)
                .build());
    }

    /** 同时设置 spanBatch 和 logBatch 应构建成功 */
    @Test
    void configWithBatchConfigs() {
        assertDoesNotThrow(() -> SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-batch")
                .spanBatch(BatchConfig.builder()
                        .maxQueueSize(2048)
                        .maxExportBatchSize(512)
                        .scheduleDelay(Duration.ofSeconds(2))
                        .exportTimeout(Duration.ofSeconds(10))
                        .build())
                .logBatch(BatchConfig.builder()
                        .maxQueueSize(1024)
                        .maxExportBatchSize(256)
                        .scheduleDelay(Duration.ofSeconds(1))
                        .exportTimeout(Duration.ofSeconds(5))
                        .build())
                .enabled(true)
                .build());
    }
}
