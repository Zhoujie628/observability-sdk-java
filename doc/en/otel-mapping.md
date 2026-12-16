# Mapping SDK inputs to OpenTelemetry

[简体中文](../zh/OTel映射说明.md) · [Signal catalog](signal-catalog.md) · [API reference](api-reference.md)

This synthetic Task-T scenario follows `consumer-smoke`. The SDK validates inputs against its runtime YAML before creating OTel data; consult the [signal catalog](signal-catalog.md) for per-signal allowed and required attributes. The example measurement is not real business latency.

| SDK input | OTel output | Usage |
|---|---|---|
| `trace("SendMessage", CLIENT, attrs)` | CLIENT Span named `SendMessage` | The application controls start, status and end; the Span generates trace and span IDs |
| `extension.name=task-t` | `gen_ai.agent.a2at.extension.name=task-t` | Short names map through YAML; the full name is also accepted, but both aliases cannot be used together |
| `task.type=consumer-smoke` | `gen_ai.agent.a2at.task.type=consumer-smoke` | Task-T requires a nonempty `task.type` |
| `metric("task.duration", 42, {task.type: ...}, span)` | `gen_ai.agent.a2at.task.duration` Histogram, `s`, sample 42 | Pass one duration per observation; OTel aggregates count, sum and buckets |
| `metric("task.count", 1, {task.type: ...}, span)` | Monotonic `gen_ai.agent.a2at.task.count` Counter, increment 1 | Metrics export periodically; a flush alone does not prove backend persistence |
| `log("message", INFO, body, attrs, span)` | LogRecord with EventName `message`, severity, body and attributes | Explicit Span associates log trace / span IDs; current-context association requires the correct Scope |

Passing a Span to a metric permits OTel to associate a sampled trace as an Exemplar. Actual Exemplar creation and backend queries depend on sampling, aggregation, transport and backend support. `span.ok()` sets `OK`, and `span.error()` sets `ERROR`; `close()` alone does not infer a business outcome.

To use this table, record `SendMessage`, `message` and both metrics, then inspect the same service instance in Collector output. The sample `42` is illustrative seconds; measure real elapsed time and supply actual business attributes. If a signal is missing, use [operations](operations.md) to check its instrumentation and pipeline.

At a local Collector debug exporter, this consumer can produce one `SendMessage` Span, one `message` log sharing its trace and span IDs, `task.duration` count=1 / sum=42 s and `task.count` increment 1. Exported metrics are aggregation snapshots; periodic export or shutdown can emit the same cumulative value again, so do not sum export batches blindly.

Structured `log()` does not accept an event timestamp; the code explicitly sets `Timestamp = Instant.now()` (record creation time) on the LogRecord, and OTel also records ObservedTimestamp. To preserve a source timestamp for a general log, use `logRecord(..., timestamp, ...)`; it applies general-log rules rather than the structured allowlist, and defaults `Timestamp` to `Instant.now()` when the caller passes `null`.

Explicitly propagate context across threads and W3C carriers across processes; see [durable tasks and webhooks](durable-task-context.md) for task storage and callback recovery.
