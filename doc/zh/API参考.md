# OpenAN Observability SDK for Java：API 参考

[English](../en/api-reference.md) · [开发指南](开发指南.md)

本文档对应当前 `0.1.0-SNAPSHOT` API。运行环境要求为 JDK 17 及以上。

## 包与入口

核心公开 API 位于 `net.openan.observability` 包中，可选适配器使用各自的包。应用启动时创建一个 `ObservabilitySdk`，在应用退出时关闭它。下面使用代码显式配置作为示例；环境变量、默认值和应用读取配置文件的方式见[配置指南](配置指南.md)。

```java
import net.openan.observability.ObservabilitySdk;
import net.openan.observability.SdkConfig;

try (var sdk = ObservabilitySdk.start(SdkConfig.builder()
        .serviceName("diagnosis-agent")
        .endpoint("http://localhost:4317")
        .protocol("grpc")
        .build())) {
    var observe = sdk.observe();
    // 使用 observe 上报 Trace、Metric 和 Log。
}
```

## `ObservabilitySdk`

### `start(SdkConfig config)`

创建 SDK、OTLP Trace/Metrics/Logs 导出器及批处理器。`config` 不能为 `null`。

SDK 启动时设置 OpenTelemetry `service.instance.id` 资源属性，使同一 `service.name` 的多个实例可在后端区分。取值优先级：默认 `Resource` 上已有的 `service.instance.id` → `OTEL_RESOURCE_ATTRIBUTES` 环境变量中的 `service.instance.id=...`（URL 解码，保留 `+`）→ 随机 UUID。空值、解码失败或超过 200 字符的值回退为 UUID。该值在 SDK 启动时固定，`updateExporters` 不会更改。

```java
ObservabilitySdk sdk = ObservabilitySdk.start(SdkConfig.builder().build());
```

### `observe()`

返回用于采集数据的 `Observability` 实例。同一个 SDK 实例重复调用时返回同一对象。

### `flush(long timeout, TimeUnit unit)`

等待尚未导出的 Trace、Metric、Log 完成导出。全部导出成功且从上一次 `flush` 后没有导出失败时返回 `true`；超时或发生导出失败时返回 `false`。

短生命周期进程在结束前应调用该方法。

```java
if (!sdk.flush(10, TimeUnit.SECONDS)) {
    throw new IllegalStateException("OTLP export failed or timed out");
}
```

### `runtimeStatus()` 与 `signalDefinitionVersions()`

`runtimeStatus()` 返回本地 `enabled`、`closed`、`reconfiguring` 标记。关闭 SDK 后 enabled 开关仍可能为 true；这些标记不能反映 Collector 或存储健康状态。`signalDefinitionVersions()` 返回内置运行时 YAML 的版本。二者均返回不可变快照；读取期间生命周期状态可能变化。配置和导出诊断可结合 `diagnosticSummary()`、`exportFailureCounts()` 查看。

### `diagnosticSummary()`

返回 SDK 构件版本、生效的导出地址 origin、协议、服务名、指标间隔、导出超时及配置来源（`builder`、`environment` 或 `default`）。结果不包含地址路径、请求头名称和值或 TLS 材料；主机名和服务名仍可能属于敏感信息。SDK 不会自动打印此快照。导出器正在切换时可能读到切换前或切换后的配置。

源码运行或部分 shaded 构建缺少 JAR 版本元数据时，版本显示为 `unknown`。

### `exportFailureCounts()`

返回不可变的本地快照，按 `trace`、`metric` 和 `log` 分别统计累计导出失败批次。计数随 SDK 实例重建归零，不因 flush 或更新导出器归零。不包含队列丢弃、校验拒绝和未到达导出器的失败，也不能确认后端存储；三个数值可能在略有不同的时刻读取。

### `close()`

关闭 OpenTelemetry provider。推荐使用 try-with-resources；关闭后不应继续使用此 SDK。

### 运行时控制

`setEnabled(boolean)` 控制是否创建新的观测信号，`isEnabled()` 返回当前状态。关闭后，已经创建的 Span 仍可结束并导出。

