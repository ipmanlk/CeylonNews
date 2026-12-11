package xyz.navinda.ceylonnews.buildlogic

import com.android.build.api.dsl.Lint
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.assign
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/** Common Kotlin/JVM configuration and test libraries. */
class JvmLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.jvm")
            pluginManager.apply("ceylonnews.spotless")
            pluginManager.apply("ceylonnews.robolectric")
            pluginManager.apply("com.android.lint")

            extensions.configure(KotlinJvmProjectExtension::class.java) {
                compilerOptions {
                    allWarningsAsErrors = true
                    jvmTarget = JvmTarget.JVM_17
                }
            }
            extensions.configure(JavaPluginExtension::class.java) {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            extensions.configure(Lint::class.java) {
                abortOnError = true
                warningsAsErrors = true
            }

            dependencies.add("testImplementation", library("junit"))
            dependencies.add("testImplementation", library("kotlinx-coroutines-test"))
        }
    }
}
