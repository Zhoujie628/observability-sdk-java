# Integrating the official A2A OpenTelemetry modules

[简体中文](../zh/官方A2A可观测接入.md) · [Development guide](development-guide.md) · [Integration coverage](integration-coverage.md) · [API reference](api-reference.md)

This guide is for A2A Java applications that want official OpenTelemetry instrumentation to create protocol spans while the OpenAN SDK records and exports business signals. The SDK also provides manual `observe.trace(...)` and A2A wrappers that create spans. Choose the span creator for each protocol entry point to avoid duplicate entry spans for the same call.

## Integration choices

| Approach | Protocol span owner | Application responsibilities |
|---|---|---|
| Manual `observe.trace` | Application creates and closes the SDK span | Correct lifecycle, kind, status, context and business attributes |
| `ObservedClientTransport` / `ObservedRequestHandler` | OpenAN A2A wrappers | Inject wrapped objects, supply host header extraction and business attributes; see streaming boundaries in the [development guide](development-guide.md) |
| Official A2A OTel + OpenAN enrichers | Official transport / handler decorators | Compose official instrumentation and enrichers, supply real business attributes and context, and handle streaming lifecycle as needed |

In the third approach `A2AClientSpanEnricher` / `A2AServerSpanEnricher` **do not create or end spans or record metrics**. They enrich the active official span with fields supplied by the application's callback. Signals written directly by the official instrumentation do not necessarily go through OpenAN structured allowlists; attributes supplied through OpenAN enrichers must follow the relevant span's [signal definition](signal-catalog.md). Applications or frameworks still record Workflow, Agent, A2A-T business metrics and logs at the real events.

## Dependencies and versions

Applications need the core `net.openan:observability-sdk`, optional `net.openan:observability-sdk-a2a-java`, and the official `org.a2aproject.sdk:a2a-java-sdk-opentelemetry-client` / `a2a-java-sdk-opentelemetry-server` modules matching the application's A2A Java version. Use compatible OpenAN core and adapter versions and verify artifact availability in the Maven repository; source existence does not establish publication. To build from source, run `mvn -B -ntp install` at the SDK root, then `mvn -B -ntp -f observability-sdk-a2a-java/pom.xml install`.

The SDK adapter source POM compiles against A2A Java `1.2.0.Final`; the observability-center demo resolves official `1.5.1.Final` using dependency management. These are distinct dependency combinations, not a general compatibility guarantee. Check the resolved Maven dependency tree and run real integration tests for the target combination. See the demo's [POM](https://github.com/project-openan/observability-center/blob/1e46168/complaint-observability-demo/pom.xml) and [sdk-lock.json](https://github.com/project-openan/observability-center/blob/1e46168/complaint-observability-demo/sdk-lock.json).

## Client composition

This shows the wrapper order; the application supplies `realTransport`, `sdk` and the illustrative `extractAttributes` method and must implement extraction for its real request types:

```java
import net.openan.observability.a2a.A2AClientSpanEnricher;
import org.a2aproject.sdk.client.transport.spi.ClientTransport;
import org.a2aproject.sdk.extras.opentelemetry.client.OpenTelemetryClientTransport;

ClientTransport enriched = A2AClientSpanEnricher.wrap(
    realTransport, sdk.observe(),
    (operation, request) -> extractAttributes(operation, request));
ClientTransport observed = new OpenTelemetryClientTransport(
    enriched,
    sdk.observe().openTelemetry().getTracer("a2a-java"),
    sdk.observe().openTelemetry().getMeter("a2a-java"));
// Inject observed into the A2A client actually used by the application.
```

The invocation order is `official OTel transport → OpenAN enricher → actual transport`. The official outer layer creates and activates the span before the inner enricher reads `Span.current()`. Reversing the layers may leave the enricher without the target span. The attribute callback must be side-effect free and extract real fields rather than hard-coding an extension; provide the real `task.type` for a `task-t` message. An optional synchronous response callback can add known response attributes through a borrowed handle; callback and enrichment failures do not replace the business call result. Later stream callbacks need their own context and lifecycle handling.

