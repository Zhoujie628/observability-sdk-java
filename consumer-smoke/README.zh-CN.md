# SDK 独立消费者示例

这是一个独立 Maven 应用，使用本机 Maven 仓库中的核心构件 net.openan:observability-sdk。它适合检查依赖打包，以及 Trace、Metric、Log 是否能发送到 OTLP Collector。

这些消费者程序生成确定性的模拟信号。它们直接调用 SDK，不会启动 A2A 智能体、不发起 A2A 网络请求，也不会调用真实 LLM。可用它们查看 Schema、示例属性、父子关系和存储查询；固定耗时和结果不能代表生产数据。A2A 适配器的 API 见 [SDK API 参考](../doc/zh/API参考.md)。

## 示例程序

| 主类 | service.name | 信号和场景 |
|---|---|---|
| ConsumerSmoke | sdk-consumer-<runId> | 一个 Task-T SendMessage CLIENT Span、关联的 message 日志，以及 task.duration / task.count 指标。 |
| ConsumerAllSignals | sdk-consumer-all-<runId> | 三个以 Workflow 为根的场景，覆盖已配置的信号族：A2A/A2A-T、Workflow/Step、Agent/Substep、日志和指标。调用及流事件由 SDK Span 表示，不会连接远端服务。 |
| ConsumerComplaintHandling | ig1504d-complaint-<runId> | IG1504D 七步投诉故事线。投诉受理、投诉识别、定界定位只有 Substep，没有 A2A 调用。根因定位向 West-GD、East-GD 生成 CLIENT/SERVER Span 对；问题处置向 West-GD 生成一对。其余步骤没有 A2A 调用。 |

投诉示例使用固定的示例耗时和成功结果，用于展示信号结构，不会启动 Workflow Engine 或真实的投诉处理智能体。

## 运行

需要 JDK 17+、Maven 和可访问的 OTLP Collector。从仓库根目录将核心 SDK 安装到本地 Maven 仓库：

```powershell
mvn -B -ntp install
```

然后在本目录运行消费者。下面使用本地存储栈的 HTTP/Protobuf 接收端；需要时可将地址改为你的 Collector。

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'http/protobuf'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:14318'
$runId = 'consumer-local-001'
mvn -B -ntp package exec:java '-Dexec.mainClass=net.openan.observability.consumer.ConsumerSmoke' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
```

运行另外两个场景时替换主类：

```powershell
mvn -B -ntp package exec:java '-Dexec.mainClass=net.openan.observability.consumer.ConsumerAllSignals' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
mvn -B -ntp package exec:java '-Dexec.mainClass=net.openan.observability.consumer.ConsumerComplaintHandling' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
```

每个程序退出前会调用 flush；导出失败会以错误退出。程序会按运行类型设置 service.name，并把 run ID 写入服务名供查询。对比不同运行结果时请使用不同的 run ID。

## 查看数据

本地存储栈运行后，打开 Jaeger http://127.0.0.1:16686 并按程序的 service.name 查询 Trace。在 Prometheus http://127.0.0.1:19090 查询指标，在 OpenSearch 地址 http://127.0.0.1:19200 的 a2at-logs-v2 索引查询日志。

[本地存储指南](../deploy/local-storage/README.zh-CN.md)提供查询示例、Exemplar 说明、数据保留规则和端到端存储验证命令。英文版见[此处](README.md)。

Smoke 程序也会检查所消费 SDK JAR 的构件版本。源码运行或 shaded 构建可能正常显示 `unknown`，需要采用适合该打包方式的检查。
