plugins {
  id("com.android.library")
}

android {
  namespace = "com.icy.lyrics.androidauto"
  compileSdk = 36

  defaultConfig {
    minSdk = 33
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
  // Connection status for the GitHub phone settings. Rendering uses the
  // activity launched by the host, independently of the asynchronous signal.
  api("androidx.car.app:app:1.8.0")
}
