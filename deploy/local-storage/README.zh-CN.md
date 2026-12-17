# 本地 Collector 与存储栈

此 Compose 环境通过 OpenTelemetry Collector 接收并保存 SDK 的三类信号：

```text
SDK → Collector
  ├─ Metric → Prometheus OTLP 接收端 → Prometheus 存储
  │                                    ↑
  │              Thanos Query → Thanos Sidecar（查询）
  ├─ Log    → Data Prepper → OpenSearch 索引 a2at-logs-v2
  └─ Trace  → Jaeger 2.23 → OpenSearch 索引 jaeger-*
```

这是单机开发环境。Thanos 对象存储使用本地文件卷。Prometheus 和 OpenSearch 未启用安全认证，所有映射到宿主机的端口仅监听 127.0.0.1；不要把这些地址暴露给不可信网络。部署环境需要配置认证、TLS、备份、数据保留和合适的对象存储。

## 启动存储栈

从仓库根目录进入本目录启动 Compose。PowerShell、WSL 和 Linux 使用相同的 Docker Compose 命令。后续发送数据、查询和验证示例使用 PowerShell 7（`pwsh`），WSL 和 Linux 下也需使用 PowerShell 执行。

```powershell
cd deploy/local-storage
docker compose up -d
docker compose ps
```

| 组件 | 本地地址 | 用途 |
|---|---|---|
| Collector | 127.0.0.1:14317 gRPC；127.0.0.1:14318 HTTP/Protobuf | SDK OTLP 接收端 |
| Prometheus | http://127.0.0.1:19090 | 指标存储、PromQL、Exemplar API |
| Thanos Sidecar | 内部服务 | 向 Thanos Query 提供 Prometheus 数据，并将数据块上传到本地对象存储 |
| Thanos Query | http://127.0.0.1:11902 | 基于 Prometheus Sidecar 的查询入口 |
| Data Prepper | 内部服务 | 接收日志并写入 OpenSearch |
| OpenSearch | http://127.0.0.1:19200 | 日志和 Trace 存储 |
| Jaeger UI | http://127.0.0.1:16686 | Trace 搜索和详情 |

此 Compose 环境不包含 Grafana、OpenSearch Dashboards、Langfuse 和可观测 Portal。Thanos Query 仅连接 Sidecar；该环境未部署 Store Gateway，不能通过对象存储查询历史数据块。

Prometheus 保留一年指标。Prometheus、Thanos 对象存储和 OpenSearch 使用命名 Docker 卷；普通 Compose 停止不会清除数据。

## 指数直方图

Java SDK 默认使用显式桶。要导出指数直方图，请在启动应用前设置
`OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION=base2_exponential_bucket_histogram`。
该存储栈在 Prometheus 3.7.3 中启用原生直方图。指数直方图需要支持原生直方图的查询和消费端；
现有的 `_bucket`、`_sum` 和 `_count` 查询无法读取它们。更改部署前先备份现有数据并更新所有消费端。
迁移期间，经典数据和指数数据不能合并为同一个桶分布。

## 发送观测数据

要向此 Collector 发送 SDK 示例数据，在仓库根目录设置 OTLP 环境变量并启动示例：

```powershell
$env:OTEL_EXPORTER_OTLP_PROTOCOL = 'grpc'
$env:OTEL_EXPORTER_OTLP_ENDPOINT = 'http://localhost:14317'
$runId = 'a2at-local-storage'
mvn -B -ntp -Pexamples -pl observability-sdk test-compile exec:java '-Dexec.classpathScope=test' '-Dexec.mainClass=net.openan.observability.example.ExtensionsExample' "-Dexec.args=$runId" '-Dexec.cleanupDaemonThreads=false'
```

独立消费者程序和各自的 service.name 见 [consumer-smoke 使用说明](../../consumer-smoke/README.zh-CN.md)。

## 查询已存信号

下面的查询使用 ConsumerSmoke 产生的数据，与上面的 ExtensionsExample 是两个独立示例。请先在 `deploy/local-storage` 目录下用 PowerShell 运行 `./verify.ps1 -RunId storage-check-001`，生成服务名为 `sdk-consumer-storage-check-001` 的数据。后续运行请使用唯一 run ID，并相应修改查询中的服务名。

### 查询指标

通过 PromQL 查询 Prometheus 或 Thanos Query：

```powershell
$promql = 'gen_ai_agent_a2at_task_count_total{service_name="sdk-consumer-storage-check-001"}'
$encoded = [uri]::EscapeDataString($promql)
Invoke-RestMethod "http://127.0.0.1:19090/api/v1/query?query=$encoded"
Invoke-RestMethod "http://127.0.0.1:11902/api/v1/query?query=$encoded"
```

