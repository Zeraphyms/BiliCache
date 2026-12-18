# BiliCache（哔哩缓存）Android APK 设计文档

## 1. 产品目标
打造一款精简、高还原原版 B 站 Android 客户端体验的离线缓存 APK，**只保留三大核心能力**：
1. **缓存视频 + 弹幕 + 完整评论区**（包含头像、挂件、等级/大会员/粉丝牌、静态/动态表情包、评论配图、置顶、UP主赞过、完整楼中楼）。
2. **离线观看视频**（1:1 复刻 B 站安卓播放器布局与手势、倍速、全屏、本地弹幕渲染、时间点跳转）。
3. **离线完整刷评论区**（点开视频即可像原版 B 站一样在播放器下方切换 `简介` / `评论`，刷热评/最新、展开楼中楼半屏弹窗、看大图、本地全文搜索）。

---

## 2. 整体架构

```
app/
├── data/
│   ├── api/            # B站 API 客户端、WBI 签名、Cookie 管理、链接解析、弹幕解析
│   ├── db/             # Room SQLite（视频表、分P表、评论表、媒体资源表）
│   ├── model/          # 领域模型 & B站 JSON DTO
│   └── cache/          # 内容寻址媒体缓存、断点续传下载器、评论全量抓取引擎
├── service/            # 前台下载服务 CacheForegroundService + 下载队列状态机
├── ui/
│   ├── theme/          # B站官方浅色/深色主题 (#FB7299)
│   ├── library/        # 「缓存库」首页（已缓存列表 + 正在缓存进度条 + 分享接收）
│   ├── discover/       # 「缓存/发现」页（B站搜索 + 链接解析 + 清晰度/评论配置弹窗）
│   ├── player/         # 「视频播放页」（ExoPlayer + 弹幕画布 + 手势 + 简介/评论Tab）
│   ├── comments/       # 「1:1 评论区」（富文本表情/时间戳渲染、配图画廊、楼中楼半屏窗）
│   └── profile/        # 「我的」（扫码/WebView/Cookie登录、存储空间与设置）
└── util/               # 格式化工具、时间戳解析、富文本分词器
```

---

## 3. 核心技术选型

| 模块 | 选型 | 理由 |
|---|---|---|
| 语言与 UI | Kotlin + Jetpack Compose + Material 3 | 原生 120fps 列表滚动，完美实现播放器下方 Tab 与半屏评论弹窗联动 |
| 视频播放 | AndroidX Media3 ExoPlayer (`MergingMediaSource`) | 原生零等待直播本地 `video.m4s + audio.m4s`（同官方 B 站架构），同时兼容单文件 `.mp4` |
| 本地数据库 | Room (SQLite) | 索引化存储万级评论与楼中楼关系，毫秒级按热度/时间排序、筛选与关键词搜索 |
| 媒体离线化 | 全局 SHA-256 去重文件存储 + Coil (含 GIF/WebP) | 头像、表情包跨视频全局复用，彻底防外链失效，支持动图表情 |
| 后台下载 | Android Foreground Service + HTTP Range 断点续传 | 息屏/切后台不断链，评论抓取保存游标支持中断续抓与增量更新 |
| 登录鉴权 | WebView 一键登录 + 扫码登录（支持存相册扫码）+ Cookie 导入 | 单手机 3 秒完成登录，解锁 1080P 视频与完整评论区翻页 |

---

## 4. 关键数据表设计 (Room SQLite)

1. **`cached_videos`**：视频元信息（`bvid` PK, `aid`, `cid`, `title`, `desc`, `coverUrl`, `coverLocalPath`, `durationSec`, `pubdate`, `ownerMid`, `ownerName`, `ownerFaceLocalPath`, `viewCount`, `danmakuCount`, `likeCount`, `coinCount`, `favCount`, `shareCount`, `replyCountTotal`, `cachedCommentCount`, `qualityDesc`, `videoFilePath`, `audioFilePath`, `danmakuFilePath`, `totalSizeBytes`, `status`, `progress`, `statusMessage`, `commentNextOffset`, `commentSyncComplete`, `lastPlayedPosMs`, `createdAt`, `updatedAt`）。
2. **`cached_pages`**：多 P 分集表（`bvid`, `cid`, `page`, `partTitle`, `durationSec`, `videoFilePath`, `audioFilePath`, `danmakuFilePath`, `status`, `progress`, `sizeBytes`）。
3. **`cached_comments`**：评论主表（`rpid` PK, `oid`, `rootRpid`, `parentRpid`, `mid`, `uname`, `avatarUrl`, `avatarLocalPath`, `pendantUrl`, `pendantLocalPath`, `level`, `isSeniorMember`, `vipType`, `vipLabelText`, `fanMedalName`, `fanMedalLevel`, `fanMedalColor`, `isUpOwner`, `isTop`, `isUpLiked`, `isUpReplied`, `likeCount`, `ctime`, `location`, `message`, `emotesJson`, `picturesJson`, `rcount`, `hotOrder`, `replyToUname`）。
4. **`media_assets`**：全局去重媒体资源映射表（`url` PK, `localPath`, `sizeBytes`, `assetType`）。

---

## 5. 1:1 复刻原版 B 站体验的关键细节

- **Android 分享联动**：注册 `ACTION_SEND (text/plain)`，在官方 B 站 App 点「分享 → 哔哩缓存」，自动解析 `b23.tv` 并弹出缓存画质/评论选项。
- **播放器手势与弹幕**：左右滑动调节进度、左侧上下亮度、右侧上下音量、双击暂停/快进退、横屏全屏沉浸模式、本地 XML 弹幕开关、倍速调节、记忆播放进度。
- **评论区细节**：
  - 置顶标签、UP主标签、大会员粉色昵称、LV0-LV6 彩色徽章 + 硬核闪电、粉丝勋章、IP 属地、UP主觉得很赞。
  - 行内静态/动态表情包 & 大表情混排、九宫格评论配图点击全屏缩放及保存到相册。
  - 评论中的视频时间点（如 `01:23`）高亮蓝色，**点击直接跳转顶部正在播放的视频到该秒**。
  - 点击任意评论回复预览区，从播放器下方弹出**原版半屏楼中楼详情弹窗**，顶部视频持续播放。
  - 支持离线**搜索评论、按热度/时间排序、只看 UP 主、只看带图**，联网时支持**增量补抓新评论（保留旧评不丢失）**。
