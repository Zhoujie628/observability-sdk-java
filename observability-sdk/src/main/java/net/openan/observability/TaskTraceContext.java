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

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Context;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** A validated W3C trace carrier for storage alongside a durable task. */
public final class TaskTraceContext {
    private static final TraceContextPropagation.Getter<Map<String, String>> GETTER = new TraceContextPropagation.Getter<>() {
        @Override public Iterable<String> keys(Map<String, String> headers) { return headers.keySet(); }
        @Override public String get(Map<String, String> headers, String key) { return headers.get(key); }
    };
    private final Map<String, String> headers;

    private TaskTraceContext(Map<String, String> headers) { this.headers = Map.copyOf(headers); }

    /** Captures only W3C trace headers, not baggage, task data, or authentication headers. */
    public static Optional<TaskTraceContext> capture(Context context) {
        Objects.requireNonNull(context, "context");
        Map<String, String> carrier = new LinkedHashMap<>();
        TraceContextPropagation.inject(context, carrier, Map::put);
        return fromHeaders(carrier);
    }

    /** Validates stored trace headers and ignores all other fields. */
    public static Optional<TaskTraceContext> fromHeaders(Map<String, String> input) {
        Objects.requireNonNull(input, "input");
        Map<String, String> carrier = new LinkedHashMap<>();
        if (input.get("traceparent") != null) carrier.put("traceparent", input.get("traceparent"));
        if (input.get("tracestate") != null) carrier.put("tracestate", input.get("tracestate"));
        Context extracted = TraceContextPropagation.extract(carrier, GETTER);
        if (!Span.fromContext(extracted).getSpanContext().isValid()) return Optional.empty();
        Map<String, String> normalized = new LinkedHashMap<>();
        TraceContextPropagation.inject(extracted, normalized, Map::put);
        return Optional.of(new TaskTraceContext(normalized));
    }

    /** Returns the minimal immutable carrier suitable for the host's task storage. */
    public Map<String, String> headers() { return headers; }

    /** Restores a remote context independently of the current worker context. */
    public Context restore() { return TraceContextPropagation.extract(headers, GETTER); }
}
