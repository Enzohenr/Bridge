plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// La llave de firma NO está en el repo: GitHub Actions la arma desde dos secretos
// (BRIDGE_KEYSTORE_B64 y BRIDGE_KEYSTORE_PASS) y la pasa por variables de entorno.
// Con la llave fija, cada APK nuevo se instala encima del anterior sin perder ajustes.
val keystorePath: String? = System.getenv("BRIDGE_KEYSTORE")
val keystorePass: String = System.getenv("BRIDGE_KEYSTORE_PASS") ?: ""

android {
    namespace = "com.enzohenr.bridge"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.enzohenr.bridge"
        minSdk = 29
        targetSdk = 35
        versionCode = 24
        versionName = "0.10.1"
    }
    signingConfigs {
        create("fija") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = keystorePass
                keyAlias = "bridge"
                keyPassword = keystorePass
            }
        }
    }
    buildTypes {
        getByName("debug") {
            // Sin secretos (p. ej. compilando en otro lado) se usa la llave de prueba de siempre.
            if (keystorePath != null) signingConfig = signingConfigs.getByName("fija")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // org.json real para las pruebas (en Android viene incluido, en las pruebas no)
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
