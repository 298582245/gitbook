# 版本号登记表

发新版时必须在这里登记一行，同时改 `android/app/build.gradle.kts` 的 `versionCode` / `versionName`。

- **versionCode 只增不减**，用于 App 内检查更新与强制更新（`update.json` 的 `minVersionCode` 也以此为准）。
- 想强制旧版更新时，把 `update.json` 的 `minVersionCode` 改成目标最低 versionCode 并 push 即可。

| versionCode | versionName | 发布日期 | Release | 备注 |
|---|---|---|---|---|
| 11 | 0.2.9 | 2027-01-01 | [v0.2.9](https://github.com/298582245/gitbook/releases/tag/v0.2.9) | 通知精确跳转（提交详情/Release 详情）；多条新提交与同一议题多条回复合并为一条通知；下载列表倒序、显示下载日期、速度不折行、已完成 APK 可直接安装；界面统一：去彩色渐变封面与 emoji/符号图标改线性图标，热榜涨星数与我的页图标跟随主题色，议题筛选改纯文字标签，补丁与代码高亮配色收进主题，间距字重收敛 |
| 10 | 0.2.8 | 2026-12-31 | [v0.2.8](https://github.com/298582245/gitbook/releases/tag/v0.2.8) | 议题/PR 列表支持开放/已关闭/全部筛选与分页加载、返回保留分段筛选与滚动位置；下载中心支持暂停/继续/取消、断点续传、前台服务进度通知、ZIP 解压；检查更新短超时与失败提示、可浏览器打开下载页；搜索支持仓库/用户/议题三类与分页、热门搜索与输入联想、历史单条删除与清空；统一作者主页并改用全局主题色；我的页删除标语 |
| 9 | 0.2.7 | 2026-12-30 | [v0.2.7](https://github.com/298582245/gitbook/releases/tag/v0.2.7) | Markdown 表格右上角新增放大按钮，点开全屏查看表格，宽表可横向滑动；表格列宽恢复开方加权算法并每列保底 5 字符宽；通知关注新增常驻状态通知（本次检查 x 个、通知 x 个、下次 HH:mm），设置可关闭；修复重装/强杀后后台轮询任务丢失不恢复（启动自动检查并重排）；热榜实时榜下拉刷新双转圈；授权失效后「我的」仍显示已登录而详情页提示「请先连接 GitHub」 |
| 8 | 0.2.6 | 2026-12-29 | [v0.2.6](https://github.com/298582245/gitbook/releases/tag/v0.2.6) | **强制更新版本**（update.json minVersionCode=8，旧版启动即弹强更弹窗）；热榜榜单行（1天/3天/7天/总榜）支持点击进入项目详情（之前只有「最新」页签可点）；自定义颜色输入修复：删字符不再被弹回，HSV 调色盘+hex 双向同步+实时预览，色板横向滚动；自动翻译策略修复：内容含中文即不自动翻译（真正生效）；Release 详情页发布说明 Markdown 渲染；更新弹窗内容超长可滚动；提交详情文件卡整卡可点展开 |
| 7 | 0.2.5 | 2026-12-28 | [v0.2.5](https://github.com/298582245/gitbook/releases/tag/v0.2.5) | **全局主题色**：设置页可切换强调色（8 预设 + 自定义 hex），链接/按钮/胶囊/MD3 组件全部跟随，过浅颜色自动加深、胶囊文字按亮度自动黑/白，持久化保存；Pull Requests 支持：详情页「更多」进议题/PR 双列表页（胶囊分段+下拉刷新），PR 详情显示状态/分支/diff 统计，issue 详情显示关联 PR；更新弹窗发布说明走 Markdown 渲染；修复授权后反复跳安装授权页（canRequestPackageInstalls）；详情页语言/协议/forks 改主题色胶囊 |
| 6 | 0.2.4 | 2026-12-27 | [v0.2.4](https://github.com/298582245/gitbook/releases/tag/v0.2.4) | **修复后台放久后点通知关注闪退**（Worker 独立进程拉起时 App.context 未初始化 → WatchStore 类毒化；新增 GitBookApp Application + 单例落盘 lazy 化）；@提及点击进 App 内作者页；头像 302 重定向修复；议题正文/评论 Markdown 渲染（GFM）+ 头像/昵称可点；`<img>` 标签与 Markdown 图片显示修复 + 点击全屏预览（缩放/单击关闭/保存到 Download/GitBook/images/）；翻译行级结构保留 + 行内链接/代码保护 + HTML 剔除；Markdown 解析器支持常见 HTML 构造（居中段落/HTML 表格/徽章/实体符）；表格列宽开方加权修复短列一字一行 |
| 5 | 0.2.3 | 2026-12-26 | [v0.2.3](https://github.com/298582245/gitbook/releases/tag/v0.2.3) | 立即安装修复（落盘路径兼容+未知来源授权引导）；README 表格/图片/徽章渲染 + 行内解析修复 + ANR 死循环修复；议题评论逐条翻译；内置崩溃记录器 |
| 4 | 0.2.2 | 2026-12-25 | [v0.2.2](https://github.com/298582245/gitbook/releases/tag/v0.2.2) | 自动检查更新 + 强制更新机制；提交详情翻译；动态页切分支；UI 去 MD3 默认紫 |
| 3 | 0.2.1 | 2026-12-25 | [v0.2.1](https://github.com/298582245/gitbook/releases/tag/v0.2.1) | 离线翻译（foxlet）+ 原地替换显示；自动翻译开关；minSdk 升 28 |
| 2 | 0.2.0 | 2026-12-25 | [v0.2.0](https://github.com/298582245/gitbook/releases/tag/v0.2.0) | 包名 cn.wqwlkj.gitbook；在线检查更新；通知关注系统；新图标 |
| 1 | 0.1.x | 2026-12-25（内测） | 未发 Release | 初期内测版，无在线更新 |
