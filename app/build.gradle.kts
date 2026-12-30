plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("androidx.room")
}

android {
    namespace = "com.mytube.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mytube.android"
        minSdk = 26
        targetSdk = 36
        // The release workflow passes a number that only goes up. Android refuses a lower one.
        versionCode = providers.gradleProperty("releaseNumber").map(String::toInt).getOrElse(7)
        versionName = "0.6.0"
        manifestPlaceholders["appLabel"] = "@string/app_name"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testProguardFiles("proguard-debug.pro")
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Set only by the release workflow. Without it the release build stays unsigned,
    // so no other key can ever end up on a published installer.
    val releaseKey = providers.environmentVariable("MYTUBE_KEYSTORE").orNull
    if (releaseKey != null) {
        signingConfigs.create("published") {
            storeFile = file(releaseKey)
            storePassword = providers.environmentVariable("MYTUBE_KEYSTORE_PASSWORD").get()
            keyAlias = "mytube"
            keyPassword = storePassword
        }
    }

    buildTypes {
        debug {
            // Installs beside the published app, which is signed with a different key.
            applicationIdSuffix = ".dev"
            manifestPlaceholders["appLabel"] = "MyTube dev"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
                "proguard-debug.pro",
            )
        }
        // A permanent, independent install. Signing takes place outside Gradle
        // on the owner's trusted host, never via the original release config.
        create("personal") {
            applicationIdSuffix = ".personal"
            signingConfig = null
            isDebuggable = false
            isMinifyEnabled = false
            matchingFallbacks += "release"
        }
        release {
            signingConfig = signingConfigs.findByName("published")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    room {
        schemaDirectory("$projectDir/schemas")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.navigation3:navigation3-runtime:1.1.5")
    implementation("androidx.navigation3:navigation3-ui:1.1.5")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.work:work-runtime:2.11.2")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")

    ksp("androidx.room:room-compiler:2.8.4")

    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
