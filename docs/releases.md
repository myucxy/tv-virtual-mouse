# 发布与更新

向 GitHub 推送 `vMAJOR.MINOR.PATCH` 形式的正式版 Tag 后，GitHub Actions 会构建、检查并用项目的正式证书签名。构建成功后会创建同名 Release，上传 `tv-virtual-mouse.apk`。

```sh
git tag v0.1.1
git push origin v0.1.1
```

请使用高于上一正式版本的 Tag。Android `versionCode` 由 Tag 换算，公式为 `MAJOR × 1000000 + MINOR × 1000 + PATCH`。`MINOR` 和 `PATCH` 范围为 0–999，结果须在 1–2100000000 之间。

Actions 使用 `ANDROID_RELEASE_KEYSTORE_BASE64` 和 `ANDROID_RELEASE_KEYSTORE_PASSWORD` 两项仓库 Secret。前者是 PKCS#12 签名库的 Base64，别名为 `tv-virtual-mouse`。请妥善保管签名库与密码，后续版本需要同一证书，才能保留已安装应用的配置并覆盖升级。

正式版默认在打开应用时检查 GitHub 最新正式版，每 24 小时完成一次检查。也可到「设置和备份 → 应用更新」手动检查或关掉自动检查。发现新版本后，选择「下载并安装」，应用会核对 GitHub 提供的 APK SHA-256、包名、版本和签名，然后进入 Android 安装确认界面。首次安装更新时，安卓电视可能会要求允许本应用安装未知应用。此流程无需 ADB。

调试 APK 的签名与正式版不同。从调试版迁移时，请先从「设置和备份 → 导出配置」备份映射等设置，卸载调试版，安装正式 APK，再通过「恢复配置」导入。系统授予调试版的无障碍等权限需要重新启用。
