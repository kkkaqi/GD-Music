# GD Music Android

GD Music 需要 Android 8.0 或更新版本。[下载 v1.0.0 正式版 APK](https://github.com/kkkaqi/GD-Music/releases/download/v1.0.0/GD-Music-Android-1.0.0.apk) · [发布页与校验文件](https://github.com/kkkaqi/GD-Music/releases/tag/v1.0.0)

> **本次 v1.0.0 启用新签名。** 包名仍为 `org.gdmusic.android`。旧签名版本和调试版无法直接覆盖安装，卸载会清除应用内的收藏和离线音频。请先确认数据已有可恢复的备份，再决定是否更换。此后使用同一正式签名和递增的 `versionCode` 发布更新。

正式签名证书的 SHA-256 指纹为 `2dba83e2913880aa651d8f0d4367c7e4475c7259f8d5d25d0f6d113a0b4b400b`。

- **发现** 展示推荐音乐与搜索，右上角可切换搜索音源。支持网易云、酷狗音乐、咪咕音乐、JOOX、街声、Audius、TIDAL、Qobuz、哔哩哔哩、Apple Music、YouTube Music 和 Embeat。
- **播放** 显示封面、进度、音质和两行同步歌词。点歌词可打开全屏歌词，点底部播放条的封面或歌名也可进入播放。系统媒体通知支持后台控制。
- **我的** 展示「我的喜欢」和每首歌的下载状态。点爱心或长按歌曲可收藏，长按尚未完成下载的收藏可重试。

收藏后会按所选音质自动下载。音质包含标准 128K、较高 192K、高品 320K、16bit 无损和 24bit 无损，实际音质取决于音源返回。「已下载」的歌曲可以离线播放，街声、Audius 和 Embeat 曲目仅支持在线播放。下载文件在应用私有目录中按「歌名 - 歌手」命名，重名会追加序号。

「我的」页面提供「取消喜欢时自动删除本地音频」开关，默认关闭，取消喜欢会保留已下载的音频。开启后再取消喜欢，会停止下载并删除该曲目在应用内的所有音质文件。之前取消喜欢时保留的文件不受影响。

酷狗、咪咕、街声和 Audius 直连平台，网易云、JOOX、哔哩哔哩的搜索和在线播放使用 [GD 音乐台](https://music.gdstudio.xyz/) 公共 API，每 10 秒最多 5 次，每分钟最多 10 次。其他 GD 音源保留网页接口。网易云、Apple Music、Qobuz、哔哩哔哩和 YouTube Music 还会在 GD 未命中时查询备用目录。YouTube 的备用结果来自视频搜索。详见[音源说明](../README.md)。

在线查询失败或无结果时先查同平台的本地收藏。仍无匹配时依次尝试咪咕、酷狗和 JOOX，TIDAL 和 Qobuz 优先尝试 JOOX。结果栏标明真实来源。长按支持的曲目可选择「在原平台打开」。搜索保留平台返回的 VIP、付费和受限曲目，标有限制的歌曲只收藏、不自动下载。旧收藏和本地文件保留原音源标识。仅供学习交流，版权归各平台和原作者所有。

## 本地构建

使用 JDK 17、Android SDK 35 和 Build Tools 35.0.0。设置 `ANDROID_HOME`，或在 `local.properties` 中配置 `sdk.dir`。Windows 下，如果项目路径包含非 ASCII 字符，把 `android` 目录复制到英文路径后构建。

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

可安装的调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 正式发布

维护者在已配置签名的 Windows 账户下使用 PowerShell 7，设置 `JAVA_HOME` 和 `ANDROID_HOME` 后，在 Android 项目目录执行以下命令。

```powershell
.\gradlew.bat testReleaseUnitTest assembleRelease
if ($LASTEXITCODE -eq 0) { .\sign-release.ps1 }
```

签名脚本读取用户目录 `.android\gd-music-release` 下的 PKCS#12 密钥库和 Windows DPAPI 保护的口令，核对证书指纹后生成 `app/build/outputs/apk/release/GD-Music-Android-<版本>.apk`。缺少原密钥或指纹不符时停止发布。请从独立备份恢复原签名，切勿将密钥、口令或恢复文件提交到仓库或发布页。
