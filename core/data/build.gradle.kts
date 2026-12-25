plugins {
    id("ceylonnews.android.library")
    id("ceylonnews.android.hilt")
    id("ceylonnews.android.room")
    alias(libs.plugins.kotlin.serialization)
}

// The migration harness reads the exported schema from assets, so the
// schemas directory has to be on the unit-test asset path too.
android {
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    sourceSets {
        getByName("test").assets.directories.add("schemas")
    }
}

configurations.configureEach {
    if (name.contains("UnitTestRuntimeClasspath")) {
        exclude(group = "androidx.sqlite", module = "sqlite-bundled")
    }
}

dependencies {
    api(project(":core:ingest"))
    runtimeOnly(project(path = ":tools:sources", configuration = "sourceBundleElements"))
    implementation(libs.androidx.core.ktx)
    // Repository signatures expose Flow, PagingData and PagingSource.
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.sqlite.bundled)

    api(libs.androidx.paging.runtime)
    // SettingsRepository exposes DataStore in its constructors, so it is part
    // of this module's interface just like the ingest types above.
    api(libs.androidx.datastore.preferences)

    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.bcprov)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.room3.runtime)
    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.androidx.room3.testing)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
