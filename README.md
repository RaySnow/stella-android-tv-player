# Stella Android TV 播放器

中文 · [English](README.en.md)

在 Android TV 上播放本地和 NAS（SMB 协议）里的**电影、电视剧和音乐**。用遥控器添加片源、浏览片库和控制播放。NAS 上的内容可以直接串流，媒体文件留在原来的位置。

**[下载 Android TV APK](https://github.com/RaySnow/stella-android-tv-player/releases)** · [安装与构建](#安装) · [第三方项目与授权](THIRD_PARTY.md)

## 播放功能

- **片源**支持电视本地目录、可访问的 USB 存储和 NAS 的 SMB 共享。可填写共享路径及账号密码。
- **电影和电视剧**支持海报片库、按季选集、续播、排序、内嵌字幕，以及同目录的 SRT、ASS 字幕。可读本地 NFO 和海报，按需配置 TMDB 识别并补齐资料。
- **音乐**支持按歌曲、专辑、歌手浏览，也能从收藏、最近播放或手动添加歌曲的播放列表开始播放。支持列表循环、随机和单曲循环。
- **歌词和唱歌模式**支持自动加载同目录里的同名 LRC、全屏歌词动效和播放样式。唱歌模式在设备上分离人声和伴奏，可切换原曲、仅伴奏或调整人声音量。分离结果保存在应用缓存，原音频文件保留。

## 界面截图

截图使用测试片库。

| 电影片库 | 电视剧片库 |
| --- | --- |
| ![电影片库的海报列表](docs/screenshots/movies.png) | ![电视剧片库的海报列表](docs/screenshots/series.png) |
| **音乐首页** | **音乐播放与歌词** |
| ![左侧是正在播放，右侧是歌曲列表](docs/screenshots/music.png) | ![音乐播放界面的封面、歌词与控制栏](docs/screenshots/lyrics.png) |

## 安装

1. 打开 [GitHub 下载页](https://github.com/RaySnow/stella-android-tv-player/releases)，从版本的 Assets 下载 APK。独立版支持 Android 12 及以上的 ARM64 及 x86-64 设备，可与设备原有的 Stella 播放器并装。
2. 在电视上通过文件管理器打开 APK 安装，也可通过已启用调试的电脑执行 `adb install Stella-Android-TV-Player-v0.1.0.apk`。
3. 从电视应用列表打开「Stella 播放器」。在「片源管理」中添加本地目录或 SMB 共享，回到片库后按刷新即可扫描。

SMB 共享可填 NAS 主机名或 IP、共享名、可选子目录及账号。想自动加载歌词时，将 `曲名.lrc` 与对应音频放在同一目录。想启用线上识别时，在「联网影片识别」填写自己的 TMDB 读取令牌。应用提供 API 和图片地址配置。

## 从源码构建

需要 JDK 17 或更新版本、Android SDK 36 和 Python 3。根目录中的 Gradle Wrapper 会使用本项目固定的 Gradle 版本。

```sh
python3 scripts/fetch-libvlc.py
./gradlew assembleDebug
```

Windows 请使用 `py -3 scripts\fetch-libvlc.py` 和 `gradlew.bat assembleDebug`。调试 APK 位于 `build/outputs/apk/debug/`。发布签名由发布者单独保管。

## 使用授权

本项目公开源码，个人非商业使用免费。商业用途需要联系作者取得书面付费授权。第三方组件保留各自的许可证。详见 [项目许可证](LICENSE) 和 [作者主页](https://github.com/RaySnow)。

## 开源致谢

感谢 VideoLAN、AndroidX、SMBJ、OkHttp、ONNX Runtime、Ultimate Vocal Remover 和 Fosfora 等开源项目，本项目基于以上开源项目构建。 [第三方项目与许可证清单](THIRD_PARTY.md)

## 支持作者

如果播放器帮你把家里的片库搬上电视，欢迎用微信或支付宝扫码，请作者喝杯咖啡。

| 微信支付 | 支付宝 |
| --- | --- |
| <a href="docs/support/wechat-pay.png"><img src="docs/support/wechat-pay.png" width="250" alt="微信收款码"></a> | <a href="docs/support/alipay.png"><img src="docs/support/alipay.png" width="250" alt="支付宝收款码"></a> |

也欢迎试试我做的其他项目。 [Lionote](https://www.lionote.com) · [Stella](https://www.stella.ai)
