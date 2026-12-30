plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

// Optional connection details baked into the app, so nothing has to be typed on the TV.
// Parsed as plain key=value lines (not java.util.Properties) so backslashes in
// passwords and DOMAIN\user names need no escaping.
val connection: Map<String, String> =
  providers.fileContents(rootProject.layout.projectDirectory.file("connection.properties"))
    .asText.orNull.orEmpty()
    .lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
    .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

fun javaString(key: String): String =
  "\"" + connection[key].orEmpty().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
  namespace = "com.shelf.tv.play"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.shelf.tv.play"
    minSdk = 26
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    buildConfigField("String", "PC_HOST", javaString("host"))
    buildConfigField("String", "PC_USERNAME", javaString("username"))
    buildConfigField("String", "PC_PASSWORD", javaString("password"))
    buildConfigField("String", "PC_SHARES", javaString("shares"))
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      // Sideload-only app: the debug key is enough. Replace it before any store release.
      signingConfig = signingConfigs.getByName("debug")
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
  implementation(libs.androidx.compose.material3) // text fields and spinner; TV Material has none
  implementation(libs.androidx.tv.material)
  implementation(libs.kotlinx.coroutines.android)

  implementation(libs.media3.exoplayer)
  implementation(libs.media3.ui)
  implementation(libs.media3.session)
  implementation(libs.media3.ffmpeg)

  implementation(libs.smbj)
  implementation(libs.smbj.rpc)
  implementation(libs.slf4j.nop)

  implementation(libs.play.services.auth) // Google Drive sign-in

  testImplementation(libs.junit)
}
