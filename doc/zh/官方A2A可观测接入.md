# 使用 A2A 官方 OpenTelemetry 模块

[English](../en/official-a2a-integration.md) · [开发指南](开发指南.md) · [框架接入与覆盖](框架接入与覆盖.md) · [API 参考](API参考.md)

本文面向已使用 A2A Java、希望由官方 OpenTelemetry 模块创建协议 Span，并使用 OpenAN SDK 记录和导出业务信号的应用。SDK 还支持手工 `observe.trace(...)` 和自行创建 Span 的 A2A 包装器；接入前请先选定每个协议入口由谁创建 Span，避免同一调用产生重复入口 Span。

## 三种接入方式

| 方式 | 谁创建 / 结束协议 Span | 应用负责 |
|---|---|---|
| 手工 `observe.trace` | 应用通过 OpenAN SDK 创建并关闭 | 正确位置、Span Kind、状态、上下文与业务属性 |
| `ObservedClientTransport` / `ObservedRequestHandler` | OpenAN A2A 包装器 | 将包装后的对象接入调用链、提供框架请求头提取及所需业务属性；流式边界见[开发指南](开发指南.md) |
| 官方 A2A OTel + OpenAN 增强器 | 官方 transport / handler 装饰器 | 组合官方模块与增强器、提供实际业务属性和正确的上下文；需要时补充流式生命周期处理 |

第三种方式中，`A2AClientSpanEnricher` / `A2AServerSpanEnricher` 本身**不创建或结束 Span，也不记录指标**。它们取得当前官方 Span，用应用回调提供的字段进行增强。官方模块直接记录的信号不一定经过 OpenAN 结构化白名单；通过 OpenAN 增强器提供的属性须符合对应 Span 的[信号定义](信号目录.md)。Workflow、Agent、A2A-T 业务指标及日志仍需应用或框架在实际事件中记录。

## 依赖与版本

应用需要核心 `net.openan:observability-sdk`、可选模块 `net.openan:observability-sdk-a2a-java`，以及匹配应用 A2A Java 版本的官方 `org.a2aproject.sdk:a2a-java-sdk-opentelemetry-client` / `a2a-java-sdk-opentelemetry-server`。核心构件与 OpenAN 适配模块使用兼容版本，并在实际使用的 Maven 仓库确认可获得；源码存在不表示对应构件已发布。源码构建时先在根目录 `mvn -B -ntp install`，再对适配模块运行 `mvn -B -ntp -f observability-sdk-a2a-java/pom.xml install`。

