import java.time.Instant

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.spotless)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        allWarningsAsErrors = true
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

application {
    mainClass.set("xyz.navinda.ceylonnews.sources.SourcesTool")
}

dependencies {
    implementation(project(":core:ingest"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
}

tasks.test {
    systemProperty(
        "sourceBundlePath",
        rootProject.projectDir.parentFile.resolve("sources/bundle.json").absolutePath
    )
}

tasks.register<JavaExec>("validate") {
    group = "verification"
    description = "Validates source JSON files and the generated bundle."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    args("validate", rootProject.projectDir.parentFile.resolve("sources").absolutePath)
}

tasks.register<JavaExec>("archiveAudit") {
    group = "verification"
    description = "Walks three archive pages for every configured source."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("xyz.navinda.ceylonnews.sources.SourceArchiveAudit")
    workingDir = rootProject.projectDir.parentFile
}

tasks.register<JavaExec>("live") {
    group = "verification"
    description = "Audits configured source pipelines against live publisher pages."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("xyz.navinda.ceylonnews.sources.SourceLiveAuditKt")
    workingDir = rootProject.projectDir.parentFile
}

val builtBundle = layout.buildDirectory.file("generated/sourceBundle/sources/bundle.json")
val builtSignature = layout.buildDirectory.file("generated/sourceBundle/sources/bundle.sig")
val builtSignatures = layout.buildDirectory.dir("generated/sourceBundle/sources/signatures")
val curatedSources = rootProject.projectDir.parentFile.resolve("sources")
val bundledBundle = curatedSources.resolve("bundle.json")
val bundledSignature = curatedSources.resolve("bundle.sig")
val sourceSigningKey = System.getenv("SOURCE_BUNDLE_SIGNING_KEY")
    ?: File(System.getProperty("user.home"), ".config/ceylonnews/source-signing-key.pem")
        .absolutePath
val sourceKeyId = System.getenv("SOURCE_BUNDLE_KEY_ID") ?: "prod-1"
val currentSourceBundleVersion = bundledBundle.takeIf(File::isFile)
    ?.readText()
    ?.let { Regex("\\\"bundle_version\\\"\\s*:\\s*(\\d+)").find(it)?.groupValues?.get(1) }
    ?.toLongOrNull()
    ?: 0L
val sourceBundleVersion = System.getenv("SOURCE_BUNDLE_VERSION")?.toLong()
    ?: (currentSourceBundleVersion + 1L)
if (sourceBundleVersion <= currentSourceBundleVersion) {
    throw GradleException("SOURCE_BUNDLE_VERSION must exceed $currentSourceBundleVersion")
}
val sourcePublishedAt = System.getenv("SOURCE_BUNDLE_PUBLISHED_AT")
    ?: Instant.now().toString()

val buildBundle = tasks.register<JavaExec>("buildBundle") {
    group = "source configuration"
    description = "Builds the deterministic bundled source configuration."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(application.mainClass)
    inputs.dir(rootProject.projectDir.parentFile.resolve("sources"))
    inputs.property("sourceBundleVersion", sourceBundleVersion)
    inputs.property("sourceKeyId", sourceKeyId)
    inputs.property("sourcePublishedAt", sourcePublishedAt)
    outputs.file(builtBundle)
    args(
        "build",
        rootProject.projectDir.parentFile.resolve("sources").absolutePath,
        builtBundle.get().asFile.absolutePath,
        sourceBundleVersion.toString(),
        sourceKeyId,
        sourcePublishedAt
    )
}

val signBundle = tasks.register<JavaExec>("signBundle") {
    group = "source configuration"
    description = "Signs the deterministic source bundle with the external P-256 key."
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
    args(
        "verify",
        curatedSources.absolutePath,
        bundledBundle.absolutePath,
        bundledSignature.absolutePath
    )
}

tasks.register<Copy>("publishBundle") {
    group = "source configuration"
    description = "Rebuilds and signs the checked-in fallback source catalog."
    dependsOn(signBundle)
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
