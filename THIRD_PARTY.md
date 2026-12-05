# 第三方组件与致谢

感谢以下项目和维护者。第三方代码与资源继续按原许可使用。随 APK 分发的许可文本和版权说明放在 [assets/licenses](src/main/assets/licenses)。

| 组件 | 在播放器中的用途 | 许可及来源 |
| --- | --- | --- |
| VideoLAN LibVLC / libvlcjni 3.x | 本地及 SMB 流播放、音视频解码、内嵌和外挂字幕 | LGPL-2.1。Java/JNI 接口对应 libvlc-all 3.7.5。独立 APK 采用 marint 的 [LGPL 构建和源码配方](https://github.com/marint/libvlc-lgpl/tree/174061bccd677d9faea42313a2bd6358eb865931)。 |
| AndroidX Media3 1.10.1 | 视频帧提取 | Apache-2.0。[Media3](https://github.com/androidx/media) |
| AndroidX WorkManager 2.10.5 | 片库扫描任务 | Apache-2.0。[AndroidX WorkManager](https://developer.android.com/jetpack/androidx/releases/work) |
| SMBJ 0.14.0 | 读取 SMB 共享目录、同目录元数据和字幕 | Apache-2.0。[SMBJ](https://github.com/hierynomus/smbj) |
| OkHttp 5.2.1 / Okio | 联网影视资料与海报请求 | Apache-2.0。[OkHttp](https://github.com/square/okhttp) · [Okio](https://github.com/square/okio) |

运行时依赖还包括 Kotlin、Kotlinx、AndroidX Jetpack、Guava、Error Prone、J2ObjC 注解、JSR-305 注解与 ASN One（Apache-2.0），以及 JetBrains 注解、SLF4J、Checker Framework 注解和 MBassador（MIT）、Bouncy Castle（Bouncy Castle Licence）。可用 `./gradlew dependencies --configuration releaseRuntimeClasspath` 查看完整解析结果。Gradle Wrapper 用于构建，许可为 Apache-2.0。

## LibVLC 对应源码与替换

公开 APK 使用 [固定版本的 LGPL Android AAR](https://github.com/marint/libvlc-lgpl/tree/174061bccd677d9faea42313a2bd6358eb865931)。对应的 [构建脚本](https://github.com/marint/libvlc-lgpl/blob/174061bccd677d9faea42313a2bd6358eb865931/scripts/build-lgpl-libvlc.sh) 下载和修改 [VideoLAN libvlcjni](https://code.videolan.org/videolan/libvlcjni) 及 [VLC](https://code.videolan.org/videolan/vlc) 源码，并记录如何构建和组装 AAR。请见 [LGPL-2.1](src/main/assets/licenses/libvlc-LGPL-2.1.txt) 及其中引用的 [GPL-2.0 全文](src/main/assets/licenses/GPL-2.0.txt)。

要将 APK 与兼容的修改版 LibVLC 重新组合，可以按上述配方构建自己的 AAR，将它放在 `third-party/libvlc/libvlc-lgpl.aar`，然后直接运行 `./gradlew assembleDebug` 生成用本地调试密钥签名的安装包。正式版本可用 `./gradlew assembleRelease` 生成并用自己的密钥签名。若需要同时安装多个不同签名的版本，可在 `build.gradle.kts` 中使用不同的 `applicationId`。

## 在线资料与标志

TMDB 是可选的影视资料和海报服务。本产品使用 TMDB API，未得到 TMDB 的认可或认证。TMDB 标志由 Travis Bell 设计，仓库中的标志为 SVG 转 PNG 版本，沿用 CC BY-SA 4.0。影视资料、海报和 API 的使用按各自权利和服务条款处理。 [TMDB API 条件](https://developer.themoviedb.org/docs/faq) · [标志来源](https://commons.wikimedia.org/wiki/File:Tmdb.new.logo.svg) · [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)
