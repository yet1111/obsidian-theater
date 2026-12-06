import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val localSigningProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}

fun releaseSigningValue(envName: String, propName: String): String =
    System.getenv(envName)?.trim().orEmpty().ifBlank {
        localSigningProps.getProperty(propName)?.trim().orEmpty()
    }

val releaseStoreFilePath = releaseSigningValue("ZHIJIAN_RELEASE_STORE_FILE", "release.storeFile")
val releaseStorePassword = releaseSigningValue("ZHIJIAN_RELEASE_STORE_PASSWORD", "release.storePassword")
val releaseKeyAlias = releaseSigningValue("ZHIJIAN_RELEASE_KEY_ALIAS", "release.keyAlias")
val releaseKeyPassword = releaseSigningValue("ZHIJIAN_RELEASE_KEY_PASSWORD", "release.keyPassword")
val releaseKeystoreFile = releaseStoreFilePath.takeIf(String::isNotBlank)?.let(::file)?.takeIf { it.isFile }
val hasReleaseSigning = releaseKeystoreFile != null &&
    releaseStorePassword.isNotBlank() && releaseKeyAlias.isNotBlank() && releaseKeyPassword.isNotBlank()

android {
    namespace = "com.ye.zhijiantheater"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ye.zhijiantheater.reader"
        minSdk = 29
        targetSdk = 35
        versionCode = 7
        versionName = "3.0.0-obsidian"

        buildConfigField("boolean", "PUBLIC_EDITION", "true")
        buildConfigField("boolean", "ALLOW_MAC_GATEWAY", "false")
        buildConfigField("String", "DEFAULT_FALLBACK_MODEL_ID", "\"\"")
        buildConfigField("String", "DEFAULT_FALLBACK_MODEL_LABEL", "\"未配置模型\"")
        buildConfigField("String", "DEFAULT_FALLBACK_SHORT_LABEL", "\"接入模型\"")
        buildConfigField("String", "DEFAULT_PRIMARY_URL", "\"\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/services/java.security.Provider"
            excludes += "/META-INF/BC2048KE.*"
            excludes += "/META-INF/BC1024KE.*"
            excludes += "/org/bouncycastle/pqc/**"
            excludes += "/org/bouncycastle/x509/**"
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")
    implementation("dev.chrisbanes.haze:haze:1.5.4")

    // Networking & SSE
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Image loading
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Local persistence (DataStore + Room offline vault)
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Argon2id KDF for passphrase-encrypted vault backup
    implementation("org.bouncycastle:bcprov-jdk18on:1.77")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")

    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
