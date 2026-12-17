# OpenAN Observability SDK for Java

English | [简体中文](README.zh-CN.md)

A Java observability SDK for OpenAN applications. Instrument A2A-T collaboration, workflow orchestration, and agent execution through one API. The SDK converts traces, metrics, and logs to OpenTelemetry data and exports them to an OpenTelemetry Collector over OTLP.

Use `TraceContextPropagation.capture()` and `wrap(context, task)` for asynchronous work, or wrap an `Executor` to capture context at submission. For callbacks or long-running tasks, inject the captured context into a carrier and persist or transmit the W3C headers with the task; the receiving process can call `extract(carrier, getter)` and make the result current. The application remains responsible for securely associating that carrier with the task and for propagating it through its transport. A webhook with no matching context cannot be automatically attached to an earlier trace.

For a durable task, `TaskTraceContext.capture(Context.current())` returns an optional validated carrier. Store its `headers()` alongside the task, then restore it with `TaskTraceContext.fromHeaders(storedHeaders)` after loading the same authenticated task. The carrier contains only W3C `traceparent` and, when present, `tracestate`; it does not serialize baggage or credentials. Apply the host's access controls and retention policy to both fields, as vendor tracestate values may contain sensitive information. An invalid or missing carrier returns empty and never inherits an unrelated worker context. This API does not provide storage, expiration, task authorization, replay, workflow recovery or exactly-once delivery; those remain responsibilities of the task framework.

Rejected structured signals and general logs produce a local diagnostic warning containing a fixed `reason` code. The SDK does not include caller-supplied names, attribute values, bodies or exception messages in these warnings. `logRecord` remains a general OpenTelemetry log API: its attributes follow the general-log value rules rather than the structured signal whitelist. These diagnostics do not themselves guarantee that a log exporter is operational.

Exception events contain the exception type and message; stack traces are not exported through `ObservationSpan.error`. Recorded values may contain sensitive content, so callers should avoid passing it.

Trace and log batch queues are in memory. An exporter retry, flush, or a persistent queue in a downstream Collector does not guarantee delivery while the Collector itself is unreachable or across an application restart. The SDK does not currently implement a durable local queue or replay; deployments requiring that guarantee need a separately designed and tested local durable forwarding path.

```text
Application code ──> Observability SDK ──> OpenTelemetry SDK ──OTLP──> Collector
                              │
                              ├── A2A / A2A-T
                              ├── Workflow
                              └── Agent / Substep
```

`sdk.exportFailureCounts()` returns a local immutable snapshot of failed export batches for trace, metric, and log. Counts persist across flushes and exporter updates and reset with the SDK instance. They exclude queue drops, rejected inputs, and failures before exporter invocation; they do not prove backend storage.


## Supported signals

| Category | Traces | Metrics | Logs | Definition |
|---|---|---|---|---|
| A2A / A2A-T | A2A messages, tasks, and streaming calls; four A2A-T extensions | 2 A2A metrics and 7 A2A-T metrics | `message` | [Runtime definition](observability-sdk/src/main/resources/observability/zh/a2at.yaml) |
| Workflow | `workflow`, `step.<name>` | `workflow.duration`, `workflow.count`, `step.duration`, `step.count` | Workflow and step events | [Runtime definition](observability-sdk/src/main/resources/observability/zh/workflow.yaml) |
| Agent | `substep.<name>` | `substep.duration`, `substep.count`, `gen_ai.client.inference.usage.input_tokens` / `output_tokens` | Agent lifecycle and substep events | [Runtime definition](observability-sdk/src/main/resources/observability/zh/agent.yaml) |

The runtime loads the definitions under `observability-sdk/src/main/resources/observability/zh/`; the English copies under `observability/en/` are references only. Each runtime YAML defines its version, attribute types, signal names, metric dimensions, and required attributes. Update the runtime definition and its reference copy together, and increment its `version` when the signal definition changes. The SDK validates signal names and attribute allowlists before export.

