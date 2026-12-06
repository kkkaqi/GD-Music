# GD Music Android

GD Music 需要 Android 8.0 或更新版本。已发布的 APK 位于 [Android v1.2.4 发布页](https://github.com/kkkaqi/GD-Music/releases/tag/android-v1.2.4)。以下界面说明对应 `main` 分支源码。

- **发现** 展示推荐音乐与搜索，右上角可切换搜索音源。支持网易云、QQ 音乐、酷我、TIDAL、Qobuz、JOOX、哔哩哔哩、Apple Music、YouTube Music 和 Embeat。
- **播放** 显示封面、进度、音质和两行同步歌词。点歌词可打开全屏歌词，点底部播放条的封面或歌名也可进入播放。系统媒体通知支持后台控制。
- **我的** 展示「我的喜欢」和每首歌的下载状态。点爱心或长按歌曲可收藏，长按尚未完成下载的收藏可重试。

收藏后会按所选音质自动下载。音质包含标准 128K、较高 192K、高品 320K、16bit 无损和 24bit 无损，实际音质取决于音源返回。「已下载」的歌曲可以离线播放，Embeat 曲目仅支持在线播放。

升级时请使用与手机现有版本相同签名的 APK，以保留收藏和下载。调试签名和正式签名无法相互覆盖，切换前请备份应用资料。

曲目和播放地址取决于 GD 音乐台各音源的实际返回。仅供学习交流，版权归各平台和原作者所有。[GD 音乐台](https://music.gdstudio.org/)

## 本地构建

使用 JDK 17、Android SDK 35 和 Build Tools 35.0.0。设置 `ANDROID_HOME`，或在 `local.properties` 中配置 `sdk.dir`。Windows 下，如果项目路径包含非 ASCII 字符，把 `android` 目录复制到英文路径后构建。

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

可安装的调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。正式包用 `assembleRelease` 构建，再用自己的 Android 签名密钥签名。
