import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Endereço da nuvem (Supabase) e do app do celular. Valores públicos, lidos de cloud.properties.
val cloudProps = Properties().apply {
    val f = rootProject.file("cloud.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun cloud(key: String): String = (cloudProps.getProperty(key) ?: "").trim().replace("\"", "")

android {
    namespace = "br.com.meulooptv"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.com.meulooptv"
        // Mi Box S (1ª geração) saiu com Android 8.1 e recebeu Android 9;
        // a 2ª geração usa Google TV. minSdk 23 cobre ambas com folga.
        minSdk = 23
        targetSdk = 34
        versionCode = 2
        versionName = "0.2.0"

        buildConfigField("String", "SUPABASE_URL", "\"${cloud("supabase.url")}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${cloud("supabase.key")}\"")
        buildConfigField("String", "PAINEL_URL", "\"${cloud("painel.url")}\"")

    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Para a PoC, o build release é assinado com a chave de debug,
            // permitindo instalar o APK sem configurar uma keystore própria.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.recyclerview)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
