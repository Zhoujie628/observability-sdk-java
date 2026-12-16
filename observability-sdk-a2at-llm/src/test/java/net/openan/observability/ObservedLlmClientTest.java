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

import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import net.openan.a2at.sdk.llm.LLMClient;
import net.openan.a2at.sdk.llm.LLMResponse;
import net.openan.observability.a2at.ObservedLlmClient;
import org.junit.jupiter.api.Test;

class ObservedLlmClientTest {
    private static final String INPUT = "gen_ai.client.inference.usage.input_tokens";
    private static final String OUTPUT = "gen_ai.client.inference.usage.output_tokens";

    @Test void reportsUsageToListenerWithoutAgentMetrics() {
        var reader = InMemoryMetricReader.create();
        try (var sdk = OpenTelemetrySdk.builder().setMeterProvider(SdkMeterProvider.builder().registerMetricReader(reader).build()).build()) {
            var response = new LLMResponse("content", "response-model", Map.of("prompt_tokens", 13, "completion_tokens", 7), Map.of());
            var observedUsage = new AtomicReference<List<Long>>();
            var client = new ObservedLlmClient((messages, schema, temperature, max) -> response, new Observability(sdk),
                "openai", "chat", "text", "diagnosis-agent", "request-model",
                (input, output) -> observedUsage.set(List.of(input, output)));
            assertSame(response, client.structured(List.of(), Map.of(), null, null));
            assertEquals(List.of(13L, 7L), observedUsage.get());
            assertNoAgentTokenMetrics(reader);
        }
    }

    @Test void partialUsageDoesNotEmitAgentMetrics() {
        var reader = InMemoryMetricReader.create();
        try (var sdk = OpenTelemetrySdk.builder().setMeterProvider(SdkMeterProvider.builder().registerMetricReader(reader).build()).build()) {
            var client = new ObservedLlmClient((messages, schema, temperature, max) ->
                new LLMResponse("ok", "m", Map.of("prompt_tokens", 8), Map.of()),
                new Observability(sdk), "openai", "chat", "text", null, null);
            client.structured(List.of(), Map.of(), null, null);
            assertNoAgentTokenMetrics(reader);
        }
    }

    @Test void zeroUsageIsReportedToListener() {
        var reader = InMemoryMetricReader.create();
        try (var sdk = OpenTelemetrySdk.builder().setMeterProvider(SdkMeterProvider.builder().registerMetricReader(reader).build()).build()) {
            var captured = new AtomicReference<List<Long>>();
            var client = new ObservedLlmClient((messages, schema, temperature, max) ->
                new LLMResponse("ok", "m", Map.of("prompt_tokens", 0, "completion_tokens", 0), Map.of()),
                new Observability(sdk), "openai", "chat", "text", null, null,
                (input, output) -> captured.set(List.of(input, output)));
            client.structured(List.of(), Map.of(), null, null);
            assertEquals(List.of(0L, 0L), captured.get());
            assertNoAgentTokenMetrics(reader);
        }
    }

    @Test void preservesProviderErrorsAndIgnoresListenerErrors() {
        var reader = InMemoryMetricReader.create();
        try (var sdk = OpenTelemetrySdk.builder().setMeterProvider(SdkMeterProvider.builder().registerMetricReader(reader).build()).build()) {
            var observe = new Observability(sdk);
            var failure = new IllegalStateException("synthetic failure");
            LLMClient failing = (messages, schema, temperature, max) -> { throw failure; };
            var bad = new ObservedLlmClient(failing, observe, "openai", "chat", "text", null, null);
            assertSame(failure, assertThrows(IllegalStateException.class, () -> bad.structured(List.of(), Map.of(), null, null)));
            assertTrue(reader.collectAllMetrics().stream().noneMatch(m -> m.getName().equals(INPUT) || m.getName().equals(OUTPUT)));
            var response = new LLMResponse("ok", "m", Map.of("prompt_tokens", 4, "completion_tokens", 2), Map.of());
            var good = new ObservedLlmClient((messages, schema, temperature, max) -> response, observe,
                "openai", "chat", "text", null, null, (input, output) -> { throw new IllegalStateException(); });
            assertSame(response, good.structured(List.of(), Map.of(), null, null));
            assertNoAgentTokenMetrics(reader);
            assertThrows(IllegalArgumentException.class,
                () -> new ObservedLlmClient(good, observe, "openai", "chat", "text", null, null));
        }
    }

    private static void assertNoAgentTokenMetrics(InMemoryMetricReader reader) {
        assertTrue(reader.collectAllMetrics().stream().noneMatch(m -> m.getName().equals(INPUT) || m.getName().equals(OUTPUT)));
    }
}
