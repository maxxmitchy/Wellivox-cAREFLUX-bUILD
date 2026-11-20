import java.io.File
import java.util.Base64
import com.careflux.build.PrepareDebugFirebaseConfigTask

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
  alias(libs.plugins.kotlin.serialization)
}

val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
val releaseKeystore = file(keystorePath)
val releaseStorePassword = System.getenv("STORE_PASSWORD")
val releaseKeyPassword = System.getenv("KEY_PASSWORD")

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }
  defaultConfig {
    applicationId = "com.aistudio.pharmacytracker.kbnywx"
    minSdk = 24
    targetSdk = 36
    versionCode = 2
    versionName = "1.0.1"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
  signingConfigs {
    create("release") {
      storeFile = releaseKeystore
      storePassword = releaseStorePassword
      keyAlias = "upload"
      keyPassword = releaseKeyPassword
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }
  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
      val releaseTaskRequested = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
      if (releaseTaskRequested) {
        if (!releaseKeystore.exists()) {
          throw GradleException("FATAL: Release keystore $keystorePath not found. Production release build failed closed.")
        }
        if (releaseStorePassword.isNullOrBlank() || releaseKeyPassword.isNullOrBlank()) {
          throw GradleException("FATAL: Production release signing credentials (STORE_PASSWORD, KEY_PASSWORD) missing. Production release build failed closed.")
        }
      }
    }
    debug {
      val customKeystore = file("${rootDir}/debug.keystore")
      val keystoreBase64 = file("${rootDir}/debug.keystore.base64")
      if (customKeystore.exists()) {
        signingConfig = signingConfigs.getByName("debugConfig")
      } else if (keystoreBase64.exists()) {
        try {
          val encodedText = keystoreBase64.readText().replace("\\s".toRegex(), "")
          val decodedBytes = Base64.getDecoder().decode(encodedText)
          customKeystore.writeBytes(decodedBytes)
          signingConfig = signingConfigs.getByName("debugConfig")
          logger.lifecycle("Successfully auto-decoded debug.keystore from base64.")
        } catch (e: Exception) {
          logger.warn("Failed to decode debug.keystore.base64: ${e.message}. Falling back to default signing.")
        }
      }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures { compose = true; buildConfig = true }

  // Consumer marketplace API is deliberately separate from the messaging gateway.
  // Blank means promotion publishing/review is unavailable; no fake host is inferred.
  val consumerApiUrl = (project.findProperty("CAREFLUX_CONSUMER_API_URL") as? String)
    ?.trim()?.takeIf { it.isNotBlank() }
    ?: System.getenv("CAREFLUX_CONSUMER_API_URL")?.trim()?.takeIf { it.isNotBlank() }
    ?: ""
  buildTypes.configureEach {
    buildConfigField("String", "CAREFLUX_CONSUMER_API_URL", "\"$consumerApiUrl\"")
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
}

// Firebase configuration is prepared only when an Android variant is actually built.
// Backend-only Gradle invocations must not need Android Firebase credentials or mutate app files.
val prepareDebugFirebaseConfig = tasks.register<PrepareDebugFirebaseConfigTask>("prepareDebugFirebaseConfig") {
  googleApiKeyProject.set(providers.gradleProperty("GOOGLE_API_KEY").orElse(""))
  googleApiKeyEnvironment.set(providers.environmentVariable("GOOGLE_API_KEY").orElse(""))
  googleApiKeySystem.set(providers.systemProperty("GOOGLE_API_KEY").orElse(""))

  firebaseApiKeyProject.set(providers.gradleProperty("FIREBASE_API_KEY").orElse(""))
  firebaseApiKeyEnvironment.set(providers.environmentVariable("FIREBASE_API_KEY").orElse(""))
  firebaseApiKeySystem.set(providers.systemProperty("FIREBASE_API_KEY").orElse(""))

  webClientIdProject.set(providers.gradleProperty("GOOGLE_WEB_CLIENT_ID").orElse(""))
  webClientIdEnvironment.set(providers.environmentVariable("GOOGLE_WEB_CLIENT_ID").orElse(""))
  webClientIdSystem.set(providers.systemProperty("GOOGLE_WEB_CLIENT_ID").orElse(""))

  // File collections deliberately tolerate absent optional local files while still
  // tracking them if they are created later (e.g. a developer adds app/google-services.json).
  rootEnvFiles.from(rootProject.layout.projectDirectory.file(".env"))
  appEnvFiles.from(layout.projectDirectory.file(".env"))
  baseGoogleServicesFiles.from(layout.projectDirectory.file("google-services.json"))
  debugGoogleServicesFile.set(layout.projectDirectory.file("src/debug/google-services.json"))
}

// preBuild/preDebugBuild cover normal debug compile, test, lint and packaging task graphs.
// The explicit Google Services dependency also protects direct invocation of the processing task.
tasks.configureEach {
  if (name == "preBuild" || name == "preDebugBuild" || name == "processDebugGoogleServices") {
    dependsOn(prepareDebugFirebaseConfig)
  }
}

abstract class ValidateProductionSigningTask : DefaultTask() {
  @get:Input abstract val targetKeystorePath: Property<String>
  @get:Input abstract val hasStorePassword: Property<Boolean>
  @get:Input abstract val hasKeyPassword: Property<Boolean>
  @TaskAction fun validate() {
    val path = targetKeystorePath.get()
    val keystore = File(path)
    if (!keystore.exists()) throw GradleException("FATAL: Release keystore $path not found. Production release build failed closed.")
    if (!hasStorePassword.get() || !hasKeyPassword.get()) throw GradleException("FATAL: Production release signing credentials (STORE_PASSWORD, KEY_PASSWORD) missing. Production release build failed closed.")
    logger.lifecycle("Production release signing configuration validated successfully.")
  }
}

val ksPath = keystorePath
val sPass = releaseStorePassword
val kPass = releaseKeyPassword
tasks.register<ValidateProductionSigningTask>("validateProductionSigning") {
  group = "verification"
  description = "Validates that production signing credentials and keystore are present and fails closed when missing."
  targetKeystorePath.set(ksPath)
  hasStorePassword.set(!sPass.isNullOrBlank())
  hasKeyPassword.set(!kPass.isNullOrBlank())
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.firestore)
  implementation(libs.firebase.messaging)
  implementation(libs.firebase.auth)
  implementation(libs.firebase.storage)
  implementation("com.google.mlkit:text-recognition:16.0.1")
  implementation(libs.play.services.auth)
  implementation(libs.work.runtime.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  implementation(libs.retrofit)
  implementation(libs.retrofit.converter.serialization)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.okhttp)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation("androidx.work:work-testing:2.9.0")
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
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
