# OpenAN Observability SDK for Java: Development Guide
 · [Documentation index](README.md) · [Configuration guide](configuration.md)
[简体中文](../zh/开发指南.md) · [API Reference](api-reference.md)

This guide explains how to integrate the Java SDK, configure a Collector, record the three signal categories, and maintain the signal definitions packaged with the SDK.

## 1. Prerequisites and dependency

- JDK 17 or later;
- Maven;
- a reachable OpenTelemetry Collector;
- for SDK development, run `mvn -B -ntp install` at the repository root before consuming the local artifact. Check Maven Central for the exact released artifact and version before using it; source on `main` and SNAPSHOT versions do not imply publication.

```xml
<dependency>
  <groupId>net.openan</groupId>
  <artifactId>observability-sdk</artifactId>
  <version>1.0.0-SNAPSHOT</version>
</dependency>
```

## 2. Initialization and lifecycle

Create one `ObservabilitySdk` per process in the usual case. The example uses explicit builder settings; see the [configuration guide](configuration.md) for environment variables, defaults and application-managed files. Builder values override corresponding environment variables. Flush and close the SDK before a service stops, a command-line program exits, or a test completes.

```java
try (var sdk = ObservabilitySdk.start(SdkConfig.builder()
        .serviceName("diagnosis-agent")
        .endpoint("http://localhost:4317")
        .protocol("grpc")
        .build())) {
    var observe = sdk.observe();
    // Record application signals.
    if (!sdk.flush(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("OTLP export failed or timed out");
    }
}
```

A `false` result from `flush` means that the wait timed out or an export failure was observed since the last call. Handle it in application shutdown, batch jobs, and integration tests.

Use `sdk.setEnabled(false)` to stop creation of new signals at runtime and `sdk.setEnabled(true)` to resume it. A span created before the switch can still be ended and exported.

## 3. Recording the three signal categories

### Check signal names and attribute allowlists first

The examples below use names and attributes from the [runtime YAML](../../observability-sdk/src/main/resources/observability/zh/) and [signal catalog](signal-catalog.md); applications supply values at the actual business event. Structured `trace`, `metric` and `log` require defined signal names and attributes allowed for **that specific signal**, with the required types and fields. Use either an attribute short name or its YAML-declared OTel name, not both aliases together. `step.<name>` and `substep.<name>` follow YAML name patterns with an application-supplied step suffix. `logRecord` is a general log API and follows general-log rules rather than the structured log allowlist.

For Task-T, an extended `SendMessage` span uses `extension.name` and requires `task.type`; the `message` log uses the extension's log allowlist. The `task.duration` metric has its own dimensions: it requires `task.type` and does not accept the span's `extension.name` as a dimension. Unknown signal names, disallowed attributes, missing required fields or wrong types reject the structured signal and produce a local diagnostic. A rejected `trace` returns a safely closable no-op handle, not an actual span. See [operations](operations.md).

### 3.1 A2A / A2A-T

An application can manually create A2A protocol spans with the SDK, use the SDK A2A wrappers, or let official A2A OpenTelemetry instrumentation create them and enrich the existing spans. For the official integration, see [official A2A OpenTelemetry integration](official-a2a-integration.md); do not create another entry span for the same call. The example below shows manual creation. Use `extension.name` to select the A2A-T extension allowlist; a structured `message` log requires it.

| `extension.name` | Example attributes |
|---|---|
| `task-t` | `task.type`, `task.object`, `task.status` (terminal state) |
| `negotiation-t` | `negotiation.id`, `negotiation.round`, `negotiation.result`, `negotiation.performative` |
| `notification-t` | `notification.topic`, `push.notification.url`, `notification.result` (terminal state) |
| `authorization-t` | `authorization.stage`, `authorization.policy.operation.type`, `authorization.result` (terminal state) |

Task-T spans, logs, `task.duration`, and `task.count` all require a non-blank `task.type`.

