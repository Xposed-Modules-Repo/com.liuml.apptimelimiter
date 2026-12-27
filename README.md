# 时停（Time Stop）

[English](README.en.md) · [下载 0.11.30](https://github.com/Xposed-Modules-Repo/com.liuml.apptimelimiter/releases/tag/69-0.11.30) · [LSPosed 模块页](https://modules.lsposed.org/module/com.liuml.apptimelimiter/) · [支持开发](#支持开发)

时停是 Android 应用使用管控工具。可以为应用设置每天能用多久、每次打开能用多久、一天能打开几次，也能让多个应用共享同一份额度。比如给短视频应用共用 30 分钟，每次最多 10 分钟，工作日晚上到点就退出。

## 开发候选

正在验证到限页超时退出、延时后回到原任务，以及开前计划从后台返回时的校验。上方下载链接仍指向正式版 0.11.30。另行验证超时退出后快速重开，确认新任务立即按当前规则判断。返修候选还会核对独立兼容页面未按时显示、目标窗口短暂恢复时能否安全退出。

## 0.11.30 更新

- 打开前计划改用全屏页面，继续用滑杆选时；LSPosed 自由小窗内的计划页留在原窗口。
- 新增「允许本次延时」：符合条件时默认勾选，取消后只关闭本轮延时。全局关闭延时时，点击灰色选项会说明原因。
- 合入 Beta 1 的计次、分组用量、冷却、规则预估和 LSPosed 镜像修复。

## 0.11.28 更新

- 首次引导区分规则已保存与保护已就绪。补齐权限后可直接复查，不用重新保存规则。
- Modern 版移除旧迁移流程。现有 Modern 用户可覆盖更新，规则、分组和设置保留，配置仍可导入导出。

## 0.11.27 更新

- LSPosed 全屏限制、专注拦截与全屏预警在受控应用的原任务中显示。计划对话框和顶部提醒沿用原样。
- 修复冷却到期后跳过打开前计划，以及强停后首次打开未按新一轮规则处理的问题。
- 修复部分跨进程回执异常，补充冷却和开前决策诊断。延时入口偶发不显示仍在排查。

## 计划、额度与专注

- 开发候选的全屏开前计划可取消勾选「允许本次延时」，只影响当前使用轮。
- 开发补丁修复 LSPosed 同任务计划已保存后卡在计划页的问题，设备复测待验证。
- 打开前用滑块设定本次使用时长，使用中可重新制定计划。重计划可关闭，且不占用到限延时次数。
- 支持每日启动次数上限和每日额度递减。最后一次获准进入后，本轮仍按原有计时与延时规则执行。
- 番茄钟支持自定义专注和休息时长，也可设置专注排除名单。
- 到限时可在管控页内选择延时时长。每轮一次，同组共享。
- LSPosed 配合 Root 强停增强，可在应用退到后台后执行禁止时段。需选择「强制退出」，系统闹钟能力不可用时触发可能延后。

## 其他功能

- 按应用或分组设置每日额度、单次额度、退出后冷却，以及允许或禁止使用的每周时段，支持跨午夜。
- 支持 LSPosed 和无障碍普通保护。在支持的窗口中，到限面板可显示在目标应用内。
- 支持到限提醒、PIN 管控、临时放行、使用统计、Hook 状态检查和诊断导出。
- 支持便携配置备份和用户主动触发的加密 WebDAV 同步。

## 安装与使用

1. 下载 Modern APK 并安装。最低支持 Android 8.1。
2. 在时停设置中选择 LSPosed 或普通保护，再按应用内引导完成对应设置。
3. 使用 LSPosed 时，在框架中启用模块并勾选受控应用。安装或更新后，强停并重新打开受控应用。

本版不再处理传统入口的迁移数据。仍在使用传统版的用户，请先通过[上一版 Modern](https://github.com/Xposed-Modules-Repo/com.liuml.apptimelimiter/releases/tag/66-0.11.27)和原迁移步骤完成过渡。Obtainium 可添加 GitHub 来源 `https://github.com/Xposed-Modules-Repo/com.liuml.apptimelimiter`。

## 收藏与反馈

如果时停适合你的使用习惯，可以在源码仓库点 Star。反馈问题时，请注明时停版本、设备系统、保护模式和复现步骤。[源码仓库](https://github.com/TACPR/com.liuml.apptimelimiter) · [问题反馈](https://github.com/TACPR/com.liuml.apptimelimiter/issues) · [讨论区](https://github.com/TACPR/com.liuml.apptimelimiter/discussions)

QQ 群 `1009712674` · [Telegram](https://t.me/timestop3)

[项目状态](docs/PROJECT_STATUS.md) · [F-Droid 打包说明](packaging/fdroid/README.md) · [隐私说明](store/coolapk/privacy.md) · [GPL-3.0-only 许可证](LICENSE)

## 支持开发

如愿意支持时停的维护，可使用下方支付宝或微信收款码。捐赠完全自愿。

| 支付宝 | 微信 |
| --- | --- |
| <img src="app/src/main/res/drawable-nodpi/donation_alipay_qr.png" alt="支付宝收款码" width="200"> | <img src="app/src/main/res/drawable-nodpi/donation_wechat_qr.png" alt="微信收款码" width="200"> |
