# 从 SDK 输入到 OTel 输出

[English](../en/otel-mapping.md) · [信号目录](信号目录.md) · [API 参考](API参考.md)

本文使用 `consumer-smoke` 的合成 Task-T 场景说明单次打点如何映射。SDK 根据运行时 YAML 校验输入，只有校验通过才创建 OTel 数据；属性的允许范围和必填项按每个信号查询[信号目录](信号目录.md)。不要把本文示例的测量值当作真实业务耗时。

| SDK 输入 | OTel 输出 | 使用注意 |
|---|---|---|
| `trace("SendMessage", CLIENT, attrs)` | 名为 `SendMessage` 的 CLIENT Span | 应用控制开始、状态和结束时机；Span 自动生成 Trace ID 和 Span ID |
| 属性 `extension.name=task-t` | `gen_ai.agent.a2at.extension.name=task-t` | 短名按 YAML 映射，长名也可用；同一字段不能同时传两种名字 |
| 属性 `task.type=consumer-smoke` | `gen_ai.agent.a2at.task.type=consumer-smoke` | Task-T 的 `task.type` 必填且不可为空 |
| `metric("task.duration", 42, {task.type: ...}, span)` | `gen_ai.agent.a2at.task.duration` Histogram，单位 `s`，单个样本为 42 | 调用方传单次耗时，OTel 聚合 count、sum、bucket；不是传入累计耗时 |
| `metric("task.count", 1, {task.type: ...}, span)` | `gen_ai.agent.a2at.task.count` 单调 Counter，增量为 1 | 指标导出具有聚合周期；只靠一次 flush 不代表后端已存储 |
| `log("message", INFO, body, attrs, span)` | EventName 为 `message` 的 LogRecord，含级别、正文和属性 | 显式传入的 Span 关联日志的 Trace ID / Span ID；仅通过当前上下文关联时须确保 Scope 正确 |

将 Span 传给指标时，已采样 Trace 可以被 OTel 作为 Exemplar 关联；是否产生 Exemplar 及能否在后端查询还取决于采样、聚合、传输和后端支持。`span.ok()` 设置状态 `OK`，`span.error()` 设置 `ERROR`；只调用 `close()` 不会自动判断业务结果。

使用该表时，先在应用记录 `SendMessage`、`message` 和两个指标，再检查 Collector 中相同服务实例的输出。`42` 是人为设定的演示秒数；实际应用应测量真实持续时间并提供对应业务属性。缺少任意一种信号时，按[运维排障](运维排障.md)分别检查埋点和对应 pipeline。

上述消费者在本机 Collector debug exporter 上可观察到一条 `SendMessage` Span、一条带相同 Trace ID / Span ID 的 `message` 日志、`task.duration` 的 count=1 / sum=42 s、`task.count` 的增量 1。Exporter 输出的指标是聚合快照，周期导出或关闭时可能再次出现同一累计值，不能按输出批次数简单相加。

结构化 `log()` 不接受业务事件时间戳；代码在创建 LogRecord 时显式设置 `Timestamp = Instant.now()`（创建记录时刻），OTel 同时记录 ObservedTimestamp。需要保留原始事件时间的通用日志可使用 `logRecord(..., timestamp, ...)`，它使用通用日志规则，不走结构化日志白名单；`timestamp` 为 `null` 时同样使用 `Instant.now()`。

跨线程需显式传播上下文，跨进程需通过 W3C 载体传播；长周期任务的持久化和 Webhook 恢复见 [长周期任务与 Webhook](长周期任务与Webhook.md)。
