// The Android Gradle plugin models APK-native payloads as shared libraries.
// CMake replaces this library with the CLI executable after linking.
int android_packaging_marker(void) { return 0; }
