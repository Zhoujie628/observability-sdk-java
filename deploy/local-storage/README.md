# Local Collector and storage stack

This Compose stack stores the SDK's three signal types through an OpenTelemetry Collector:

```text
SDK → Collector
  ├─ Metrics → Prometheus OTLP receiver → Prometheus storage
  │                                        ↑
  │             Thanos Query → Thanos Sidecar (query)
  ├─ Logs    → Data Prepper → OpenSearch index a2at-logs-v2
  └─ Traces  → Jaeger 2.23 → OpenSearch indices jaeger-*
```

This is a single-machine development stack. The Thanos object store uses a local filesystem volume. Prometheus and OpenSearch security are disabled, and every published host port binds to 127.0.0.1; do not expose these endpoints to an untrusted network. For a deployment, configure authentication, TLS, backups, retention, and an appropriate object store.

## Start the stack

From the repository root, start Compose in this directory. The Docker Compose commands work in PowerShell, WSL, and Linux. The remaining command examples use PowerShell 7 (`pwsh`), including on WSL and Linux.

```powershell
cd deploy/local-storage
docker compose up -d
docker compose ps
```

| Component | Local address | Purpose |
|---|---|---|
| Collector | 127.0.0.1:14317 gRPC; 127.0.0.1:14318 HTTP/Protobuf | SDK OTLP input |
| Prometheus | http://127.0.0.1:19090 | Metric storage, PromQL, Exemplar API |
| Thanos Sidecar | Internal | Exposes Prometheus data to Thanos Query and uploads blocks to the local object store |
| Thanos Query | http://127.0.0.1:11902 | Query view backed by the Prometheus sidecar |
| Data Prepper | Internal | Receives logs and writes them to OpenSearch |
| OpenSearch | http://127.0.0.1:19200 | Log and trace storage |
| Jaeger UI | http://127.0.0.1:16686 | Trace search and detail |

Grafana, OpenSearch Dashboards, Langfuse, and the observability Portal are not included in this Compose stack. Thanos Query connects only to the Sidecar; this stack has no Store Gateway to query historical blocks from the object store.

Prometheus retains samples for one year. Prometheus, Thanos object-store, and OpenSearch data live in named Docker volumes and survive a normal Compose stop.

## Exponential histograms

The Java SDK defaults to explicit buckets. To export exponential histograms, set
`OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION=base2_exponential_bucket_histogram`
before starting the application. This stack enables native histograms in Prometheus 3.7.3.
Exponential histograms require native-histogram-aware queries and consumers; existing
`_bucket`, `_sum`, and `_count` queries do not read them. Back up existing data and
update all consumers before changing a deployment. Classic and exponential data cannot
be combined as one bucket distribution across a migration.

## Send telemetry

