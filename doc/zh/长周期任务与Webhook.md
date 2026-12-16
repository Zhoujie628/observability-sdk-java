# 长周期任务和 Webhook 的 Trace 关联

[English](../en/durable-task-context.md) · [API 参考](API参考.md)

`TaskTraceContext` 只处理经过验证的 W3C `traceparent` / `tracestate`。宿主负责认证、根据可信任务 ID 查找任务、权限、持久化、过期、并发和幂等。不能从未经认证的回调中直接采用 Trace 载体或把一个任务的载体分配给另一个任务。

## 任务受理

在代表该任务的 Span 为当前上下文时捕获载体。以下 `taskStore` 表示宿主已有的任务存储，操作名称为示意，需要由宿主实现事务和访问控制。

```java
// 在任务 span.makeCurrent() 的 Scope 内：
var trace = TaskTraceContext.capture(Context.current());
// 将 trace.map(TaskTraceContext::headers) 与已认证的 taskId 原子保存；
// empty 表示没有有效上下文，存储时保留这一事实。
taskStore.saveAcceptedTask(taskId, trace.map(TaskTraceContext::headers));
```

仅保存 `headers()` 允许的 W3C 字段，连同任务生命周期设置访问控制和过期时间。`tracestate` 可能包含供应商数据；按业务要求保护，不将其当作认证凭据。`baggage`、业务参数和认证头不会被载体保存。

## Webhook 或任务恢复

先认证请求，验证其有权访问目标任务；再按可信任务 ID 读取该任务保存的载体。载体不存在、失效或任务不匹配时，不应借用线程上的其他任务上下文。以下伪代码展示流程，不代替宿主的认证、持久化和去重实现：

```java
AuthenticatedTask task = taskStore.authenticateAndFind(request);
if (task == null || task.isExpired()) return rejectRequest();
if (!taskStore.claimNotification(task.id(), request.notificationId())) return alreadyProcessed();

var carrier = task.traceHeaders().flatMap(TaskTraceContext::fromHeaders);
// 无有效载体时从根上下文开始，避免继承无关线程的 Trace。
Context parent = carrier.map(TaskTraceContext::restore).orElse(Context.root());
try (var parentScope = parent.makeCurrent();
     var span = observe.trace("workflow", SignalKind.INTERNAL, workflowAttributes(task))) {
    try (var scope = span.makeCurrent()) {
        processNotification(task, request);
        span.ok();
    } catch (RuntimeException error) {
        span.error(error);
        throw error;
    }
}
```

`claimNotification` 在此只是宿主幂等处理的示意；它必须与业务更新、重试、锁和事务设计配合，SDK 不提供 exactly-once 保证。Webhook 是否应该作为父子 Span 或另建 Trace 并建立 Link，需要依据实际因果和生命周期决定；此示例采用父子关联。长期运行后以已结束 Span 为远端父级在技术上可行，但必须符合业务的 Trace 约定。

## 接入前检查

- 捕获时确保代表任务的 Span 已调用 `makeCurrent()`；保存的是 `traceparent` 和可选 `tracestate`，而不是 `ObservationSpan` 对象。
- 回调先认证并找到正确任务，再读取该任务保存的 headers。没有有效载体时示例使用 `Context.root()`，避免复用线程池中其他请求的上下文。
- 如果只需同一进程内的异步传播，先考虑 [API 参考中的线程传播](API参考.md#异步上下文传播)；任务跨进程或重启后恢复才需要宿主持久化。
- 测试时对比创建任务和回调 Span 的 Trace ID、父 Span ID，并单独验证载体缺失、无效、跨任务误用和重复回调。

## 验证范围

`TaskTraceContextTest.restoresParentAcrossIndependentJvmProcesses` 使用两个独立 JVM 和临时文件，检查保存进程退出后恢复相同 Trace ID / 父 Span ID，以及错误任务 ID、无效载体的隔离。它使用内存导出器和合成任务，不验证真实数据库、Webhook 认证、任务重放、过期或幂等。接入真实宿主时应覆盖同一 Trace 下多个任务、并发重复回调、错误身份、过期任务和进程重启，并在 Collector 检查父子关系。
