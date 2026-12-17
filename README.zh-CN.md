# OpenAN Observability SDK for Java

[English](README.md) | 简体中文

面向 OpenAN 应用的 Java 观测 SDK。应用在 A2A-T 协作、Workflow 编排和 Agent 执行处调用统一 API；SDK 将 Trace、Metric、Log 转换为 OpenTelemetry 数据并通过 OTLP 发送到 OpenTelemetry Collector。

异步任务可用 `TraceContextPropagation.capture()` 和 `wrap(context, task)` 传播当前上下文，也可包装 Executor，在任务提交时捕获上下文。跨进程或长周期任务需要由应用把 W3C 请求头与任务标识一起保存、传递和恢复；SDK 不负责任务存储、Webhook 身份认证或业务任务匹配。Webhook 没有对应上下文时，SDK 无法自动把它接回早先的 Trace。

对于长周期任务，`TaskTraceContext.capture(Context.current())` 返回可选的有效载体。把 `headers()` 与任务一起保存，并在恢复同一个已认证任务后用 `TaskTraceContext.fromHeaders(storedHeaders)` 恢复；载体只包含 W3C `traceparent` 和（存在时的）`tracestate`，不序列化 baggage 或凭据。宿主应对这两个字段应用访问控制与保留策略，因为厂商的 tracestate 可能包含敏感信息。无效或缺失的载体返回空，不会继承无关的工作线程上下文。该 API 不提供存储、过期、任务授权、重放、流程恢复或恰好一次投递；这些仍由任务框架负责。

结构化信号和通用日志被拒绝时，SDK 会输出固定原因码，不包含调用方提供的信号名、属性值、正文或异常消息。`logRecord` 是通用 OpenTelemetry 日志接口，属性按通用日志规则处理，不使用结构化信号白名单。异常事件包含异常类型和消息；`ObservationSpan.error` 不导出堆栈。记录的内容可能包含敏感信息，调用方应避免传入此类信息。

Trace 和 Log 的批处理队列位于内存中。导出重试、`flush()` 或 Collector 下游的持久队列不能保证 Collector 不可达期间或应用重启后的数据送达；SDK 目前没有本地持久队列或重放。

```text
业务代码 ──> Observability SDK ──> OpenTelemetry SDK ──OTLP──> Collector
                │
                ├── A2A / A2A-T
                ├── Workflow
                └── Agent / Substep
```

## 支持范围

| 分类 | Trace | Metric | Log | 定义文件 |
|---|---|---|---|---|
| A2A / A2A-T | A2A 消息、任务和流式调用；四种 A2A-T 扩展 | 2 项 A2A 指标、7 项 A2A-T 指标 | `message` | [`a2at.yaml`](observability-sdk/src/main/resources/observability/zh/a2at.yaml) |
| Workflow | `workflow`、`step.<name>` | `workflow.duration`、`workflow.count`、`step.duration`、`step.count` | Workflow 与 Step 事件 | [`workflow.yaml`](observability-sdk/src/main/resources/observability/zh/workflow.yaml) |
| Agent | `substep.<name>` | `substep.duration`、`substep.count`、`gen_ai.client.inference.usage.input_tokens` / `output_tokens` | Agent 生命周期与 Substep 事件 | [`agent.yaml`](observability-sdk/src/main/resources/observability/zh/agent.yaml) |

三份 YAML 均包含版本、属性类型、信号名称、指标维度和必填属性。调整标准时修改对应 YAML 并递增 `version`；SDK 在导出前按信号名称和属性白名单校验输入。

运行时加载 `observability-sdk/src/main/resources/observability/zh/` 下的定义；`observability/en/` 下的英文文件仅供参考。修改信号时要同步更新运行时定义和英文参考文件，并递增 `version`。

其中 `extension.name` 是 A2A-T 的分支字段：值为 `task-t`、`negotiation-t`、`notification-t` 或 `authorization-t` 时，分别使用该扩展定义的 Span 和 Log 属性白名单。其他属性只校验名称、类型、信号适用范围和必填性，不校验业务取值。

