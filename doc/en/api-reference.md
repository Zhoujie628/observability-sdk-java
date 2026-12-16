# OpenAN Observability SDK for Java: API Reference

[简体中文](../zh/API参考.md) · [Development Guide](development-guide.md)

This reference describes the public API in the current `0.1.0-SNAPSHOT` build. It requires JDK 17 or later.

## Package and entry point

Core APIs are in `net.openan.observability`; optional adapters use their own packages. Create an `ObservabilitySdk` at startup and close it at shutdown. The example uses explicit builder values; see the [configuration guide](configuration.md) for environment variables, defaults and application-managed files.

```java
import net.openan.observability.ObservabilitySdk;
import net.openan.observability.SdkConfig;

try (var sdk = ObservabilitySdk.start(SdkConfig.builder()
        .serviceName("diagnosis-agent")
        .endpoint("http://localhost:4317")
        .protocol("grpc")
        .build())) {
    var observe = sdk.observe();
    // Record traces, metrics, and logs with observe.
}
```

## `ObservabilitySdk`

### `start(SdkConfig config)`

Creates the SDK, OTLP trace/metric/log exporters, and batch processors. `config` must not be `null`.

On start, the SDK sets the OpenTelemetry `service.instance.id` resource attribute so multiple instances of the same `service.name` can be distinguished in the backend. The value is taken, in order, from an existing `service.instance.id` on the default `Resource`, the `OTEL_RESOURCE_ATTRIBUTES` environment variable (`service.instance.id=...`; URL-decoded, `+` preserved), or a randomly generated UUID. Blank values, decode failures, and values longer than 200 characters fall back to a fresh UUID. The value is fixed at startup and cannot be changed by `updateExporters`.

### `observe()`

Returns the `Observability` API. Repeated calls on one SDK instance return the same object.

### `flush(long timeout, TimeUnit unit)`

Waits for pending traces, metrics, and logs. It returns `true` only when all providers finish in time and no exporter failure has been observed since the preceding `flush`.

```java
if (!sdk.flush(10, TimeUnit.SECONDS)) {
    throw new IllegalStateException("OTLP export failed or timed out");
}
```

Use it before a short-lived process exits.

### `runtimeStatus()` and `signalDefinitionVersions()`

`runtimeStatus()` returns local `enabled`, `closed`, and `reconfiguring` flags. The enabled switch can remain true after close; these flags do not report Collector or storage health. `signalDefinitionVersions()` returns the bundled runtime YAML versions. Both return immutable snapshots; lifecycle flags may change while read. Use `diagnosticSummary()` and `exportFailureCounts()` alongside these methods for configuration and exporter diagnostics.

### `diagnosticSummary()`

Returns the SDK package version, active export endpoint origin, protocol, service name, metric interval, export timeout, and their configuration sources (`builder`, `environment`, or `default`). Endpoint paths, header names and values, and TLS material are omitted; the host and service name are included and may be sensitive in your environment. The SDK does not log this snapshot automatically. A replacement in progress may return either configuration.

The version is `unknown` when JAR implementation metadata is unavailable, such as source execution or some shaded builds.

### `exportFailureCounts()`

Returns an immutable local snapshot of cumulative failed export batches, keyed by `trace`, `metric`, and `log`. Counts reset when the SDK is recreated, not when it is flushed or exporters are updated. They exclude queue drops, validation rejections and failures before exporter invocation; they cannot confirm backend storage. The three values may be read at slightly different instants.

### `close()`

Closes the OpenTelemetry providers. Try-with-resources is recommended; do not use the SDK afterwards.

### Runtime controls

`setEnabled(boolean)` controls creation of new telemetry, and `isEnabled()` returns its current value. Existing spans can still be ended after disabling.

`CompletableResultCode updateExporters(SdkConfig config)` replaces the OTLP endpoint, protocol, headers, TLS material, and export timeout for all three signals. It builds all replacements and flushes the current providers first. A changed `serviceName`, payload policy, metric interval, or batch configuration is rejected; start a new SDK instance for those changes. Closing the SDK before replacement aborts the update and shuts down the new exporters. If retiring an old exporter fails after replacement, the update reports failure without reverting the new configuration; inspect `diagnosticSummary()`.

## `SdkConfig` and `SdkConfig.Builder`

Create a builder through `SdkConfig.builder()`. Explicit builder values take precedence over their environment variables.

