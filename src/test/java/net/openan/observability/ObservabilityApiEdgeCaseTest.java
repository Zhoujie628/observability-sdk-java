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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Observability API edge cases: disabled SDK, logRecord variants (exception,
 * timestamp, null event, boolean/double/list/null values), log via Context,
 * metric BigInteger, string_array attributes, span error/end, and trace
 * context propagation.
 */
class ObservabilityApiEdgeCaseTest {

    private ObservabilitySdk sdk;
    private Observability obs;

    @BeforeEach void setUp() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317")
                .protocol("grpc")
                .serviceName("test-api-edge")
                .enabled(true)
                .build();
        sdk = ObservabilitySdk.start(config);
        obs = sdk.observe();
    }

    @AfterEach void tearDown() {
        if (sdk != null) {
            sdk.flush(2, java.util.concurrent.TimeUnit.SECONDS);
            sdk.close();
        }
    }

    /** 禁用的 SDK 调用 trace/metric/log 不应抛出异常 */
    @Test
    void disabledSdkNoThrow() {
        SdkConfig config = SdkConfig.builder()
                .endpoint("http://127.0.0.1:4317").protocol("grpc")
                .serviceName("test-disabled").enabled(false).build();
        try (ObservabilitySdk disabledSdk = ObservabilitySdk.start(config)) {
            assertFalse(disabledSdk.isEnabled());
            Observability disabledObs = disabledSdk.observe();
            assertDoesNotThrow(() -> {
                try (ObservationSpan span = disabledObs.trace("SendMessage", SignalKind.CLIENT,
                        Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                                "gen_ai.agent.a2at.extension.name", "task-t",
                                "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                    span.ok();
                }
                disabledObs.metric("task.count", 1, Map.of(
                        "gen_ai.agent.a2at.task.type", "fault-diagnosis"));
                disabledObs.log("message", LogSeverity.INFO, "body", Map.of(
                        "gen_ai.agent.a2at.extension.name", "task-t",
                        "gen_ai.agent.a2at.task.type", "fault-diagnosis"));
                disabledObs.logRecord(LogSeverity.WARN, "body", Map.of("key", "value"));
            });
        }
    }

    /** log 通过 Context 重载方法不应抛出异常 */
    @Test
    void logWithContextOverload() {
        assertDoesNotThrow(() -> {
            try (ObservationSpan span = obs.trace("SendMessage", SignalKind.SERVER,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"))) {
                try (var scope = span.makeCurrent()) {
                    obs.log("message", LogSeverity.INFO, "log via context", Map.of(
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"),
                            io.opentelemetry.context.Context.current());
                }
                span.ok();
            }
        });
    }

    /** log 传入 null Context 不应抛出异常(回退到 current context) */
    @Test
    void logWithNullContext() {
        assertDoesNotThrow(() -> {
            obs.log("message", LogSeverity.INFO, "body", Map.of(
                    "gen_ai.agent.a2at.extension.name", "task-t",
                    "gen_ai.agent.a2at.task.type", "diagnosis"), (io.opentelemetry.context.Context) null);
        });
    }

    /** logRecord 3 参数重载方法不应抛出异常 */
    @Test
    void logRecord3ArgOverload() {
        assertDoesNotThrow(() ->
                obs.logRecord(LogSeverity.WARN, "simple log", Map.of("key", "value")));
    }

    /** logRecord 7 参数重载方法携带异常不应抛出异常 */
    @Test
    void logRecordWithException() {
        assertDoesNotThrow(() -> {
            obs.logRecord("test-event", LogSeverity.ERROR, "error body",
                    Map.of("key", "value"),
                    java.time.Instant.now(),
                    new RuntimeException("test exception"),
                    null);
        });
    }

    /** logRecord 7 参数重载方法传 null event name 不应抛出异常 */
    @Test
    void logRecordNullEventName() {
        assertDoesNotThrow(() -> {
            obs.logRecord(null, LogSeverity.INFO, "body",
                    Map.of("key", "value"),
                    null, null, null);
        });
    }

    /** logRecord 的 attributes map 含 boolean/long/double 值不应抛出异常 */
    @Test
    void logRecordBooleanValue() {
        assertDoesNotThrow(() -> {
            Map<String, Object> attrs = new HashMap<>();
            attrs.put("flag", true);
            attrs.put("count", 42);
            attrs.put("ratio", 0.5);
            obs.logRecord(LogSeverity.INFO, "body", attrs);
        });
    }

    /** logRecord 的 attributes 为 null 不应抛出异常 */
    @Test
    void logRecordNullInput() {
        assertDoesNotThrow(() -> obs.logRecord(LogSeverity.INFO, "body", null));
    }

    /** logRecord 的 attributes map 含 null key 不应抛出异常 */
    @Test
    void logRecordNullKey() {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(null, "value");
        assertDoesNotThrow(() -> obs.logRecord(LogSeverity.INFO, "body", attrs));
    }

    /** logRecord 的 attributes map 含空白 key 不应抛出异常 */
    @Test
    void logRecordBlankKey() {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("  ", "value");
        assertDoesNotThrow(() -> obs.logRecord(LogSeverity.INFO, "body", attrs));
    }

    /** logRecord 的 attributes map 含 null value 不应抛出异常 */
    @Test
    void logRecordNullValue() {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("key", null);
        assertDoesNotThrow(() -> obs.logRecord(LogSeverity.INFO, "body", attrs));
    }

    /** logRecord 的 attributes map 含 NaN double 不应抛出异常(静默拒绝) */
    @Test
    void logRecordNaNDouble() {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("nan", Double.NaN);
        assertDoesNotThrow(() -> obs.logRecord(LogSeverity.INFO, "body", attrs));
    }

    /** logRecord 的 attributes map 含 List 值不应抛出异常 */
    @Test
    void logRecordListValue() {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("items", List.of("a", "b", "c"));
        assertDoesNotThrow(() -> obs.logRecord(LogSeverity.INFO, "body", attrs));
    }

    /** trace 携带空 string_array 属性列表不应抛出异常 */
    @Test
    void traceWithEmptyStringArray() {
        assertDoesNotThrow(() -> {
            try (ObservationSpan span = obs.trace("substep.analyze", SignalKind.INTERNAL,
                    Map.of("gen_ai.agent.name", "test-agent",
                            "gen_ai.agent.a2at.substep.name", "analyze",
                            "gen_ai.agent.a2at.substep.status", "success",
                            "gen_ai.agent.a2at.agent.skills", List.of()))) {
                span.ok();
            }
        });
    }

    /** trace 携带有效 string_array 属性列表不应抛出异常 */
    @Test
    void traceWithValidStringArray() {
        assertDoesNotThrow(() -> {
            try (ObservationSpan span = obs.trace("substep.analyze", SignalKind.INTERNAL,
                    Map.of("gen_ai.agent.name", "test-agent",
                            "gen_ai.agent.a2at.substep.name", "analyze",
                            "gen_ai.agent.a2at.substep.status", "success",
                            "gen_ai.agent.a2at.agent.skills", List.of("skill1", "skill2")))) {
                span.ok();
            }
        });
    }

    /** metric 接收 BigInteger 值不应抛出异常 */
    @Test
    void metricBigInteger() {
        assertDoesNotThrow(() -> obs.metric("task.count",
                java.math.BigInteger.valueOf(42), Map.of(
                        "gen_ai.agent.a2at.task.type", "fault-diagnosis")));
    }

    /** ObservationSpan 的 error() 无参重载和 end() 不应抛出异常 */
    @Test
    void spanErrorNoArgAndEnd() {
        assertDoesNotThrow(() -> {
            ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t",
                            "gen_ai.agent.a2at.task.type", "fault-diagnosis"));
            span.error();
            span.end();
        });
    }

    /** TraceContextPropagation.inject 向空 carrier 注入不应抛出异常 */
    @Test
    void injectEmptyCarrier() {
        Map<String, String> carrier = new HashMap<>();
        assertDoesNotThrow(() -> {
            try (ObservationSpan span = obs.trace("SendMessage", SignalKind.CLIENT,
                    Map.of("gen_ai.agent.a2a.operation.name", "SendMessage",
                            "gen_ai.agent.a2at.extension.name", "task-t"))) {
                try (var scope = span.makeCurrent()) {
                    TraceContextPropagation.inject(carrier, (c, k, v) -> c.put(k, v));
                }
                span.ok();
            }
        });
    }

    /** TraceContextPropagation.Getter.keys() 应返回非空 iterable */
    @Test
    void propagationGetterKeys() {
        java.util.Map<String, String> carrier = new java.util.HashMap<>();
        carrier.put("traceparent", "00-1234-5678-01");
        var getter = new TraceContextPropagation.Getter<java.util.Map<String, String>>() {
            @Override public Iterable<String> keys(java.util.Map<String, String> c) { return c.keySet(); }
            @Override public String get(java.util.Map<String, String> c, String key) { return c.get(key); }
        };
        assertNotNull(getter.keys(carrier));
        assertTrue(getter.keys(carrier).iterator().hasNext());
    }
}