```java
var task = Map.of("extension.name", "task-t", "task.type", "diagnosis");
try (var span = observe.trace("SendMessage", SignalKind.CLIENT, task)) {
    observe.log("message", LogSeverity.INFO,
        "diagnosis completed", task, span);
    observe.metric("task.duration", 42, Map.of("task.type", "diagnosis"));
    observe.metric("task.count", 1, Map.of("task.type", "diagnosis"));
    span.attributes(Map.of("task.status", "completed"));
    span.ok();
}
```

When message handling ends, write the terminal state to the Span with `span.attributes`: `task.status` for Task-T (`completed` / `failed` / `cancelled`), `notification.result` for Notification-T (`sent` / `failed`), and `authorization.result` for Authorization-T (`allowed` / `denied` / `error`); the values are the same as in metric dimensions. Whether a business view can query these outcomes depends on the application writing terminal states and on backend query support.

### 3.2 Workflow

The workflow trace name is `workflow` and requires `workflow.id`, `workflow.type`, and `workflow.status`. A step trace uses `step.<step-name>` and requires the step name, ID, and status.

```java
var workflow = Map.of(
    "workflow.id", "wf-001",
    "workflow.type", "fault-diagnosis",
    "workflow.status", "running");
try (var workflowSpan = observe.trace("workflow", SignalKind.INTERNAL, workflow);
     var workflowScope = workflowSpan.makeCurrent()) {
    var step = Map.of(
        "workflow.step.name", "retrieve-alarms",
        "workflow.step.id", "step-1",
        "workflow.step.status", "running");
    try (var stepSpan = observe.trace("step.retrieve-alarms", SignalKind.INTERNAL, step)) {
        observe.metric("step.duration", 0.075, Map.of(
            "workflow.step.status", "success",
            "gen_ai.agent.name", "diagnosis-agent"));
        stepSpan.attributes(Map.of("workflow.step.status", "success"));
        stepSpan.ok();
    }
    observe.metric("workflow.duration", 0.18, Map.of(
        "workflow.type", "fault-diagnosis", "workflow.status", "completed",
        "workflow.automated", true));
    workflowSpan.attributes(Map.of("workflow.status", "completed"));
    workflowSpan.ok();
}
```

`workflow.duration` and `workflow.count` require `workflow.type` and `workflow.status`; `step.duration` and `step.count` require the step outcome `workflow.step.status` (convention `success` / `failed`) and `gen_ai.agent.name`. On the step Trace / Log the status is a runtime state (`active` / `running`) while the step runs; at the end, update it to the same terminal state `success` / `failed` with `stepSpan.attributes` (likewise for substeps, writing `substep.status`). A Span whose terminal state was never updated keeps its runtime value, and the business view can only fall back to the Span status (error) to determine the outcome. The optional boolean attribute `workflow.automated` (`true` means no human intervention) is accepted by `workflow.duration`, `workflow.count`, and the `workflow` Trace / Log, and drives the automation rate; a run without it counts as not automated. Step and substep Trace / Log may carry the optional boolean attributes `workflow.step.automated` / `substep.automated` (`false` means the step required or triggered human intervention, e.g. on-site dispatch); they only explain in the trace why a run has `workflow.automated=false`, are not metric dimensions, and do not feed the automation rate.

### 3.3 Agent

An agent substep trace uses `substep.<substep-name>` and requires the agent name, substep name, and substep status. `agent.skills` is a list of strings. A substep that decides human intervention is needed can carry `substep.automated=false` (see 3.2).

Only record token metrics when the model provider reports usage. The numeric value below is illustrative; it is not inferred by the SDK. Keep A2A-T model usage separate from Agent token metrics; A2A-T may fill missing usage with zeroes.

