import java.util.Properties

plugins {
    id("ceylonnews.android.application")
    id("ceylonnews.android.compose")
    id("ceylonnews.android.hilt")
    alias(libs.plugins.kotlin.serialization)
}

configurations.configureEach {
    if (name.contains("UnitTestRuntimeClasspath")) {
        exclude(group = "androidx.sqlite", module = "sqlite-bundled")
    }
}

// The architecture suite reads the repository from disk, so every Kotlin source
// is an input. Otherwise an edit outside :app could leave the test up-to-date
// and the boundary unverified.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    inputs.files(
        rootProject.fileTree(rootProject.projectDir) {
            include("**/*.kt")
            exclude("**/build/**")
        }
    )
    inputs.dir(rootProject.file("sources/publishers"))
    systemProperty(
        "publisherSourcesDirectory",
        rootProject.projectDir.resolve("sources/publishers").absolutePath
    )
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
    defaultConfig {
        applicationId = "xyz.navinda.ceylonnews"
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
        debug {
            applicationIdSuffix = ".debug"
        }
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

    packaging {
        resources.excludes += setOf(
            "org/bouncycastle/pqc/legacy/**"
        )
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:ingest"))
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)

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

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.okio)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.ui)

    implementation(libs.youtube.player)

    implementation(libs.haze)

    ksp(libs.androidx.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.konsist)
    testImplementation(libs.androidx.datastore.preferences)
    testImplementation(libs.androidx.room3.runtime)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