`extension.name` is the A2A-T branching field. Its value—`task-t`, `negotiation-t`, `notification-t`, or `authorization-t`—selects the span and log attribute allowlist for that extension. Other attributes are validated by name, type, signal scope, and requiredness; business values are not constrained.

Use `observe.log` for allowlisted structured logs. `observe.logRecord` emits a general OpenTelemetry LogRecord; its optional event name is stored in the standard EventName field and is not duplicated as an `event.name` attribute.

## Versions and build scope

The following source POM combination is the baseline for building this repository; it is not a compatibility guarantee for other versions.

| Module | Source version | Direct dependency / build requirement |
|---|---|---|
| Core SDK | `1.0.0-SNAPSHOT` | JDK 17+, OpenTelemetry 1.68.0 |
| A2A Java adapter | `1.0.0-SNAPSHOT` | matching core, A2A Java `1.2.0.Final` |
| Log4j2 adapter | `1.0.0-SNAPSHOT` | matching core; application provides Log4j2 Core, source POM uses `2.25.3` |

This commit prepares `1.0.0` for the 26-winter release. The root POM (`observability-sdk-parent`, packaging `pom`) aggregates three modules: the core `observability-sdk`, `observability-sdk-a2a-java`, and `observability-sdk-log4j2`. Pushing the `v1.0.0` tag runs the release workflow, which publishes all three modules. As of 2026-12-17, Maven Central metadata lists `0.0.1-rc.1` for the core artifact and the adapter coordinates return 404. Publication status can change; check the repository before consuming an artifact. Source revision `1.0.0-SNAPSHOT` is a development coordinate, not a newer release.

Run `mvn -B -ntp clean verify` or `install` at the repository root to build and test the core and both adapters in one reactor. `consumer-smoke` remains an independent Maven application that consumes the installed core artifact. A successful module or consumer build proves compilation and its tests, not behavior with a real Collector, application framework, or storage backend.

See [integration coverage](doc/en/integration-coverage.md) for framework boundaries, integration locations and a method for measuring adoption cost.

See [OTel mapping](doc/en/otel-mapping.md) for concrete input, field, unit and correlation examples.

## Quick start

JDK 17+, Maven, and a reachable OpenTelemetry Collector are required.

1. Start a local Collector from the repository root:

```powershell
otelcol --config=examples/collector-config.yaml
```

2. Build and install the SDK:

```powershell
mvn -B -ntp clean install
```

3. Add the dependency to the application's `pom.xml`:

```xml
<dependency>
    <groupId>net.openan</groupId>
    <artifactId>observability-sdk</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

`mvn -B -ntp clean install` builds the current source version `1.0.0-SNAPSHOT`; when consuming the published `1.0.0` artifact, use `1.0.0` as the dependency version. `examples/collector-config.yaml` receives traces, metrics, and logs and prints them in the Collector output, which is useful for inspecting local data. For production, replace the exporter in each pipeline with the required storage or forwarding target.

## Instrument an application

Create `ObservabilitySdk` at application startup and obtain the API with `observe()`. Explicit `SdkConfig` values take precedence over environment variables.

```java
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import net.openan.observability.LogSeverity;
import net.openan.observability.ObservabilitySdk;
import net.openan.observability.SdkConfig;
import net.openan.observability.SignalKind;
import net.openan.observability.SignalNames;

