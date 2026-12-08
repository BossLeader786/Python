# Python Android IDE

Python edits and runs projects locally on Android 7 and later. The distributed APK targets Android 16 and contains the ARM64 build of official CPython 3.15.2.

- The Sora editor retains each open file's text, selection, scroll and undo history while the app is open. The app restores the project and tabs and saves changed source files atomically.
- The explorer works on the existing `files/workspaces` directory. Storage Access Framework imports copy documents into that workspace. Export writes a ZIP to a destination you choose.
- Terminal sessions use the Android shell and a native PTY. The shell, editor and Python use the same workspace files. Scripts run as normal foreground child processes of the persistent shell. Terminal history and transcripts have different lifetimes. Each shell records command history, and its live screen and subprocesses are owned by the app.
- Python runs offline. The `pip` shell function installs compatible wheels into each project's `.packages` directory. Downloads require connectivity. Platform-specific wheels must support Android, the installed Python version and the device ABI. Android's shell tools determine which system commands are available.
- HTML runs in a WebView, with browser JavaScript and CSS. Resolution presets set the dimensions of an actual iframe viewport in CSS pixels. The external browser uses the same local page while the preview server is open.
- Completion uses TextMate grammar data, document identifiers, contextual keywords and snippets. A full language server, a debugger and Node.js execution are outside this release.

## Build and test

Use JDK 17, Python 3.12 or later, Android SDK 36, Build Tools 36.0.0, NDK 28.2.13676358 and CMake 3.22.1. Set `ANDROID_HOME` or add the SDK location to `local.properties`.

```sh
python scripts/prepare_runtime.py
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

For an x86_64 emulator, prepare the matching CPython archive before running the instrumentation tests:

```sh
python scripts/prepare_runtime.py --abi x86_64
./gradlew -PpythonAbi=x86_64 :app:connectedDebugAndroidTest
```

Debug builds use a separate application ID and can install alongside an existing Python release.

The GitHub workflow builds ARM64 and tests an x86_64 Android emulator on API 24 and 36. A push to `main` publishes the standalone `Python.apk` after all jobs pass and compatible signing is configured. The workflow also exposes a manual publish option. Publishing needs the previous APK's signing key. Store the keystore as `ANDROID_KEYSTORE_BASE64` and supply `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` as GitHub Actions secrets. The workflow verifies that the signer matches the published 1.2.0 APK so existing installs can upgrade in place.

Existing installations that were signed with an unavailable temporary key need a project export before any reinstall. The app preserves the data directory during installations signed with the matching key. It also imports older internal `projects` files on first launch when no file at the destination already exists.

## Third-party sources

- [CPython Android binaries](https://www.python.org/downloads/android/) and [pip](https://pypi.org/project/pip/). The staging script checks pinned SHA-256 digests before use.
- [Sora Editor](https://github.com/Rosemoe/sora-editor) is LGPL-2.1-or-later. Its source and build instructions are available upstream. The app source and the Gradle configuration are available here for rebuilding against a modified editor library.
- [Android Terminal Emulator](https://github.com/jackpal/Android-Terminal-Emulator/tree/35188f8a8b57989a4a4ec9485e11187b46be26d9/emulatorview) is Apache-2.0. Its vendored Java view is in `terminal-emulator`. The app adds Android API compatibility fixes and bundled font support.
- [VS Code 1.109.0](https://github.com/microsoft/vscode/tree/1.109.0/extensions) supplies the TextMate grammars. Original grammar revisions are recorded in their headers.
- [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) is SIL OFL 1.1. File type icons are available through [Simple Icons](https://github.com/simple-icons/simple-icons).

Bundled credits and license text are in the APK's `assets/licenses` and `assets/python` directories.
