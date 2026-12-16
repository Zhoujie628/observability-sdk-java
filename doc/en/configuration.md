# SDK export configuration

[简体中文](../zh/配置指南.md) · [Development guide](development-guide.md) · [API reference](api-reference.md) · [Operations](operations.md)

This page configures the Java application to send traces, metrics and logs to a Collector. `examples/collector-config.yaml` configures the Collector's receivers and exporters; it is not an SDK configuration file.

## Configuration sources

For each option with an environment variable, `SdkConfig.builder().build()` selects the **explicit builder value, then the nonblank environment variable, then the SDK default**. Options are resolved independently: setting a service name in the builder does not prevent an endpoint from coming from the environment. The default protocol is gRPC and its default endpoint is `http://localhost:4317`; with `http/protobuf`, the default endpoint is `http://localhost:4318`. The default service name is `unknown_service`; give each application a recognizable name.

The SDK does not directly load application YAML, JSON or properties files, or use Java system properties in place of these environment variables. An application can read a file itself or use its framework's configuration injection and then call the builder. Calling `build()` alone does not search for a file. The packaged `observability/zh/*.yaml` files define signals, not export endpoints.

### Option 1: set values in code

```java
import net.openan.observability.ObservabilitySdk;
import net.openan.observability.SdkConfig;

var config = SdkConfig.builder()
    .serviceName("diagnosis-agent")
    .protocol("grpc")
    .endpoint("http://localhost:4317")
    .build();
try (var sdk = ObservabilitySdk.start(config)) {
    // Record signals with sdk.observe() and check flush before shutdown.
}
```

Here localhost means the application process's own network namespace. For a Collector in another container or host, use an address reachable from the application and match its receiver protocol and port.

### Option 2: use environment variables

Set variables before starting the JVM, for example in PowerShell:

```powershell
$env:OTEL_SERVICE_NAME = 'diagnosis-agent'
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'http/protobuf'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:4318'
$env:OTEL_METRIC_EXPORT_INTERVAL = '10000'
$env:OTEL_EXPORTER_OTLP_TIMEOUT = '10000'
# Start your Java application in the same environment.
```

Use `ObservabilitySdk.start(SdkConfig.builder().build())` and omit builder values that should come from the environment. Both time variables above are milliseconds; the example sets each to 10 seconds. Environment values are read at `build()` and changes do not automatically update an existing SDK. See the [API reference](api-reference.md#sdkconfig-and-sdkconfigbuilder) for all supported mappings and defaults.

### Option 3: application-managed configuration file

This example reads a Java properties file in application code; the SDK does not load it automatically:

```properties
# observability.properties
service.name=diagnosis-agent
otlp.protocol=grpc
otlp.endpoint=http://localhost:4317
```

```java
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.openan.observability.SdkConfig;

var properties = new Properties();
try (var input = Files.newInputStream(Path.of("observability.properties"))) {
    properties.load(input);
}
var config = SdkConfig.builder()
    .serviceName(properties.getProperty("service.name"))
    .protocol(properties.getProperty("otlp.protocol"))
    .endpoint(properties.getProperty("otlp.endpoint"))
    .build();
```

The application owns the path, parsing, missing-value handling, secrets and reload. This example assumes all three keys are present. Validate them first, or call each builder method only when its key has a value to preserve that setting's environment/default fallback.

## Protocol, authentication and certificates

Use an `http` or `https` Collector base endpoint without user info, query or fragment. gRPC uses the endpoint for all signals; HTTP/Protobuf appends `/v1/traces`, `/v1/metrics` and `/v1/logs`, so normally do not put one of those paths in the base endpoint. Configure the Collector's receivers and pipelines separately.

Set headers using builder `header` / `headers`, or `OTEL_EXPORTER_OTLP_HEADERS` (comma-separated `key=value` pairs with percent-encoded values). Any builder headers replace the entire environment header set rather than merging individual entries. Set a server CA through `trustedCertificate(Path)` or `OTEL_EXPORTER_OTLP_CERTIFICATE`; set the client certificate and private key together using the builder. TLS certificate settings require HTTPS. See the [API reference](api-reference.md#sdkconfig-and-sdkconfigbuilder) for formats and parameters. Keep actual credentials out of configuration committed to source control.

## Verify effective settings

After startup, `sdk.diagnosticSummary()` shows endpoint origin, protocol, service name and sources; it omits the endpoint path, headers and certificates. `sdk.runtimeStatus()` reports local state, not Collector health. Invalid settings cause `build()` to throw. Check actual delivery to the Collector and backend using [operations](operations.md).
