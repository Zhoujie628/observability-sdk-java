# Operations and verification

[简体中文](../zh/运维排障.md) · [Development guide](development-guide.md) · [API reference](api-reference.md) · [Signal catalog](signal-catalog.md)

Check the actual commit or published artifact used by the application. Core and adapters build independently; a successful build does not establish end-to-end integration with a real application, Collector and backend.

## Check each stage

1. **Effective configuration:** inspect `sdk.diagnosticSummary()` and `sdk.runtimeStatus()` for the service, endpoint origin, protocol, recording state and configuration sources. Builder settings override corresponding environment variables. The summary omits endpoint paths, headers and certificates; keep sensitive settings out of logs.
2. **Instrumentation:** confirm the real request reaches the wrapped object, the business path invokes the APIs, and spans end. `observe.log` and `trace` validate against bundled definitions; missing required attributes, wrong types and attributes outside the allowlist cause rejection. Compare local diagnostics with the [signal catalog](signal-catalog.md) and YAML in the actual artifact.
3. **Export:** call `sdk.flush(timeout, unit)` before shutdown, check the result, and close the SDK. `false` means timeout or detected export failure; `true` does not prove backend storage. Inspect changes in trace, metric and log batch counts from `exportFailureCounts()`; these exclude queue drops and pre-export rejection.
4. **Collector:** verify protocol, port, TLS, authentication and all three pipelines. `examples/collector-config.yaml` has a debug exporter for local inspection. Then check Collector reception and downstream export separately.
5. **Backend:** query by test run ID, service and time range; inspect reception errors, retention, tenant and query translation. An HTTP success or Collector log alone does not establish storage.

Trace and log batches use in-process queues; metrics aggregate and export periodically. Abrupt termination, a full queue or an unreachable Collector can cause loss. The SDK has no durable queue, and flush cannot recover already lost records.

## Common symptoms

| Symptom | Check first | Next step |
|---|---|---|
| All three signals missing | `runtimeStatus()`, Collector address and protocol, network and receiver | Verify reception with a Collector debug exporter, then inspect downstream export |
| Trace present, metric missing | Whether the application calls `metric`, the signal name and dimensions, the export interval or flush | Inspect SDK rejection diagnostics and Collector output, then backend series names and time range |
| Metric present, trace missing | Span creation and closure, SDK rejection, batch completion | Compare application and Collector logs; inspect exporter failure counts and connectivity |
| Log not correlated to trace | Whether the right span was current or explicitly passed when logging | Propagate context across threads; inspect actual W3C headers across processes |
| Signal present, attribute missing | Whether the real caller or hook supplied it and the signal allows it | Check when it is supplied, especially whether an async callback ran before the span ended |

## Metric values and queries

Pass duration samples in seconds. Histogram count, sum and buckets are aggregates, not individual calls. Fixed buckets are the default; set `OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION=base2_exponential_bucket_histogram` before startup for exponential buckets. Different aggregation types or incompatible buckets cannot simply be merged; check Collector translation and backend support. Verify actual metric names, attributes, temporality and units before querying. Do not add successive cumulative snapshots as independent measurements.

`service.instance.id` distinguishes instances; short-lived instances, restarts and query windows affect counts. Exemplars depend on sampling and backend support and do not link every sample to a trace. The [business metrics view](business-metrics-view.md) contains query designs that must be validated against the actual store.

## Trace gaps and streaming

Capture and propagate Context across threads; inject and extract W3C headers through the real transport across processes. Check trace IDs, parent span IDs and actual inbound headers rather than relying on a business ID alone. The application must securely persist and restore the correct task carrier for durable tasks; see [durable tasks and webhooks](durable-task-context.md).

The standard A2A client streaming API propagates context only; the overload accepting actual completion is needed for the full stream lifecycle. A server Publisher must be subscribed and eventually complete, fail or be cancelled; stream completion does not prove a long-running task succeeded. Avoid wrapping or instrumenting the same request twice.

## A2A-T model usage

`ObservedLlmClient` does not record Agent token metrics. Its optional listener receives usage only when both input and output are present and non-negative; the application chooses when to associate them with the relevant A2A span. An upstream zero may stand for missing usage, so it is not proof of actual provider usage. Application Agent model usage should still be recorded from the real provider response. Check the deployed dependency and duplicate counting when upgrading.
