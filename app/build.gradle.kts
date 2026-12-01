import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.softtrack.app"
    compileSdk = 36
    defaultConfig { applicationId = "com.softtrack.app"; minSdk = 26; targetSdk = 36; versionCode = 8; versionName = "1.3.4" }
    signingConfigs {
        create("softtrack") {
            // Ключ лежит в app/softtrack.jks.b64 (текстом). Он общий для всех сборок, поэтому подпись одна
            // и обновления ставятся поверх. Ключ в открытом репозитории: годится для личного приложения, не для Google Play.
            val src = file("softtrack.jks.b64")
            val out = project.layout.buildDirectory.file("softtrack.jks").get().asFile
            if (src.exists()) {
                out.parentFile.mkdirs()
                out.writeBytes(Base64.getDecoder().decode(src.readText().trim()))
                storeFile = out
                storePassword = "x1oMObZv0s7KZld894ra"
                keyAlias = "softtrack"
                keyPassword = "x1oMObZv0s7KZld894ra"
            } else {
                error("Нет файла app/softtrack.jks.b64: без него подпись сборки будет случайной и обновление поверх не поставится.")
            }
        }
    }
    buildTypes {
        getByName("debug") {
            val sc = signingConfigs.getByName("softtrack")
            if (sc.storeFile != null) signingConfig = sc
        }
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
