# 构建与诊断


## 管控恢复候选的诊断

对照限制页请求、可见、超时、迟到及兜底退出事件。检查延时恢复使用同一截止，再核对启动计数和延时领取次数。计划页恢复使用 PRE_OPEN_GATE_RECOVERY 和 PRE_OPEN_GATE_REFRESH 记录读取及刷新原因。报告不附票据令牌。

从 0.11.28 起只构建 Modern。旧迁移构建和转接 APK 任务已移除。引导复查时分别核对持久化结果、实际授权和保护服务状态。

使用 JDK 17 和 Android SDK 37，在独立工作树执行 `.\gradlew.bat testModernDebugUnitTest lintModernRelease assembleModernRelease`。发布前确认 Modern 包名、版本和签名。

排查冷却到期后是否显示开前计划时，沿同一轮次核对冷却保留或结算、准入复用或失效、计划请求与显示，以及确认后的前台计时。强停后首次打开场景应同时核对旧任务是否已移除。排查同任务管控页时，将任务 ID、启动尝试和首帧回执对齐后再判断是否回退。

LSPosed 在重新评估时保留同一尝试，会记录 EXTERNAL_BREAK_PAGE_VISIBILITY_WAIT_RETAINED。用相同尝试标识串起已接受、等待保留、超时或真实可见、迟到及实际目标任务退出。仅观察到迟到回执被丢弃不足以判定退出成功。

CR03 复验关注 EXIT_REENTRY_NEW_TASK_RECHECK 中的旧、新任务 ID。旧任务沿用 EXIT_REENTRY_DETECTED。新任务必须有当前规则判定和窗口证据，并核对启动、延时与冷却字段，没有退出日志不能单独作为放行证据。
