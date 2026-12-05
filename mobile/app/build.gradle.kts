import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("com.google.devtools.ksp")
    alias(libs.plugins.hilt)
    alias(libs.plugins.spotless)
}

configurations.configureEach {
    if (name.contains("UnitTestRuntimeClasspath")) {
        exclude(group = "androidx.sqlite", module = "sqlite-bundled")
    }
}

// The version is owned by version.properties so the app and the About screen
// read the same numbers. versionCode is major * 10000 + minor * 100 + patch,
// continuing the numbering the previous release used.
val versionProperties = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val versionMajor = versionProperties.getProperty("major").toInt()
val versionMinor = versionProperties.getProperty("minor").toInt()
val versionPatch = versionProperties.getProperty("patch").toInt()

// Release signing material lives outside the repository so the keystore and its
// passwords never reach version control. The default home is
// ~/.config/openapps-sign: openapps.jks plus an optional keystore.properties
// that carries the alias and passwords. Environment variables take precedence,
// which is how a signed build gets its material; with no material the release
// build is left unsigned so it can still be built and tested locally.
val signingDir = File(System.getProperty("user.home"), ".config/openapps-sign")
val signingPropertiesFile = listOf(
    signingDir.resolve("keystore.properties"),
    rootProject.file("keystore.properties")
).firstOrNull { it.exists() }
val signingProperties = Properties().apply {
    signingPropertiesFile?.inputStream()?.use { load(it) }
}

fun signingValue(environment: String, property: String): String? =
    System.getenv(environment) ?: signingProperties.getProperty(property)

fun resolveSigningFile(path: String): File {
    val expanded = path.replaceFirst(Regex("^~(?=/|$)"), System.getProperty("user.home"))
    val candidate = File(expanded)
    return if (candidate.isAbsolute) candidate else rootProject.file(expanded)
}

val signingKeystore = signingValue("OPENAPPS_KEYSTORE_FILE", "storeFile")
    ?.let(::resolveSigningFile)
    ?: signingDir.resolve("openapps.jks")
val signingKeyAlias = signingValue("OPENAPPS_KEY_ALIAS", "keyAlias")
val signingStorePassword = signingValue("OPENAPPS_KEYSTORE_PASSWORD", "storePassword")
val signingKeyPassword =
    signingValue("OPENAPPS_KEY_PASSWORD", "keyPassword") ?: signingStorePassword
val signingStoreType = signingValue("OPENAPPS_STORE_TYPE", "storeType") ?: "jks"
val hasReleaseSigning = signingKeystore.exists() &&
    signingKeyAlias != null && signingStorePassword != null && signingKeyPassword != null

android {
    namespace = "xyz.navinda.ceylonnews"
    compileSdk = 37

    defaultConfig {
        applicationId = "xyz.navinda.ceylonnews"
        minSdk = 28
        targetSdk = 36
        versionCode = versionMajor * 10000 + versionMinor * 100 + versionPatch
        versionName = "$versionMajor.$versionMinor.$versionPatch"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "APP_VERSION", "\"$versionName\"")
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = signingKeystore
                storeType = signingStoreType
                keyAlias = signingKeyAlias
                storePassword = signingStorePassword
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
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

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkDependencies = true
        // targetSdk stays 36 because that is what Play requires today, while we
        // compile against 37. The freshness checks are disabled so a deliberate
        // pin, or a dependency one patch behind upstream, never fails the build
        // when a release appears.
        disable += setOf(
            "OldTargetApi",
            "AndroidGradlePluginVersion",
            "NewerVersionAvailable",
            "GradleDependency"
        )
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors = true
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:ingest"))
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.browser)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room3.runtime)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.ui)

    implementation(libs.youtube.player)

    implementation(libs.haze)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    ksp(libs.androidx.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.konsist)
    testImplementation(libs.androidx.room3.runtime)
    testImplementation(project(":core:data"))

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