`CompletableResultCode updateExporters(SdkConfig config)` 可更新三类信号的 OTLP endpoint、协议、请求头、TLS 材料和导出超时。SDK 先创建新 exporter 并 flush 当前 provider；`serviceName`、正文策略、指标间隔或批处理参数发生变化时会拒绝更新，需新建 SDK 实例。若替换前关闭 SDK，更新失败并关闭新 exporter；若替换后关闭旧 exporter 失败，更新会报告失败但不会回滚新配置，可通过 `diagnosticSummary()` 查看。

## `SdkConfig` 与 `SdkConfig.Builder`

`SdkConfig.builder()` 创建构造器。构造器中显式设置的值优先于对应环境变量。

| Builder 方法 | 环境变量 | 默认值 | 说明 |
|---|---|---|---|
| `endpoint(String)` | `OTEL_EXPORTER_OTLP_ENDPOINT` | gRPC: `http://localhost:4317`；HTTP/Protobuf: `http://localhost:4318` | Collector 基地址 |
| `protocol(String)` | `OTEL_EXPORTER_OTLP_PROTOCOL` | `grpc` | 支持 `grpc`、`http/protobuf` |
| — | `OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION` | `explicit_bucket_histogram` | 也支持 `base2_exponential_bucket_histogram`；仅通过环境变量配置，启动前设置 |
| `serviceName(String)` | `OTEL_SERVICE_NAME` | `unknown_service` | 写入 OpenTelemetry `service.name` 资源属性 |
| `metricInterval(Duration)` | `OTEL_METRIC_EXPORT_INTERVAL` | 60 秒 | 周期性指标导出间隔 |
| `headers(Map<String,String>)` | `OTEL_EXPORTER_OTLP_HEADERS` | 无 | 覆盖全部请求头 |
| `header(String,String)` | `OTEL_EXPORTER_OTLP_HEADERS` | 无 | 增加一个请求头；首次调用后 Builder 请求头优先 |
| `trustedCertificate(Path)` | `OTEL_EXPORTER_OTLP_CERTIFICATE` | 系统信任库 | PEM 或 DER 格式的 X.509 CA；只可配合 `https` |
| `clientCertificate(Path)` + `clientPrivateKey(Path)` | — | 无 | mTLS 客户端证书与配对 PEM 私钥；只可配合 `https` |
| `exportTimeout(Duration)` | `OTEL_EXPORTER_OTLP_TIMEOUT` | 10 秒 | 单个 OTLP 批次导出超时；零表示不设导出时限 |
| `enabled(boolean)` | — | `true` | 初始运行时采集状态 |
| `spanBatch(BatchConfig)` | — | 2048 / 512 / 5s / 30s | Trace 队列、批大小、延迟和处理器超时 |
| `logBatch(BatchConfig)` | — | 2048 / 512 / 1s / 30s | Log 队列、批大小、延迟和处理器超时 |

`OTEL_EXPORTER_OTLP_HEADERS` 使用逗号分隔的 `key=value` 格式；值需要进行百分号编码。使用 Builder 传入时可直接提供原始值。

HTTP/Protobuf 模式请传入 Collector 基地址，例如 `http://localhost:4318`。SDK 会分别补全 `/v1/traces`、`/v1/metrics` 和 `/v1/logs`。

```java
var config = SdkConfig.builder()
    .serviceName("workflow-engine")
    .endpoint("https://otel.example.com:4318")
    .protocol("http/protobuf")
    .header("authorization", "Bearer <token>")
    .trustedCertificate(Path.of("config/collector-ca.pem"))
    .exportTimeout(Duration.ofSeconds(15))
    .build();
```

## `Observability`

`sdk.observe()` 返回的对象提供三类信号方法。传入的属性名称可使用 YAML 中的短名称，也可使用其声明的 OpenTelemetry 全名；同一个属性不可同时使用两种名称。

校验不通过时，该条信号不会导出，SDK 会记录不含业务属性值的诊断日志。

