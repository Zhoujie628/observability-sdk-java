# SDK Consumer Smoke App

This standalone Maven application consumes the locally installed core artifact, net.openan:observability-sdk. It is useful for checking dependency packaging and delivery of Trace, Metric, and Log data to an OTLP Collector.

The consumer programs generate deterministic, synthetic telemetry. They call the SDK directly and do not start A2A agents, make A2A network requests, or call a real LLM. Use them to inspect schemas, sample values, parent-child relationships, and storage queries; their fixed timings and outcomes are not production measurements. The A2A adapter APIs are documented in the [SDK API Reference](../doc/en/api-reference.md).

## Programs

| Main class | service.name | Signals and scenario |
|---|---|---|
| ConsumerSmoke | sdk-consumer-<runId> | One Task-T SendMessage CLIENT span, linked message log, and task.duration / task.count metrics. |
| ConsumerAllSignals | sdk-consumer-all-<runId> | Three workflow-rooted scenarios that emit the configured signal families: A2A/A2A-T, workflow/step, agent/substep, logs, and metrics. Calls and stream events are represented by SDK spans; no remote service is contacted. |
| ConsumerComplaintHandling | ig1504d-complaint-<runId> | The seven-step IG1504D complaint storyline. Intake, recognition, and localization contain substep spans without A2A calls. Root-cause location emits paired CLIENT/SERVER spans to West-GD and East-GD; restoration emits a pair to West-GD. The remaining steps have no A2A call. |

The complaint example uses fixed sample durations and a successful outcome. It is a signal-shape example, not a workflow engine or a live complaint-processing agent.

## Run

Requirements: JDK 17+, Maven, and a reachable OTLP Collector. From the repository root, install the core SDK into the local Maven repository:

```powershell
mvn -B -ntp install
```

Then run a consumer from this directory. These examples use the local storage stack's HTTP/Protobuf receiver; change the endpoint to your Collector when needed.

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'http/protobuf'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:14318'
$runId = 'consumer-local-001'
mvn -B -ntp package exec:java '-Dexec.mainClass=net.openan.observability.consumer.ConsumerSmoke' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
```

Choose another main class to run the other scenarios:

```powershell
mvn -B -ntp package exec:java '-Dexec.mainClass=net.openan.observability.consumer.ConsumerAllSignals' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
mvn -B -ntp package exec:java '-Dexec.mainClass=net.openan.observability.consumer.ConsumerComplaintHandling' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
```

Each program flushes telemetry before exit. A failed flush exits with an error. The program name determines service.name; the run ID is included in that name so you can filter runs. Use unique run IDs when comparing data.

## Inspect the data

With the local storage stack running, open Jaeger at http://127.0.0.1:16686 and search for the program's service.name. Query metrics in Prometheus at http://127.0.0.1:19090, and logs in OpenSearch index a2at-logs-v2 at http://127.0.0.1:19200.

The [local storage guide](../deploy/local-storage/README.md) includes concrete queries, Exemplar behavior, data retention, and the end-to-end storage verification command. The [Chinese guide](README.zh-CN.md) describes the scenario boundaries in Chinese.

The smoke application also checks that the consumed SDK JAR exposes its package version; source or shaded builds may legitimately report `unknown` and require a different packaging check.
