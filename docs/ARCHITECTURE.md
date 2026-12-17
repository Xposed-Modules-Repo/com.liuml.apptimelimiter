# 同任务管控

LSPosed Hook 根据窗口和管控类型决定是否尝试同任务接管。管理端的管控 Activity 校验调用身份和适用规则，并回传首帧或操作结果。回执通过 Android 框架的 ResultReceiver 传输，结果用于关联原任务、规则版本及计时轮次。

管控语义见[管控逻辑](CONTROL_LOGIC.md)。重现和取证入口见[构建与诊断](BUILD_AND_DIAGNOSTICS.md)。