`SignalNames.Trace`、`SignalNames.Metric`、`SignalNames.Log` 和 `SignalNames.Attribute` 提供与内置运行时定义对应的编译期字符串常量。`Trace.STEP_PREFIX` 和 `Trace.SUBSTEP_PREFIX` 需要追加非空名称。属性常量并不代表该属性适用于所有信号；允许字段、必填项、类型、单位和状态请查信号目录。Java 会在编译时内联字符串常量，切换 SDK 版本后请重新编译使用方。

### `trace`

```java
ObservationSpan trace(String name, SignalKind kind, Map<String, ?> attributes)
ObservationSpan trace(String name, SignalKind kind, Map<String, ?> attributes,
                      ObservationSpan parent)
```

创建并返回一个 Span 包装对象。第二个重载可显式指定父 Span。普通 Span 按以下顺序选择父上下文。

1. 提供有效的 `parent` 时，使用该句柄的上下文。
2. 省略 `parent` 或传入 `null` 时，读取 `Context.current()`，使用当前上下文中的 Span。
3. 没有有效父 Span 时，创建新 Trace 的根 Span。

子 Span 沿用父 Span 的 Trace ID，生成自己的 Span ID，并将 `parentSpanId` 设为父 Span 的 Span ID。相同的任务 ID 属性用于查询关联，父子关系由上下文决定。

#### 同线程自动关联

创建 Span 后调用 `makeCurrent()`，将它的上下文设为当前上下文。在返回的 `Scope` 作用范围内，同线程后续调用 `trace()` 会自动读取该上下文。

```java
Map<String, Object> attributes = Map.of("operation.name", "SendMessage");
try (var parent = observe.trace("SendMessage", SignalKind.CLIENT, attributes);
     var scope = parent.makeCurrent()) {
    try (var child = observe.trace("SendMessage", SignalKind.SERVER, attributes)) {
        // child 和 parent 共用 Trace ID，child.parentSpanId 指向 parent。
        child.ok();
    }
    parent.ok();
}
```

`trace()` 创建句柄，`makeCurrent()` 建立当前上下文。关闭 `Scope` 会恢复之前的上下文，关闭 `ObservationSpan` 会结束 Span。建议按示例使用 try-with-resources，确保两者都能关闭。

#### 跨线程与跨进程关联

线程池切换时，由调用方传递上下文，或者将父 `ObservationSpan` 传给第四个参数。显式父句柄可以省去对子线程当前上下文的依赖。

```java
try (var child = observe.trace("SendMessage", SignalKind.SERVER, attributes, parent)) {
    child.ok();
}
```

异步任务应在其操作完成后结束自己的 Span，并安排父操作的生命周期。跨进程时，发送端调用 `TraceContextPropagation.inject()` 写入 W3C 请求头，接收端调用 `extractToCurrent()` 后创建服务端 Span，详见本文 `TraceContextPropagation` 一节。

#### 流事件和流错误的父 Span

`SendStreamingMessage-event`、`SendStreamingMessage-end`、`SubscribeToTask-event` 和 `SubscribeToTask-end` 使用显式父句柄或当前上下文作为父 Span。上下文有效时，它们与调用 Span 共享 Trace ID，并显示在同一 Trace 树中；上下文无效时，则创建根 Span。

| `SignalKind` | 用途 |
|---|---|
| `INTERNAL` | Workflow、Step、Agent Substep |
| `CLIENT` | A2A 发起侧，以及流事件 |
| `SERVER` | A2A 接收侧与流事件 / 结束信号 |
| `PRODUCER` / `CONSUMER` | 枚举提供的种类；当前 YAML 定义的 Trace 不接受这两种 |

```java
Map<String, Object> attributes = Map.of(
    "workflow.id", "wf-001",
    "workflow.type", "fault-diagnosis",
    "workflow.status", "running");
try (var span = observe.trace("workflow", SignalKind.INTERNAL, attributes)) {
    // 执行业务逻辑
    span.ok();
}
```

### `metric`

```java
void metric(String id, Number value, Map<String, ?> attributes)
void metric(String id, Number value, Map<String, ?> attributes, ObservationSpan span)
```

