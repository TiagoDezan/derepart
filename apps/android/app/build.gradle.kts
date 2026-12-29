import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Servidor da API por padrão (pode ser trocado no ecrã de login). Ver local.properties.example.
val secrets = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load) }
fun secret(name: String) = (secrets.getProperty(name) ?: System.getenv(name) ?: "").trim()
fun quoted(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "app.rutea.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.rutea.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.1"
        buildConfigField("String", "API_BASE_URL", quoted(secret("RUTEA_API_BASE_URL")))
    }

    // Upload key for Google Play: its file and passwords live outside git, in local.properties; without them the release is unsigned.
    val uploadStore = secret("RELEASE_STORE_FILE").takeIf { it.isNotEmpty() }?.let { rootProject.file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (uploadStore != null) create("upload") {
            storeFile = uploadStore
            storePassword = secret("RELEASE_STORE_PASSWORD")
            keyAlias = secret("RELEASE_KEY_ALIAS")
            keyPassword = secret("RELEASE_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            if (uploadStore != null) signingConfig = signingConfigs.getByName("upload")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.icons.extended)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    // Leitura das etiquetas no aparelho (ML Kit) com a câmara (CameraX)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    // Rutea Pro (Google Play Billing) e mapas (MapLibre + OpenFreeMap, sem chave)
    implementation(libs.billing)
    implementation(libs.maplibre)
    // Valoración de Google Play sin salir de la app
    implementation(libs.play.review)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
}
