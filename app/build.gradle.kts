import java.io.File
import java.util.Base64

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
    versionCode = 1
    versionName = "1.0"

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
      // Production release builds must strictly use release signing and never fall back to debug signing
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
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("key:TWILIO_.*")
  ignoreList.add("TWILIO_.*")
  ignoreList.add("TWILIO_ACCOUNT_SID")
  ignoreList.add("TWILIO_AUTH_TOKEN")
  ignoreList.add("TWILIO_API_KEY_SID")
  ignoreList.add("TWILIO_API_KEY_SECRET")
  ignoreList.add("TWILIO_SMS_NUMBER")
  ignoreList.add("TWILIO_WHATSAPP_SENDER")
  ignoreList.add("TWILIO_TEMPLATE_REFILL_SID")
  ignoreList.add("TWILIO_TEMPLATE_NOTIF_SID")
}

// Auto-generate or configure google-services.json if needed for CI/build.
// Real credentials must come exclusively from environment/secure CI configuration.
// No real API key or fallback credentials are ever embedded in source.
val googleServicesFile = file("google-services.json")
val envApiKey = System.getenv("GOOGLE_API_KEY") ?: System.getenv("FIREBASE_API_KEY") ?: ""
val webClientId = System.getenv("GOOGLE_WEB_CLIENT_ID")
  ?: "000000000000-ci-placeholder.apps.googleusercontent.com"

if (!googleServicesFile.exists()) {
  try {
    googleServicesFile.writeText(
      """
      {
        "project_info": {
          "project_number": "214615316254",
          "project_id": "gen-lang-client-0437874007",
          "storage_bucket": "gen-lang-client-0437874007.firebasestorage.app"
        },
        "client": [
          {
            "client_info": {
              "mobilesdk_app_id": "1:214615316254:android:629c3a20ba99e292a19b0f",
              "android_client_info": {
                "package_name": "com.aistudio.pharmacytracker.kbnywx"
              }
            },
            "oauth_client": [
              {
                "client_id": "$webClientId",
                "client_type": 3
              }
            ],
            "api_key": [
              {
                "current_key": "$envApiKey"
              }
            ]
          }
        ],
        "configuration_version": "1"
      }
      """.trimIndent()
    )
    logger.lifecycle("Auto-created google-services.json for CI/CD build from environment.")
  } catch (e: Exception) {
    logger.warn("Could not auto-create google-services.json: ${e.message}")
  }
} else if (envApiKey.isNotBlank()) {
  try {
    val existing = googleServicesFile.readText()
    if (existing.contains("\"current_key\": \"\"") || existing.contains("\"current_key\":\"\"")) {
      val updated = existing.replace("\"current_key\": \"\"", "\"current_key\": \"$envApiKey\"")
        .replace("\"current_key\":\"\"", "\"current_key\":\"$envApiKey\"")
      googleServicesFile.writeText(updated)
      logger.lifecycle("Injected environment API key into google-services.json.")
    }
  } catch (e: Exception) {
    logger.warn("Could not inject environment API key into google-services.json: ${e.message}")
  }
}

abstract class ValidateProductionSigningTask : DefaultTask() {
  @get:Input
  abstract val targetKeystorePath: Property<String>

  @get:Input
  abstract val hasStorePassword: Property<Boolean>

  @get:Input
  abstract val hasKeyPassword: Property<Boolean>

  @TaskAction
  fun validate() {
    val path = targetKeystorePath.get()
    val keystore = File(path)
    if (!keystore.exists()) {
      throw GradleException("FATAL: Release keystore $path not found. Production release build failed closed.")
    }
    if (!hasStorePassword.get() || !hasKeyPassword.get()) {
      throw GradleException("FATAL: Production release signing credentials (STORE_PASSWORD, KEY_PASSWORD) missing. Production release build failed closed.")
    }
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