记录一个指标样本。数值必须是有限且非负；计数器仅接受 Java 整数类型。`id` 使用 YAML 的短名称或指标 OpenTelemetry 全名。

默认方法使用当前上下文。需要在异步回调、Span 已不再是当前上下文等场景关联 Metric 与 Trace 时，传入产生该指标的 `ObservationSpan`。SDK 将该 Span 上下文传给 OTel Metrics；当 Span 被采样且后端开启 Exemplar 存储时，Histogram 与 Counter Metric 样本均可携带 Trace ID、Span ID（OTel Java 1.56.0 及以上版本的 Counter 聚合支持 Exemplar，本项目使用 1.68.0）。

```java
observe.metric("workflow.duration", 0.18, Map.of(
    "workflow.type", "fault-diagnosis",
    "workflow.status", "completed"));

// Metric 与 span 关联，供 Exemplar 查询跳转到 Trace
observe.metric("task.duration", 42, Map.of("task.type", "diagnosis"), span);
```

### `log`

```java
void log(String name, LogSeverity severity, String body, Map<String, ?> attributes)
void log(String name, LogSeverity severity, String body, Map<String, ?> attributes,
         ObservationSpan span)
void log(String name, LogSeverity severity, String body, Map<String, ?> attributes,
         Context context)
```

上报结构化日志。提供 `span` 或 `context` 时，日志关联对应上下文；未提供时使用当前上下文。

`LogSeverity` 支持 `TRACE`、`DEBUG`、`INFO`、`WARN`、`ERROR`、`FATAL`。

```java
observe.log("agent.lcm", LogSeverity.INFO, "agent online", Map.of(
    "gen_ai.agent.name", "diagnosis-agent",
    "agent.state", "online"), span);
```

### `logRecord`：通用 OpenTelemetry 日志

`logRecord(LogSeverity, String, Map)` 使用当前上下文写入通用 LogRecord。另一个重载
`logRecord(String eventName, LogSeverity severity, String body, Map attributes, Instant timestamp, Throwable exception, Context context)`
允许调用方指定事件名、时间、异常和上下文。事件名写入标准 LogRecord EventName 字段，不会复制成
`event.name` 属性。`timestamp` 为 `null` 时 SDK 使用调用时刻的 `Instant.now()` 作为 LogRecord 时间戳；传入显式 `Instant` 可保留原始事件时间。此 API 不使用 A2A-T 结构化日志名称白名单，但属性仍按通用日志规则校验；传入异常时会添加异常类型和消息。

## `ObservationSpan`

`ObservationSpan` 实现 `AutoCloseable`。建议用 try-with-resources，它会调用 `close()` 并结束 Span；`end()` 与其等效且幂等。

| 方法 | 说明 |
|---|---|
| `attributes(Map<String,?>)` | 补充该 Trace 定义允许的属性 |
| `ok()` | 将 Span 状态设为 `OK` |
| `error()` | 将 Span 状态设为 `ERROR` |
| `error(Throwable)` | 记录异常事件，并将 Span 状态设为 `ERROR` |
| `makeCurrent()` | 将该 Span 的上下文设为当前上下文，返回的 `Scope` 必须关闭 |
| `close()` / `end()` | 结束 Span，重复调用不会重复结束 |

```java
try (var span = observe.trace("substep.retrieve-alarms", SignalKind.INTERNAL, attributes);
     var scope = span.makeCurrent()) {
    try {
        callTool();
        span.ok();
    } catch (RuntimeException error) {
        span.error(error);
        throw error;
    }
}
```

## `TraceContextPropagation`

该类用于在 HTTP、消息队列等自定义载体之间传播 W3C Trace Context。

### `inject(C carrier, Setter<C> setter)`

将当前上下文写入调用方持有的载体。存在有效当前 Span 时会写入 `traceparent`。

```java
Map<String, String> headers = new HashMap<>();
try (var client = observe.trace("SendMessage", SignalKind.CLIENT, attributes);
     var scope = client.makeCurrent()) {
    TraceContextPropagation.inject(headers, Map::put);
}
```

### `extractToCurrent(C carrier, Getter<C> getter)`