To run an SDK example against this Collector, configure OTLP and start the example from the repository root:

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'grpc'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:14317'
$runId = 'a2at-local-storage'
mvn -B -ntp -Pexamples -pl observability-sdk test-compile exec:java '-Dexec.classpathScope=test' '-Dexec.mainClass=net.openan.observability.example.ExtensionsExample' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
```

For the independent consumer programs and their service names, see [consumer-smoke](../../consumer-smoke/README.md).

## Query the stored signals

The queries below use data produced by ConsumerSmoke, not ExtensionsExample. From `deploy/local-storage`, run `./verify.ps1 -RunId storage-check-001` in PowerShell first; this produces the service name `sdk-consumer-storage-check-001`. Choose a unique run ID and update the service name in the examples for subsequent runs.

### Metrics

Query Prometheus or Thanos Query with PromQL:

```powershell
$promql = 'gen_ai_agent_a2at_task_count_total{service_name="sdk-consumer-storage-check-001"}'
$encoded = [uri]::EscapeDataString($promql)
Invoke-RestMethod "http://127.0.0.1:19090/api/v1/query?query=$encoded"
Invoke-RestMethod "http://127.0.0.1:11902/api/v1/query?query=$encoded"
```

The Prometheus OTLP receiver promotes the service.name resource attribute to the service_name label. Prometheus counters use the _total suffix.

### Logs

The SDK's standard LogRecord EventName is stored by Data Prepper as the OpenSearch field eventName. New documents do not need a duplicate attributes.event.name field. Older records can still contain that attribute. Search by the consumer's service name:

```powershell
$body = @{
    size = 20
    query = @{ match_phrase = @{ 'resource.attributes.service.name' = 'sdk-consumer-storage-check-001' } }
} | ConvertTo-Json -Depth 8 -Compress
Invoke-RestMethod -Method Post -ContentType 'application/json' -Body $body -Uri 'http://127.0.0.1:19200/a2at-logs-v2/_search'
```

OpenSearch is also where Jaeger stores trace spans, in indices named jaeger-*.

### Traces

Open Jaeger at http://127.0.0.1:16686 and search for service sdk-consumer-storage-check-001. Select a trace to inspect its span tree, attributes, events, and duration.

### Metric-to-trace Exemplars

The Prometheus service enables Exemplar storage with a bounded capacity of 100,000 samples. A metric recorded with the overload that accepts an ObservationSpan, or while that source span is current, can include trace_id and span_id labels when the span is sampled. The independent ConsumerSmoke example passes its span to both task metrics. Query the recent Exemplars directly from Prometheus:

```powershell
$end = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$start = $end - 300
$selector = '{service_name="sdk-consumer-storage-check-001"}'
$query = [uri]::EscapeDataString($selector)
Invoke-RestMethod "http://127.0.0.1:19090/api/v1/query_exemplars?query=$query&start=$start&end=$end"
```

Exemplars are kept in Prometheus's local bounded buffer. Jaeger provides trace search; trace data and retention are managed by its configured OpenSearch backend.

## Verify that data reached storage

The PowerShell script starts Compose, installs the core SDK unless skipped, runs ConsumerSmoke, then waits until Prometheus contains the metric and an Exemplar, OpenSearch contains a log, and Jaeger exposes the trace service and a trace. It writes verification-report-<run-id>.json in this directory and restores the previous OTLP environment variables.

```powershell
Set-Location deploy/local-storage
.\verify.ps1 -RunId 'storage-check-001'
```

Options:
- RunId: use a unique ID to identify the consumer and report; defaults to a timestamped ID.
- TimeoutSeconds: deadline for service readiness and, separately, for storage polling; default 180 seconds per phase. Image pulls and Maven builds are outside these waiting periods.
- SkipBuild: skip installing the SDK when the required artifact is already in the local Maven repository.
- Shutdown: stop the Compose services when verification finishes. Named volumes remain intact.

On Windows, the script uses Docker from PATH or the default WSL distribution. On Linux, run it with PowerShell 7+, Docker Compose, JDK 17+, and Maven available. The report file is local and ignored by Git.

## Stop and remove data

A normal stop keeps stored data:

```powershell
cd deploy/local-storage
docker compose down
```

Remove all Prometheus, Thanos, and OpenSearch data only when you intend to erase the local history:

```powershell
docker compose down -v
```

## Experimental service-level metric windows

For isolated evaluation, use `docker compose -f compose.yaml -f compose.metrics-window.yaml up -d`.
This switches the Collector to Contrib 0.139.0. The datapoint attributes `otel_start_ns`,
`otel_metric_kind`, and `otel_metric_unit` are reserved: incoming values are removed and
replaced for eligible cumulative monotonic sums, classic and exponential histograms, and gauges. Empty units are
represented as `__empty__`. This increases time-series cardinality, does not establish
delivery completeness, and has not been validated for production deployment.

The optional overlay also scrapes Collector internal telemetry and exposes Prometheus alerts for
metric export failures, queue rejections, and unavailable Collector monitoring. Inspect alerts at
`http://127.0.0.1:19090/alerts`; configure Alertmanager separately to send notifications. Export
failure counters can include retryable failures, and monitoring can miss failures between scrapes
or during restarts. A clear alert state does not establish end-to-end delivery or capture metrics
lost before SDK export; window results therefore remain incomplete without stronger evidence.

The service-level window query requires native histogram samples. Enable the SDK's exponential
histogram aggregation and Prometheus native histogram ingestion before querying histogram windows.
The query currently returns count, sum and average; histogram buckets are not aggregated.
