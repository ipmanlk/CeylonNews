package xyz.navinda.ceylonnews.buildlogic

import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider

internal const val COMPILE_SDK = 37
internal const val MIN_SDK = 28
internal const val TARGET_SDK = 36
internal const val BASE_NAMESPACE = "xyz.navinda.ceylonnews"

internal fun Project.catalog(): VersionCatalog =
    extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

internal fun Project.library(name: String): Provider<MinimalExternalModuleDependency> =
    catalog().findLibrary(name).orElseThrow {
        IllegalStateException("Version catalog entry '$name' is missing")
    }

internal fun namespaceFor(path: String): String {
    if (path == ":app") return BASE_NAMESPACE
    val segments = path.split(':').filter { it.isNotEmpty() }
    val meaningful = segments.dropWhile { it == "core" || it == "feature" }
    return (listOf(BASE_NAMESPACE) + meaningful).joinToString(".")
}
