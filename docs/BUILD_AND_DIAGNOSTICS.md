# 构建与诊断

从 0.11.28 起只构建 Modern。旧迁移构建和转接 APK 任务已移除。引导复查时分别核对持久化结果、实际授权和保护服务状态。

使用 JDK 17 和 Android SDK 37，在独立工作树执行 `.\gradlew.bat testModernDebugUnitTest lintModernRelease assembleModernRelease`。发布前确认 Modern 包名、版本和签名。

排查冷却到期后是否显示开前计划时，沿同一轮次核对冷却保留或结算、准入复用或失效、计划请求与显示，以及确认后的前台计时。强停后首次打开场景应同时核对旧任务是否已移除。排查同任务管控页时，将任务 ID、启动尝试和首帧回执对齐后再判断是否回退。