```java
var substep = Map.of(
    "gen_ai.agent.name", "diagnosis-agent",
    "substep.name", "retrieve-alarms",
    "substep.status", "running");
try (var span = observe.trace("substep.retrieve-alarms", SignalKind.INTERNAL, substep)) {
    observe.metric("substep.duration", 0.05, Map.of(
        "substep.status", "success", "gen_ai.agent.name", "diagnosis-agent"));
    observe.metric("gen_ai.client.inference.usage.input_tokens", 120, Map.of(
        "gen_ai.operation.name", "chat",
        "gen_ai.provider.name", "openai",
        "gen_ai.token.modality", "text",
        "gen_ai.agent.name", "diagnosis-agent",
        "gen_ai.request.model", "model-1"));
    observe.log("agent.lcm", LogSeverity.INFO, "agent online", Map.of(
        "gen_ai.agent.name", "diagnosis-agent",
        "agent.skills", List.of("alarm-search"),
        "agent.state", "online"), span);
    span.attributes(Map.of("substep.status", "success"));
    span.ok();
}
```

### 3.4 Lower-change integrations

The core API is explicit. For the official A2A OTel integration see [official A2A OpenTelemetry integration](official-a2a-integration.md). The `ObservedClientTransport` / `ObservedRequestHandler` approach below is a separate choice in which OpenAN wrappers create the spans. Separate adapters can collect supported A2A and Log4j2 signals with fewer call-site changes, but the application still has to install the adapter and connect it to the real transport or logger. These modules are part of the root multi-module reactor; the default root build compiles and tests them, but they are not packaged into the core JAR.

Build the core and both adapters from the repository root:

```powershell
mvn -B -ntp install
```

Add `observability-sdk-a2a-java` as a dependency in the consumer application. The version must match the core SDK;
the current source version is `1.0.0-SNAPSHOT`. The adapter is connected at the transport/handler boundary:

```java
ClientTransport observedClient = new ObservedClientTransport(realClientTransport, sdk.observe());
RequestHandler observedServer = ObservedRequestHandler.wrap(
        realRequestHandler, sdk.observe(), this::headersFromServerCallContext);
```

`headersFromServerCallContext` must return the actual inbound W3C headers from the framework. Register these wrapped
objects in place of the original transport and handler. Avoid adding another instrumentation layer for the same
request, or it will create duplicate spans.

For an A2A Java 1.2 client, wrap the actual `ClientTransport` with `ObservedClientTransport`. Unary operations create
CLIENT spans, add protocol metadata, inject W3C headers, and record duration. The standard client streaming methods do
not expose a completion stage: they pass context through but do not create a partial stream span. If the HTTP/SSE client
exposes a real completion stage, use the overload that accepts it to record the stream span, event/end children, errors,
and duration metrics. The transport must complete that stage on success, failure, cancellation, and timeout; otherwise
the span stays open.

For an A2A server, wrap the actual `RequestHandler` with `ObservedRequestHandler.wrap`. Supply a header extractor that
reads the incoming headers from the real `ServerCallContext`; the SDK cannot infer a server framework's header storage.
Unary SERVER spans measure handler invocation, not the full Task lifetime. Streaming SERVER spans cover each subscribed
publisher through completion, error, or cancellation. A later subscription has its own span. Use the optional hooks to
add known, allowlisted A2A-T and response attributes. Do not wrap a handler that already creates the same server spans.
If the returned publisher is never subscribed or never terminates, the adapter cannot end its span. A successful stream
completion does not mean the long-running A2A task succeeded.
When code inside the handler needs to enrich the active span, `ObservedRequestHandler.currentServerSpan()` returns the
SDK-owned handle; treat it as borrowed and do not close it.

The A2A module also offers `ObservedHttpHandler` for JDK `HttpServer`, limited to synchronous `SendMessage`. It does not
observe streaming responses or task completion. `observability-sdk-log4j2` forwards only logs with a configured
Marker. See the [API Reference](api-reference.md) for the adapter boundaries and methods.

Use `observe.log` for a structured signal name defined by the YAML allowlist. Use `observe.logRecord` for a general
OpenTelemetry LogRecord; its optional event name is written to the standard EventName field, not to an `event.name`
attribute.