Prometheus OTLP 接收端会将 service.name 资源属性提升为 service_name 标签。Prometheus 计数器序列名以 _total 结尾。

### 查询日志

Data Prepper 会把 SDK 标准 LogRecord EventName 保存为 OpenSearch 字段 eventName；新文档不需要重复的 attributes.event.name 属性。旧记录中仍可能有该属性。按消费者的服务名查询：

```powershell
$body = @{
    size = 20
    query = @{ match_phrase = @{ 'resource.attributes.service.name' = 'sdk-consumer-storage-check-001' } }
} | ConvertTo-Json -Depth 8 -Compress
Invoke-RestMethod -Method Post -ContentType 'application/json' -Body $body -Uri 'http://127.0.0.1:19200/a2at-logs-v2/_search'
```

Jaeger 也将 Trace span 写入 OpenSearch，索引名为 jaeger-*。

### 查询 Trace

打开 Jaeger http://127.0.0.1:16686，按 sdk-consumer-storage-check-001 服务名搜索。打开 Trace 后可检查 Span 树、属性、事件和耗时。

### 从指标跳转到 Trace 的 Exemplar

Prometheus 配置了有界的 Exemplar 缓冲区，最多 100,000 个样本。使用接收 ObservationSpan 的指标重载，或在该 Span 为当前上下文时记录指标；当 Span 被采样后，样本可包含 trace_id、span_id。独立 ConsumerSmoke 示例把 Span 传给了两个 Task 指标。可直接从 Prometheus 查询近期 Exemplar：

```powershell
$end = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$start = $end - 300
$selector = '{service_name="sdk-consumer-storage-check-001"}'
$query = [uri]::EscapeDataString($selector)
Invoke-RestMethod "http://127.0.0.1:19090/api/v1/query_exemplars?query=$query&start=$start&end=$end"
```

Exemplar 保存在 Prometheus 本地有界缓冲区。Jaeger 提供 Trace 查询；本配置中的 Trace 数据和保留策略由其 OpenSearch 存储后端管理。

## 验证信号已写入存储

PowerShell 脚本会启动 Compose；除非跳过，否则将核心 SDK 安装到本地仓库；随后运行 ConsumerSmoke，并轮询确认 Prometheus 有指标和 Exemplar、OpenSearch 有日志、Jaeger 能查到 Trace 服务与 Trace。脚本会在当前目录写入 verification-report-<run-id>.json，并恢复运行前的 OTLP 环境变量。

```powershell
Set-Location deploy/local-storage
.\verify.ps1 -RunId 'storage-check-001'
```

可选参数：
- RunId：用于标识消费者和验证报告的唯一 ID；默认使用带时间戳的 ID。
- TimeoutSeconds：服务就绪和存储查询各自的等待时限，每阶段默认 180 秒；镜像拉取和 Maven 构建不计入这两个等待时限。
- SkipBuild：本地 Maven 仓库已有所需构件时跳过 SDK 安装。
- Shutdown：验证结束后停止 Compose 服务；数据卷仍保留。

Windows 下脚本从 PATH 或默认 WSL 发行版调用 Docker。Linux 下需要 PowerShell 7+、Docker Compose、JDK 17+ 和 Maven。验证报告仅保存在本地并已加入 Git 忽略规则。

## 停止服务与清理数据

普通停止会保留信号数据：

```powershell
cd deploy/local-storage
docker compose down
```

只有明确要删除本地历史数据时才移除所有 Prometheus、Thanos 和 OpenSearch 数据：

```powershell
docker compose down -v
```

## 实验性服务级指标窗口

隔离评估时可使用 `docker compose -f compose.yaml -f compose.metrics-window.yaml up -d`。
该命令把 Collector 切换为 Contrib 0.139.0。数据点属性 `otel_start_ns`、`otel_metric_kind` 和
`otel_metric_unit` 为保留字段：对于符合条件的累计单调和、经典与指数直方图以及 gauge，入站值会被移除并替换。
空单位表示为 `__empty__`。这会增加时间序列基数，不建立投递完整性，也尚未针对生产部署验证。

该可选 overlay 还会抓取 Collector 内部遥测，并为指标导出失败、队列拒绝和 Collector 监控不可用暴露 Prometheus 告警。
在 `http://127.0.0.1:19090/alerts` 查看告警；如需通知，请另行配置 Alertmanager。导出失败计数可能包含可重试失败，
监控也可能漏掉两次抓取之间或重启期间的失败。告警状态清除不能证明端到端送达，也无法捕获 SDK 导出前丢失的指标；
因此缺少更强证据时，窗口结果仍不完整。

服务级窗口查询需要原生直方图样本。查询直方图窗口前，请启用 SDK 的指数直方图聚合和 Prometheus 原生直方图摄取。
该查询目前返回 count、sum 和平均值，不聚合直方图桶。
