# MediaFlow

MediaFlow — download, play, subtitle, edit and convert media.

## Android (Downloader + Converter)

The Android app is in [`android/`](android). Every push builds the APK automatically with GitHub Actions
and publishes it on the [Releases](../../releases) page.

* **arm64** — most phones (2017 and newer)
* **arm32** — older phones
* **universal** — works everywhere (bigger)

Downloads use [yt-dlp](https://github.com/yt-dlp/yt-dlp) through
[youtubedl-android](https://github.com/JunkFood02/youtubedl-android) (GPL-3.0); conversions use FFmpeg.
