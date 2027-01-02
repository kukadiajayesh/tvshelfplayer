import groovy.json.JsonSlurper

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

// Optional connection details baked into the app, so nothing has to be typed on the TV.
// Parsed as plain key=value lines (not java.util.Properties) so backslashes in
// passwords and DOMAIN\user names need no escaping.
fun readProperties(path: String): Map<String, String> =
  providers.fileContents(rootProject.layout.projectDirectory.file(path))
    .asText.orNull.orEmpty()
    .removePrefix("\uFEFF")
    .lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
    .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

val connection: Map<String, String> = readProperties("connection.properties").let { own ->
  // Keys may also come from a file elsewhere, such as in a synced folder. What is filled in there wins.
  own + own["keys_file"].orEmpty().ifEmpty { null }?.let(::readProperties).orEmpty().filterValues { it.isNotEmpty() }
}

fun javaString(key: String): String =
  "\"" + connection[key].orEmpty().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// Optional: the password of release.jks, the key that signs the release build. See the README.
val signingPassword: String? = readProperties("signing.properties")["password"]

// Optional: the Firebase project for the viewer's account, as the Firebase console hands it out. See the README.
val firebase: Map<String, String> = providers.fileContents(layout.projectDirectory.file("google-services.json")).asText.orNull?.let { text ->
  val all = JsonSlurper().parseText(text) as Map<*, *>
  fun Any?.at(name: String): Any? = (this as? Map<*, *>)?.get(name)
  val app = (all["client"] as? List<*>)?.firstOrNull { it.at("client_info").at("android_client_info").at("package_name") == "com.tv.shelf.player" }
    ?: error("app/google-services.json is not for the app com.tv.shelf.player")
  mapOf(
    "app" to app.at("client_info").at("mobilesdk_app_id").toString(),
    "key" to (app.at("api_key") as List<*>).first().at("current_key").toString(),
    "project" to all["project_info"].at("project_id").toString(),
  )
}.orEmpty()

android {
  namespace = "com.tv.shelf.player"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.tv.shelf.player"
    minSdk = 26
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    // Only the native code for these processors, such as -Pabis=arm64-v8a. Without it, for all of them.
    providers.gradleProperty("abis").orNull?.let { ndk.abiFilters += it.split(",") }

    buildConfigField("String", "PC_HOST", javaString("host"))
    buildConfigField("String", "PC_USERNAME", javaString("username"))
    buildConfigField("String", "PC_PASSWORD", javaString("password"))
    buildConfigField("String", "PC_SHARES", javaString("shares"))
    buildConfigField("String", "GEMINI_KEY", javaString("gemini_key"))
    buildConfigField("String", "TMDB_TOKEN", javaString("tmdb_token"))
    buildConfigField("String", "FIREBASE_APP", "\"${firebase["app"].orEmpty()}\"")
    buildConfigField("String", "FIREBASE_KEY", "\"${firebase["key"].orEmpty()}\"")
    buildConfigField("String", "FIREBASE_PROJECT", "\"${firebase["project"].orEmpty()}\"")
  }

  signingConfigs {
    if (!signingPassword.isNullOrEmpty()) create("release") {
      storeFile = rootProject.file("release.jks")
      storePassword = signingPassword
      keyAlias = "release"
      keyPassword = signingPassword
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      // Without a signing.properties, the debug key is enough to install the app on your own devices.
      signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  packaging {
    resources.excludes += listOf(
      "/META-INF/{AL2.0,LGPL2.1}",
      "/META-INF/versions/9/OSGI-INF/MANIFEST.MF",
      "/META-INF/{DEPENDENCIES,LICENSE*,NOTICE*}",
    )
  }
}

kotlin { jvmToolchain(17) }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.tv.material)
  implementation(libs.kotlinx.coroutines.android)

  implementation(libs.media3.exoplayer)
  implementation(libs.media3.ui)
  implementation(libs.media3.session)
  implementation(libs.media3.ffmpeg)
  // Converting, cutting and joining videos.
  implementation(libs.media3.transformer)
  implementation(libs.media3.effect)
  implementation(libs.media3.muxer)
  implementation(libs.media3.inspector)

  implementation(libs.smbj)
  implementation(libs.smbj.rpc)
  implementation(libs.slf4j.nop)

  implementation(libs.play.services.auth) // Google sign-in, for Drive and Photos
  // The viewer's account: signing in, and the database behind it.
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.auth)
  implementation(libs.firebase.firestore)
  implementation(libs.kotlinx.coroutines.play.services)
  implementation(libs.zxing) // The QR code for picking photos on a phone

  // Torrents. The engine itself is native code, here for the processors of TVs and phones.
  implementation(libs.libtorrent4j)
  implementation(libs.libtorrent4j.arm)
  implementation(libs.libtorrent4j.arm64)

  testImplementation(libs.junit)
  testImplementation(libs.json) // Android's own is only a stub in unit tests
}
