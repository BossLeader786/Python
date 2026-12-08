# Python
Native Android IDE with official CPython 3.15.2 (ARM64), Kotlin, Compose and JNI. No execution server.
 
## Build
Run `python scripts/prepare_runtime.py` using Python 3.12+ to download and checksum-verify the official Android distribution. Then run Gradle 8.11.1 with Android SDK 36 and NDK 28.2.13676358: `gradle :app:assembleRelease`.
 
GitHub Actions publishes a direct Python.apk asset to Releases. This initial preview uses Android debug signing; a persistent private release key is needed for reliable updates.
 
## Scope
Editor, open/save, draft persistence, local Python execution, console, interactive input and process cancellation. ARM64 only. Arbitrary Python code runs with this app's own permissions; run only trusted code. Third-party package manager, syntax highlighting/autocomplete, graphical output, full project management and device validation are not yet implemented.
 
CPython is distributed under the Python Software Foundation license. Runtime notices are bundled during staging.
