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

import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** W3C Trace Context helpers for application transport carriers. */
public final class TraceContextPropagation {
    /** Sets one propagation header on a caller-owned carrier. */
    @FunctionalInterface
    public interface Setter<C> {
        /** Writes one W3C propagation header to the caller-owned carrier. */
        void set(C carrier, String key, String value);
    }

    /** Reads propagation headers from a caller-owned carrier. */
    public interface Getter<C> {
        /** Returns header names available on the caller-owned carrier. */
        Iterable<String> keys(C carrier);
        /** Returns a propagation header value, or {@code null} when it is absent. */
        String get(C carrier, String key);
    }

    private static final W3CTraceContextPropagator PROPAGATOR = W3CTraceContextPropagator.getInstance();

    private TraceContextPropagation() { }

    /** Captures the current context for an asynchronous task. */
    public static Context capture() { return Context.current(); }

    /** Runs a task with the supplied context, restoring the worker's previous context afterwards. */
    public static Runnable wrap(Context context, Runnable task) {
        return Objects.requireNonNull(context, "context is required").wrap(Objects.requireNonNull(task, "task is required"));
    }

    /** Runs a callable with the supplied context and restores the worker's previous context afterwards. */
    public static <T> Callable<T> wrap(Context context, Callable<T> task) {
        return Objects.requireNonNull(context, "context is required").wrap(Objects.requireNonNull(task, "task is required"));
    }

    /** Captures context at each submission to the returned executor. */
    public static Executor wrap(Executor executor) {
        Objects.requireNonNull(executor, "executor is required");
        return task -> executor.execute(Context.current().wrap(task));
    }

    /** Wraps an asynchronous callback with the captured task or request context. */
    public static <T> Consumer<T> wrapConsumer(Context context, Consumer<T> callback) {
        Objects.requireNonNull(context, "context is required");
        Objects.requireNonNull(callback, "callback is required");
        return value -> { try (Scope ignored = context.makeCurrent()) { callback.accept(value); } };
    }

    /** Wraps a two-argument completion callback with the captured context. */
    public static <T, U> BiConsumer<T, U> wrapBiConsumer(Context context, BiConsumer<T, U> callback) {
        Objects.requireNonNull(context, "context is required");
        Objects.requireNonNull(callback, "callback is required");
        return (first, second) -> { try (Scope ignored = context.makeCurrent()) { callback.accept(first, second); } };
    }

    /** Injects a previously captured context into a transport or persistent task carrier. */
    public static <C> void inject(Context context, C carrier, Setter<C> setter) {
        Objects.requireNonNull(context, "context is required");
        Objects.requireNonNull(carrier, "carrier is required");
        Objects.requireNonNull(setter, "setter is required");
        PROPAGATOR.inject(context, carrier, setter::set);
    }

    /** Injects the current context as W3C headers, including {@code traceparent} when a valid span is current. */
    public static <C> void inject(C carrier, Setter<C> setter) {
        Objects.requireNonNull(carrier, "carrier is required");
        Objects.requireNonNull(setter, "setter is required");
        inject(Context.current(), carrier, setter);
    }

    /** Extracts a remote context from a carrier without inheriting an unrelated worker context. */
    public static <C> Context extract(C carrier, Getter<C> getter) {
        Objects.requireNonNull(carrier, "carrier is required");
        Objects.requireNonNull(getter, "getter is required");
        return PROPAGATOR.extract(Context.root(), carrier, new io.opentelemetry.context.propagation.TextMapGetter<C>() {
            @Override public Iterable<String> keys(C target) { return getter.keys(target); }
            @Override public String get(C target, String key) { return getter.get(target, key); }
        });
    }

    /** Extracts W3C headers and makes the resulting context current until the returned scope is closed. */
    public static <C> Scope extractToCurrent(C carrier, Getter<C> getter) {
        Objects.requireNonNull(carrier, "carrier is required");
        Objects.requireNonNull(getter, "getter is required");
        Context extracted = PROPAGATOR.extract(Context.current(), carrier, new io.opentelemetry.context.propagation.TextMapGetter<C>() {
            @Override public Iterable<String> keys(C target) { return getter.keys(target); }
            @Override public String get(C target, String key) { return getter.get(target, key); }
        });
        return extracted.makeCurrent();
    }
}
