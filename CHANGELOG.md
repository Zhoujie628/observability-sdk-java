# Changelog

## 1.0.0 — 2026-12-17

Compared with 0.0.1-rc.1.

### Added

- A2A/A2A-T, Workflow, and Agent Trace, Metric, and Log APIs, with versioned signal definitions in
  `a2at.yaml`, `workflow.yaml`, and `agent.yaml`.
- OTLP gRPC and HTTP/Protobuf export, request headers, trusted CA certificates, export timeout, and
  flush failure reporting.
- Cross-thread and durable task trace context: `TraceContextPropagation` capture/wrap helpers,
  `TaskTraceContext` carriers, and server span propagation for asynchronous callbacks.
- A2A Java adapter wrappers for official client transports and server request handlers, including
  synchronous requests, streaming subscriptions, borrowed server spans, and response enrichment.
- Log4j2 bridges for structured signals and general application logs.
- Compile-time signal and attribute name constants through `SignalNames`.
- Local diagnostics and lifecycle controls: `runtimeStatus()`, `signalDefinitionVersions()`,
  `diagnosticSummary()`, `exportFailureCounts()`, `updateExporters()`, the runtime enable switch,
  packaged SDK version reporting, rejected-observation counts, and opt-in validation diagnostics.
- Opt-in A2A payload suppression (`captureA2aPayloads(false)`), opt-in sensitive-data redaction
  (`redactSensitiveData(true)`), exponential histogram aggregation, and distinct
  `service.instance.id` values per SDK instance.
- Local examples for A2A/A2A-T and Workflow/Agent signals, an independent Maven consumer smoke
  application, and a local Collector/storage stack.

### Changed

- Duration metrics are standardized to seconds; callers upgrading from millisecond values must
  divide them by 1000. Default histogram bucket boundaries are documented in the development guide.
- Renamed `authorization.preauthorize.count` to `authorization.count` and
  `authorization.preauthorize.duration` to `authorization.duration`, added the required
  `authorization.stage` dimension to both, and removed `authorization.execute.count`. The previous
  names are rejected.
- `logRecord` event names use the standard OpenTelemetry EventName field instead of an `event.name`
  attribute; SDK log records receive timestamps.
- Aligned `agent.state`, A2A span names, and example status values with the signal catalog; allow
  `extension.name` on linked A2A spans.
- A2A-T usage is excluded from agent token metrics; zero token usage returned by a model is
  recorded instead of being dropped.

### Fixed

- Replacing exporters after SDK shutdown no longer replaces the closed instance's configuration.
- A2A streaming task states, cancellation behavior, and server span context propagation were
  corrected.
- Log event names and timestamps are preserved through export.

### Release checks

- CI builds all three modules in one reactor, runs the test suite, installs artifacts locally, and
  runs the independent consumer through an OTLP Collector.
- The `Release verification` workflow runs `deploy` with uploads disabled
  (`central.skipUpload=true`), verifies signatures for the parent POM and all modules, and checks
  the local Central bundle entries and adapter core-dependency versions. It does not create a tag
  or publish a release.
- The `Release to Maven Central` workflow remains tag-gated and is the only workflow that uploads
  or publishes artifacts. The root POM aggregates the core and both adapters, and the workflow
  publishes all three modules in the reactor.

### Known limits

- Signal YAML files are bundled in the SDK JAR. Updating a definition requires a new SDK build.
- Sampling, retry, and batch queue settings use OpenTelemetry SDK defaults.
- Before v1.0.0 is published, Maven Central has no adapter coordinates; the tag workflow
  publishes them together with the core artifact.
