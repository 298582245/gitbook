# 版本号登记表

发新版时必须在这里登记一行，同时改 `android/app/build.gradle.kts` 的 `versionCode` / `versionName`。

- **versionCode 只增不减**，用于 App 内检查更新与强制更新（`update.json` 的 `minVersionCode` 也以此为准）。
- 想强制旧版更新时，把 `update.json` 的 `minVersionCode` 改成目标最低 versionCode 并 push 即可。

| versionCode | versionName | 发布日期 | Release | 备注 |
|---|---|---|---|---|
| 5 | 0.2.3 | 2026-12-26 | [v0.2.3](https://github.com/298582245/gitbook/releases/tag/v0.2.3) | 立即安装修复（落盘路径兼容+未知来源授权引导）；README 表格/图片/徽章渲染 + 行内解析修复 + ANR 死循环修复；议题评论逐条翻译；内置崩溃记录器 |
| 4 | 0.2.2 | 2026-12-25 | [v0.2.2](https://github.com/298582245/gitbook/releases/tag/v0.2.2) | 自动检查更新 + 强制更新机制；提交详情翻译；动态页切分支；UI 去 MD3 默认紫 |
| 3 | 0.2.1 | 2026-12-25 | [v0.2.1](https://github.com/298582245/gitbook/releases/tag/v0.2.1) | 离线翻译（foxlet）+ 原地替换显示；自动翻译开关；minSdk 升 28 |
| 2 | 0.2.0 | 2026-12-25 | [v0.2.0](https://github.com/298582245/gitbook/releases/tag/v0.2.0) | 包名 cn.wqwlkj.gitbook；在线检查更新；通知关注系统；新图标 |
| 1 | 0.1.x | 2026-12-25（内测） | 未发 Release | 初期内测版，无在线更新 |
