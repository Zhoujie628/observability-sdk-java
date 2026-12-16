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
package net.openan.observability.a2at;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.openan.a2at.sdk.llm.LLMClient;
import net.openan.a2at.sdk.llm.LLMResponse;
import net.openan.observability.Observability;

/** Exposes A2A-T LLM usage to a listener without recording Agent token metrics. */
public final class ObservedLlmClient implements LLMClient {
    private final LLMClient delegate;
    private final BiConsumer<Long, Long> usageListener;

    /**
     * Wraps one client. Provider, operation, and modality are the actual configured call dimensions;
     * agent and requested model may be omitted. An optional listener receives known input/output
     * counts for application-level correlation. A listener failure never changes the model result.
     */
    public ObservedLlmClient(LLMClient delegate, Observability observe, String provider, String operation,
            String modality, String agent, String requestedModel, BiConsumer<Long, Long> usageListener) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        Objects.requireNonNull(observe, "observe");
        if (delegate instanceof ObservedLlmClient) {
            throw new IllegalArgumentException("LLM client is already instrumented");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("gen_ai.provider.name", required(provider, "provider"));
        values.put("gen_ai.operation.name", required(operation, "operation"));
        values.put("gen_ai.token.modality", required(modality, "modality"));
        optional(values, "gen_ai.agent.name", agent);
        optional(values, "gen_ai.request.model", requestedModel);

        this.usageListener = usageListener;
    }

    public ObservedLlmClient(LLMClient delegate, Observability observe, String provider, String operation,
            String modality, String agent, String requestedModel) {
        this(delegate, observe, provider, operation, modality, agent, requestedModel, null);
    }

    @Override
    public LLMResponse structured(List<Map<String, String>> messages, Map<String, Object> schema,
            Double temperature, Integer maxTokens) {
        LLMResponse response = delegate.structured(messages, schema, temperature, maxTokens);
        if (response == null || response.usage() == null) return response;
        Integer input = response.usage().get("prompt_tokens");
        Integer output = response.usage().get("completion_tokens");
        if (usageListener != null && input != null && input >= 0 && output != null && output >= 0) {
            try {
                usageListener.accept(input.longValue(), output.longValue());
            } catch (RuntimeException ignored) {
                // Observability must not change a successful model call.
            }
        }
        return response;
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private static void optional(Map<String, Object> dimensions, String key, String value) {
        if (value != null && !value.isBlank()) dimensions.put(key, value);
    }
}