白名单内的结构化日志使用 `observe.log`。通用 OpenTelemetry 日志使用 `observe.logRecord`；传入的可选事件名写入标准 EventName 字段，不会重复写入为 `event.name` 属性。

`sdk.exportFailureCounts()` 返回本地的不可变快照，分别统计 Trace、Metric 和 Log 的导出失败批次。计数跨 flush 和导出器更新保留，SDK 实例重建后归零；不包含队列丢弃、被拒绝输入和未到达导出器的失败，也不能证明后端已存储数据。


## 版本和构建范围

以下是本仓库源码 POM 的依赖组合，用于从源码构建；它们不是对所有版本组合的兼容性承诺。

| 模块 | 源码版本 | 直接依赖 / 构建条件 |
|---|---|---|
| 核心 SDK | `1.0.0-SNAPSHOT` | JDK 17+、OpenTelemetry 1.68.0 |
| A2A Java 适配器 | `1.0.0-SNAPSHOT` | 同版本核心、A2A Java `1.2.0.Final` |
| Log4j2 适配器 | `1.0.0-SNAPSHOT` | 同版本核心；应用提供 Log4j2 Core，源码 POM 使用 `2.25.3` |

本次提交准备 26-winter `1.0.0` 发布。根 POM（`observability-sdk-parent`，packaging `pom`）聚合三个模块：核心 `observability-sdk`、`observability-sdk-a2a-java` 和 `observability-sdk-log4j2`。推送 `v1.0.0` 标签会运行发布流程，发布这三个模块。截至 2026-12-17，Maven Central 核心元数据为 `0.0.1-rc.1`，适配器坐标返回 404；发布状态可能变化，请在消费前核对仓库。源码 revision `1.0.0-SNAPSHOT` 是开发坐标，不是更新的正式版本。

在仓库根目录执行 `mvn -B -ntp clean verify` 或 `install`，即可在一个 reactor 中构建并测试核心与两个适配器。`consumer-smoke` 仍是独立 Maven 应用，用于消费已安装的核心构件。模块或消费方构建成功只证明依赖可编译和其测试通过；实际 Collector、框架运行及下游存储仍需分别验证。

各框架的自动采集范围、接入位置和成本记录方法见 [框架接入与覆盖](doc/zh/框架接入与覆盖.md)。

具体输入、OTel 字段、单位及关联示例见 [OTel 映射说明](doc/zh/OTel映射说明.md)。

## 快速开始

需要 JDK 17+、Maven 和可用的 OpenTelemetry Collector。

1. 在仓库根目录启动本地 Collector：

```powershell
otelcol --config=examples/collector-config.yaml
```

2. 构建并安装 SDK：

```powershell
mvn -B -ntp clean install
```

3. 在接入应用的 `pom.xml` 中引入依赖：

```xml
<dependency>
    <groupId>net.openan</groupId>
    <artifactId>observability-sdk</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

`mvn -B -ntp clean install` 构建当前源码版本 `1.0.0-SNAPSHOT`；使用已发布的 `1.0.0` 构件时，请把依赖版本改为 `1.0.0`。`examples/collector-config.yaml` 同时接收 Trace、Metric 和 Log，并输出到 Collector 日志，适合本地检查数据结构。生产环境只需将三个 pipeline 的 exporter 替换为实际存储或转发目标。

## 接入方式

应用启动时创建一个 `ObservabilitySdk`；业务代码通过 `observe()` 获得 API。显式 `SdkConfig` 值优先于环境变量。

```java
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import net.openan.observability.LogSeverity;
import net.openan.observability.ObservabilitySdk;
import net.openan.observability.SdkConfig;
import net.openan.observability.SignalKind;
import net.openan.observability.SignalNames;

