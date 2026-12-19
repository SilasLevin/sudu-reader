plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    `maven-publish`
}

android {
    namespace = "com.sudu.reader.pluginapi"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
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
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

dependencies {
    api(libs.androidx.core.ktx)
    api(libs.androidx.activity.compose)
    api(libs.androidx.lifecycle.runtime.ktx)
    api(libs.androidx.lifecycle.runtime.compose)
    api(libs.androidx.lifecycle.viewmodel.compose)
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.ui.graphics)
    api(libs.androidx.compose.material3)
    api(libs.androidx.compose.material.icons.extended)
    api(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}

afterEvaluate {
    val isJitPack = System.getenv("JITPACK").equals("true", ignoreCase = true)
    val resolvedGroup = System.getenv("GROUP")?.takeIf { it.isNotBlank() }
        ?: if (isJitPack) "com.github.SilasLevin.sudu-reader" else "com.sudu.reader"
    val resolvedVersion = System.getenv("VERSION")?.takeIf { it.isNotBlank() }
        ?: "1.0.0"
    publishing {
        publications {
            create<MavenPublication>("release") {
                groupId = resolvedGroup
                artifactId = "plugin-api"
                version = resolvedVersion
                from(components["release"])
            }
        }
    }
}