| Builder method | Environment variable | Default | Notes |
|---|---|---|---|
| `endpoint(String)` | `OTEL_EXPORTER_OTLP_ENDPOINT` | gRPC: `http://localhost:4317`; HTTP/Protobuf: `http://localhost:4318` | Collector base address |
| `protocol(String)` | `OTEL_EXPORTER_OTLP_PROTOCOL` | `grpc` | `grpc` or `http/protobuf` |
| — | `OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION` | `explicit_bucket_histogram` | Also accepts `base2_exponential_bucket_histogram`; environment only, set before startup |
| `serviceName(String)` | `OTEL_SERVICE_NAME` | `unknown_service` | OpenTelemetry `service.name` resource attribute |
| `metricInterval(Duration)` | `OTEL_METRIC_EXPORT_INTERVAL` | 60 seconds | Periodic metric export interval |
| `headers(Map<String,String>)` | `OTEL_EXPORTER_OTLP_HEADERS` | none | Replaces all request headers |
| `header(String,String)` | `OTEL_EXPORTER_OTLP_HEADERS` | none | Adds a request header; builder headers then take precedence |
| `trustedCertificate(Path)` | `OTEL_EXPORTER_OTLP_CERTIFICATE` | system trust store | PEM or DER X.509 CA; requires `https` |
| `clientCertificate(Path)` + `clientPrivateKey(Path)` | — | none | mutual-TLS client certificate and its PEM private key; requires `https` |
| `exportTimeout(Duration)` | `OTEL_EXPORTER_OTLP_TIMEOUT` | 10 seconds | Timeout for one OTLP export batch; zero means no exporter deadline |
| `enabled(boolean)` | — | `true` | Initial runtime recording state |
| `spanBatch(BatchConfig)` | — | 2048 / 512 / 5s / 30s | Trace queue size, batch size, delay, and processor timeout |
| `logBatch(BatchConfig)` | — | 2048 / 512 / 1s / 30s | Log queue size, batch size, delay, and processor timeout |

`OTEL_EXPORTER_OTLP_HEADERS` is a comma-separated `key=value` string; values must be percent-encoded. Builder-supplied values are raw values.

For HTTP/Protobuf, supply the Collector base URL such as `http://localhost:4318`. The SDK adds `/v1/traces`, `/v1/metrics`, and `/v1/logs`.

```java
var config = SdkConfig.builder()
    .serviceName("workflow-engine")
    .endpoint("https://otel.example.com:4318")
    .protocol("http/protobuf")
    .header("authorization", "Bearer <token>")
    .trustedCertificate(Path.of("config/collector-ca.pem"))
    .exportTimeout(Duration.ofSeconds(15))
    .build();
```

## `Observability`

The object returned by `sdk.observe()` records the three signal types. Attribute keys may use either the short names in the YAML definitions or the declared OpenTelemetry names. Do not provide both forms for the same attribute.

An invalid signal is not exported. The SDK writes a diagnostic message without business attribute values.

`SignalNames.Trace`, `SignalNames.Metric`, `SignalNames.Log` and `SignalNames.Attribute` provide compile-time string constants matching the bundled runtime definitions. `Trace.STEP_PREFIX` and `Trace.SUBSTEP_PREFIX` need a nonempty suffix. A constant does not make every attribute valid for every signal; use the signal catalog for allowed fields, required fields, types, units and states. Java inlines string constants at compilation, so recompile consumers after changing SDK versions.

### `trace`

```java
ObservationSpan trace(String name, SignalKind kind, Map<String, ?> attributes)
ObservationSpan trace(String name, SignalKind kind, Map<String, ?> attributes,
                      ObservationSpan parent)
```

Creates an `ObservationSpan`. The second overload accepts an explicit parent. Ordinary spans select their parent context in this order.

1. When a valid `parent` handle is supplied, use its context.
2. When `parent` is omitted or `null`, read the span from `Context.current()`.
3. When that context has no valid parent span, start a root span in a new trace.

A child inherits the parent's Trace ID, receives its own Span ID, and records the parent's Span ID as `parentSpanId`. Task ID attributes support queries. Context establishes the parent relationship.

#### Automatic association on the same thread

Call `makeCurrent()` after creating the parent span. Within the returned `Scope`, subsequent calls to `trace()` on that thread read the parent's context automatically.

```java
Map<String, Object> attributes = Map.of("operation.name", "SendMessage");
try (var parent = observe.trace("SendMessage", SignalKind.CLIENT, attributes);
     var scope = parent.makeCurrent()) {
    try (var child = observe.trace("SendMessage", SignalKind.SERVER, attributes)) {
        // Both share a Trace ID; child.parentSpanId identifies parent.
        child.ok();
    }
    parent.ok();
}
```

