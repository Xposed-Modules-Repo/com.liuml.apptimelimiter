# Time Stop

[简体中文](README.md) · [Download 0.11.30](https://github.com/Xposed-Modules-Repo/com.liuml.apptimelimiter/releases/tag/69-0.11.30) · [LSPosed module](https://modules.lsposed.org/module/com.liuml.apptimelimiter/) · [Support development](README.md#支持开发)

Time Stop lets you control how long and how often you use Android apps. Set a daily budget, a per-session limit, a launch cap, or a weekly schedule. Apps in a group can share one budget. For example, give your video apps 30 minutes combined, limit each session to 10 minutes, and block them on weekday evenings.

## Development candidate

Testing covers timeouts when opening the restriction page, returning to the original task after claiming extra time, and rechecking the pre-open plan when it returns to the foreground. The download link above points to the 0.11.30 release. Testing also covers quickly reopening after a timeout so the new task is evaluated under the current rules. The follow-up candidate checks that the target still exits when its window briefly resumes while a separate restriction page is waiting to appear.

In the unreleased full-app audit candidate, the rule editor shows the saved rule and estimate in your selected language, including personal and group details, durations, launch counts, and extension settings. Check the target app for live restriction status.

## New in 0.11.30

- Pre-open planning uses a full-screen page with the same duration slider. In LSPosed freeform mode, it stays within the original window.
- Allow an extension for the current session: checked when eligible, unchecked to opt out for this session only. Tapping the disabled option explains when extensions are off globally.
- Includes Beta 1 fixes for launch counts, group usage, cooldowns, rule previews, and LSPosed rule mirroring.

## New in 0.11.28

- First-run setup reports saved rules separately from protection readiness. After granting permissions, recheck without saving the rule again.
- Modern no longer starts legacy migration. An in-place update from Modern retains rules, groups, and settings. Configuration import and export are still available.

## New in 0.11.27

- LSPosed displays full-screen limit pages, focus blocks, and warnings in the managed app’s existing task. Plan dialogs and top banners keep their existing layout.
- Fixed skipped pre-launch plans after cooldown expiry, including the first launch after a force-stop.
- Fixed some cross-process callback failures and expanded cooldown and pre-launch diagnostics. The extension button may still occasionally be missing.

## Planning, budgets, and focus

- In the development candidate, clear **Allow extension for this session** on the full-screen plan page to disable ordinary extensions for the current round.
- A development patch addresses an LSPosed issue where the same-task plan page stayed open after the decision was saved. Device verification is pending.
- Set a session length before opening an app. Optional replanning lets you change it mid-session without spending an extension.
- Cap daily launches or gradually reduce the daily time budget. The last allowed launch follows the usual timing and extension rules.
- Set custom focus and break lengths in the Pomodoro timer, with an app exclusion list for focus periods.
- Pick an extension from the restriction panel when eligible. App groups share one opportunity per session.
- Use LSPosed with Root force-stop as the exit action to enforce blocked windows for apps already in the background. Android alarm restrictions may delay enforcement.

## Other features

- Configure daily and per-session limits, cooldowns, and weekly allow/block windows with overnight support.
- Use LSPosed or Accessibility protection. Supported windows can show the restriction panel inside the target app.
- Review usage stats and Hook status, export diagnostics, and set reminders, a control PIN, or temporary overrides.
- Export portable settings and sync them manually via encrypted WebDAV.

## Install

1. Install the Modern APK on Android 8.1 or newer.
2. Choose LSPosed or Accessibility protection in Time Stop and follow the in-app setup.
3. For LSPosed, enable the module and select the managed apps in its scope. Force-stop and reopen those apps after installing or updating.

This version no longer imports legacy migration data. If you still use the legacy build, follow the previous migration procedure with [the previous Modern release](https://github.com/Xposed-Modules-Repo/com.liuml.apptimelimiter/releases/tag/66-0.11.27) first. The Obtainium source is `https://github.com/Xposed-Modules-Repo/com.liuml.apptimelimiter`.

## Star or send feedback

You can star the source repository or send feedback. When reporting a bug, include your Time Stop version, Android version, protection mode, and reproduction steps. [Source repository](https://github.com/TACPR/com.liuml.apptimelimiter) · [Issues](https://github.com/TACPR/com.liuml.apptimelimiter/issues) · [Discussions](https://github.com/TACPR/com.liuml.apptimelimiter/discussions)

QQ group `1009712674` · [Telegram](https://t.me/timestop3)

[Privacy notice](store/coolapk/privacy.md) · [GPL-3.0-only license](LICENSE)

## Support development

Optional contributions via Alipay and WeChat Pay help support maintenance. [View the QR codes](README.md#支持开发)


## Full-app audit development candidate

The protection overview distinguishes current verification, historical evidence, pending verification and unprotected apps. Android permissions and LSPosed scope still require user approval. The PIN locks management inside Time Stop. While Control Lock is on, turning off personal control from the Apps list requires a fresh PIN confirmation for that app. Statistics show Time Stop records and Android usage events separately from the enforced quota. Cancelling a local backup preview returns to the settings category without applying the backup. These changes are in development. See Project Status for release information.


Native plan and extension sliders have a 48dp touch area. The embedded LSPosed restriction keeps content clear of system bars and gesture areas in the target task.

The Apps list labels enabled rules separately from LSPosed protection. Each app can show current verification, previous verification, pending evidence, or a confirmed scope omission.

Full app audit case 23 updates the group member selection help in the development candidate. Selected apps move to the top, and apps in another group cannot be selected. Apps with personal rules can join, and those rules pause while the apps are in the group. The update is unreleased and awaits device testing.

The unreleased full-app audit candidate localizes the group-member details and edit button. The manager and temporary unlock screens keep the original PIN lockout deadline when verification takes time. Device testing is pending.


The internal audit build combines pending fixes for temporary PIN release and shared extensions. The released version is unchanged.

After you disable a personal rule in the app list, LSPosed can use an existing connection to read the updated rule when the running app reopens.
