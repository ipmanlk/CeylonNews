package xyz.navinda.ceylonnews.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.assign
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

/** Shared configuration for Android library modules. */
class AndroidLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.library")
            pluginManager.apply("ceylonnews.spotless")
            pluginManager.apply("ceylonnews.robolectric")
            val projectPath = path

            extensions.configure(LibraryExtension::class.java) {
                namespace = namespaceFor(projectPath)
                compileSdk = COMPILE_SDK
                defaultConfig {
                    minSdk = MIN_SDK
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }
                testOptions {
                    unitTests {
                        isIncludeAndroidResources = true
                    }
                }
                lint {
                    abortOnError = true
                    warningsAsErrors = true
                    // The app's lint run analyses libraries through checkDependencies.
                    checkDependencies = false
                }
            }

            extensions.configure(KotlinAndroidProjectExtension::class.java) {
                compilerOptions {
                    allWarningsAsErrors = true
                    jvmTarget = JvmTarget.JVM_17
                }
            }
        }
    }
}