`trace()` creates the handle. `makeCurrent()` installs its context. Closing the `Scope` restores the previous context, and closing the `ObservationSpan` ends the span. Use try-with-resources as shown to close both.

#### Association across threads and processes

When work moves to a thread pool, propagate context or pass the parent `ObservationSpan` as the fourth argument. An explicit parent supplies context independently of the worker thread's current context.

```java
try (var child = observe.trace("SendMessage", SignalKind.SERVER, attributes, parent)) {
    child.ok();
}
```

End each asynchronous span when its operation completes, and manage the parent operation's lifetime accordingly. Across processes, call `TraceContextPropagation.inject()` on the sender and `extractToCurrent()` on the receiver before creating the server span. See the `TraceContextPropagation` section below.

#### Parent spans for stream events and errors

`SendStreamingMessage-event`, `SendStreamingMessage-end`, `SubscribeToTask-event`, and `SubscribeToTask-end` use the explicit parent handle or current context as their parent. With a valid context, each span shares the call's trace ID and appears in its parent trace tree. Without a valid context, it starts a root span.

| `SignalKind` | Use |
|---|---|
| `INTERNAL` | Workflow, step, and agent substep |
| `CLIENT` | A2A caller and stream event |
| `SERVER` | A2A receiver and stream event / end |
| `PRODUCER` / `CONSUMER` | Present in the enum; current trace definitions do not accept them |

```java
Map<String, Object> attributes = Map.of(
    "workflow.id", "wf-001",
    "workflow.type", "fault-diagnosis",
    "workflow.status", "running");
try (var span = observe.trace("workflow", SignalKind.INTERNAL, attributes)) {
    // Execute work.
    span.ok();
}
```

### `metric`

```java
void metric(String id, Number value, Map<String, ?> attributes)
void metric(String id, Number value, Map<String, ?> attributes, ObservationSpan span)
```

Records a metric sample. Values must be finite and non-negative; counters accept Java integer types only. `id` may be the YAML short name or the metric OpenTelemetry name.

The default overload uses the current context. For asynchronous callbacks or other cases where the source span is no longer current, provide the `ObservationSpan` that produced the measurement. The SDK supplies its context to OTel Metrics; when the span is sampled and the backend stores Exemplars, both Histogram and Counter metric samples can carry its Trace ID and Span ID (Counter aggregation exports Exemplars in OTel Java 1.56.0 and later; this project uses 1.68.0).

```java
observe.metric("workflow.duration", 0.18, Map.of(
    "workflow.type", "fault-diagnosis",
    "workflow.status", "completed"));

// Associates this metric with span for Exemplar-based trace navigation.
observe.metric("task.duration", 42, Map.of("task.type", "diagnosis"), span);
```

### `log`

```java
void log(String name, LogSeverity severity, String body, Map<String, ?> attributes)
void log(String name, LogSeverity severity, String body, Map<String, ?> attributes,
         ObservationSpan span)
void log(String name, LogSeverity severity, String body, Map<String, ?> attributes,
         Context context)
```

Records a structured log. When `span` or `context` is supplied, the log is associated with it; otherwise the current context is used.

`LogSeverity` values are `TRACE`, `DEBUG`, `INFO`, `WARN`, `ERROR`, and `FATAL`.

### `logRecord`

`logRecord(LogSeverity, String, Map)` emits a general OpenTelemetry LogRecord with the current context. The overload
`logRecord(String eventName, LogSeverity severity, String body, Map attributes, Instant timestamp, Throwable exception, Context context)`
lets the caller provide these values explicitly. The event name is stored in the standard LogRecord EventName field;
the SDK does not copy it to an `event.name` attribute. When `timestamp` is `null`, the SDK sets the LogRecord timestamp
to `Instant.now()` at the moment of the call; pass an explicit `Instant` to preserve a source event time. This API does
not use the structured A2A-T log-name whitelist, but its attributes still follow the SDK's general-log validation rules. A supplied exception adds its type and message.

## `ObservationSpan`

`ObservationSpan` implements `AutoCloseable`. Use try-with-resources; `close()` ends the span. `end()` is equivalent and repeated calls do not end a span twice.

