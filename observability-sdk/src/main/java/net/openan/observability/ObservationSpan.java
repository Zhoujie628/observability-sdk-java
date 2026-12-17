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
import net.openan.observability.internal.ValidationFailure;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Handle for an SDK-created span.
 *
 * <p>Use it with try-with-resources to ensure that the span is ended.
 */
public final class ObservationSpan implements AutoCloseable {
    private static final Logger DIAGNOSTICS = Logger.getLogger(ObservationSpan.class.getName());
    private final Span span;
    private final Context context;
    private final Definitions.Signal definition;
    private final boolean captureA2aPayloads;
    private final boolean redactSensitiveData;
    private final boolean owned;
    private final AtomicBoolean ended = new AtomicBoolean();
    ObservationSpan(Span span, Context parent, Definitions.Signal definition, boolean captureA2aPayloads, boolean redactSensitiveData) { this(span, parent, definition, captureA2aPayloads, redactSensitiveData, true); }
    ObservationSpan(Span span, Context parent, Definitions.Signal definition, boolean captureA2aPayloads, boolean redactSensitiveData, boolean owned) { this.span = span; this.context = parent.with(span); this.definition = definition; this.captureA2aPayloads = captureA2aPayloads; this.redactSensitiveData = redactSensitiveData; this.owned = owned; }
    static ObservationSpan noop() { return new ObservationSpan(Span.getInvalid(), Context.root(), null, false, false); }
    /** Adds configured attributes to this span. Invalid attributes are discarded. */
    public void attributes(Map<String, ?> attrs) {
        if (definition == null) return;
        try { span.setAllAttributes(AttributesConverter.removeA2aPayloads(AttributesConverter.convertSignal(attrs, 'S', definition, false, redactSensitiveData), captureA2aPayloads)); }
        catch (RuntimeException ex) {
            String reason = ValidationFailure.reason(ex);
            DIAGNOSTICS.warning("Observation span attributes rejected reason=" + reason);
            ValidationFailure.debug(DIAGNOSTICS, ex);
        }
    }
    /** Marks this span as successful. */
    public void ok() { span.setStatus(StatusCode.OK); }
    /** Marks this span as failed without attaching an exception. */
    public void error() { span.setStatus(StatusCode.ERROR); }
    /** Records the exception type and message and marks this span as failed. */
    public void error(Throwable error) {
        Objects.requireNonNull(error, "error is required");
        var attributes = Attributes.builder().put("exception.type", error.getClass().getName());
        if (error.getMessage() != null) attributes.put("exception.message", AttributesConverter.clean(error.getMessage(), redactSensitiveData));
        span.addEvent("exception", attributes.build());
        span.setStatus(StatusCode.ERROR);
    }
    /** Makes this span's context current until the returned scope is closed. */
    public Scope makeCurrent() { return context().makeCurrent(); }
    Context context() { return definition == null ? Context.current() : context; }
    @Override public void close() { if (owned && ended.compareAndSet(false, true)) span.end(); }
    /** Ends this span. Calling it more than once has no effect. */
    public void end() { close(); }
}
