# Python
Native ARM64 Android IDE, using the official CPython 3.15.2 runtime, Kotlin, Compose and JNI.

## Features in 1.1 preview
- Project explorer, folders, multiple editor tabs, syntax colors, indentation, symbol row, save and file/folder import.
- Python execution and interactive input, process stop, scoped terminal commands.
- HTML/CSS/JavaScript browser preview with local assets and localhost server support.
- Experimental pip wheel installation into project-local .packages; not a full shell. Only compatible wheels; native extensions, SSL, Flask and bots require device validation.
- No remote execution service. Internet permission is used for package downloads and scripts.
- Only localhost and project assets are supported in the built-in preview. No native JavaScript bridge.
- Imported folders are copied into app-private workspaces, not synchronized with their originals.

## Build
Run python scripts/prepare_runtime.py (Python 3.12+), then Gradle 8.11.1 :app:assembleRelease.
GitHub Actions verifies APK signing and publishes Python.apk directly in Releases.
Initial builds use temporary debug signing; updating may require uninstalling (back up files first). A persistent private release key is needed for dependable updates.
Node.js/npm, full Linux shell, background service, debugger and autocomplete are not implemented. Device testing pending.
