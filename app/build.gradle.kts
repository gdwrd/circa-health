import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.nsheremet.circa"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.nsheremet.circa"
        minSdk = 31          // BLUETOOTH_CONNECT requires API 31
        targetSdk = 35
        versionCode = 80
        versionName = "6.0.0"
    }

    // Release signing: reads keystore.properties (gitignored) if present, else unsigned.
    val ksProps = rootProject.file("keystore.properties")
    if (ksProps.exists()) {
        val p = Properties().apply { ksProps.inputStream().use { load(it) } }
        signingConfigs {
            create("release") {
                storeFile = file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (ksProps.exists()) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // -Pr8check: the release's keep rules on a debuggable build. AGP only shrinks such a build, it does not optimise it.
            isMinifyEnabled = providers.gradleProperty("r8check").isPresent
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true // Robolectric
        // A JVM per class: Robolectric's native SQLite crashes when it frees a statement of an earlier class.
        unitTests.all { it.setForkEvery(1); it.maxParallelForks = 6 }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.play.services.location)
    implementation(libs.litertlm.android)
    implementation(libs.koog.openai.client)
    implementation(libs.koog.anthropic.client)
    implementation(libs.koog.openrouter.client)
    implementation(libs.koog.http.client.ktor)
    implementation(libs.ktor.client.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
