# Stella Android TV 播放器

中文 · [English](README.en.md)

Stella 是一款 Android TV **电影和电视剧播放器**。用遥控器浏览电视本地存储、USB 存储和 NAS（SMB）里的片库，打开影片直接播放。

**[下载 Android TV APK](https://github.com/RaySnow/stella-android-tv-player/releases)** · [安装与构建](#安装) · [第三方项目与授权](THIRD_PARTY.md)

## 播放功能

- **片源**支持添加本地目录、可访问的 USB 存储和 NAS 的 SMB 共享。NAS 上的影片可以直接串流播放。
- **片库**按电影和电视剧整理海报。可在「最近」查看播放记录和新导入的影片，或在分类页按名称、导入时间、影片时间和评分排序。
- **播放**支持按季选集、断点续播、内嵌字幕及同目录的 SRT、ASS 字幕。
- **影片资料**支持读取本地 NFO 和海报，也可配置 TMDB 来识别影片并补全资料。

## 界面截图

![最近页首屏，显示近期播放和电影、电视剧海报](docs/screenshots/recent.png)

| 电影片库 | 电视剧片库 |
| --- | --- |
| ![电影片库的海报列表](docs/screenshots/movies.png) | ![电视剧片库的海报列表](docs/screenshots/series.png) |

截图使用演示片库。 [Cinemeta 影片资料与海报](https://stremio.github.io/stremio-addon-sdk/advanced.html) · [《沙丘2》剧照由华纳兄弟提供](https://www.thecrimson.com/image/2024/3/19/dune-two-chalamet-zendaya-denis-villenueve-sequel-austin-butler-img/)

## 安装

1. 打开 [GitHub 下载页](https://github.com/RaySnow/stella-android-tv-player/releases)，从版本的 Assets 下载 APK。独立版支持 Android 12 及以上的 ARM64 及 x86-64 设备，可与设备原有的 Stella 播放器并装。
2. 在电视上通过文件管理器打开 APK 安装。电视启用调试后，也可在电脑上使用 `adb install` 安装下载的 APK。
3. 从电视应用列表打开「Stella 播放器」。在「片源管理」中添加本地目录或 SMB 共享，回到片库后按刷新即可扫描。

SMB 共享可填 NAS 主机名或 IP、共享名、可选子目录及账号。想启用线上识别时，在「联网影片识别」填写自己的 TMDB 读取令牌。应用提供 API 和图片地址配置。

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

感谢 VideoLAN、AndroidX、SMBJ 和 OkHttp 等开源项目。 [第三方项目与许可证清单](THIRD_PARTY.md)

## 支持作者

如果播放器帮你把家里的片库搬上电视，欢迎用微信或支付宝扫码，请作者喝杯咖啡。

| 微信支付 | 支付宝 |
| --- | --- |
| <a href="docs/support/wechat-pay.png"><img src="docs/support/wechat-pay.png" width="250" alt="微信收款码"></a> | <a href="docs/support/alipay.png"><img src="docs/support/alipay.png" width="250" alt="支付宝收款码"></a> |

也欢迎试试我做的其他项目。 [Lionote](https://www.lionote.com) · [Stella](https://stellanet.ai/)
