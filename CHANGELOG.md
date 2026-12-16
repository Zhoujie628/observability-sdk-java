# Changelog

## 0.1.0 — planned

### Included

- SDK package version in local configuration diagnostics when JAR metadata is available.

- Compile-time signal and attribute names checked against the bundled runtime definitions.

- Local lifecycle status and bundled signal definition version snapshots.

- Optional A2A payload suppression for request/response span attributes and structured message log bodies.

- Optional Log4j2 general-log bridge for ordinary MDC, while preserving the existing structured bridge.

- Local export failure counts by signal, a configuration diagnostic summary, and opt-in validation debug details.

- A2A/A2A-T, Workflow, and Agent Trace, Metric, and Log APIs.
- Versioned signal definitions in `a2at.yaml`, `workflow.yaml`, and `agent.yaml`.
- OTLP gRPC and HTTP/Protobuf export, request headers, trusted CA certificates, export timeout, and flush failure reporting.
- W3C Trace Context injection and extraction helpers for transport integrations.
- Local examples for A2A/A2A-T and Workflow/Agent signals, plus an independent Maven consumer smoke application.

### Changed

- Renamed `authorization.preauthorize.count` to `authorization.count` and `authorization.preauthorize.duration` to `authorization.duration`, added the required `authorization.stage` dimension to both, and removed `authorization.execute.count`. The previous names are rejected.

### Release checks

- CI builds the SDK, runs the test suite, installs the artifact locally, and runs the independent consumer through an OTLP Collector.
- The `Release verification` workflow creates and verifies signed Maven artifacts without calling `deploy`.
- The `Release to Maven Central` workflow remains tag-gated and is the only workflow that calls `deploy`.

### Known limits

- Signal YAML files are bundled in the SDK JAR. Updating a definition requires a new SDK build.
- Sampling, retry, and batch queue settings use OpenTelemetry SDK defaults.