When debugging a rejected signal, set both the `net.openan.observability.Observability` and `net.openan.observability.ObservationSpan` JUL logger levels and their handlers to `FINE`. The SDK logs the caller class and line plus a schema-known attribute when available; unknown names, values and log bodies are omitted. Integrations may appear as the caller. Disable `FINE` after diagnosis; class names and locations can reveal application structure.

## 4. Cross-process trace context and errors

Use `TraceContextPropagation.inject` at the caller to write the current W3C `traceparent`, and `extractToCurrent` at the receiver before creating its server span.

```java
try (var client = observe.trace("SendMessage", SignalKind.CLIENT, attributes);
     var scope = client.makeCurrent()) {
    TraceContextPropagation.inject(headers, Map::put);
}

try (var scope = TraceContextPropagation.extractToCurrent(headers, headerGetter);
     var server = observe.trace("SendMessage", SignalKind.SERVER, attributes)) {
    try {
        handleRequest();
        server.ok();
    } catch (RuntimeException error) {
        server.error(error);
        throw error;
    }
}
```

`error(Throwable)` records the exception and sets span status to error. `error()` updates the status only.

For asynchronous work in one process, `TraceContextPropagation.capture()` captures the current context.
`wrap(Context, Runnable/Callable)` and the callback wrappers make it current while the work runs;
`wrap(Executor)` captures context when each task is submitted. Across a process boundary, inject the captured context
into a carrier and persist it with the application's task ID. The application must restore the matching carrier when a
callback or Webhook arrives and must enforce task authorization and expiry. The SDK does not provide durable task
storage or infer a missing context.

See [durable tasks and webhooks](durable-task-context.md) for a complete host-side save and restore flow and its boundaries.

## 5. Collector configuration

`examples/collector-config.yaml` exposes the following OTLP receivers:

| Protocol | Address |
|---|---|
| gRPC | `0.0.0.0:4317` |
| HTTP/Protobuf | `0.0.0.0:4318` |

For a local check:

```powershell
otelcol --config=examples/collector-config.yaml
```

This configuration sends all three signals to the Collector debug exporter. In a deployment, replace the exporter in each pipeline with the required storage or forwarding target. `examples/collector-auth-tls-config.yaml` shows a TLS and Bearer Token receiver.

