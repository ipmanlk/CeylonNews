import java.time.Instant

plugins {
    id("ceylonnews.jvm.library")
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    mainClass.set("xyz.navinda.ceylonnews.sources.SourcesTool")
}

dependencies {
    implementation(project(":core:ingest"))
    implementation(libs.bcprov)
    implementation(libs.json.schema.validator) {
        exclude(group = "com.fasterxml.jackson.dataformat", module = "jackson-dataformat-yaml")
    }
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
}

tasks.test {
    systemProperty(
        "sourceBundlePath",
        rootProject.projectDir.resolve("sources/bundle.json").absolutePath
    )
    systemProperty(
        "sourceSchemaPath",
        rootProject.projectDir.resolve("sources/schema/source-catalog-v1.schema.json").absolutePath
    )
    systemProperty(
        "authoringSourcesDirectory",
        rootProject.projectDir.resolve("sources").absolutePath
    )
    systemProperty(
        "finishedRecipesDirectory",
        rootProject.projectDir.resolve("core/ingest/src/test/resources/recipes").absolutePath
    )
    systemProperty(
        "testResourcesDirectory",
        rootProject.projectDir.resolve("core/ingest/src/test/resources").absolutePath
    )
}

tasks.register<JavaExec>("writeTestFixtures") {
    group = "source configuration"
    description = "Writes the finished recipes, word tables and shared tables for app tests."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.files(fileTree(recipeSourcesDirectory) { exclude("dist/**") })
    val resourcesDirectory = rootProject.projectDir.resolve("core/ingest/src/test/resources")
    outputs.dir(resourcesDirectory.resolve("recipes"))
    outputs.dir(resourcesDirectory.resolve("words"))
    outputs.dir(resourcesDirectory.resolve("tables"))
    outputs.file(resourcesDirectory.resolve("defaults.json"))
    args(
        "fixtures",
        recipeSourcesDirectory.absolutePath,
        resourcesDirectory.absolutePath
    )
}

tasks.register<JavaExec>("showRecipe") {
    group = "source configuration"
    description = "Prints one finished recipe and the authoring file each value came from."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.dir(rootProject.projectDir.resolve("sources"))
    args(
        "show",
        rootProject.projectDir.resolve("sources").absolutePath,
        providers.gradleProperty("sourceId").getOrElse("")
    )
}

tasks.register<JavaExec>("validate") {
    group = "verification"
    description = "Validates source JSON files and the generated bundle."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    args("validate", rootProject.projectDir.resolve("sources").absolutePath)
}

tasks.register<JavaExec>("archiveAudit") {
    group = "verification"
    description = "Walks three archive pages for every configured source."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("xyz.navinda.ceylonnews.sources.SourceArchiveAuditKt")
    workingDir = rootProject.projectDir
}

tasks.register<JavaExec>("live") {
    group = "verification"
    description = "Audits configured source pipelines against live publisher pages."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("xyz.navinda.ceylonnews.sources.SourceLiveAuditKt")
    workingDir = rootProject.projectDir
}

val builtBundle = layout.buildDirectory.file("generated/sourceBundle/sources/bundle.json")
val builtSignature = layout.buildDirectory.file("generated/sourceBundle/sources/bundle.sig")
val builtSignatures = layout.buildDirectory.dir("generated/sourceBundle/sources/signatures")
val curatedSources = rootProject.projectDir.resolve("sources")
val recipeSourcesDirectory = curatedSources
val recipeDistDirectory = providers.gradleProperty("sourceDistDirectory").orNull
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.let { rootProject.projectDir.resolve(it) }
    ?: recipeSourcesDirectory.resolve("dist")
val builtRecipeBundle = recipeDistDirectory.resolve("bundle.json")
val builtRecipeSignature = recipeDistDirectory.resolve("bundle.sig")
val recipeSignaturesDirectory = recipeDistDirectory.resolve("signatures")
val bundledBundle = curatedSources.resolve("bundle.json")
val bundledSignature = curatedSources.resolve("bundle.sig")
val sourceSigningKey = System.getenv("SOURCE_BUNDLE_SIGNING_KEY")
    ?: File(System.getProperty("user.home"), ".config/ceylonnews/source-signing-key-ml-dsa-65.pem")
        .absolutePath
val productionSourceKeyId = "ceylonnews-sources-prod-ml-dsa-65-v1"
val sourceKeyId = System.getenv("SOURCE_BUNDLE_KEY_ID") ?: productionSourceKeyId
val currentSourceBundleText = providers.fileContents(
    rootProject.layout.projectDirectory.file("sources/bundle.json")
).asText.orNull.orEmpty()
val currentSourceBundleVersion = Regex("\\\"bundle_version\\\"\\s*:\\s*(\\d+)")
    .find(currentSourceBundleText)
    ?.groupValues
    ?.get(1)
    ?.toLongOrNull()
    ?: 0L
