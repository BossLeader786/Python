plugins { id("com.android.library") }

android {
    namespace = "jackpal.androidterm.emulatorview"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // Existing upstream APIs remain in use on older Android versions.
        baseline = file("lint-baseline.xml")
    }
}
