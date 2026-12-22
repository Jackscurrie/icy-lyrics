plugins { id("com.android.library") }

// This library has no production code or app dependency. Its instrumentation
// runs inside its own test APK and observes the separately installed release.
android {
  namespace = "com.icy.lyrics.releasesmoke"
  compileSdk = 36
  defaultConfig {
    minSdk = 30
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

dependencies {
  androidTestImplementation("androidx.test.ext:junit:1.3.0")
  androidTestImplementation("androidx.test:core:1.7.0")
  androidTestImplementation("androidx.test:runner:1.7.0")
  androidTestImplementation("androidx.test.uiautomator:uiautomator:2.4.0")
}
