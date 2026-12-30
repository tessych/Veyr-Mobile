# Veyr Mobile

Native Android music player for Android 7+ with local playback, playlists, synced lyrics, artwork colors, YouTube and SoundCloud search. Package `tessych.veyr.mobile`. Russian and English follow the device language. Android 13+ also supports per-app language selection.

## Build

Install JDK 17, Android SDK platform 36, Build Tools 36.1.0, Python 3.9+, curl, zip and unzip. Set ANDROID_HOME to the Android SDK directory and run `./build-native.sh`. See [test instructions](tests/README.md).

GitHub Actions builds a debug APK on main, pull requests and manual runs. Each successful push build on main automatically publishes the APK and checksum to [GitHub Releases](https://github.com/tessych/Veyr-Mobile/releases/latest) under a unique build tag. Version tags starting with v still publish named releases. CI creates a temporary debug key on each runner. APKs from different runs cannot update each other in place. Use a persistent local key for installations that need to retain app data.

Font license notices are under app/src/main/assets/licenses. The build fetches checksum-pinned yt-dlp and youtubedl-android dependencies.