从载体读取 W3C 头，并将提取到的上下文设为当前上下文。返回的 `Scope` 必须关闭，之后再创建服务端 Span。

```java
TraceContextPropagation.Getter<Map<String, String>> getter = new TraceContextPropagation.Getter<>() {
    public Iterable<String> keys(Map<String, String> carrier) { return carrier.keySet(); }
    public String get(Map<String, String> carrier, String key) { return carrier.get(key); }
};

try (var scope = TraceContextPropagation.extractToCurrent(headers, getter);
     var server = observe.trace("SendMessage", SignalKind.SERVER, attributes)) {
    server.ok();
}
```

### 异步上下文传播

`capture()` 返回当前 OpenTelemetry `Context`。异步 API 接受回调时，可使用 `wrap(Context, Runnable)`、
`wrap(Context, Callable)`、`wrapConsumer(Context, Consumer)` 或 `wrapBiConsumer(Context, BiConsumer)`；
`wrap(Executor)` 会在每次提交任务时捕获当前上下文。任务或回调返回后，这些包装器都会恢复工作线程之前的上下文。

跨进程任务需要将捕获到的上下文注入应用自有载体，并与任务标识一起持久化。存储、授权、过期清理及将载体匹配到正确任务由应用负责。SDK 不提供持久任务存储，也无法把缺少对应 W3C 上下文的 Webhook 自动关联到旧 Trace。`extract` 返回上下文但不设为当前上下文；`extractToCurrent` 返回的 `Scope` 应在入站操作结束后关闭。

## A2A Span 适配与底层访问

### `enrichA2ASpan(Span, String, Map)`

将已有 OpenTelemetry Span 按 A2A 协议属性规则补全属性（`gen_ai.agent.a2a.operation.name` 等），返回是否成功。A2A 集成模块内部使用，应用代码一般不需直接调用。

### `borrowA2ASpan(Span, String, Map)`

与 `enrichA2ASpan` 类似，但返回 `ObservationSpan` 句柄，调用方可继续操作（设置状态、结束）。返回 `null` 时表示 SDK 已禁用、Span 为 `null` 或非 recording、名称非 A2A Span 名称或属性校验失败——调用方需判空。**关闭返回的句柄不会结束底层 Span**，Span 生命周期由其持有者控制；持有者结束后通过句柄写入的属性不会导出。用于 A2A 集成模块将外部 Span 纳入 SDK 管理范围。

### `openTelemetry()`

返回 SDK 内部 `OpenTelemetry` 实例，供高级场景直接使用 OTel API（如自定义 SpanProcessor 或导出器）。

### `isEnabled()`

返回 `Observability` 当前是否启用。与 `sdk.setEnabled(boolean)` 控制的是同一个开关，适用于 `ObservabilitySdk` 句柄不在调用方作用域时的便捷查询。

### `A2AStreamCancellation.makeCurrent()` / `makeCurrent(String extension)`

`ObservabilitySdk.start()` 自动注册 `A2AStreamCancellation` 为 `SpanProcessor`。在 `try (var scope = A2AStreamCancellation.makeCurrent())` 代码块内，A2A 服务端创建的 `SendStreamingMessage-end` SERVER Span 会被标记 `a2a.stream.cancelled=true` 和 `gen_ai.agent.a2a.operation.name=SendStreamingMessage`。`makeCurrent(String extension)` 重载在扩展名为已知 A2A-T 扩展（`task-t` / `negotiation-t` / `notification-t` / `authorization-t`）时额外设置 `gen_ai.agent.a2at.extension.name`；未知扩展名静默忽略。该标记仅影响 SERVER `SendStreamingMessage-end` Span，不影响其他 Span。A2A 服务端集成在官方 cancel 方法前后调用；应用代码通常不需要直接调用。

## 可选集成模块

这些适配器是单独构建的 Maven 构件，不包含在核心 `observability-sdk` JAR 中。

根据使用的框架添加对应集成构件。下面示例使用当前源码版本；使用已发布构件时，请选择与核心 SDK 匹配的版本：

