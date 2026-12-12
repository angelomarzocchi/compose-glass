plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.angelomarzocchi.glass.demo"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.angelomarzocchi.glass.demo"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":glass"))
    implementation(libs.lumen)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// compose-lumen depends on compose-glass (from 1.4.0): the demo gives it this glass, as it is here, not a
// second copy from JitPack.
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("com.github.angelomarzocchi:compose-glass")).using(project(":glass"))
    }
}
