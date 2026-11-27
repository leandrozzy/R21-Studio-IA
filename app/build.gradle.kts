plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "br.r21.studio"
    compileSdk = 35
    defaultConfig {
        applicationId = "br.r21.studio"
        minSdk = 29
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.2.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        ksp { arg("room.schemaLocation", "$projectDir/schemas") }
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    // Assinatura persistente: lida de variáveis de ambiente (secrets do GitHub). A chave NUNCA é versionada.
    // Sem as variáveis, o release cai para a chave de debug (instalável, mas sem garantia de atualizar por cima).
    val ksFile = System.getenv("R21_KEYSTORE_FILE")
    signingConfigs {
        if (ksFile != null && File(ksFile).exists()) {
            create("r21release") {
                storeFile = File(ksFile)
                storePassword = System.getenv("R21_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("R21_KEY_ALIAS")
                keyPassword = System.getenv("R21_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("r21release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"; jniLibs.useLegacyPackaging = false }
    androidResources { noCompress += "onnx" }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { abortOnError = false }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.common)
    implementation(libs.media3.ui)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.datastore)
    implementation(libs.onnxruntime)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    testImplementation(libs.coroutines.test)
}
