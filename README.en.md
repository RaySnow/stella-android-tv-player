# Stella Android TV Player

[中文](README.md) · English

Stella is an Android TV player for **movies and TV series**. Use your remote to browse and play videos stored on your TV, a USB drive, or a NAS with an SMB share.

**[Download the Android TV APK](https://github.com/RaySnow/stella-android-tv-player/releases)** · [Installation](#installation) · [Third-party licenses](THIRD_PARTY.md)

## Features

- **Sources.** Add local folders, accessible USB drives, and SMB shares. Stream videos directly from your NAS.
- **Library.** Browse movie and TV posters, or open Recent to find watch history and newly imported videos. Sort either catalog by title, date added, release date, or rating.
- **Playback.** Pick episodes by season, resume where you left off, and use embedded subtitles or SRT and ASS files stored alongside your videos.
- **Metadata.** Read local NFO files and artwork, or configure TMDB to identify videos and fill in missing details.

## Screenshots

![Recent screen with watch history, movies, and TV series](docs/screenshots/recent.png)

| Movie library | TV series library |
| --- | --- |
| ![Movie library with posters](docs/screenshots/movies.png) | ![TV series library with posters](docs/screenshots/series.png) |

The screenshots show the Chinese interface with a demo library. [Cinemeta metadata and artwork](https://stremio.github.io/stremio-addon-sdk/advanced.html) · [Dune: Part Two still courtesy of Warner Bros.](https://www.thecrimson.com/image/2024/3/19/dune-two-chalamet-zendaya-denis-villenueve-sequel-austin-butler-img/)

## Installation

1. Download the APK from the **Assets** section of a [GitHub release](https://github.com/RaySnow/stella-android-tv-player/releases). The standalone app supports ARM64 and x86-64 devices running Android 12 or later. It can be installed alongside a preinstalled Stella player.
2. Open the APK in your TV's file manager. If Android debugging is enabled on the TV, you can also install the downloaded APK from your computer with `adb install`.
3. Open Stella Player from the TV app list. Use **Media Sources (片源管理)** to add a local folder or SMB share, then use **Refresh (刷新)** to scan your library.

For SMB, enter your NAS hostname or IP address, the share name, and any subfolder or sign-in details you need. To enable online metadata lookup, add your own TMDB read access token under **Online Media Identification (联网影片识别)**. The API and image endpoints can be configured there.

## Build from source

You'll need JDK 17 or later, Android SDK 36, and Python 3. The Gradle Wrapper uses the version pinned by this project.

```sh
python3 scripts/fetch-libvlc.py
./gradlew assembleDebug
```

On Windows, run `py -3 scripts\fetch-libvlc.py` followed by `gradlew.bat assembleDebug`. The debug APK appears under `build/outputs/apk/debug/`. Official releases use a separate signing key.

## License

The source code is publicly available and free for personal, noncommercial use. Commercial use requires written authorization and a paid license from the author. Third-party components retain their respective licenses. [Project license](LICENSE) · [Contact RaySnow](https://github.com/RaySnow)

## Acknowledgments

Thanks to the open-source projects this player is built on, including VideoLAN, AndroidX, SMBJ, and OkHttp. [Third-party projects and licenses](THIRD_PARTY.md)

## Support the author

If Stella helps you enjoy your media library on TV, you can buy me a coffee. [Support Stella via PayPal](https://paypal.me/StellaTVPlayer)

You can also check out my other projects. [Lionote](https://www.lionote.com) · [Stella](https://stellanet.ai/)
