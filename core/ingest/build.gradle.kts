plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.spotless)
}

val generatedAdHostDirectory = layout.buildDirectory.dir("generated/ad-hosts")
val generatedAdHosts = generatedAdHostDirectory.map { it.file("ad-hosts.txt") }
val generateAdHostList = tasks.register<xyz.navinda.gradle.GenerateAdHostListTask>(
    "generateAdHostList"
) {
    sourceFile.set(
        layout.projectDirectory.file("src/main/resources/blocklists/whatzit-ad-block-hosts.txt")
    )
    outputFile.set(generatedAdHosts)
}

sourceSets.main {
    resources.srcDir(generatedAdHostDirectory)
}

tasks.processResources {
    dependsOn(generateAdHostList)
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

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.readability4j)
    implementation(libs.rssparser.jvm)
    runtimeOnly(libs.slf4j.nop)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
