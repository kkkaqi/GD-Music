# GD Music Android

GD Music 需要 Android 8.0 或更新版本。请从 [Android v1.2.4 发布页](https://github.com/kkkaqi/GD-Music/releases/tag/android-v1.2.4) 下载当前正式版 APK。以下说明对应 v1.2.5 源码，正式签名的 APK 尚未发布。

- **发现** 展示推荐音乐与搜索，右上角可切换搜索音源。支持网易云、酷狗音乐、咪咕音乐、街声、Audius、TIDAL、Qobuz、哔哩哔哩、Apple Music、YouTube Music 和 Embeat。
- **播放** 显示封面、进度、音质和两行同步歌词。点歌词可打开全屏歌词，点底部播放条的封面或歌名也可进入播放。系统媒体通知支持后台控制。
- **我的** 展示「我的喜欢」和每首歌的下载状态。点爱心或长按歌曲可收藏，长按尚未完成下载的收藏可重试。

收藏后会按所选音质自动下载。音质包含标准 128K、较高 192K、高品 320K、16bit 无损和 24bit 无损，实际音质取决于音源返回。「已下载」的歌曲可以离线播放，街声、Audius 和 Embeat 曲目仅支持在线播放。下载文件在应用私有目录中按「歌名 - 歌手」命名，重名会追加序号。

「我的」页面提供「取消喜欢时自动删除本地音频」开关，默认关闭，取消喜欢会保留已下载的音频。开启后再取消喜欢，会停止下载并删除该曲目在应用内的所有音质文件。之前取消喜欢时保留的文件不受影响。

升级时请使用与手机现有版本相同签名的 APK，以保留收藏和下载。调试签名和正式签名无法相互覆盖，切换前请备份应用资料。

酷狗、咪咕、街声和 Audius 直连平台，其他音源优先使用 [GD 音乐台](https://music.gdstudio.org/)。网易云、Apple Music、Qobuz、哔哩哔哩和 YouTube Music 还会在 GD 未命中时查询备用目录。YouTube 的备用结果来自视频搜索。详见[音源说明](../README.md)。

在线查询失败或无结果时先查同平台的本地收藏。仍无匹配会将关键词发送给咪咕查询，原先选择咪咕时改查酷狗。结果栏标明真实来源。搜索保留平台返回的 VIP、付费和受限曲目，标有限制的歌曲只收藏、不自动下载。旧收藏和本地文件保留原音源标识。仅供学习交流，版权归各平台和原作者所有。

## 本地构建

使用 JDK 17、Android SDK 35 和 Build Tools 35.0.0。设置 `ANDROID_HOME`，或在 `local.properties` 中配置 `sdk.dir`。Windows 下，如果项目路径包含非 ASCII 字符，把 `android` 目录复制到英文路径后构建。

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

可安装的调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。正式包用 `assembleRelease` 构建，再用自己的 Android 签名密钥签名。
