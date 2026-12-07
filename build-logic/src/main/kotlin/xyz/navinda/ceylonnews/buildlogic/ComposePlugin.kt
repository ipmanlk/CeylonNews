package xyz.navinda.ceylonnews.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.assign

/** Compose runtime, tooling and test wiring shared by Compose modules. */
class ComposePlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

            pluginManager.withPlugin("com.android.application") {
                extensions.configure(ApplicationExtension::class.java) {
                    buildFeatures {
                        compose = true
                    }
                }
            }
            pluginManager.withPlugin("com.android.library") {
                extensions.configure(LibraryExtension::class.java) {
                    buildFeatures {
                        compose = true
                    }
                }
            }

            val sharedConfiguration =
                if (pluginManager.hasPlugin("com.android.library")) "api" else "implementation"
            dependencies.add(
                sharedConfiguration,
                dependencies.platform(library("androidx-compose-bom"))
            )
            listOf(
                "androidx-compose-ui",
                "androidx-compose-ui-graphics",
                "androidx-compose-foundation",
                "androidx-compose-runtime"
            ).forEach { name ->
                dependencies.add(sharedConfiguration, library(name))
            }
            listOf(
                "androidx-compose-animation",
                "androidx-compose-ui-tooling-preview"
            ).forEach { name ->
                dependencies.add("implementation", library(name))
            }
            dependencies.add("debugImplementation", library("androidx-compose-ui-tooling"))
            dependencies.add(
                "debugImplementation",
                library("androidx-compose-ui-test-manifest")
            )
            dependencies.add(
                "testImplementation",
                dependencies.platform(library("androidx-compose-bom"))
            )
        }
    }
}