```xml
<dependency>
    <groupId>net.openan</groupId>
    <artifactId>observability-sdk-a2a-java</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

### A2A Java 客户端和服务端

`observability-sdk-a2a-java` 面向 A2A Java 1.2。`ObservedClientTransport` 包装 `ClientTransport`，为同步操作创建 CLIENT Span，记录协议请求元数据和耗时，并注入 W3C 请求头。它不会推测或采集消息正文；应用可通过可选 Hook 补充已知 A2A-T 属性并检查实际响应。

A2A Java 1.2 的标准流式方法没有完成阶段。包装器只在这些方法中传播上下文，不创建提前结束的流 Span。底层 HTTP/SSE 客户端能提供真实完成阶段时，使用接收该阶段的重载；该重载会记录 CLIENT 流 Span、事件和结束子 Span、错误状态及流式指标。传输层应在成功、失败、取消和超时时都完成该阶段，否则 Span 会保持未结束状态。

`ObservedRequestHandler.wrap` 用于包装真实服务端 `RequestHandler`。应用要提供从 `ServerCallContext` 读取实际入站请求头的函数；适配器不会猜测服务器框架把请求头放在哪里。普通 SERVER Span 的耗时仅覆盖处理方法调用，不代表 A2A Task 完成。流式 SERVER Span 从处理方法调用开始，覆盖返回的 Publisher，直到完成、错误或取消；后续每次订阅都会创建独立 Span。Publisher 从未被订阅或一直未终止时，适配器无法结束对应 Span；流式响应成功结束也不代表长周期 A2A Task 业务成功。不要重复包装已埋点的 Handler。`ObservedRequestHandler.currentServerSpan()` 可让业务代码给当前请求的 SDK Span 添加白名单内属性；该 Span 归 SDK 管理，作为借用对象使用，不要关闭。

`ObservedHttpHandler` 面向 JDK `HttpServer`，目前只支持同步 `SendMessage`，不采集流式响应和 Task 生命周期。

### A2A-T LLM Token 用量

`observability-sdk-a2at-llm` 提供 `ObservedLlmClient`。它不记录 Agent Token 指标。仅当输入和输出计数都存在且非负时，可选的 `BiConsumer<Long, Long>` 监听器才收到两者；应用负责将用量关联到相应 A2A Span 和生命周期。包装器保留原始响应，向上传播提供方异常，忽略监听器异常。A2A-T 在提供方未返回 Usage 时可能填入零，因此零值不能证明提供方确实报告了用量。现有构造参数为兼容性保留。

### Log4j2 桥接

`observability-sdk-log4j2` 提供 `OpenanObservabilityLog4j2Appender.create(...)`。将它注册到 Log4j2，并指定 Marker 和有效的结构化日志名；不带该 Marker 的日志会被忽略。Appender 将普通 MDC 内容复制为属性，并映射 Log4j2 日志级别。它会从属性中移除 MDC `traceId`、`spanId`；`create` 保留 MDC 优先的关联方式。`createGeneral(...)` 使用通用日志规则，并优先使用有效的当前 OTel 上下文。

## 信号名称速查

运行时从打包进 SDK 的 `src/main/resources/observability/zh/` YAML 加载允许属性、必填属性、类型和指标维度；英文 YAML 文件仅供参考。

| 分类 | Trace | Metric | Log |
|---|---|---|---|
| A2A / A2A-T | `SendMessage`、`SendStreamingMessage`、`SendStreamingMessage-event`、`SendStreamingMessage-end`、`GetTask`、`CancelTask`、`ListTasks`、`SubscribeToTask`、推送通知配置操作 | A2A 两项指标、Task-T / Negotiation-T / Notification-T / Authorization-T 七项指标 | `message` |
| Workflow | `workflow`、`step.<name>` | `workflow.duration`、`workflow.count`、`step.duration`、`step.count` | `workflow`、`step` |
| Agent | `substep.<name>` | `substep.duration`、`substep.count`、`gen_ai.client.inference.usage.input_tokens` / `output_tokens` | `agent.lcm`、`substep` |

详见 [开发指南](开发指南.md) 与 [信号目录](信号目录.md)。
