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
package net.openan.observability.a2a;

import io.opentelemetry.context.Context;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import net.openan.observability.Observability;
import net.openan.observability.ObservationSpan;
import net.openan.observability.SignalKind;
import org.a2aproject.sdk.spec.StreamingEventKind;

/** Creates one span per subscribed A2A response stream. */
final class ObservedServerPublisher implements Flow.Publisher<StreamingEventKind> {
    private static final Set<String> COMMON = Set.of("operation.name", "task_id", "context_id", "message_id", "role",
        "extensions", "parts.number", "config_id", "request", "response", "error.type", "gen_ai.provider.name",
        "gen_ai.operation.name", "gen_ai.agent.name", "gen_ai.agent.id", "gen_ai.agent.version", "transport",
        "protocol.version", "gen_ai.response.model", "usage.input_tokens", "usage.output_tokens");
    private final Flow.Publisher<StreamingEventKind> delegate;
    private final Observability observe;
    private final Context parent;
    private final String operation;
    private final Map<String, Object> attributes;
    private final ObservationSpan firstSpan;
    private final AtomicBoolean firstSubscription = new AtomicBoolean();
    private final Object request;
    private final ObservedClientTransport.ResponseObserver responseObserver;

    ObservedServerPublisher(Flow.Publisher<StreamingEventKind> delegate, Observability observe,
            Context parent, String operation, Map<String, Object> attributes, ObservationSpan firstSpan,
            Object request, ObservedClientTransport.ResponseObserver responseObserver) {
        this.delegate = delegate; this.observe = observe; this.parent = parent;
        this.operation = operation; this.attributes = Map.copyOf(attributes); this.firstSpan = firstSpan;
        this.request = request; this.responseObserver = responseObserver;
    }

    @Override public void subscribe(Flow.Subscriber<? super StreamingEventKind> subscriber) {
        Objects.requireNonNull(subscriber, "subscriber");
        ObservationSpan span;
        if (firstSubscription.compareAndSet(false, true)) span = firstSpan;
        else { try (var scope = parent.makeCurrent()) { span = observe.trace(operation, SignalKind.SERVER, attributes); } }
        var state = new State(span);
        try (var scope = span.makeCurrent()) {
            try { delegate.subscribe(new Observer(subscriber, state)); }
            catch (RuntimeException | Error failure) { state.finish(failure); throw failure; }
        }
    }

    private final class State {
        final ObservationSpan span;
        final AtomicBoolean finished = new AtomicBoolean();
        volatile StreamingEventKind lastEvent;
        State(ObservationSpan span) { this.span = span; }
        void finish(Throwable failure) {
            if (!finished.compareAndSet(false, true)) return;
            try (var end = observe.trace(operation + "-end", SignalKind.SERVER, Map.of("operation.name", operation), span)) {
                notifyResponse(operation + "-end", lastEvent, end);
                notifyResponse(operation, lastEvent, span);
                if (failure == null) { end.ok(); span.ok(); }
                else {
                    String type = failure.getClass().getName();
                    end.attributes(Map.of("error.type", type));
                    span.attributes(Map.of("error.type", type));
                    end.error(); span.error();
                }
            } finally { span.close(); }
        }
    }

    private final class Observer implements Flow.Subscriber<StreamingEventKind> {
        private final Flow.Subscriber<? super StreamingEventKind> downstream;
        private final State state;
        Observer(Flow.Subscriber<? super StreamingEventKind> downstream, State state) { this.downstream = downstream; this.state = state; }
        @Override public void onSubscribe(Flow.Subscription subscription) {
            try (var scope = state.span.makeCurrent()) {
                downstream.onSubscribe(new Flow.Subscription() {
                    @Override public void request(long n) {
                        try (var ignored = state.span.makeCurrent()) { subscription.request(n); }
                    }
                    @Override public void cancel() {
                        try { state.finish(new CancellationException()); }
                        finally { subscription.cancel(); }
                    }
                });
            }
        }
        @Override public void onNext(StreamingEventKind event) {
            if (state.finished.get()) { downstream.onNext(event); return; }
            Map<String, Object> eventAttributes = new LinkedHashMap<>(attributes);
            eventAttributes.keySet().retainAll(COMMON);
            eventAttributes.putAll(ObservedClientTransport.eventAttributes(operation, event));
            try (var span = observe.trace(operation + "-event", SignalKind.SERVER,
                    eventAttributes, state.span);
                    var scope = span.makeCurrent()) {
                state.lastEvent = event;
                notifyResponse(operation + "-event", event, span);
                try { downstream.onNext(event); span.ok(); }
                catch (RuntimeException | Error failure) { span.error(); state.finish(failure); throw failure; }
            }
        }
        @Override public void onError(Throwable failure) {
            try (var scope = state.span.makeCurrent()) {
                try { downstream.onError(failure); }
                finally { state.finish(failure); }
            }
        }
        @Override public void onComplete() {
            try (var scope = state.span.makeCurrent()) {
                try { downstream.onComplete(); state.finish(null); }
                catch (RuntimeException | Error failure) { state.finish(failure); throw failure; }
            }
        }
    }

    private void notifyResponse(String name, Object response, ObservationSpan span) {
        if (responseObserver == null || response == null) return;
        try (var scope = span.makeCurrent()) {
            try { responseObserver.onResponse(name, request, response, span); }
            catch (RuntimeException ignored) { /* Do not alter the stream. */ }
        }
    }
}