| Method | Description |
|---|---|
| `attributes(Map<String,?>)` | Adds attributes permitted by that trace definition |
| `ok()` | Sets span status to `OK` |
| `error()` | Sets span status to `ERROR` |
| `error(Throwable)` | Records the exception and sets span status to `ERROR` |
| `makeCurrent()` | Makes the span context current; close the returned `Scope` |
| `close()` / `end()` | Ends the span |

```java
try (var span = observe.trace("substep.retrieve-alarms", SignalKind.INTERNAL, attributes);
     var scope = span.makeCurrent()) {
    try {
        callTool();
        span.ok();
    } catch (RuntimeException error) {
        span.error(error);
        throw error;
    }
}
```

## `TraceContextPropagation`

Use this helper to carry W3C Trace Context across HTTP, message queues, or another caller-owned carrier.

### `inject(C carrier, Setter<C> setter)`

Writes the current context to the carrier. It writes `traceparent` when the current span is valid.

```java
Map<String, String> headers = new HashMap<>();
try (var client = observe.trace("SendMessage", SignalKind.CLIENT, attributes);
     var scope = client.makeCurrent()) {
    TraceContextPropagation.inject(headers, Map::put);
}
```

### `extractToCurrent(C carrier, Getter<C> getter)`

Reads W3C headers and makes the extracted context current. Close its returned `Scope`, then create the server span.

```java
TraceContextPropagation.Getter<Map<String, String>> getter = new TraceContextPropagation.Getter<>() {
    public Iterable<String> keys(Map<String, String> carrier) { return carrier.keySet(); }
    public String get(Map<String, String> carrier, String key) { return carrier.get(key); }
};

try (var scope = TraceContextPropagation.extractToCurrent(headers, getter);
     var server = observe.trace("SendMessage", SignalKind.SERVER, attributes)) {
    server.ok();
}
```

### Asynchronous propagation

`capture()` returns the current OpenTelemetry `Context`. Use `wrap(Context, Runnable)`,
`wrap(Context, Callable)`, `wrapConsumer(Context, Consumer)`, or `wrapBiConsumer(Context, BiConsumer)` with asynchronous
callbacks. `wrap(Executor)` captures the current context separately at each task submission. Each wrapper restores the
worker thread's previous context after the task returns.

For work that crosses a process boundary, inject the captured context into an application-owned carrier, then persist
that carrier with the task identifier. The application is responsible for storage, authorization, expiry, and matching
the carrier to the correct task. The SDK does not provide durable task storage or attach a Webhook that arrives without
the matching W3C context. `extract` returns a context without making it current; `extractToCurrent` returns a `Scope`
that must be closed after the inbound operation.

## A2A span adaptation and low-level access

### `enrichA2ASpan(Span, String, Map)`

Populates A2A protocol attributes (`gen_ai.agent.a2a.operation.name`, etc.) on an existing OpenTelemetry Span. Returns `true` when conversion and attribute write succeeded; unconfigured attributes are discarded. Returns `false` when the SDK is disabled, the span is `null` or not recording, the name is not an A2A span name, or the attributes fail validation. Used internally by the A2A integration modules; application code rarely needs to call it directly.

### `borrowA2ASpan(Span, String, Map)`

Similar to `enrichA2ASpan` but returns an `ObservationSpan` handle so the caller can continue operating on it (set status, end). Returns `null` when the SDK is disabled, the span is `null` or not recording, the name is not an A2A span name, or the attributes fail validation — callers must null-check. The returned handle is *borrowed*: closing it (or calling `end()`) does **not** end the underlying span; the span's owner is responsible for ending it. Attributes written through the handle after the owner has ended the span cannot be exported. Used by A2A integration modules to bring an external Span under SDK management.

### `openTelemetry()`

Returns the SDK's internal `OpenTelemetry` instance for advanced use cases that require direct OTel API access (e.g., custom SpanProcessor or exporter).

### `isEnabled()`

Returns whether the `Observability` facade is currently enabled. It is the same `enabled` switch that `sdk.setEnabled(boolean)` controls; convenient when the `ObservabilitySdk` handle is not in scope at the call site.

### `A2AStreamCancellation.makeCurrent()` / `makeCurrent(String extension)`

