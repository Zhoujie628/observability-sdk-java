# Java SDK integration coverage

[简体中文](../zh/框架接入与覆盖.md) · [Development guide](development-guide.md) · [Signal catalog](signal-catalog.md)

This describes the SDK and its optional modules; it does not guarantee availability in a published Maven artifact. See the [README](../../README.md#versions-and-build-scope) for source versions. Counts are the **minimum integration locations per independent object or configuration**, not changed lines or a cost guarantee; application fields, async context and deduplication can require additional work.

| Component | Minimum integration | Automatic collection | Application responsibilities and limits |
|---|---|---|---|
| A2A Java 1.2 client | Wrap each `ClientTransport` creation or injection point | CLIENT span, available protocol IDs, operation duration and W3C headers for unary calls | Supply business fields and response hooks; only wrapped calls are observed; prevent duplicate instrumentation |
| A2A client streams | In addition, provide actual completion for each stream call | Overload with completion records stream, event, end and duration | Ordinary API propagates context only; complete the stage on success, failure, cancellation and timeout |
| A2A Java 1.2 server | Wrap each `RequestHandler` and supply real inbound-header extraction | SERVER spans and available IDs; Publisher events, completion, error and cancellation | Unary span measures handler call; propagate context to async executors; unsubscribed or unterminated streams cannot be ended automatically |
| JDK `HttpServer` | Wrap each supported `SendMessage` handler | Synchronous SERVER span and inbound W3C context | No streams, async task completion or HTTP status; avoid duplicate RequestHandler instrumentation |
| A2A-T `LLMClient` | Wrap each client and supply actual provider, operation and modality | An optional listener receives complete, non-negative input and output usage from successful `structured()` responses | No Agent token metrics or LLM span; the application associates usage with the appropriate A2A span and lifecycle; zero returned for absent provider usage cannot be distinguished from a real zero |
| Log4j2 | Register an Appender per target logger configuration and choose Marker and event name | Matching logs, level and context; general mode also preserves timestamp and accepts ordinary MDC | `create` validates structured signals and retains MDC-first correlation; `createGeneral` uses general-log rules and prefers current context; applications control sensitive data |
| Workflow / custom agent | Integrate the core API into the application or its execution framework | Conversion and validation of supplied Workflow, Step, Agent and Substep signals | This repository does not automatically detect all frameworks; verify any integration and field sources for the deployed version |

See [A2A](../../observability-sdk-a2a-java/README.md), [LLM](../../observability-sdk-a2at-llm/README.md) and [Log4j2](../../observability-sdk-log4j2/README.md) for exact APIs and stream boundaries. General logs use general-log rules rather than the structured business-signal allowlist.

## Choose and verify an integration

Check the actual A2A and adapter versions, then locate transport, handler and LLMClient construction. Where official A2A instrumentation already exists, use the SDK's existing-span enrichment entry points to add business attributes; the original instrumentation still creates and ends the span. When using the wrappers in the table, inject the wrapped object into the actual call path. Choose one span-creating integration for each entry point. For a known request, compare client and server trace IDs, span kinds, business attributes and signal counts; also exercise completion, failure and cancellation for streams.

## Complaint demo validation (2026-12-08)

An isolated copy of `observability-center` commit `83563e4` used the core, A2A and LLM adapters built as `0.1.0-userstudy-SNAPSHOT` from SDK branch commit `5efe818`. Workflow Engine came from the local `0.1.0-collection-SNAPSHOT` JAR (SHA-256 `7fc6e3a3d4f16b83ba9960c88cb190b1df12fc761bbd71ddad2a30a63a33de3c`; its source commit was not established). A2A Java was `1.2.0.Final`; Collector `0.139.0` used only a debug exporter.

The demo source has one client transport wrapping location, one server RequestHandler wrapping location and one LLMClient wrapping location. The server also wraps two executors and supplies business attributes, response and client stream completion hooks. Four roles reuse these source locations. These are static location counts, not changed-line counts, person-hours or a cost guarantee for another application.

| Scenario | Business verification | Collector trace verification |
|---|---|---|
| Success | Four roles, six history steps, report `otelFlush=true` | 66 spans, 9 A2A CLIENT/SERVER pairs, 4 stream events and 1 end on each side, webhook log associated with the push span |
| Authorization denied | Four roles, five history steps, report `otelFlush=true` | 46 spans including 6 errors, 7 A2A CLIENT/SERVER pairs, 2 stream events and 1 end per side, webhook association passed |

Role logs for these two runs did not match SDK rejection or exporter failure messages. Collector debug output contained workflow duration/count, A2A duration and input/output token metrics; tokens came from the demo's static simulated LLM. The demo's `verify_collector_a2a_trace.py` checked trace structure and `verify-multiprocess.ps1` checked business results. Raw reports and debug logs remain in the execution machine's temporary directory, not the source repository.

The test used real local A2A HTTP and four JVMs, but simulated agents, network data and LLM. It does not verify real LLM usage, durable backend storage, production load, task recovery after restart or compatibility with other versions. Person-hours for adoption in a clean business application were not measured; runtime duration is not adoption time.

## Historical demo change-size reference

These figures come from per-file `git show --numstat` in `observability-center`. The commits include replacement of previous instrumentation, callback business logic and tests; they are not pure SDK integration costs for other applications and cannot establish person-hours.

| Commit and purpose | Scope | Lines added / deleted |
|---|---|---|
| `3b4f87a` A2A client and model collection | Whole commit, 11 files including scripts, documentation, POM and code | 184 / 201 |
| `3b4f87a` `SocketA2AJavaClientRuntime.java` | Replaces existing call instrumentation, including stream and response logic | 79 / 159 |
| `3b4f87a` `TaskTCodec.java` | Model client construction and injection | 5 / 11 |
| `fc5b0f8` server and callbacks | Whole commit, 12 files including callback business logic and tests | 242 / 27 |
| `fc5b0f8` `HttpMockAgentServer.java` | RequestHandler wrapping and context integration | 25 / 4 |
| `c2d9165` async context and task isolation | Whole commit, 3 files including tests | 16 / 6 |

For example, run `git show --numstat 3b4f87a -- complaint-observability-demo` in that repository. These mixed-purpose line counts describe the historical demo changes, not a universal minimum; use the steps below to measure an actual target application.

## Measure integration cost in a real application

1. Record application and dependency versions, object construction/injection sites, changed files and lines, and configuration entries.
2. Separate automatically collected, application-supplied and unavailable fields; check disabling and duplicate signals from existing instrumentation.
3. Exercise real success, failure, async and applicable stream paths; inspect signal counts, fields, units, status, trace IDs and parent relationships at the Collector.
4. Compare application execution records with telemetry, check local rejection logs, and record integration time and limitations using distinct run IDs.

Repository adapter tests cover A2A unary, streams and context, and LLM missing, partial and zero usage. The independent consumer emits synthetic data and is not evidence that a real A2A, Workflow or LLM integration has been completed.
