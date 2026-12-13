plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.banread.sync"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlinOptions {
        jvmTarget = "21"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }

    testFixtures {
        enable = true
    }
}

dependencies {
    api(project(":core-model"))
    implementation(project(":module-library"))
    implementation(project(":module-reader"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    api(libs.okhttp)

    testFixturesImplementation(project(":core-model"))
    testFixturesImplementation(project(":module-library"))
    testFixturesImplementation(project(":module-reader"))
    testFixturesImplementation(testFixtures(project(":module-ai")))
    testFixturesImplementation(libs.kotlinx.coroutines.core)

    testImplementation(project(":module-ai"))
    testImplementation(testFixtures(project(":module-ai")))
    testImplementation(project(":module-companion"))
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.kotlinx.coroutines.test)
}