try (var sdk = ObservabilitySdk.start(SdkConfig.builder()
        .serviceName("diagnosis-agent")
        .endpoint("http://localhost:4317")
        .protocol("grpc")
        .metricInterval(Duration.ofSeconds(10))
        .build())) {
    var observe = sdk.observe();

    // A2A-T: Task-T message, log, and metrics.
    var task = Map.of("extension.name", "task-t", "task.type", "diagnosis");
    try (var span = observe.trace("SendMessage", SignalKind.CLIENT, task)) {
        observe.log("message", LogSeverity.INFO,
            "diagnosis completed", task, span);
        observe.metric("task.duration", 42, Map.of("task.type", "diagnosis"));
        observe.metric("task.count", 1, Map.of("task.type", "diagnosis"));
        span.ok();
    }

    // Workflow: workflow trace and metric.
    var workflow = Map.of(
        "workflow.id", "wf-001",
        "workflow.type", "fault-diagnosis",
        "workflow.status", "running");
    try (var span = observe.trace(SignalNames.Trace.WORKFLOW, SignalKind.INTERNAL, workflow)) {
        observe.metric(SignalNames.Metric.WORKFLOW_DURATION, 42, Map.of(
            "workflow.type", "fault-diagnosis",
            "workflow.status", "completed"));
        span.attributes(Map.of("workflow.status", "completed"));
        span.ok();
    }

    // Agent: substep trace, token usage, and lifecycle log.
    var substep = Map.of(
        "gen_ai.agent.name", "diagnosis-agent",
        "substep.name", "retrieve-alarms",
        "substep.status", "active");
    try (var span = observe.trace("substep.retrieve-alarms", SignalKind.INTERNAL, substep)) {
        // Illustrative value only; report the usage returned by the actual model response.
        observe.metric("gen_ai.client.inference.usage.input_tokens", 120, Map.of(
            "gen_ai.operation.name", "chat",
            "gen_ai.provider.name", "openai",
            "gen_ai.token.modality", "text",
            "gen_ai.agent.name", "diagnosis-agent",
            "gen_ai.request.model", "model-1"));
        observe.log("agent.lcm", LogSeverity.INFO, "agent online", Map.of(
            "gen_ai.agent.name", "diagnosis-agent",
            "agent.state", "online"), span);
        span.ok();
    }

    if (!sdk.flush(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("OTLP flush failed or timed out");
    }
}
```

Call `span.error()` for failures. `span.makeCurrent()` establishes context on the current thread; close the returned `Scope` when done. Pass the appropriate `ObservationSpan` when crossing threads or associating a log with a span. Close `ObservabilitySdk` when the application stops; short-lived processes should call `flush()` after ending spans.

### Cross-process trace context and errors

Use `TraceContextPropagation` to inject the current W3C `traceparent` header into an outbound carrier and to make an inbound context current before creating the server span. `error(Throwable)` records the exception and marks the span as failed.

```java
try (var client = observe.trace("SendMessage", SignalKind.CLIENT, attributes);
     var scope = client.makeCurrent()) {
    TraceContextPropagation.inject(requestHeaders, Map::put);
}

try (var scope = TraceContextPropagation.extractToCurrent(requestHeaders, headerGetter);
     var server = observe.trace("SendMessage", SignalKind.SERVER, attributes)) {
    try {
        // Handle the request.
        server.ok();
    } catch (RuntimeException error) {
        server.error(error);
        throw error;
    }
}
```

## Signal rules

### A2A / A2A-T

- A2A traces support `SendMessage`, `SendStreamingMessage`, `SendStreamingMessage-event`, `SendStreamingMessage-end`, and the task operations (`GetTask`, `CancelTask`, `ListTasks`, `SubscribeToTask`, and the push-notification config operations). Streaming and subscription event/end spans are children of their call span when a valid context is available.
- The A2A metrics are `gen_ai.client.operation.duration` and `gen_ai.agent.a2a.streaming.duration`; both require `operation.name`.
- A2A-T includes Task-T, Negotiation-T, Notification-T, and Authorization-T. Metrics include `task.duration`, `task.count`, `negotiation.rounds`, `negotiation.count`, `notification.count`, and two Authorization metrics (`authorization.count`, `authorization.duration`).
- `SendMessage`, `SendStreamingMessage`, and `message` use `extension.name` to select extension attributes. Task-T requires a non-blank `task.type`.

### Workflow

- `workflow` requires `workflow.id`, `workflow.type`, and `workflow.status`; `step.<name>` requires the step name, ID, and status.
- `workflow.duration` and `workflow.count` require `workflow.type` and `workflow.status`; `step.duration` and `step.count` require the step outcome `workflow.step.status` (convention `success` / `failed`) and `gen_ai.agent.name`.
- The log names are `workflow` and `step`.

### Agent

- `substep.<name>` requires `gen_ai.agent.name`, `substep.name`, and `substep.status`.
- `substep.duration` and `substep.count` require the substep outcome `substep.status` (convention `success` / `failed`) and the agent name; `gen_ai.client.inference.usage.input_tokens` / `output_tokens` require `gen_ai.operation.name`, `gen_ai.provider.name`, and `gen_ai.token.modality` (agent and model are optional dimensions).
- The log names are `agent.lcm` and `substep`; provide `agent.skills` as a non-empty string list.

Short attribute names and `gen_ai.agent.a2at.`-prefixed attribute names are both accepted; the SDK exports the OpenTelemetry name declared in YAML. A signal is rejected if the same attribute is supplied in both forms. Rejected traces, metrics, and logs are not sent to the Collector, and diagnostics do not include input values.

`SdkConfig.builder().captureA2aPayloads(false)` omits the A2A `request` and `response` span attributes and replaces structured `message` log bodies with `[REDACTED]`, after validating the original input. It defaults to `true` for compatibility. The setting does not filter other attributes, general logs, exception messages, or telemetry sent through other SDKs. Set it before startup; changing it requires a new SDK instance.

`SdkConfig.builder().redactSensitiveData(true)` redacts bearer tokens, passwords, API keys, Authorization headers, and URL user credentials in string attribute values and log bodies. It defaults to `false`. Set it before startup; changing it requires a new SDK instance.

## OTLP configuration

| Builder method | Environment variable | Default |
|---|---|---|
| `endpoint` | `OTEL_EXPORTER_OTLP_ENDPOINT` | gRPC: `http://localhost:4317`; HTTP/Protobuf: `http://localhost:4318` |
| `protocol` | `OTEL_EXPORTER_OTLP_PROTOCOL` | `grpc`; `http/protobuf` is also supported |
| `serviceName` | `OTEL_SERVICE_NAME` | `unknown_service` |
| `metricInterval` | `OTEL_METRIC_EXPORT_INTERVAL` | `60000` milliseconds |
| — | `OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION` | `explicit_bucket_histogram`; `base2_exponential_bucket_histogram` is also supported |
| `headers(Map)` / `header(name, value)` | `OTEL_EXPORTER_OTLP_HEADERS` | No request headers |
| `trustedCertificate(Path)` | `OTEL_EXPORTER_OTLP_CERTIFICATE` | System trust store |
| `clientCertificate(Path)` + `clientPrivateKey(Path)` | — | No client certificate |
| `exportTimeout(Duration)` | `OTEL_EXPORTER_OTLP_TIMEOUT` | `10000` milliseconds |
| `enabled(boolean)` | — | `true` |
| `spanBatch(BatchConfig)` | — | queue `2048`, batch `512`, delay `5s`, timeout `30s` |
| `logBatch(BatchConfig)` | — | queue `2048`, batch `512`, delay `1s`, timeout `30s` |

Histogram aggregation applies to every histogram and is fixed when the SDK starts. Exponential histograms require compatible storage and queries; see the [local storage guide](deploy/local-storage/README.md#exponential-histograms).

For HTTP/Protobuf, provide the Collector base address. The SDK appends `/v1/traces`, `/v1/metrics`, and `/v1/logs`. `https` enables TLS; an endpoint must use `https` when a trusted CA or a client certificate is configured. Request headers are shared by all three exporters. Set environment headers as `key=value,key2=value2` and percent-encode values; pass raw values through the builder. OTLP `http/json` is not currently supported.

`setEnabled(false)` disables creation of new telemetry at runtime. Existing spans can still be ended and exported. Use `setEnabled(true)` to resume recording. The SDK skips its own signal validation and OpenTelemetry API calls while disabled; objects created by the calling application before the SDK method is invoked are outside that optimization.

For mutual TLS, provide a client certificate and its paired PEM private key together:

```java
var config = SdkConfig.builder()
    .endpoint("https://collector.example:4318")
    .protocol("http/protobuf")
    .trustedCertificate(Path.of("collector-ca.pem"))
    .clientCertificate(Path.of("client-cert.pem"))
    .clientPrivateKey(Path.of("client-key.pem"))
    .build();
```

Tune trace or log buffering only when a deployment has measured queue pressure or export latency:

```java
var traceBatch = BatchConfig.builder()
    .maxQueueSize(4096)
    .maxExportBatchSize(1024)
    .scheduleDelay(Duration.ofSeconds(2))
    .exportTimeout(Duration.ofSeconds(15))
    .build();
```

## Optional integrations

Optional integrations are separate modules in the same Maven reactor and are not packaged in the core artifact:

- [`observability-sdk-a2a-java`](observability-sdk-a2a-java/) wraps A2A Java 1.2 client transports and server request handlers. It collects synchronous protocol calls and propagates W3C context. Server headers must be supplied by the host framework. The standard client streaming API has no completion callback, so it only propagates context; the overload that accepts the real transport completion stage records the full stream. Server stream spans end with the publisher; unary server spans measure handler invocation, not task completion.
- [`observability-sdk-log4j2`](observability-sdk-log4j2/) forwards events with a configured Marker. `create` validates structured signal attributes and prefers valid MDC IDs; `createGeneral` accepts ordinary MDC fields and prefers a valid current context.

## Examples and verification

The independent consumer and local storage instructions are available in both languages: [Consumer Smoke](consumer-smoke/README.md) · [中文](consumer-smoke/README.zh-CN.md); [Local Storage](deploy/local-storage/README.md) · [中文](deploy/local-storage/README.zh-CN.md).

| Location | Purpose |
|---|---|
| [`examples/`](examples/) | A2A, the four A2A-T extensions, and a cross-process Task-T example |
| [`WorkflowAgentExample`](examples/src/main/java/net/openan/observability/example/WorkflowAgentExample.java) | Workflow, step, agent substep, token usage, and lifecycle logs |
| [`examples/collector-config.yaml`](examples/collector-config.yaml) | Local gRPC / HTTP OTLP receiver configuration |
| [`examples/collector-auth-tls-config.yaml`](examples/collector-auth-tls-config.yaml) | TLS and Bearer Token receiver configuration |
| [`deploy/local-storage/`](deploy/local-storage/) | Local Collector, Prometheus/Thanos, OpenSearch/Data Prepper, and Jaeger storage stack |
| [`consumer-smoke/`](consumer-smoke/) | Independent Maven consumer application |
| [`observability-sdk/src/test/java/`](observability-sdk/src/test/java/) | YAML definitions, validation, all three signal types, OTLP configuration, and export-failure tests |

Run the full test suite:

```powershell
mvn -B -ntp -Pexamples clean verify
```

Run the four A2A-T extension examples:

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'grpc'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:4317'
$runId = 'a2at-extensions-local'
mvn -B -ntp -Pexamples -pl observability-sdk test-compile exec:java '-Dexec.classpathScope=test' '-Dexec.mainClass=net.openan.observability.example.ExtensionsExample' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
```

Run the Workflow and Agent example:

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'grpc'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:4317'
mvn -B -ntp -Pexamples -pl observability-sdk test-compile exec:java '-Dexec.classpathScope=test' '-Dexec.mainClass=net.openan.observability.example.WorkflowAgentExample' '-Dexec.args=local' '-Dexec.cleanupDaemonThreads=false'
```

The default JAR does not contain classes under `examples/`; the `examples` profile only compiles and runs those local examples.
