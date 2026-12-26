plugins {
    id("ceylonnews.jvm.library")
    alias(libs.plugins.kotlin.serialization)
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

tasks.test {
    listOf(
        "timeline.simulator.seeds",
        "timeline.simulator.start",
        "timeline.simulator.threads"
    ).forEach { name ->
        System.getProperty(name)?.let { value -> systemProperty(name, value) }
    }
}

dependencies {
    implementation(libs.bcprov)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.okio)
    implementation(libs.jsoup)
    implementation(libs.readability4j)
    implementation(libs.re2j)
    implementation(libs.rssparser.jvm)
    runtimeOnly(libs.slf4j.nop)

    testImplementation(libs.okhttp.mockwebserver)
}