See the [demo client implementation](https://github.com/project-openan/observability-center/blob/1e46168/complaint-observability-demo/src/main/java/net/openan/demo/complaint/SocketA2AJavaClientRuntime.java).

## Server composition and context

First pass the actual `RequestHandler` to `A2AServerSpanEnricher.wrap(handler, observe, attributes)`, then pass the result to the official `OpenTelemetryRequestHandlerDecorator`. Register the official decorated handler at the real request entry point; the callback extracts actual request fields. The official decorator creates and owns the SERVER span, and the enricher uses its current context. Do not add a separate `observe.trace` entry span for the same operation. The [demo server implementation](https://github.com/project-openan/observability-center/blob/1e46168/complaint-observability-demo/src/main/java/net/openan/demo/complaint/HttpMockAgentServer.java) shows its concrete composition.

This composition is illustrative; the application supplies `realHandler`, `sdk`, `extractAttributes` and its request entry point:

```java
import net.openan.observability.a2a.A2AServerSpanEnricher;
import org.a2aproject.sdk.server.requesthandlers.RequestHandler;
import org.a2aproject.sdk.extras.opentelemetry.server.OpenTelemetryRequestHandlerDecorator;

RequestHandler enriched = A2AServerSpanEnricher.wrap(
    realHandler, sdk.observe(),
    (operation, request) -> extractAttributes(operation, request));
RequestHandler observed = new OpenTelemetryRequestHandlerDecorator(
    enriched,
    sdk.observe().openTelemetry().getTracer("a2a-java"),
    sdk.observe().openTelemetry().getMeter("a2a-java")) { };
// Invoke observed at the request entry point after restoring the inbound context.
```

`sdk.setEnabled(false)` controls OpenAN recording and enrichment; it **does not automatically disable** external official decorators. Applications must choose whether to invoke those decorators if they need coordinated enablement. The demo selects its handler using `observe.isEnabled()`.

Extract W3C headers from the actual inbound HTTP request and make the extracted context current before invoking the official handler; the extraction point depends on the HTTP framework. Capture and propagate context across asynchronous executors and callbacks. Without valid inbound context, a shared client/server trace cannot be assumed. See `TraceContextPropagation` in the [API reference](api-reference.md#tracecontextpropagation) and [durable tasks](durable-task-context.md).

The enrichers handle the `SendMessage` and `SendStreamingMessage` entry points; the server enricher does not observe later stream events. Actual coverage depends on the official decorator, host framework and versions. The demo's `OfficialServerStream` separately handles stream events, completion, errors, cancellation, timeout and related metrics. That is demo code: do not assume the SDK enricher or official module alone provides identical behavior. Stream completion does not prove a durable task succeeded.

## Enrich an existing span directly

When the official decorator is not at these wrapper points, an application can enrich the correct still-recording span:

```java
boolean enriched = sdk.observe().enrichA2ASpan(
    io.opentelemetry.api.trace.Span.current(),
    "SendMessage",
    Map.of("extension.name", "task-t", "task.type", actualTaskType));
```

The application obtains `actualTaskType` from the business request. `false` means enrichment did not complete, for example when the SDK is disabled, the span is not recording, the name is invalid or input validation fails. `true` does not prove every input field was written; inspect exported attributes. `borrowA2ASpan(...)` returns a nullable borrowed handle; closing it does not end the underlying span, whose creator owns its lifecycle. See the [API reference](api-reference.md#enricha2aspanspan-string-map).

## Verify the integration

1. Inspect the actual transport / handler and resolved dependencies. Check that the official decorator surrounds the enricher and no other instrumentation creates the same entry span.
2. Run one unary call with a unique run ID. At the Collector or backend check entry span kinds, trace IDs, parent relationships and actual A2A-T attributes on both sides.
3. Check protocol metrics, business metrics and logs separately. Inspect metric source, instrumentation scope and dimensions before combining same-named streaming metrics.
4. Exercise streaming completion, failure, cancellation and async work when applicable; inspect events, termination and Span Links / parentage at the Collector and backend. See [operations](operations.md).

The observability-center simulated local demo uses official A2A `1.5.1.Final` with OpenAN enrichers and has been checked across four local JVMs and storage. This does not establish compatibility for other versions or production environments; consult its verification documentation for specific assertions and limitations.
