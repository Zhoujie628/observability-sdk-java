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

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;

/** Supplies cancellation context to the official A2A server end-span creation. */
public final class A2AStreamCancellation implements SpanProcessor {
    private static final ContextKey<Boolean> CANCEL = ContextKey.named("openan.a2a.stream.cancel");
    private static final ContextKey<String> EXTENSION = ContextKey.named("openan.a2a.stream.extension");

    /** Marks a synchronous call to the official stream subscription's cancel method. */
    public static Scope makeCurrent() { return Context.current().with(CANCEL, true).makeCurrent(); }

    /** Marks cancellation with the known originating extension, if supported. */
    public static Scope makeCurrent(String extension) {
        String normalized = extension == null ? "" : extension.toLowerCase(java.util.Locale.ROOT);
        Context context = Context.current().with(CANCEL, true);
        if (net.openan.observability.internal.Definitions.SPANS.containsKey(normalized)) {
            context = context.with(EXTENSION, normalized);
        }
        return context.makeCurrent();
    }

    @Override public boolean isStartRequired() { return true; }
    @Override public void onStart(Context parent, ReadWriteSpan span) {
        if (Boolean.TRUE.equals(parent.get(CANCEL)) && span.getKind() == SpanKind.SERVER
                && "SendStreamingMessage-end".equals(span.getName())) {
            span.setAttribute("gen_ai.agent.a2a.operation.name", "SendStreamingMessage");
            span.setAttribute("a2a.stream.cancelled", true);
            String extension = parent.get(EXTENSION);
            if (extension != null) span.setAttribute("gen_ai.agent.a2at.extension.name", extension);
        }
    }
    @Override public boolean isEndRequired() { return false; }
    @Override public void onEnd(ReadableSpan span) { }
}
