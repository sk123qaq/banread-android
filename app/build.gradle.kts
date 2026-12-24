import java.io.File
import java.io.StringReader
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val signingPropsPath = providers.environmentVariable("BANREAD_SIGNING_PROPS").orNull
    ?: providers.gradleProperty("banread.signingProps").orNull
    ?: File(System.getProperty("user.home"), ".config/banread/signing.properties").path
val signingPropsFile = File(signingPropsPath)
val localSigningProps = Properties().apply {
    val content = providers.fileContents(
        layout.projectDirectory.file(signingPropsFile.absolutePath),
    ).asText.orNull
    if (!content.isNullOrBlank()) {
        load(StringReader(content))
    }
}

val explicitKeystorePath = providers.environmentVariable("BANREAD_KEYSTORE_PATH").orNull
    ?: providers.gradleProperty("banread.keystore.path").orNull
val propsKeystorePath = localSigningProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
val releaseKeystoreFile = when {
    !explicitKeystorePath.isNullOrBlank() -> file(explicitKeystorePath)
    propsKeystorePath != null -> {
        val candidate = File(propsKeystorePath)
        if (candidate.isAbsolute) candidate else File(signingPropsFile.parentFile, propsKeystorePath)
    }
    else -> null
}
val releaseKeystorePassword = providers.environmentVariable("BANREAD_KEYSTORE_PASSWORD").orNull
    ?: providers.gradleProperty("banread.keystore.password").orNull
    ?: localSigningProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
val releaseKeyAlias = providers.environmentVariable("BANREAD_KEY_ALIAS").orNull
    ?: providers.gradleProperty("banread.key.alias").orNull
    ?: localSigningProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
val releaseKeyPassword = providers.environmentVariable("BANREAD_KEY_PASSWORD").orNull
    ?: providers.gradleProperty("banread.key.password").orNull
    ?: localSigningProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }

val hasCustomReleaseSigning = releaseKeystoreFile?.isFile == true &&
    !releaseKeystorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

val allowUnsignedRelease = providers.gradleProperty("banread.allowUnsignedRelease").orNull
    ?.equals("true", ignoreCase = true) == true

val computedVersionCode = (
    providers.environmentVariable("BANREAD_VERSION_CODE").orNull
        ?: providers.gradleProperty("banread.versionCode").orNull
        ?: providers.exec {
            commandLine("git", "rev-list", "--count", "HEAD")
            workingDir(rootProject.projectDir)
            isIgnoreExitValue = true
        }.standardOutput.asText.orNull?.trim()
    )
    ?.toIntOrNull()
    ?.coerceAtLeast(1)
    ?: 1

android {
    namespace = "app.banread.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.banread.app"
        minSdk = 26
        targetSdk = 35
        versionCode = computedVersionCode
        versionName = "0.1.0"
    }

    signingConfigs {
        if (hasCustomReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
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
                    "banread.key.alias and banread.key.password, or create " +
                    "~/.config/banread/signing.properties (override path via BANREAD_SIGNING_PROPS). " +
                    "If an unsigned release APK is acceptable (CI/R8 verification), pass " +
                    "-Pbanread.allowUnsignedRelease=true.",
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
