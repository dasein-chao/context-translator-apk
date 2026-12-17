import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.google.services)
}

val localProperties = Properties().apply {
  val file = rootProject.file("local.properties")
  if (file.exists()) file.inputStream().use { load(it) }
}
val geminiApiKey: String =
  localProperties.getProperty("GEMINI_API_KEY") ?: System.getenv("GEMINI_API_KEY") ?: ""

android {
  namespace = "io.github.pastdaking.rmblr"
  // The 2026 Compose BOM requires API 37 to compile against; the app still targets 36.
  compileSdk = 37

  defaultConfig {
    // 换成自己的包名：系统里是独立应用，不再显示为原作者的 rmblr 新版本。
    // namespace 保留旧路径只为不动全部 Kotlin 包的 import，用户与系统看到的只有这行。
    applicationId = "io.github.daseinchao.contexttranslator"
    minSdk = 24
    targetSdk = 36
    // CI 每次构建传 BUILD_NUMBER=github.run_number：版本号随构建递增，
    // 系统才会提示“更新”，也能一眼看出手机装的是哪一版。
    val buildNumber = System.getenv("BUILD_NUMBER")?.trim()?.toIntOrNull()
    versionCode = 28 + (buildNumber ?: 0)
    versionName = if (buildNumber != null) "2.6.2-ctx.$buildNumber" else "2.6.2-ctx.dev"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    // OCR 识别器是本地原生库，按 ABI 各打一份。x86（32 位 Intel）早就没人用了，
    // 去掉它能省下可观的一截包体积；arm64-v8a 覆盖现在的手机，armeabi-v7a 兜底老机器，
    // x86_64 留着给模拟器。
    ndk {
      abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
    }

    // Optional build-time Gemini key, for a personal build that ships ready to use.
    // Normally this stays empty and the app asks for a key on first run, storing it on
    // the device. Set GEMINI_API_KEY in local.properties (gitignored) or the environment.
    buildConfigField("String", "GEMINI_API_KEY", "\"" + geminiApiKey + "\"")
  }

  // Release signing is read from keystore.properties, which is gitignored. Anyone can
  // clone and build a debug APK with no setup; only publishing a signed release needs
  // the file. Never commit the keystore or its passwords.
  val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
  }
  val hasSigning = keystoreProperties.getProperty("storeFile") != null

  signingConfigs {
    if (hasSigning) {
      create("release") {
        storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
        storePassword = keystoreProperties.getProperty("storePassword")
        keyAlias = keystoreProperties.getProperty("keyAlias")
        keyPassword = keystoreProperties.getProperty("keyPassword")
      }
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      if (hasSigning) signingConfig = signingConfigs.getByName("release")
    }
    debug { }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // 游戏/视频画面翻译：本机离线 OCR（拉丁字母模型，随 APK 打包，不走 Google Play 服务）
  // 本机离线 OCR：四个识别器都随包打进来，不联网、不走 Play 服务。
  // 拉丁模型覆盖英文/法/德/西/俄等所有拉丁字母语言（英文游戏最常用，最快）；
  // 日文、韩文、中文各有自己的模型，App 会自动判断画面用的是哪种。
  implementation("com.google.mlkit:text-recognition:16.0.1")
  implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
  implementation("com.google.mlkit:text-recognition-korean:16.0.1")
  implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  // 单测要真跑 JSON 解析：Android 自带的 org.json 在电脑上只是空壳，
  // 一调用就抛 "not mocked"。这里换成真的实现，纯 JVM 下也能测。
  testImplementation("org.json:json:20240303")
}
