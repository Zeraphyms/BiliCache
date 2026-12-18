# BiliCache Android APK 实施计划

## 阶段一：环境与工程骨架
- [x] 验证 2026 B 站实时接口（`nav`、`wbi/view`、`wbi/playurl`、`reply/wbi/main`、`reply/reply`、`wbi/search/type`、`comment.bilibili.com` 弹幕 XML、Cookie 预热防 412）。
- [ ] 在 `D:\AndroidToolchain` 安装便携 JDK 17 与 Android SDK 35（避免占用 C 盘空间）。
- [ ] 初始化 Gradle 8.10.2 + AGP 8.7.3 + Kotlin 2.0.21 + Compose BOM + Room + Media3 + OkHttp + Coil 工程骨架，配置 `AndroidManifest.xml`（前台服务、分享接收 Intent、全屏配置变更）。

## 阶段二：核心数据与引擎层（TDD 驱动）
1. **WBI 签名与工具层**：编写单测 -> 实现 `WbiSigner`、`BiliUrlParser`（支持 BV/av/长链接/分享文案）、`RichTextParser`（表情分词 + 时间戳识别 + `@用户` 高亮）、`DanmakuParser`（deflate XML 弹幕解析）。
2. **B 站网络客户端**：编写 `MockWebServer` 单测 -> 实现 `BiliApiClient`（Cookie 持久化与预热、`nav`、二维码生成与轮询、视频详情、DASH/MP4 流解析、搜索、主评论分页、全量楼中楼分页、弹幕拉取）。
3. **Room 数据库与媒体本地缓存**：编写逻辑测试 -> 实现 `BiliDatabase`、`VideoDao`、`CommentDao`、`MediaAssetDao`、`MediaCacheManager`（SHA-256 去重下载、本地路径解析）。
4. **缓存引擎与前台服务**：实现 `CacheEngine`（支持 HTTP Range 断点续传下载 DASH 音视频流、弹幕、全量主评+楼中楼抓取、并发限速防风控、增量更新、媒体资产批量离线化）与 `CacheForegroundService`（通知栏进度条、暂停/继续/取消队列管理）。

## 阶段三：1:1 原版风格 Android UI 层
1. **主题与导航**：B 站粉 `#FB7299` 浅色/深色双主题，三 Tab 底部导航（缓存库 / 发现缓存 / 我的），分享 Intent 自动唤起缓存弹窗。
2. **登录与账号管理**：二维码扫码登录（含保存二维码到相册）、应用内 WebView 一键登录自动提取 Cookie、手动 Cookie 导入、存储统计与清理。
3. **发现与缓存配置页**：B 站风格搜索框 + 链接直接粘贴解析 + 搜索结果流 + 缓存配置 BottomSheet（分 P、清晰度、评论抓取上限/排序/楼中楼/配图/弹幕开关）。
4. **缓存库与下载队列页**：B 站离线缓存卡片 UI、离线搜索过滤、下载中队列页（实时阶段进度与暂停/继续/重试/删除）。
5. **播放器与离线评论区页**：
   - 顶部 Media3 ExoPlayer（`MergingMediaSource` 本地音视频直播 + 弹幕画布 + 手势进度/亮度/音量 + 倍速 + 沉浸全屏）。
   - 下方 `简介` / `评论` 双 Tab：简介页（UP主、统计、分P切换、增量更新评论）；评论页（热门/最新切换、离线关键词搜索、筛选项、1:1 评论卡片、富文本表情与时间点跳转、配图全屏缩放画廊、楼中楼半屏详情弹窗）。

## 阶段四：构建、测试与审查交付
1. 运行全部 JVM 单元测试 `./gradlew testDebugUnitTest`，确保 100% 通过。
2. 编译并生成可安装 APK（`assembleDebug` 及自签名 `assembleRelease`）。
3. 执行代码审查，核对所有权限、生命周期、内存泄漏与离线边界条件，输出最终报告与 APK 路径。
