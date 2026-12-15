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

import net.openan.observability.internal.AttributesConverter;
import net.openan.observability.internal.Definitions;

import static org.junit.jupiter.api.Assertions.*;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

class ExtensionCoverageTest {
    static final String P = "gen_ai.agent.a2at.";
    static final Map<String, Object> TASK = Map.of("extension.name", "TASK-T", "task.type", "diagnosis", "task.object", "line");
    static final Map<String, Object> NEG = Map.of("extension.name", "NEGOTIATION-T", "negotiation.id", "n1", "negotiation.round", 2, "negotiation.total_rounds", 3, "negotiation.result", "ACCEPT", "negotiation.performative", "PROPOSE");
    static final Map<String, Object> NOTIFY = Map.of("extension.name", "notification-t", "notification.topic", "topic", "push.notification.url", "https://user:pass@example.com/path?token=abc");
    static final Map<String, Object> AUTH = Map.of("extension.name", "authorization-t", "authorization.stage", "EXECUTE", "authorization.policy.operation.type", "create");
    static AttributeKey<String> str(String key) { return AttributeKey.stringKey(P + key); }
    static AttributeKey<Long> lng(String key) { return AttributeKey.longKey(P + key); }

    @Test void everyAttributeIsExportedWithExpectedTypeAndAssociation() {
        var spans = InMemorySpanExporter.create(); var logs = InMemoryLogRecordExporter.create();
        try (var sdk = OpenTelemetrySdk.builder()
            .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build())
            .setLoggerProvider(SdkLoggerProvider.builder().addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)).build()).build()) {
            var observe = new Observability(sdk);
            for (var attrs : List.of(TASK, NEG, NOTIFY, AUTH)) {
                var logAttrs = new HashMap<>(attrs);
                if (attrs == NEG) logAttrs.put("negotiation.max_rounds", 4);
                var span = observe.trace("SendMessage", SignalKind.CLIENT, attrs);
                observe.log("message", LogSeverity.INFO, "body", logAttrs, span);
                span.end();
            }
            assertEquals(4, spans.getFinishedSpanItems().size()); assertEquals(4, logs.getFinishedLogRecordItems().size());
            for (int i = 0; i < 4; i++) {
                var span = spans.getFinishedSpanItems().get(i); var log = logs.getFinishedLogRecordItems().get(i);
                assertEquals(span.getTraceId(), log.getSpanContext().getTraceId());
                assertEquals(span.getSpanId(), log.getSpanContext().getSpanId());
                assertEquals(span.getAttributes().get(str("extension.name")), log.getAttributes().get(str("extension.name")));
            }
            Attributes t = spans.getFinishedSpanItems().get(0).getAttributes();
            assertEquals("task-t", t.get(str("extension.name"))); assertEquals("diagnosis", t.get(str("task.type"))); assertEquals("line", t.get(str("task.object")));
            Attributes n = spans.getFinishedSpanItems().get(1).getAttributes();
            assertEquals("negotiation-t", n.get(str("extension.name"))); assertEquals("n1", n.get(str("negotiation.id")));
            assertEquals(2L, n.get(lng("negotiation.round"))); assertEquals(3L, n.get(lng("negotiation.total_rounds")));
            assertEquals("ACCEPT", n.get(str("negotiation.result"))); assertEquals("PROPOSE", n.get(str("negotiation.performative")));
            assertEquals(4L, logs.getFinishedLogRecordItems().get(1).getAttributes().get(lng("negotiation.max_rounds")));
            Attributes notification = spans.getFinishedSpanItems().get(2).getAttributes();
            assertEquals("topic", notification.get(str("notification.topic"))); assertEquals("https://user:pass@example.com/path?token=abc", notification.get(str("push.notification.url")));
            assertEquals("https://user:pass@example.com/path?token=abc", logs.getFinishedLogRecordItems().get(2).getAttributes().get(str("push.notification.url")));
            Attributes auth = spans.getFinishedSpanItems().get(3).getAttributes();
            assertEquals("EXECUTE", auth.get(str("authorization.stage"))); assertEquals("create", auth.get(str("authorization.policy.operation.type")));
            for (int i = 0; i < 4; i++) {
                var sa = spans.getFinishedSpanItems().get(i).getAttributes(); var la = logs.getFinishedLogRecordItems().get(i).getAttributes();
                sa.forEach((k, v) -> assertEquals(v, la.asMap().get(k)));
            }
        }
    }
    @Test void exportsTerminalResultsOnTraceAndLogWithinTheirExtension() {
        var spans = InMemorySpanExporter.create(); var logs = InMemoryLogRecordExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build())
            .setLoggerProvider(SdkLoggerProvider.builder().addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)).build()).build()) {
            var o = new Observability(sdk);
            var task = o.trace("SendMessage", SignalKind.SERVER, TASK);
            task.attributes(Map.of("task.status", "failed"));
            o.log("message", LogSeverity.ERROR, "task failed", Map.of("extension.name", "task-t", "task.type", "diagnosis", "task.status", "failed"), task);
            task.end();
            var notify = Map.of("extension.name", "notification-t", "notification.topic", "topic", "notification.result", "failed");
            o.trace("SendMessage", SignalKind.SERVER, notify).end();
            o.log("message", LogSeverity.ERROR, "notification failed", notify);
            var auth = Map.of("extension.name", "authorization-t", "authorization.stage", "execute", "authorization.result", "denied");
            o.trace("SendMessage", SignalKind.SERVER, auth).end();
            o.log("message", LogSeverity.WARN, "authorization denied", auth);
            assertEquals(3, spans.getFinishedSpanItems().size()); assertEquals(3, logs.getFinishedLogRecordItems().size());
            String[] results = {"task.status", "notification.result", "authorization.result"}, expected = {"failed", "failed", "denied"};
            for (int i = 0; i < 3; i++) {
                assertEquals(expected[i], spans.getFinishedSpanItems().get(i).getAttributes().get(str(results[i])));
                assertEquals(expected[i], logs.getFinishedLogRecordItems().get(i).getAttributes().get(str(results[i])));
            }
            o.trace("SendMessage", SignalKind.SERVER, Map.of("extension.name", "notification-t", "task.status", "failed")).end();
            o.trace("SendMessage", SignalKind.SERVER, Map.of("extension.name", "task-t", "task.type", "x", "authorization.result", "allowed")).end();
            o.log("message", LogSeverity.INFO, "cross", Map.of("extension.name", "authorization-t", "notification.result", "sent"));
            o.log("message", LogSeverity.INFO, "no extension", Map.of("task.status", "failed"));
            assertEquals(3, spans.getFinishedSpanItems().size()); assertEquals(3, logs.getFinishedLogRecordItems().size());
        }
    }
    @Test void rejectCrossExtensionInvalidValuesAndAtomicChanges() {
        var spans = InMemorySpanExporter.create(); var logs = InMemoryLogRecordExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build())
            .setLoggerProvider(SdkLoggerProvider.builder().addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)).build()).build()) {
            var o = new Observability(sdk);
            o.trace("SendMessage", SignalKind.CLIENT, Map.of("extension.name", "unknown")).end();
            o.trace("SendMessage", SignalKind.CLIENT, Map.of("extension.name", "negotiation-t", "task.type", "x")).end();
            o.trace("SendMessage", SignalKind.CLIENT, Map.of("extension.name", "negotiation-t", "negotiation.max_rounds", 2)).end();
            o.trace("SendMessage", SignalKind.CLIENT, Map.of("extension.name", "negotiation-t", "negotiation.round", "2")).end();
            o.log("message", LogSeverity.INFO, "body", Map.of("extension.name", "notification-t", "authorization.stage", "execute"));
            assertTrue(spans.getFinishedSpanItems().isEmpty()); assertTrue(logs.getFinishedLogRecordItems().isEmpty());
            var span = o.trace("SendMessage", SignalKind.SERVER, NEG);
            span.attributes(Map.of("negotiation.round", 5));
            span.attributes(Map.of("extension.name", "task-t", "negotiation.round", 8));
            span.attributes(Map.of("negotiation.round", 9, "negotiation.max_rounds", 10));
            span.end();
            var attrs = spans.getFinishedSpanItems().get(0).getAttributes();
            assertEquals(5L, attrs.get(lng("negotiation.round"))); assertEquals("negotiation-t", attrs.get(str("extension.name")));
        }
    }
    @Test void metricsUseIndependentDimensionsAndRejectNegativeUnderflow() {
        var reader = InMemoryMetricReader.create();
        try (var sdk = OpenTelemetrySdk.builder().setMeterProvider(SdkMeterProvider.builder().registerMetricReader(reader).build()).build()) {
            var o = new Observability(sdk);
            Map<String, Map<String, Object>> inputs = Map.of(
                "task.duration", Map.of("task.type", "t", "task.status", "completed"),
                "task.count", Map.of("task.type", "t", "task.status", "failed"),
                "negotiation.rounds", Map.of("negotiation.id", "n", "negotiation.result", "accept"),
                "negotiation.count", Map.of("negotiation.result", "accept"),
                "notification.count", Map.of("notification.topic", "t", "notification.result", "sent"),
                "authorization.count", Map.of("authorization.stage", "preauthorize", "authorization.policy.operation.type", "create", "authorization.result", "allowed"),
                "authorization.duration", Map.of("authorization.stage", "execute", "authorization.policy.operation.type", "create", "authorization.result", "denied"));
            inputs.forEach((id, attrs) -> o.metric(id, 2, attrs));
            o.metric("task.duration", new BigDecimal("-1e-400"), Map.of("task.type", "t"));
            o.metric("negotiation.count", 999, Map.of("negotiation.round", 1));
            o.metric("task.count", 999, Map.of("task.type", "x", "notification.result", "sent"));
            var data = reader.collectAllMetrics(); assertEquals(7, data.size());
            for (var metric : data) {
                String id = metric.getName().substring(P.length());
                boolean histogram = Set.of("task.duration", "negotiation.rounds", "authorization.duration").contains(id);
                assertEquals(id.equals("negotiation.rounds") ? "{round}" : id.endsWith("duration") ? "s" : "", metric.getUnit());
                var point = histogram ? metric.getHistogramData().getPoints().iterator().next() : metric.getLongSumData().getPoints().iterator().next();
                assertEquals(inputs.get(id).size(), point.getAttributes().size());
                inputs.get(id).forEach((key, val) -> assertEquals(val, point.getAttributes().get(str(key))));
                if (histogram) { var h = metric.getHistogramData().getPoints().iterator().next(); assertEquals(1, h.getCount()); assertEquals(2, h.getSum()); }
                else { assertTrue(metric.getLongSumData().isMonotonic()); assertEquals(2, metric.getLongSumData().getPoints().iterator().next().getValue()); }
            }
        }
    }
    @Test void optionalFieldsAndFullNameAreAccepted() {
        var spans = InMemorySpanExporter.create(); var logs = InMemoryLogRecordExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build())
            .setLoggerProvider(SdkLoggerProvider.builder().addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)).build()).build()) {
            var o = new Observability(sdk);
            for (String ext : List.of("negotiation-t", "notification-t", "authorization-t")) {
                var attrs = Map.of(P + "extension.name", ext);
                var span = o.trace("SendMessage", SignalKind.CLIENT, attrs);
                o.log("message", LogSeverity.INFO, "body", attrs, span); span.end();
            }
            assertEquals(3, spans.getFinishedSpanItems().size()); assertEquals(3, logs.getFinishedLogRecordItems().size());
            o.trace("SendMessage", SignalKind.CLIENT, Map.of("extension.name", "task-t", P + "extension.name", "task-t", "task.type", "x")).end();
            assertEquals(3, spans.getFinishedSpanItems().size());
        }
    }
    @Test void quotedCredentialsAreFullyMasked() {
        String result = AttributesConverter.clean("password=\"hello world\" token='foo bar'");
        assertFalse(result.contains("hello")); assertFalse(result.contains("world")); assertFalse(result.contains("foo")); assertFalse(result.contains("bar"));
    }
}
