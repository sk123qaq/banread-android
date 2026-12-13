plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val releaseKeystorePath = providers.environmentVariable("BANREAD_KEYSTORE_PATH").orNull
    ?: providers.gradleProperty("banread.keystore.path").orNull
val releaseKeystorePassword = providers.environmentVariable("BANREAD_KEYSTORE_PASSWORD").orNull
    ?: providers.gradleProperty("banread.keystore.password").orNull
val releaseKeyAlias = providers.environmentVariable("BANREAD_KEY_ALIAS").orNull
    ?: providers.gradleProperty("banread.key.alias").orNull
val releaseKeyPassword = providers.environmentVariable("BANREAD_KEY_PASSWORD").orNull
    ?: providers.gradleProperty("banread.key.password").orNull

val hasCustomReleaseSigning = !releaseKeystorePath.isNullOrBlank() &&
    !releaseKeystorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

val allowUnsignedRelease = providers.gradleProperty("banread.allowUnsignedRelease").orNull
    ?.equals("true", ignoreCase = true) == true

android {
    namespace = "app.banread.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.banread.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        if (hasCustomReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasCustomReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                null
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlinOptions {
        jvmTarget = "21"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "1536m"
        }
    }
}

val verifyReleaseSigningConfig = tasks.register("verifyReleaseSigningConfig") {
    group = "verification"
    description = "Fails when a release build has no signing credentials and unsigned releases were not allowed."
    val signed = hasCustomReleaseSigning
    val unsignedAllowed = allowUnsignedRelease
    doLast {
        if (!signed && !unsignedAllowed) {
            throw GradleException(
                "Release build is missing signing credentials: set BANREAD_KEYSTORE_PATH, " +
                    "BANREAD_KEYSTORE_PASSWORD, BANREAD_KEY_ALIAS and BANREAD_KEY_PASSWORD, or the " +
                    "gradle properties banread.keystore.path, banread.keystore.password, " +
                    "banread.key.alias and banread.key.password. If an unsigned release APK is " +
                    "acceptable (CI/R8 verification), pass -Pbanread.allowUnsignedRelease=true.",
            )
        }
    }
}

tasks.matching {
    it.name in setOf("preReleaseBuild", "assembleRelease", "bundleRelease", "packageRelease")
}.configureEach {
    dependsOn(verifyReleaseSigningConfig)
}

dependencies {
    implementation(project(":core-model"))
    implementation(project(":module-library"))
    implementation(project(":module-reader"))
    implementation(project(":module-companion"))
    implementation(project(":module-ai"))
    implementation(project(":module-sync"))
    implementation(project(":module-viz"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.zxing.core)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    testImplementation(testFixtures(project(":module-ai")))
    testImplementation(testFixtures(project(":module-sync")))
    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
