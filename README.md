# Veyr Mobile

Native Android music player for Android 7+ with local playback, playlists, synced lyrics, artwork colors, YouTube and SoundCloud search. Package `tessych.veyr.mobile`. Russian and English follow the device language. Android 13+ also supports per-app language selection.

## Build

Install JDK 17, Android SDK platform 36, Build Tools 36.1.0, Python 3.9+, curl, zip and unzip. Set ANDROID_HOME to the Android SDK directory and run `./build-native.sh`. See [test instructions](tests/README.md).

GitHub Actions builds a debug APK on main, pull requests and manual runs. Each successful push build on main automatically publishes the APK and checksum to [GitHub Releases](https://github.com/tessych/Veyr-Mobile/releases/latest) under a unique build tag. Version tags starting with v still publish named releases. Install the APK from Releases for in-place updates starting with 0.4.4. The release job signs it with the persistent key and verifies the certificate. Intermediate Actions artifacts and earlier CI releases use temporary keys and are incompatible. Do not uninstall an existing copy without backing up your data.

Font license notices are under app/src/main/assets/licenses. The build fetches checksum-pinned yt-dlp and youtubedl-android dependencies.