val sourceBundleRelease = providers.gradleProperty("sourceBundleRelease").orNull?.let { value ->
    value.toBooleanStrictOrNull()
        ?: throw GradleException("sourceBundleRelease must be true or false")
} ?: false
val sourceBundleVersion = if (sourceBundleRelease) {
    if (sourceKeyId != productionSourceKeyId) {
        throw GradleException("A source release must use the pinned production key id")
    }
    if (currentSourceBundleVersion == Long.MAX_VALUE) {
        throw GradleException("The source bundle version cannot be incremented further")
    }
    currentSourceBundleVersion + 1L
} else {
    currentSourceBundleVersion.coerceAtLeast(1L)
}
val currentSourcePublishedAt = Regex("\\\"published_at\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"")
    .find(currentSourceBundleText)
    ?.groupValues
    ?.get(1)
val sourcePublishedAt = System.getenv("SOURCE_BUNDLE_PUBLISHED_AT")
    ?: if (sourceBundleVersion > currentSourceBundleVersion) {
        Instant.now().toString()
    } else {
        currentSourcePublishedAt ?: Instant.now().toString()
    }

val publishedRecipeVersion = recipeSourcesDirectory.resolve("dist/bundle.json")
    .takeIf { it.isFile }
    ?.readText()
    ?.let { Regex("\"version\"\\s*:\\s*(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
    ?: 0
val recipeBuildVersion = providers.gradleProperty("sourceVersion").orNull?.toIntOrNull()
    ?: publishedRecipeVersion.coerceAtLeast(1)
val recipePublishedAt = System.getenv("SOURCE_BUNDLE_PUBLISHED_AT")
    ?: providers.gradleProperty("sourcePublishedAt").getOrElse("1970-01-01T00:00:00Z")
val recipeBuildKeyId = System.getenv("SOURCE_BUNDLE_KEY_ID") ?: productionSourceKeyId

fun catalogSetting(propertyName: String, environmentName: String): String {
    val fromProperty = providers.gradleProperty(propertyName).orNull?.trim().orEmpty()
    if (fromProperty.isNotEmpty()) return fromProperty
    return providers.environmentVariable(environmentName).orNull?.trim().orEmpty()
}

val spareKeyId = catalogSetting("catalogSpareKeyId", "SOURCE_BUNDLE_SPARE_KEY_ID")
val sparePublicKey = catalogSetting("catalogSparePublicKey", "SOURCE_BUNDLE_SPARE_PUBLIC_KEY")
val spareKeyArguments = if (spareKeyId.isNotEmpty() && sparePublicKey.isNotEmpty()) {
    listOf(spareKeyId, sparePublicKey)
} else {
    emptyList()
}

val buildBundle = tasks.register<JavaExec>("buildBundle") {
    group = "source configuration"
    description = "Builds the bundled source configuration without bumping its version by default."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.dir(rootProject.projectDir.resolve("sources"))
    inputs.property("sourceBundleVersion", sourceBundleVersion)
    inputs.property("sourceKeyId", sourceKeyId)
    inputs.property("sourcePublishedAt", sourcePublishedAt)
    outputs.file(builtBundle)
    args(
        "build",
        rootProject.projectDir.resolve("sources").absolutePath,
        builtBundle.get().asFile.absolutePath,
        sourceBundleVersion.toString(),
        sourceKeyId,
        sourcePublishedAt
    )
}

val signBundle = tasks.register<JavaExec>("signBundle") {
    group = "source configuration"
    description = "Signs the deterministic source bundle with the external ML-DSA-65 key."
    dependsOn(buildBundle)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.file(builtBundle)
    inputs.file(sourceSigningKey)
    inputs.property("sourceKeyId", sourceKeyId)
    outputs.file(builtSignature)
    outputs.dir(builtSignatures)
    args(
        "sign",
        builtBundle.get().asFile.absolutePath,
        builtSignature.get().asFile.absolutePath,
        sourceSigningKey,
        sourceKeyId
    )
}

val buildRecipeBundle = tasks.register<JavaExec>("buildRecipeBundle") {
    group = "source configuration"
    description = "Builds the signed recipe bundle from the layered authoring files."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.files(fileTree(recipeSourcesDirectory) { exclude("dist/**") })
    inputs.property("sourceVersion", recipeBuildVersion)
    inputs.property("sourceKeyId", recipeBuildKeyId)
    inputs.property("sourcePublishedAt", recipePublishedAt)
    outputs.file(builtRecipeBundle)
    args(
        "bundle",
        recipeSourcesDirectory.absolutePath,
        builtRecipeBundle.absolutePath,
        recipeBuildVersion.toString(),
        recipeBuildKeyId,
        recipePublishedAt
    )
}

val signRecipeBundle = tasks.register<JavaExec>("signRecipeBundle") {
    group = "source configuration"
    description = "Signs the recipe bundle with the external ML-DSA-65 key."
    dependsOn(buildRecipeBundle)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.file(builtRecipeBundle)
    inputs.file(sourceSigningKey)
    inputs.property("sourceKeyId", recipeBuildKeyId)
    outputs.file(builtRecipeSignature)
    outputs.dir(recipeSignaturesDirectory)
    args(
        "sign",
        builtRecipeBundle.absolutePath,
        builtRecipeSignature.absolutePath,
        sourceSigningKey,
        recipeBuildKeyId
    )
}

tasks.register("publishRecipeBundle") {
    group = "source configuration"
    description = "Builds and signs bundle.json under the recipe dist directory ready to upload."
    dependsOn(signRecipeBundle)
}

val previewRecipeDistDirectory = layout.buildDirectory.dir("sources-preview").get().asFile
val previewRecipeBundle = previewRecipeDistDirectory.resolve("bundle.json")
val previewRecipeSignature = previewRecipeDistDirectory.resolve("bundle.sig")
val previewRecipeSignaturesDirectory = previewRecipeDistDirectory.resolve("signatures")
val debugPreviewKeyId = "ceylonnews-debug-preview-ml-dsa-65-v1"
val debugPreviewKeyDirectory = rootProject.layout.buildDirectory.dir("debug-preview-key")
    .get().asFile
val debugPreviewPrivateKey = debugPreviewKeyDirectory.resolve("private.pem")
val debugPreviewPublicKey = debugPreviewKeyDirectory.resolve("public.pem")

val generateDebugPreviewKey = tasks.register<JavaExec>("generateDebugPreviewKey") {
    group = "source configuration"
    description = "Writes the throwaway ML-DSA-65 key pair used only for debug preview bundles."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.property("debugPreviewKeyId", debugPreviewKeyId)
    outputs.files(debugPreviewPrivateKey, debugPreviewPublicKey)
    args(
        "preview-key",
        debugPreviewPrivateKey.absolutePath,
        debugPreviewPublicKey.absolutePath,
        debugPreviewKeyId
    )
}

val buildPreviewRecipeBundle = tasks.register<JavaExec>("buildPreviewRecipeBundle") {
    group = "source configuration"
    description = "Builds a recipe bundle preview without touching sources/dist or the publish log."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.files(fileTree(recipeSourcesDirectory) { exclude("dist/**") })
    inputs.property("sourceVersion", recipeBuildVersion)
    inputs.property("sourceKeyId", debugPreviewKeyId)
    inputs.property("sourcePublishedAt", recipePublishedAt)
    outputs.file(previewRecipeBundle)
    args(
        "bundle",
        recipeSourcesDirectory.absolutePath,
        previewRecipeBundle.absolutePath,
        recipeBuildVersion.toString(),
        debugPreviewKeyId,
        recipePublishedAt
    )
}

val signPreviewRecipeBundle = tasks.register<JavaExec>("signPreviewRecipeBundle") {
    group = "source configuration"
    description = "Signs the preview recipe bundle with the throwaway debug preview key."
    dependsOn(buildPreviewRecipeBundle, generateDebugPreviewKey)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.file(previewRecipeBundle)
    inputs.file(debugPreviewPrivateKey)
    inputs.property("sourceKeyId", debugPreviewKeyId)
    outputs.file(previewRecipeSignature)
    outputs.dir(previewRecipeSignaturesDirectory)
    args(
        "sign",
        previewRecipeBundle.absolutePath,
        previewRecipeSignature.absolutePath,
        debugPreviewPrivateKey.absolutePath,
        debugPreviewKeyId
    )
}

tasks.register("publishPreviewRecipeBundle") {
    group = "source configuration"
    description = "Builds and signs a bundle under the module build directory for debug packages."
    dependsOn(signPreviewRecipeBundle)
}

val signRecipeBundleFile = tasks.register<JavaExec>("signRecipeBundleFile") {
    group = "source configuration"
    description = "Signs bundle content already on disk, so earlier content can get a new version."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    val input = providers.gradleProperty("sourceSignFile").orNull?.trim().orEmpty()
    inputs.property("sourceSignFile", input)
    inputs.property("sourceKeyId", recipeBuildKeyId)
    outputs.file(builtRecipeSignature)
    outputs.dir(recipeSignaturesDirectory)
    notCompatibleWithConfigurationCache("The bundle to sign is chosen by the release command")
    args("sign", input, builtRecipeSignature.absolutePath, sourceSigningKey, recipeBuildKeyId)
    doFirst {
        if (input.isEmpty()) {
            throw GradleException("sourceSignFile must name the bundle to sign")
        }
        if (!file(input).isFile) {
            throw GradleException("sourceSignFile does not exist: $input")
        }
    }
}

val verifyGeneratedBundle = tasks.register<JavaExec>("verifyGeneratedBundle") {
    group = "verification"
    description = "Verifies the generated bundle and signature before a catalog release."
    dependsOn(signBundle)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.dir(curatedSources)
    inputs.file(builtBundle)
    inputs.file(builtSignature)
    inputs.dir(builtSignatures)
    inputs.property("spareKeyId", spareKeyId)
    inputs.property("sparePublicKey", sparePublicKey)
    args(
        listOf(
            "verify",
            curatedSources.absolutePath,
            builtBundle.get().asFile.absolutePath,
            builtSignature.get().asFile.absolutePath
        ) + spareKeyArguments
    )
}

val sourceBundleJar = tasks.register<Jar>("sourceBundleJar") {
    dependsOn("verifyBundledBundle")
    archiveClassifier.set("source-bundle")
    from(bundledBundle) {
        into("sources")
    }
    from(bundledSignature) {
        into("sources")
    }
}

tasks.register<JavaExec>("verifyBundledBundle") {
    group = "verification"
    description = "Checks the packaged bundle signature and source parity."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.dir(curatedSources)
    inputs.file(bundledBundle)
    inputs.file(bundledSignature)
    inputs.property("spareKeyId", spareKeyId)
    inputs.property("sparePublicKey", sparePublicKey)
    // A success marker lets Gradle treat an unchanged verification as
    // up-to-date without dropping the check from the app's assemble path.
    val successMarker = layout.buildDirectory.file("verified/source-bundle.ok")
    outputs.file(successMarker)
    args(
        listOf(
            "verify",
            curatedSources.absolutePath,
            bundledBundle.absolutePath,
            bundledSignature.absolutePath
        ) + spareKeyArguments
    )
    doLast {
        val marker = successMarker.get().asFile
        marker.parentFile.mkdirs()
        marker.writeText("verified\n")
    }
}

val verifyReleaseBundleSignature = tasks.register<JavaExec>("verifyReleaseBundleSignature") {
    group = "verification"
    description =
        "Verifies sources/dist/bundle.sig over the exact bundle bytes with production and spare keys."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    val bundleFile = builtRecipeBundle
    val signatureFile = builtRecipeSignature
    inputs.files(bundleFile, signatureFile)
    inputs.property("spareKeyId", spareKeyId)
    inputs.property("sparePublicKey", sparePublicKey)
    onlyIf { bundleFile.isFile && signatureFile.isFile }
    args(
        listOf(
            "verify-bundle",
            bundleFile.absolutePath,
            signatureFile.absolutePath
        ) + spareKeyArguments
    )
}

val cleanPublishedSignatures = tasks.register<Delete>("cleanPublishedSignatures") {
    group = "source configuration"
    description = "Drops content-addressed signatures for superseded bundles."
    delete(fileTree(curatedSources.resolve("signatures")) { include("*.sig") })
    mustRunAfter(verifyGeneratedBundle)
}

tasks.register<Copy>("publishBundle") {
    group = "source configuration"
    description =
        "Builds, verifies and signs the local fallback; use sourceBundleRelease to increment its version."
    dependsOn(signBundle, verifyGeneratedBundle, cleanPublishedSignatures)
    if (sourceBundleRelease) {
        dependsOn(tasks.named("validate"))
        finalizedBy("verifyBundledBundle")
    }
    from(builtBundle)
    from(builtSignature)
    from(builtSignatures) {
        into("signatures")
    }
    into(curatedSources)
}

configurations.create("sourceBundleElements") {
    isCanBeConsumed = true
    isCanBeResolved = false
    attributes {
        attribute(
            org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.Usage.JAVA_RUNTIME)
        )
        attribute(
            org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.Category.LIBRARY)
        )
        attribute(
            org.gradle.api.attributes.LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.LibraryElements.JAR)
        )
        attribute(
            org.gradle.api.attributes.Bundling.BUNDLING_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.Bundling.EXTERNAL)
        )
    }
    outgoing.artifact(sourceBundleJar)
}

tasks.register("sourceToolClasspath") {
    group = "source configuration"
    description = "Writes the runtime classpath the run.sh source tool uses."
    dependsOn(tasks.classes)
    val classpathFile = layout.buildDirectory.file("source-tool/classpath.txt")
    outputs.file(classpathFile)
    outputs.upToDateWhen { false }
    notCompatibleWithConfigurationCache("Resolves the module runtime classpath")
    doLast {
        val file = classpathFile.get().asFile
        file.parentFile.mkdirs()
        file.writeText(sourceSets.main.get().runtimeClasspath.asPath)
    }
}
