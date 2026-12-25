# GitBook for Android

**像刷小红书一样，逛 GitHub。**

GitHub 浏览客户端的 Android 原生实现（Kotlin + Jetpack Compose），从同名 iOS 开源项目移植，并做了大量安卓侧的改造与增强。

![Android](https://img.shields.io/badge/Android-minSdk%2026-green) ![Kotlin](https://img.shields.io/badge/Kotlin-2.0-blue) ![Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202024.10-purple)

## 功能

- 发现 / 兴趣频道 / 热榜 / 实时总榜（ClickHouse 公开事件统计）
- 仓库详情、README、源码浏览（本地语法高亮）、分支切换
- 下载中心：单文件 / 整仓 ZIP / Release 附件，带进度、速度、历史与失败重试
- Issues 讨论区、评论回复、内置提交详情页（diff 逐行着色）
- Releases 列表与详情（tag 切换、附件下载）
- 收藏 / 喜欢 / GitHub Star / 我的仓库
- GitHub OAuth 登录：标星、关注、发表评论
- 通知订阅：仓库（新版本 / 新提交）与单个议题（新评论），WorkManager 后台轮询推送，本地通知记录
- 系统级文本翻译（Android 13+ 设备端翻译，低版本走系统翻译工具）
- 在线检查更新

## 构建

```bash
cd android
./gradlew assembleDebug
```

要求 JDK 17+ 与 Android SDK，minSdk 26 / targetSdk 35。

## 项目结构

| 路径 | 内容 |
| --- | --- |
| `android/app/src/main/java/cn/wqwlkj/gitbook/data` | GitHub 请求、OAuth、下载中心、通知订阅、缓存 |
| `android/app/src/main/java/cn/wqwlkj/gitbook/ui` | 发现、详情、源码、讨论、收藏、设置等页面 |
| `Sources/` `GitBook.xcodeproj` | 上游 iOS 原始工程（保留，供参考） |

## 致谢

基于 zhulin025 的 GitHub 开源项目 GitBook 进行修改，地址：https://github.com/zhulin025/GitBook
