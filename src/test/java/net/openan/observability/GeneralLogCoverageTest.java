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
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GeneralLogCoverageTest {
    @Test void redactsGeneralLogCredentialAttributes() {
        var logs = InMemoryLogRecordExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setLoggerProvider(SdkLoggerProvider.builder()
            .addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)).build()).build()) {
            new Observability(sdk, new java.util.concurrent.atomic.AtomicBoolean(true), true, true).logRecord(LogSeverity.INFO, "safe", Map.of(
                "authorization", "Bearer synthetic-auth", "api_key", "synthetic-key",
                "db.password", "synthetic-pass", "message", "token=synthetic-token"));
            var attrs = logs.getFinishedLogRecordItems().get(0).getAttributes().toString();
            assertFalse(attrs.contains("synthetic-auth"));
            assertFalse(attrs.contains("synthetic-key"));
            assertFalse(attrs.contains("synthetic-pass"));
            assertFalse(attrs.contains("synthetic-token"));
        }
    }
    @Test void redactionIsDisabledByDefaultAndCanBeEnabled() {
        var logs = InMemoryLogRecordExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setLoggerProvider(SdkLoggerProvider.builder()
            .addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)).build()).build()) {
            for (boolean redact : new boolean[] {false, true}) {
                var observe = new Observability(sdk, new java.util.concurrent.atomic.AtomicBoolean(true), true, redact);
                observe.logRecord(LogSeverity.INFO, "password=synthetic-password", Map.of("api_key", "synthetic-key"));
                observe.log("message", LogSeverity.INFO, "token=synthetic-token",
                    Map.of("extension.name", "task-t", "task.type", "test"));
            }
            var records = logs.getFinishedLogRecordItems();
            assertTrue(records.get(0).getBodyValue().asString().contains("synthetic-password"));
            assertEquals("synthetic-key", records.get(0).getAttributes().get(AttributeKey.stringKey("api_key")));
            assertTrue(records.get(1).getBodyValue().asString().contains("synthetic-token"));
            assertFalse(records.get(2).getBodyValue().asString().contains("synthetic-password"));
            assertEquals("[REDACTED]", records.get(2).getAttributes().get(AttributeKey.stringKey("api_key")));
            assertFalse(records.get(3).getBodyValue().asString().contains("synthetic-token"));
            assertEquals("false", SdkConfig.builder().build().diagnosticSummary().get("redactSensitiveData"));
            assertEquals("true", SdkConfig.builder().redactSensitiveData(true).build().diagnosticSummary().get("redactSensitiveData"));
        }
    }
    @Test void rejectionDiagnosticsIdentifyReasonWithoutLeakingInputs() {
        var records = new java.util.ArrayList<String>();
        var logger = java.util.logging.Logger.getLogger(Observability.class.getName());
        var handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord record) { records.add(record.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        };
        logger.addHandler(handler);
        try (var sdk = OpenTelemetrySdk.builder().build()) {
            var observe = new Observability(sdk);
            observe.trace("secret-unknown-signal", SignalKind.INTERNAL, Map.of()).end();
            observe.trace("SendMessage", SignalKind.CLIENT, Map.of("secret-unknown-key", "private-value")).end();
            observe.logRecord(LogSeverity.INFO, "private-body", Map.of("custom", new Object()));
            assertTrue(records.stream().anyMatch(value -> value.contains("reason=UNKNOWN_SIGNAL")));
            assertTrue(records.stream().anyMatch(value -> value.contains("reason=INVALID_ATTRIBUTE")));
            assertTrue(records.stream().anyMatch(value -> value.contains("reason=INVALID_TYPE")));
            assertFalse(records.toString().contains("secret"));
            assertFalse(records.toString().contains("private"));
        } finally { logger.removeHandler(handler); }
    }
    @Test void assignsEventTimeToStructuredAndGeneralLogs() {
        var logs = InMemoryLogRecordExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setLoggerProvider(SdkLoggerProvider.builder()
            .addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)).build()).build()) {
            var observe = new Observability(sdk);
            long before = Instant.now().toEpochMilli() * 1_000_000;
            observe.log("agent.lcm", LogSeverity.INFO, "started", Map.of(
                "gen_ai.agent.name", "agent", "agent.role", "diagnosis", "agent.skills", java.util.List.of("reason"), "agent.state", "running"));
            observe.logRecord(LogSeverity.INFO, "general", Map.of());
            long after = Instant.now().toEpochMilli() * 1_000_000 + 999_999;
            assertEquals(2, logs.getFinishedLogRecordItems().size());
            logs.getFinishedLogRecordItems().forEach(record ->
                assertTrue(record.getTimestampEpochNanos() >= before && record.getTimestampEpochNanos() <= after));
        }
    }
    @Test void exportsUnstructuredApplicationLogWithStandardFields() {
        var logs = InMemoryLogRecordExporter.create();
        try (var sdk = OpenTelemetrySdk.builder().setLoggerProvider(SdkLoggerProvider.builder()
            .addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)).build()).build()) {
            new Observability(sdk).logRecord("task.completed", LogSeverity.INFO, "Task completed",
                Map.of("logger.name", "a2a-t-server", "thread.name", "worker-1", "exception.message", "task not found"),
                Instant.parse("2026-11-24T01:02:03Z"), new IllegalStateException("task not found"), null);

            assertEquals(1, logs.getFinishedLogRecordItems().size());
            var record = logs.getFinishedLogRecordItems().get(0);
            assertEquals("task.completed", record.getEventName());
            assertEquals("Task completed", record.getBodyValue().asString());
            assertEquals("a2a-t-server", record.getAttributes().get(AttributeKey.stringKey("logger.name")));
            assertEquals("java.lang.IllegalStateException: task not found", record.getAttributes().get(AttributeKey.stringKey("exception.message")));
            assertEquals(Instant.parse("2026-11-24T01:02:03Z").toEpochMilli() * 1_000_000, record.getTimestampEpochNanos());
        }
    }
}