try (var sdk = ObservabilitySdk.start(SdkConfig.builder()
        .serviceName("diagnosis-agent")
        .endpoint("http://localhost:4317")
        .protocol("grpc")
        .metricInterval(Duration.ofSeconds(10))
        .build())) {
    var observe = sdk.observe();

    // A2A-T：Task-T 消息、日志和指标。
    var task = Map.of("extension.name", "task-t", "task.type", "diagnosis");
    try (var span = observe.trace("SendMessage", SignalKind.CLIENT, task)) {
        observe.log("message", LogSeverity.INFO,
            "diagnosis completed", task, span);
        observe.metric("task.duration", 42_000, Map.of("task.type", "diagnosis"));
        observe.metric("task.count", 1, Map.of("task.type", "diagnosis"));
        span.ok();
    }

    // Workflow：工作流 Trace 与指标。
    var workflow = Map.of(
        "workflow.id", "wf-001",
        "workflow.type", "fault-diagnosis",
        "workflow.status", "running");
    try (var span = observe.trace(SignalNames.Trace.WORKFLOW, SignalKind.INTERNAL, workflow)) {
        observe.metric(SignalNames.Metric.WORKFLOW_DURATION, 42, Map.of(
            "workflow.type", "fault-diagnosis",
            "workflow.status", "completed"));
        span.attributes(Map.of("workflow.status", "completed"));
        span.ok();
    }

    // Agent：子步骤 Trace、Token 用量和生命周期日志。
    var substep = Map.of(
        "gen_ai.agent.name", "diagnosis-agent",
        "substep.name", "retrieve-alarms",
        "substep.status", "active");
    try (var span = observe.trace("substep.retrieve-alarms", SignalKind.INTERNAL, substep)) {
        // 示例值仅用于演示；实际业务应记录模型响应中返回的 Token 用量。
        observe.metric("gen_ai.client.inference.usage.input_tokens", 120, Map.of(
            "gen_ai.operation.name", "chat",
            "gen_ai.provider.name", "openai",
            "gen_ai.token.modality", "text",
            "gen_ai.agent.name", "diagnosis-agent",
            "gen_ai.request.model", "model-1"));
        observe.log("agent.lcm", LogSeverity.INFO, "agent online", Map.of(
            "gen_ai.agent.name", "diagnosis-agent",
            "agent.state", "online"), span);
        span.ok();
    }

    if (!sdk.flush(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("OTLP flush failed or timed out");
    }
}
```

调用 `span.error()` 记录失败；`span.makeCurrent()` 可在当前线程建立上下文，使用结束后关闭返回的 `Scope`。跨线程或关联日志时，传入对应的 `ObservationSpan`。应用停止前关闭 `ObservabilitySdk`；短进程在结束 Span 后调用 `flush()`。

### 跨进程 Trace Context 与异常

使用 `TraceContextPropagation` 向出站载体写入当前 W3C `traceparent`，并在创建服务端 Span 前从入站载体提取上下文。`error(Throwable)` 会记录异常并将 Span 标记为失败。

```java
try (var client = observe.trace("SendMessage", SignalKind.CLIENT, attributes);
     var scope = client.makeCurrent()) {
    TraceContextPropagation.inject(requestHeaders, Map::put);
}

try (var scope = TraceContextPropagation.extractToCurrent(requestHeaders, headerGetter);
     var server = observe.trace("SendMessage", SignalKind.SERVER, attributes)) {
    try {
        // 处理请求。
        server.ok();
    } catch (RuntimeException error) {
        server.error(error);
        throw error;
    }
}
```

## 信号规则

### A2A / A2A-T

- A2A Trace 支持 `SendMessage`、`SendStreamingMessage`、`SendStreamingMessage-event`、`SendStreamingMessage-end` 与各任务操作（`GetTask`、`CancelTask`、`ListTasks`、`SubscribeToTask` 及推送通知配置操作）；有有效上下文时，流式和订阅的事件 / 结束 Span 是对应调用 Span 的子 Span。
- A2A 指标为 `gen_ai.client.operation.duration` 与 `gen_ai.agent.a2a.streaming.duration`，均要求 `operation.name`。
- A2A-T 包含 Task-T、Negotiation-T、Notification-T、Authorization-T 四种扩展，以及 `task.duration`、`task.count`、`negotiation.rounds`、`negotiation.count`、`notification.count` 和两项 Authorization 指标（`authorization.count`、`authorization.duration`）。
- `SendMessage`、`SendStreamingMessage` 和 `message` 使用 `extension.name` 选择对应扩展属性。Task-T 的 `task.type` 必填且不能为空。

### Workflow

- `workflow` 要求 `workflow.id`、`workflow.type`、`workflow.status`；`step.<name>` 要求步骤名称、步骤 ID 和状态。
- `workflow.duration`、`workflow.count` 要求 `workflow.type` 与 `workflow.status`；`step.duration`、`step.count` 要求步骤终态 `workflow.step.status`（约定 `success` / `failed`）与 `gen_ai.agent.name`。
- Log 名称为 `workflow` 和 `step`。

### Agent

- `substep.<name>` 要求 `gen_ai.agent.name`、`substep.name` 和 `substep.status`。
- `substep.duration`、`substep.count` 要求子步骤终态 `substep.status`（约定 `success` / `failed`）与 Agent 名称；`gen_ai.client.inference.usage.input_tokens` / `output_tokens` 要求 GenAI 操作、提供方与 Token 模态（Agent、模型为可选维度）。
- Log 名称为 `agent.lcm` 和 `substep`；`agent.skills` 传非空字符串列表。

短属性名和带 `gen_ai.agent.a2at.` 前缀的属性名都可传入，SDK 导出时使用 YAML 中的 OTel 名称。同一属性同时使用短名和全名时，该条信号会被拒绝。非法 Trace、Metric 或 Log 不会发送到 Collector，并会输出不带输入值的诊断日志。

`SdkConfig.builder().captureA2aPayloads(false)` 会在校验原始输入后省略 A2A Span 的 `request`、`response` 属性，并将结构化 `message` 日志正文替换为 `[REDACTED]`。为兼容现有使用，默认值为 `true`。该设置不处理其他属性、通用日志、异常消息或其他 SDK 产生的数据。请在启动前配置；更改时需新建 SDK 实例。

`SdkConfig.builder().redactSensitiveData(true)` 对字符串属性值和日志正文执行脱敏：遮蔽 bearer token、密码、API key、Authorization 头与 URL 中的用户凭据。默认值为 `false`。请在启动前配置；更改时需新建 SDK 实例。

## OTLP 配置

| Builder 方法 | 环境变量 | 默认值 |
|---|---|---|
| `endpoint` | `OTEL_EXPORTER_OTLP_ENDPOINT` | gRPC：`http://localhost:4317`；HTTP/Protobuf：`http://localhost:4318` |
| `protocol` | `OTEL_EXPORTER_OTLP_PROTOCOL` | `grpc`；也支持 `http/protobuf` |
| `serviceName` | `OTEL_SERVICE_NAME` | `unknown_service` |
| `metricInterval` | `OTEL_METRIC_EXPORT_INTERVAL` | `60000` 毫秒 |
| `headers(Map)` / `header(name, value)` | `OTEL_EXPORTER_OTLP_HEADERS` | 不添加请求头 |
| `trustedCertificate(Path)` | `OTEL_EXPORTER_OTLP_CERTIFICATE` | 系统默认信任库 |
| `clientCertificate(Path)` + `clientPrivateKey(Path)` | — | 不配置客户端证书 |
| `exportTimeout(Duration)` | `OTEL_EXPORTER_OTLP_TIMEOUT` | `10000` 毫秒 |
| `enabled(boolean)` | — | `true` |
| `spanBatch(BatchConfig)` | — | 队列 `2048`、批大小 `512`、延迟 `5s`、超时 `30s` |
| `logBatch(BatchConfig)` | — | 队列 `2048`、批大小 `512`、延迟 `1s`、超时 `30s` |

HTTP/Protobuf 填写 Collector 基地址，SDK 自动追加 `/v1/traces`、`/v1/metrics` 和 `/v1/logs`。`https` 启用 TLS；指定受信 CA 或客户端证书时 endpoint 必须使用 `https`。认证头由三类 exporter 共用。环境变量中的头按 `key=value,key2=value2` 填写，值使用百分号编码；Builder 中直接传原始值。当前不支持 OTLP `http/json`。

调用 `setEnabled(false)` 会停止创建新的观测信号，调用 `setEnabled(true)` 恢复；开关前已创建的 Span 仍可结束并导出。关闭时 SDK 会跳过自身的字段校验和 OpenTelemetry API 调用，应用在调用 SDK 前自行创建的对象不在此范围内。

## 可选集成

可选集成模块位于同一个 Maven reactor 中，使用独立 POM，不会被核心 `observability-sdk` 自动打包或启用：

- [`observability-sdk-a2a-java/`](observability-sdk-a2a-java/) 为 A2A Java 1.2 客户端 Transport 与服务端 RequestHandler 提供包装器。客户端自动采集同步操作、协议元数据和耗时，并注入 W3C 上下文；服务端包装器从应用提供的入站请求头提取上下文。A2A Java 1.2 的标准客户端流式接口没有完成回调，因此该接口只传播上下文，不创建不完整的流 Span；要采集客户端流，需要使用带真实完成阶段的重载。服务端流 Span 覆盖到 Publisher 终止，普通服务端 Span 只测量处理方法调用时间，不代表 A2A Task 已完成。
- [`observability-sdk-log4j2/`](observability-sdk-log4j2/) 仅转发带指定 Marker 的日志。`create` 按结构化信号白名单校验 MDC；`createGeneral` 使用通用日志规则接收普通 MDC 字段，并优先使用当前 Trace 上下文。

本地存储栈和独立消费者均提供双语说明：[Consumer Smoke](consumer-smoke/README.md) · [Consumer Smoke 中文版](consumer-smoke/README.zh-CN.md)；[Local Storage](deploy/local-storage/README.md) · [本地存储中文版](deploy/local-storage/README.zh-CN.md)。

## 示例与验证

| 位置 | 用途 |
|---|---|
| [`examples/`](examples/) | A2A、四种 A2A-T 扩展及跨进程 Task-T 示例 |
| [`WorkflowAgentExample`](examples/src/main/java/net/openan/observability/example/WorkflowAgentExample.java) | Workflow、Step、Agent 子步骤、Token 用量和生命周期日志 |
| [`examples/collector-config.yaml`](examples/collector-config.yaml) | 本地 gRPC / HTTP OTLP 接收配置 |
| [`examples/collector-auth-tls-config.yaml`](examples/collector-auth-tls-config.yaml) | TLS 与 Bearer Token 接收配置 |
| [`deploy/local-storage/`](deploy/local-storage/) | 本地 Collector、Prometheus/Thanos、OpenSearch/Data Prepper 与 Jaeger 存储栈 |
| [`consumer-smoke/`](consumer-smoke/) | 独立 Maven 消费应用 |
| [`observability-sdk/src/test/java/`](observability-sdk/src/test/java/) | YAML 定义、字段校验、三类信号转换、OTLP 配置与导出失败测试 |

运行完整测试：

```powershell
mvn -B -ntp -Pexamples clean verify
```

运行四种 A2A-T 扩展示例：

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'grpc'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:4317'
$runId = 'a2at-extensions-local'
mvn -B -ntp -Pexamples -pl observability-sdk test-compile exec:java '-Dexec.classpathScope=test' '-Dexec.mainClass=net.openan.observability.example.ExtensionsExample' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
```

运行 Workflow 与 Agent 示例：

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'grpc'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:4317'
mvn -B -ntp -Pexamples -pl observability-sdk test-compile exec:java '-Dexec.classpathScope=test' '-Dexec.mainClass=net.openan.observability.example.WorkflowAgentExample' '-Dexec.args=local' '-Dexec.cleanupDaemonThreads=false'
```

默认 JAR 不包含 `examples/` 中的类；`examples` profile 仅用于编译和运行这些本地样例。
