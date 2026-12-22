# 发布流程约定

## “更新推送”

- 只提交并推送源码到 GitHub `main`。
- 不修改 `versionName` 或 `versionCode`。
- 不构建/上传发布 APK，不创建或移动 tag，不创建/修改 GitHub Release。

## “发包推送”

- 构建并验证签名版 APK，提交并推送源码到 `main`。
- 创建对应版本的 Git tag 和 GitHub Release，并将 APK 附加到 Release。
- 默认按最新已发布版本自动递增 `versionName` 的补丁号；用户明确指定版本号时按指定值。
- `versionCode` 始终单调递增，以保证 Android 可升级安装；即使用户指定回退 `versionName`，也不得降低 `versionCode`。

## 提交与发布说明

- Git 提交标题使用中文，并采用 `fix:`、`feat:` 等类型前缀。
- Release Notes 不添加单独的“构建信息”栏目。