SDK 适配模块的源码 POM 以 A2A Java `1.2.0.Final` 编译；观测中心 Demo 通过依赖管理使用官方 `1.5.1.Final`。这是两个不同的依赖组合，不代表所有版本兼容。接入时使用依赖树确认最终解析版本，并对目标组合运行真实集成测试。Demo 的依赖声明和锁定版本分别见 [POM](https://github.com/project-openan/observability-center/blob/1e46168/complaint-observability-demo/pom.xml) 和 [sdk-lock.json](https://github.com/project-openan/observability-center/blob/1e46168/complaint-observability-demo/sdk-lock.json)。

## 客户端装配

下面展示包装顺序；`realTransport`、`sdk` 与 `extractAttributes` 由应用提供，属性提取方法是示意，需按真实请求类型实现：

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
// 将 observed 注入应用实际使用的 A2A 客户端。
```

调用顺序是 `官方 OTel transport → OpenAN 增强器 → 实际 transport`：官方层先创建并激活 Span，内层增强器才能读取 `Span.current()`。如颠倒层次，增强器可能找不到目标 Span。增强回调必须无副作用，并从真实请求获取字段，不要硬编码扩展类型；`task-t` 消息需要的 `task.type` 应来自实际业务。可选同步响应回调用借用句柄补充已知响应属性；回调及增强失败不会替代业务调用的结果。流式回调发生在其他线程或 Span 结束后时，需单独处理上下文与生命周期。

可对照观测中心的[客户端实现](https://github.com/project-openan/observability-center/blob/1e46168/complaint-observability-demo/src/main/java/net/openan/demo/complaint/SocketA2AJavaClientRuntime.java)。

## 服务端装配和上下文

将实际 `RequestHandler` 先交给 `A2AServerSpanEnricher.wrap(handler, observe, attributes)`，再把返回的 handler 交给官方 `OpenTelemetryRequestHandlerDecorator`。将官方装饰后的对象注册到真实请求入口；属性回调从请求提取实际字段。官方装饰器创建并管理 SERVER Span，增强器使用当前 Span，应用不应额外调用 `observe.trace` 再创建同一个入口 Span。[Demo 服务端实现](https://github.com/project-openan/observability-center/blob/1e46168/complaint-observability-demo/src/main/java/net/openan/demo/complaint/HttpMockAgentServer.java)展示了具体组合。

以下是装配示意；`realHandler`、`sdk`、`extractAttributes` 与请求入口由应用提供：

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
// 在已恢复入站上下文的请求入口调用 observed。
```

`sdk.setEnabled(false)` 控制 OpenAN SDK 记录和增强，**不会自动停用**外部官方装饰器；如需联动开关，由应用在调用链中自行选择是否使用官方装饰器。Demo 即按 `observe.isEnabled()` 选择 handler。

服务端需要从实际 HTTP 请求提取 W3C 头，并在调用官方 handler 前使提取的上下文生效；具体提取位置取决于 HTTP 框架。异步执行器和回调还需捕获并传播上下文。没有有效入站上下文时，不能假设与客户端属于同一 Trace。可用 `TraceContextPropagation`，参见[API 参考](API参考.md#tracecontextpropagation)及[长周期任务](长周期任务与Webhook.md)。

增强器处理 `SendMessage`、`SendStreamingMessage` 入口；服务端增强器不监听后续流事件。官方装饰器、宿主框架与流生命周期的实际覆盖取决于使用版本。Demo 的 `OfficialServerStream` 另行处理流事件、结束、错误、取消、超时及相关指标；它是 Demo 代码，不能假定 SDK 增强器或官方模块独立提供了相同行为。流结束也不代表长周期任务业务成功。

## 直接增强已有 Span

如果官方装饰器不在上述包装点，也可以在正确的 Span 仍处于 recording 时调用：

```java
boolean enriched = sdk.observe().enrichA2ASpan(
    io.opentelemetry.api.trace.Span.current(),
    "SendMessage",
    Map.of("extension.name", "task-t", "task.type", actualTaskType));
```

`actualTaskType` 由应用从业务请求取得。`false` 表示未能完成增强，例如 SDK 禁用、Span 不可记录、名称无效或输入不符合规则；`true` 也不证明每个输入字段都被写入，实际导出属性仍需核查。`borrowA2ASpan(...)` 返回可为 `null` 的借用句柄，关闭它不会结束底层 Span；原 Span 的创建方负责生命周期。参考 [API 参考](API参考.md#enricha2aspanspan-string-map)。

## 验证接入

1. 检查应用最终使用的真实 transport / handler 及依赖版本，确认官方装饰器在增强器外层，且没有另一套入口插桩。
2. 用唯一运行 ID 执行一次普通调用，查询 Collector 或后端：客户端与服务端各检查入口 Span 的 Kind、Trace ID、父子关系和实际 A2A-T 属性。
3. 按实际功能分别检查协议指标、业务指标和日志；确认指标来源、instrumentation scope 及维度，避免将不同来源的同名流式指标直接相加。
4. 适用时分别执行流完成、失败、取消和异步场景，检查事件、结束及 Span Link / 父子关系；同时检查 Collector 和后端结果。更多排查见[运维排障](运维排障.md)。

观测中心的本地模拟 Demo 使用官方 A2A `1.5.1.Final` 和 OpenAN 增强器，检查过本地四进程调用与存储；该结果不保证其他版本或生产场景。模拟数据、存储脚本的具体断言与限制见该 Demo 的验证说明。
