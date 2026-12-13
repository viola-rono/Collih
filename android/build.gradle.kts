plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
}

android {
  namespace = "com.telefam.company.android"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    minSdk = 24
    consumerProguardFiles("consumer-rules.pro")
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  val ndkDir = System.getenv("ANDROID_NDK_HOME")
    ?: System.getenv("ANDROID_SDK_ROOT")?.let { "${it}/ndk" }?.let { file(it) }
      ?.listFiles()?.firstOrNull()?.absolutePath
  if (ndkDir != null && file("../core-cpp/CMakeLists.txt").exists()) {
    externalNativeBuild {
      cmake {
        path = file("../core-cpp/CMakeLists.txt")
        version = "3.22.1"
      }
    }
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.okhttp)
  implementation(libs.play.integrity)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)
  testImplementation(libs.junit)
}