See the [API Reference](api-reference.md#sdkconfig-and-sdkconfigbuilder) for endpoint, request-header, trusted-CA, client-certificate, batch, and export-timeout settings. The SDK supports OTLP gRPC and HTTP/Protobuf; HTTP/JSON is not exposed.

## 6. Signal definitions and validation

Three definitions under `observability-sdk/src/main/resources/observability/zh/` are packaged in the JAR and loaded by the SDK. The files under `observability-sdk/src/main/resources/observability/en/` are English reference copies; changing them alone does not change runtime validation:

| File | Coverage |
|---|---|
| `observability-sdk/src/main/resources/observability/zh/a2at.yaml` | A2A and four A2A-T extensions |
| `observability-sdk/src/main/resources/observability/zh/workflow.yaml` | Workflow and step |
| `observability-sdk/src/main/resources/observability/zh/agent.yaml` | Agent, substep, and token usage |

Each YAML file declares its `version`, attribute types and OpenTelemetry names, trace/log allowlists and required attributes, and metric types and dimensions. At runtime, the SDK:

1. finds the trace, metric, or log definition by signal name;
2. validates attribute names against that signal's allowlist, then validates required attributes and types;
3. selects the A2A-T message trace/log allowlist from `extension.name`;
4. validates metric dimensions, required dimensions, and numeric type.

Other than `extension.name`, the SDK does not restrict business attribute values to enumerations. Attribute names, types, signal membership, and requiredness remain validated.

### Updating definitions

Change the relevant YAML file and increment its `version`. Update at the same time:

1. unit tests covering the new name, attribute, and rejection cases;
2. a runnable example;
3. the relevant tables or examples in both language versions of these docs;
4. the release section in `CHANGELOG.md`.

YAML is currently packaged inside the JAR. A definition change requires a new SDK build and release; an already running application does not reload it.

## 7. Compatibility and versioning

- Versions use semantic versioning. A patch version is for compatible fixes, a minor version for compatible capabilities, and a major version for breaking public API changes.
- Public classes, methods, enum values, and builder methods in `net.openan.observability` are public API. `net.openan.observability.internal` is outside the compatibility commitment.
- After `1.0.0` is published, use its Maven Central artifact as the binary and source compatibility baseline. Check later changes with:

```powershell
mvn -B -ntp -Papi-compatibility '-Dapi.baseline.version=1.0.0' verify
```

- Before removing or replacing a public API, mark it `@Deprecated` in a minor release, describe the replacement, and retain it through at least the next major version.
- Adding a YAML attribute, signal, or optional dimension is normally compatible. Removing or tightening an existing name, type, required attribute, allowlist, or metric dimension is a breaking change.

## 8. Quality checks and release rehearsal

`mvn verify` runs the dependency upper-bound check, basic source-hygiene checks, unit tests, and source/Javadoc artifact generation. The hygiene check rejects tabs, missing final newlines, and redundant imports without reformatting the existing codebase.

The repository also contains a manually dispatched **Release verification** workflow. It validates the requested semantic version, required Central and GPG secrets, creates signed artifacts, and verifies their signatures. It creates and checks a local Central bundle with uploads disabled; it does not create a tag or publish a release. The tag-triggered release workflow publishes the core `observability-sdk` and both adapter modules from the root reactor.

For local release preparation without a signing key, run:

```powershell
mvn -B -ntp -Pexamples -Drevision=1.0.0 clean verify
mvn -B -ntp -DskipTests -Drevision=1.0.0 verify org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom
```

The generated SBOM files are `target/bom.json` and `target/bom.xml`. The CI workflow also runs an independent Maven consumer against a Collector and checks that the Collector output contains the expected trace, metric, and log signals.

## 9. Tests and examples

Run all tests and compile the examples from the repository root:

```powershell
mvn -B -ntp -Pexamples clean verify
```

Run the workflow and agent example:

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'grpc'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:4317'
mvn -B -ntp -Pexamples -pl observability-sdk test-compile exec:java '-Dexec.classpathScope=test' '-Dexec.mainClass=net.openan.observability.example.WorkflowAgentExample' '-Dexec.args=local' '-Dexec.cleanupDaemonThreads=false'
```

Run the independent Maven consumer check:

```powershell
mvn -B -ntp -DskipTests install
Push-Location consumer-smoke
mvn -B -ntp package exec:java '-Dexec.mainClass=net.openan.observability.consumer.ConsumerSmoke' '-Dexec.args=local' '-Dexec.cleanupDaemonThreads=false'
Pop-Location
```

More A2A, A2A-T extension, and cross-process examples are under `examples/src/main/java/net/openan/observability/example/`.


Duration metrics use seconds. On upgrade, callers must divide millisecond values by 1000.

The SDK registers fixed histogram bucket boundaries (seconds) for all 7 duration histograms by default: `0.001, 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 30.0, 60.0, 120.0, 300.0, 600.0, 1800.0, 3600.0`, covering `task.duration`, `authorization.duration`, `workflow.duration`, `step.duration`, `substep.duration`, and the two A2A duration metrics (`gen_ai.client.operation.duration` and `gen_ai.agent.a2a.streaming.duration`). Set the environment variable `OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION=base2_exponential_bucket_histogram` to switch to adaptive exponential bucket aggregation instead of fixed boundaries.

## 10. Operations and version differences

See [operational troubleshooting](operations.md) for export, metric, context and adapter checks, including A2A-T token usage.
