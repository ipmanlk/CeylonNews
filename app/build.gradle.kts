import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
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

// Catalog update settings come from Gradle properties or environment variables. A blank
// property falls back to the environment; all are blank in the repository so a release
// build cannot pass the gate without the owner supplying them.
fun catalogSetting(propertyName: String, environmentName: String): String {
    val fromProperty = providers.gradleProperty(propertyName).orNull?.trim().orEmpty()
    if (fromProperty.isNotEmpty()) return fromProperty
    return providers.environmentVariable(environmentName).orNull?.trim().orEmpty()
}

fun catalogUrls(value: String): List<String> =
    value.split(Regex("[,\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }

fun buildConfigText(value: String): String = "\"" + value
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n")
    .replace("\r", "\\r") + "\""

val releaseCatalogUrls = catalogUrls(catalogSetting("catalogUpdateUrls", "CATALOG_UPDATE_URLS"))
val debugCatalogUrls =
    catalogUrls(catalogSetting("catalogDebugUpdateUrls", "CATALOG_DEBUG_UPDATE_URLS"))
val catalogSpareKeyId = catalogSetting("catalogSpareKeyId", "SOURCE_BUNDLE_SPARE_KEY_ID")
val catalogSparePublicKey = catalogSetting(
    "catalogSparePublicKey",
    "SOURCE_BUNDLE_SPARE_PUBLIC_KEY"
)
    .let { value ->
        val pem = Regex(
            "^-----BEGIN PUBLIC KEY-----\\s*([A-Za-z0-9+/=\\s]+?)\\s*" +
                "-----END PUBLIC KEY-----\\s*$"
        ).matchEntire(value.trim())
        pem?.groupValues?.get(1)?.filterNot(Char::isWhitespace) ?: value.trim()
    }
val debugPreviewPublicKeyFile =
    rootProject.layout.buildDirectory.file("debug-preview-key/public.pem").get().asFile

val generatedDebugCatalogAssets = layout.buildDirectory.dir("generated/catalogAssets/debug")
    .get().asFile
val generatedReleaseCatalogAssets = layout.buildDirectory.dir("generated/catalogAssets/release")
    .get().asFile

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
            buildConfigField(
                "String",
                "CATALOG_UPDATE_URLS",
                buildConfigText(debugCatalogUrls.joinToString("\n"))
            )
            buildConfigField("boolean", "CATALOG_ALLOW_LOCAL_HTTP", "true")
            buildConfigField("String", "CATALOG_SPARE_KEY_ID", buildConfigText(catalogSpareKeyId))
            buildConfigField(
                "String",
                "CATALOG_SPARE_PUBLIC_KEY",
                buildConfigText(catalogSparePublicKey)
            )
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField(
                "String",
                "CATALOG_UPDATE_URLS",
                buildConfigText(releaseCatalogUrls.joinToString("\n"))
            )
            buildConfigField("boolean", "CATALOG_ALLOW_LOCAL_HTTP", "false")
            buildConfigField("String", "CATALOG_SPARE_KEY_ID", buildConfigText(catalogSpareKeyId))
            buildConfigField(
                "String",
                "CATALOG_SPARE_PUBLIC_KEY",
                buildConfigText(catalogSparePublicKey)
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    sourceSets {
        getByName("debug").assets.srcDir(generatedDebugCatalogAssets)
        getByName("release").assets.srcDir(generatedReleaseCatalogAssets)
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
    implementation(libs.androidx.room3.runtime)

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
    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.hilt.android.testing)
    testImplementation(libs.bcprov)
    kspTest(libs.hilt.compiler)

    androidTestImplementation(libs.androidx.test.ext.junit)
}

val releaseDistBundle = rootProject.file("sources/dist/bundle.json")
val releaseDistSignature = rootProject.file("sources/dist/bundle.sig")
val releasePublishLog = rootProject.file("sources/published.json")
val previewRecipeDirectory = rootProject.file("tools/sources/build/sources-preview")

val verifyReleaseCatalogConfiguration = tasks.register("verifyReleaseCatalogConfiguration") {
    group = "verification"
    description =
        "Rejects a release build without update addresses, two pinned keys and a published bundle."

    dependsOn(":tools:sources:verifyReleaseBundleSignature")
    // Pin task inputs and keep the checks inside the action so the configuration cache
    // does not capture the build script.
    val urls = releaseCatalogUrls
    val spareId = catalogSpareKeyId
    val spareKey = catalogSparePublicKey
    val distBundle = releaseDistBundle
    val distSignature = releaseDistSignature
    val publishLog = releasePublishLog
    val releasePreviewKeyAssets = listOf(
        File(generatedReleaseCatalogAssets, "catalog/preview-key.pub"),
        File(
            layout.buildDirectory.dir("intermediates/assets/release/mergeReleaseAssets")
                .get().asFile,
            "catalog/preview-key.pub"
        ),
        File(projectDir, "src/release/assets/catalog/preview-key.pub"),
        File(projectDir, "src/main/assets/catalog/preview-key.pub")
    )

    doLast {
        fun isMlDsa65PublicKey(encoded: String): Boolean {
            val header = intArrayOf(
                0x30, 0x82, 0x07, 0xb2,
                0x30, 0x0b, 0x06, 0x09, 0x60, 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x03, 0x12,
                0x03, 0x82, 0x07, 0xa1, 0x00
            )
            val decoded = try {
                Base64.getDecoder().decode(encoded)
            } catch (error: IllegalArgumentException) {
                return false
            }
            if (decoded.size != 1974) return false
            return header.indices.all { (decoded[it].toInt() and 0xff) == header[it] }
        }

        fun catalogUrlProblem(url: String): String? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return "is not a valid address"
            if (uri.scheme != "https") return "must use HTTPS"
            val host = uri.host?.lowercase().orEmpty()
            if (host.isEmpty()) return "has no host"
            if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
                return "must not carry credentials, a query or a fragment"
            }
            if (host == "localhost" || host.endsWith(".localhost") || host == "::1" ||
                host == "10.0.2.2" || host.startsWith("127.")
            ) {
                return "must not be a local address"
            }
            if (Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""").matches(host) || host.contains(':')) {
                val address = runCatching { InetAddress.getByName(host) }.getOrNull()
                    ?: return "has an invalid host"
                if (address.isAnyLocalAddress || address.isLoopbackAddress ||
                    address.isLinkLocalAddress || address.isSiteLocalAddress ||
                    address.isMulticastAddress
                ) {
                    return "must not be a local or private address"
                }
                if (address is java.net.Inet6Address &&
                    (address.address[0].toInt() and 0xfe) == 0xfc
                ) {
                    return "must not be a local or private address"
                }
            }
            return null
        }

        val problems = mutableListOf<String>()
        if (urls.isEmpty()) {
            problems += "the release build has no catalog update address"
        } else {
            urls.forEach { url ->
                catalogUrlProblem(url)?.let { reason ->
                    problems += "update address \"$url\" $reason"
                }
            }
        }
        val trimmedId = spareId.trim()
        val trimmedKey = spareKey.trim()
        if (trimmedId.isEmpty() || trimmedKey.isEmpty()) {
            problems += "the release build must pin two signing keys; the spare key is missing"
        } else {
            if (trimmedId == "ceylonnews-sources-prod-ml-dsa-65-v1") {
                problems += "the spare signing key id must differ from the production key id"
            }
            if (!isMlDsa65PublicKey(trimmedKey)) {
                problems += "the spare signing key is not an ML-DSA-65 public key"
            }
        }
        if (!distBundle.isFile) {
            problems += "the packaged bundle sources/dist/bundle.json is missing"
        }
        if (!distSignature.isFile) {
            problems += "the packaged signature sources/dist/bundle.sig is missing"
        }
        releasePreviewKeyAssets.firstOrNull { it.isFile }?.let { previewKey ->
            problems += "the release assets must not contain a preview key (${previewKey.path})"
        }
        if (distBundle.isFile) {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(distBundle.readBytes())
                .joinToString("") { "%02x".format(it) }
            val logged = if (publishLog.isFile) {
                Regex("\"sha256\"\\s*:\\s*\"([0-9a-f]{64})\"")
                    .findAll(publishLog.readText(Charsets.UTF_8))
                    .map { it.groupValues[1] }
                    .toSet()
            } else {
                emptySet()
            }
            if (digest !in logged) {
                problems += "the packaged bundle is not in sources/published.json " +
                    "(sha256 $digest)"
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Release catalog configuration is invalid:\n - " +
                    problems.joinToString("\n - ")
            )
        }
        println("Release catalog configuration is valid.")
    }
}

val debugUsesDist = releaseDistBundle.isFile && releaseDistSignature.isFile

val packageDebugCatalogAssets = tasks.register<Copy>("packageDebugCatalogAssets") {
    group = "source configuration"
    description =
        "Packages the published catalog bundle for debug, or a signed preview before the first release."
    val previewKeyFile = File(generatedDebugCatalogAssets, "catalog/preview-key.pub")
    if (!debugUsesDist) {
        dependsOn(":tools:sources:publishPreviewRecipeBundle")
    }
    doFirst { previewKeyFile.delete() }
    from(if (debugUsesDist) rootProject.file("sources/dist") else previewRecipeDirectory) {
        include("bundle.json", "bundle.sig")
    }
    if (!debugUsesDist) {
        from(debugPreviewPublicKeyFile) {
            rename { "preview-key.pub" }
        }
    }
    into(File(generatedDebugCatalogAssets, "catalog"))
}

val packageReleaseCatalogAssets = tasks.register<Copy>("packageReleaseCatalogAssets") {
    group = "source configuration"
    description = "Copies the published catalog bundle and its signature into release assets."
    dependsOn(verifyReleaseCatalogConfiguration)
    from(rootProject.file("sources/dist")) {
        include("bundle.json", "bundle.sig")
    }
    into(File(generatedReleaseCatalogAssets, "catalog"))
}

tasks.matching { it.name == "mergeDebugAssets" }.configureEach {
    dependsOn(packageDebugCatalogAssets)
}
tasks.matching { it.name == "mergeReleaseAssets" }.configureEach {
    dependsOn(packageReleaseCatalogAssets)
}
tasks.matching { it.name == "generateDebugLintReportModel" }.configureEach {
    dependsOn(packageDebugCatalogAssets)
}
tasks.matching {
    it.name in setOf("generateReleaseLintReportModel", "generateReleaseLintVitalReportModel")
}.configureEach {
    dependsOn(packageReleaseCatalogAssets)
}
tasks.matching { it.name == "lintAnalyzeDebug" }.configureEach {
    dependsOn(packageDebugCatalogAssets)
}
tasks.matching { it.name in setOf("lintAnalyzeRelease", "lintVitalAnalyzeRelease") }.configureEach {
    dependsOn(packageReleaseCatalogAssets)
}
tasks.matching {
    it.name in setOf("preReleaseBuild", "bundleRelease", "assembleRelease")
}.configureEach {
    dependsOn(verifyReleaseCatalogConfiguration)
}
