# Stella Android TV Player

[中文](README.md) · English

Play **movies, TV series, and music** on Android TV from local storage or an SMB share on your NAS. Use your TV remote to add sources, browse your library, and control playback. Media streams directly from the NAS.

**[Download the Android TV APK](https://github.com/RaySnow/stella-android-tv-player/releases)** · [Installation](#installation) · [Third-party licenses](THIRD_PARTY.md)

## Features

- **Sources.** Add local folders, accessible USB drives, and SMB shares. SMB setup supports a shared path and login credentials.
- **Movies and TV.** Browse posters, pick episodes by season, resume playback, and sort the library. Use embedded subtitles or SRT and ASS files alongside your videos. The library reads local NFO files and artwork, and can fetch additional information from TMDB.
- **Music.** Browse by song, album, or artist. Play from favorites, recently played tracks, or a playlist you fill yourself. Playback modes include repeat all, shuffle, and repeat one.
- **Lyrics and karaoke.** Automatically load an LRC file with the same name as the song. Choose from several playback layouts and full-screen lyric effects. Karaoke mode separates vocals and accompaniment on the device so you can hear the original, play the backing track, or adjust vocal volume. The app caches the separated tracks and preserves the original audio file.

## Screenshots

These screenshots show the Chinese interface with a sample media library.

| Movie library | TV series library |
| --- | --- |
| ![Movie library with posters](docs/screenshots/movies.png) | ![TV series library with posters](docs/screenshots/series.png) |
| **Music library** | **Music playback and synced lyrics** |
| ![Now playing beside the song list](docs/screenshots/music.png) | ![Album art, synced lyrics, and playback controls](docs/screenshots/lyrics.png) |

## Installation

1. Download the APK from the **Assets** section of a [GitHub release](https://github.com/RaySnow/stella-android-tv-player/releases). The standalone app supports ARM64 and x86-64 devices running Android 12 or later. It can be installed alongside a preinstalled Stella player.
2. Open the APK in your TV's file manager or, if Android debugging is enabled, run `adb install Stella-Android-TV-Player-v0.1.0.apk` from your computer.
3. Open Stella Player from the TV app list. Use **Media Sources (片源管理)** to add a local folder or SMB share, then use **Refresh (刷新)** to scan your library.

For SMB, enter your NAS hostname or IP address, the share name, and any subfolder or sign-in details you need. For lyrics, place `song-name.lrc` next to the audio file with the same base name. To enable online metadata lookup, add your own TMDB read access token under **Online Media Identification (联网影片识别)**. The API and image endpoints can be configured there.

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

Thanks to the open-source projects this player is built on, including VideoLAN, AndroidX, SMBJ, OkHttp, ONNX Runtime, Ultimate Vocal Remover, and Fosfora. [Third-party projects and licenses](THIRD_PARTY.md)

## Support the author

If Stella helps you enjoy your media library on TV, you can buy me a coffee. [Support Stella via PayPal](https://paypal.me/StellaTVPlayer)

You can also check out my other projects. [Lionote](https://www.lionote.com) · [Stella](https://stellanet.ai/)
