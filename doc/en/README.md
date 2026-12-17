# Java SDK documentation

[简体中文](../zh/README.md)

For a first integration, follow the order below. These documents describe repository source capabilities; check the actual version when using a published artifact.

1. [Development guide](development-guide.md): dependencies, startup, first trace / metric / log and shutdown.
2. [Configuration guide](configuration.md): code, environment variables or application-managed files; check Collector address, protocol and effective values.
3. [Signal catalog](signal-catalog.md): signal names, required fields, types, allowlists and units.
4. [API reference](api-reference.md): method signatures, lifecycle, cross-thread and cross-process propagation.
5. [Integration coverage](integration-coverage.md): what adapters provide, what applications must record and the boundaries of optional modules; for official instrumentation see [official A2A OpenTelemetry integration](official-a2a-integration.md).
6. [OTel mapping](otel-mapping.md): follow one example from SDK input to exported signals.
7. [Durable tasks and webhooks](durable-task-context.md): task acceptance, context persistence, callback restoration and host responsibilities.
8. [Business metrics view](business-metrics-view.md): example query and dashboard definitions; verify data sources and backend support before deployment.
9. [Operations and verification](operations.md): troubleshoot missing signals from instrumentation through exporter, Collector and backend.

Applications need the core SDK and the adapters they use. The development guide's sections on SDK source maintenance, compatibility and release rehearsal are for repository maintainers.
