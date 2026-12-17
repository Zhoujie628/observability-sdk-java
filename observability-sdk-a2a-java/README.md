# A2A Java client integration

This optional module decorates the A2A Java 1.2 `ClientTransport`. Synchronous operations produce a client span and `gen_ai.client.operation.duration`, inject W3C trace context into a copy of the outbound headers, and retain the original result or exception. It extracts protocol identifiers from supported request objects; it does not guess A2A-T business attributes or capture request/response bodies by default. An optional attribute provider can supply known, SDK-defined A2A-T attributes. An optional response observer runs within the client span for application-specific logging or response attributes.

```java
ClientTransport observed = new ObservedClientTransport(transport, sdk.observe());
EventKind result = observed.sendMessage(params, callContext);
```

The A2A Java 1.2 `ClientTransport` stream methods expose events and errors but no stream completion callback. Consequently the interface's ordinary streaming methods delegate without recording a misleading partial stream span. Use the overload taking a `CompletionStage<Void>` when the underlying HTTP/SSE client supplies the real completion signal:

```java
ObservedClientTransport observed = new ObservedClientTransport(transport, sdk.observe());
CompletableFuture<Void> streamClosed = new CompletableFuture<>();
// The HTTP/SSE completion callback completes streamClosed; transport failure,
// cancellation, and caller timeout must complete it exceptionally.
observed.sendMessageStreaming(params, onEvent, onError, callContext, streamClosed);
```

The overload records a client stream span, an event child span per received event, an end child span, and both operation and streaming durations. The span remains open until the completion stage finishes or a stream error is received. Task subscription has the equivalent overload. Ensure the stage is always completed; otherwise the stream span cannot be ended. Event handlers run with the event span current. Do not combine this integration with another client transport tracer for the same call unless duplicate spans are intended.

This adapter is a module in the root Maven reactor. From the repository root, run `mvn -B -ntp -pl observability-sdk-a2a-java -am clean verify` to build the core and adapter together, or run `mvn -B -ntp clean verify` in this directory after installing the reactor.

## Synchronous HTTP+JSON server handler

`ObservedHttpHandler` wraps a JDK `HttpServer` handler for the A2A `SendMessage` endpoint. It extracts W3C headers from the incoming request using a root context, starts a SERVER span for the handler invocation and makes it current for synchronous work. The wrapper does not read or record request bodies or authentication headers. An exception marks the span as failed without exporting its message; a normal return leaves status unset because HTTP handler completion does not establish task success.

```java
server.createContext("/message:send", new ObservedHttpHandler(handler, sdk.observe(), "SendMessage"));
```

This integration covers only synchronous `SendMessage` handlers that finish handling the HTTP response before returning. It does not instrument the A2A Java `RequestHandler` automatically, asynchronous work that outlives the handler, streaming responses, task completion, or response status codes. Capture and propagate context explicitly when scheduling work. Do not combine this wrapper with another SERVER span for the same operation. Applications using another HTTP framework need a separate adapter.

## A2A Java RequestHandler

`ObservedRequestHandler.wrap(handler, observe, headerExtractor)` decorates the A2A Java 1.2 `RequestHandler`. Its synchronous protocol methods create SERVER spans with available request identifiers. The extractor reads the incoming W3C headers from the host's `ServerCallContext`; the A2A interface does not itself specify where HTTP headers are stored. When no extractor is supplied, the host's current context is used. When an extractor supplies no headers, an independent root is used rather than inheriting an unrelated worker context.

Hosts that already create protocol spans can use `currentServerSpan()` inside the instrumented request or a context-wrapped worker to enrich the existing span rather than creating a duplicate. This is a borrowed handle: the adapter owns its lifecycle, so host code must not close it. Optional attribute and response hooks add only values the host actually has; hooks are responsible for excluding sensitive content.

Unary spans measure handler invocation and do not imply the long-running task is complete. For `onMessageSendStream` and `onSubscribeToTask`, the server span starts at handler invocation so tasks submitted to a context-wrapped executor can inherit it. Event and end children are emitted by the response publisher; completion, error and cancellation end the span. If the returned publisher is never subscribed or terminated, the first span cannot be ended by the adapter. A successful stream completion does not imply business task success. Authorization checks pass through without instrumentation. Use a context-wrapped executor for async work and do not combine this adapter with another SERVER tracer for the same A2A call. This adapter does not read message bodies or credentials unless the host explicitly supplies them through an enrichment hook.