`ObservabilitySdk.start()` automatically registers `A2AStreamCancellation` as a `SpanProcessor`. Inside a `try (var scope = A2AStreamCancellation.makeCurrent())` block, a `SendStreamingMessage-end` SERVER span created by the official A2A server is marked with `a2a.stream.cancelled=true` and `gen_ai.agent.a2a.operation.name=SendStreamingMessage`. The `makeCurrent(String extension)` overload additionally sets `gen_ai.agent.a2at.extension.name` when the supplied extension name matches a known A2A-T extension (`task-t`, `negotiation-t`, `notification-t`, `authorization-t`); unknown extensions are silently ignored. The flag only affects SERVER `SendStreamingMessage-end` spans; other spans are untouched. A2A server integrations call this around the official cancel method; application code does not normally call it.

## Optional integration modules

These adapters are separate Maven artifacts; they are not included in the core `observability-sdk` JAR.

Add the integration module that matches the framework you use. The example below uses the current source version; use
the matching released version when consuming published artifacts:

```xml
<dependency>
    <groupId>net.openan</groupId>
    <artifactId>observability-sdk-a2a-java</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

### A2A Java client and server

The `observability-sdk-a2a-java` module targets A2A Java 1.2. `ObservedClientTransport` wraps a `ClientTransport`.
Unary calls create CLIENT spans, record standard request metadata and duration, and inject W3C headers. It does not infer
message bodies. Optional hooks let the application add known A2A-T attributes and inspect actual responses.

The standard A2A Java 1.2 streaming methods do not expose a completion stage. They propagate context but do not create
a partial stream span. When the HTTP/SSE transport exposes its real completion stage, use the wrapper overload that
accepts that stage; it records the CLIENT stream span, event/end child spans, errors, and stream metrics. The transport
must complete the stage on success, failure, cancellation, and timeout or the span remains open.

`ObservedRequestHandler.wrap` wraps the actual server `RequestHandler`. The application must provide a function that
reads inbound headers from its `ServerCallContext`; the adapter does not guess how the server framework stores them.
Unary SERVER spans measure handler invocation, not A2A task completion. Streaming SERVER spans cover each subscribed
publisher through completion, error, or cancellation; each later subscription gets its own span. Do not wrap an
already instrumented handler. A returned publisher that is never subscribed or never terminates cannot end its span;
successful stream completion also does not mean the long-running A2A task succeeded. `ObservedRequestHandler.currentServerSpan()` returns the SDK-owned span for the active
request so application code can add allowlisted attributes; treat it as borrowed and do not close it.

`ObservedHttpHandler` supports only synchronous `SendMessage` on JDK `HttpServer`. It does not instrument streaming
responses or the Task lifecycle.

### A2A-T LLM token usage

`observability-sdk-a2at-llm` provides `ObservedLlmClient`. It does not record Agent token metrics. The optional `BiConsumer<Long, Long>` listener receives input and output counts only when both are present and non-negative. The caller must associate these counts with the appropriate A2A span and lifecycle. The delegate response is unchanged; provider errors propagate and listener errors are ignored. A2A-T may substitute zero for missing provider usage, so a returned zero is not proof of reported usage. The existing constructor arguments remain required for compatibility.

### Log4j2 bridge

`observability-sdk-log4j2` provides `OpenanObservabilityLog4j2Appender.create(...)`. Register it with Log4j2 and choose
a marker and a valid structured SDK log name. Events without that marker are ignored. The appender copies ordinary MDC
attributes and maps Log4j2 severity to `LogSeverity`. It removes MDC `traceId` and `spanId` from the attribute map and
uses valid MDC IDs for correlation before the current context in the existing `create(...)` method. `createGeneral(...)` uses general-log rules and prefers a valid current OTel context.

## Signal name quick reference

The runtime loads the complete allowlists, required attributes, types, and metric dimensions from the packaged YAML under `src/main/resources/observability/zh/`; the English YAML copies are reference files only.

| Category | Traces | Metrics | Logs |
|---|---|---|---|
| A2A / A2A-T | `SendMessage`, `SendStreamingMessage`, `SendStreamingMessage-event`, `SendStreamingMessage-end`, `GetTask`, `CancelTask`, `ListTasks`, `SubscribeToTask`, push-notification config operations | Two A2A metrics and seven Task-T / Negotiation-T / Notification-T / Authorization-T metrics | `message` |
| Workflow | `workflow`, `step.<name>` | `workflow.duration`, `workflow.count`, `step.duration`, `step.count` | `workflow`, `step` |
| Agent | `substep.<name>` | `substep.duration`, `substep.count`, `gen_ai.client.inference.usage.input_tokens` / `output_tokens` | `agent.lcm`, `substep` |

See the [Development Guide](development-guide.md) for signal rules and YAML maintenance.
