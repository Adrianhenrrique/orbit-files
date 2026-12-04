import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.orbitfiles.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.orbitfiles.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "1.2.1"
        vectorDrawables { useSupportLibrary = true }
    }

    // One fixed key for every build, so each new APK installs as an update of the previous one.
    // The key never lives in the repository: it comes from Codemagic's "Android keystores"
    // (CM_* variables) or from ORBIT_* variables on any other machine.
    val signing = listOf("ORBIT_KEYSTORE", "CM_KEYSTORE_PATH").firstNotNullOfOrNull { System.getenv(it) }
        ?.let { file(it) }?.takeIf { it.exists() }
    fun env(vararg names: String) = names.firstNotNullOfOrNull { System.getenv(it) }

    signingConfigs {
        if (signing != null) {
            create("orbit") {
                storeFile = signing
                storePassword = env("ORBIT_KEYSTORE_PASSWORD", "CM_KEYSTORE_PASSWORD")
                keyAlias = env("ORBIT_KEY_ALIAS", "CM_KEY_ALIAS")
                keyPassword = env("ORBIT_KEY_PASSWORD", "CM_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (signing != null) signingConfigs.getByName("orbit") else signingConfigs.getByName("debug")
        }
        debug {
            if (signing != null) signingConfig = signingConfigs.getByName("orbit")
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // Version checks are done with Build.VERSION guards that lint cannot always follow.
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.kotlin_module")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.animation.ExperimentalAnimationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
        )
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
