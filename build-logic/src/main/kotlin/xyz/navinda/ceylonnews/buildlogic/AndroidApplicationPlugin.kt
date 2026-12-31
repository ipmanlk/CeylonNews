package xyz.navinda.ceylonnews.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.assign
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

/** Shared configuration for the application module. */
class AndroidApplicationPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.application")
            pluginManager.apply("ceylonnews.spotless")
            pluginManager.apply("ceylonnews.robolectric")
            val projectPath = path

            extensions.configure(ApplicationExtension::class.java) {
                namespace = namespaceFor(projectPath)
                compileSdk = COMPILE_SDK
                defaultConfig {
                    minSdk = MIN_SDK
                    targetSdk = TARGET_SDK
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }
                buildFeatures {
                    buildConfig = true
                }
                testOptions {
                    unitTests {
                        isIncludeAndroidResources = true
                        // The screen tests share one JVM and outgrow its default 512 MB.
                        all { it.maxHeapSize = "1536m" }
                    }
                }
                lint {
                    abortOnError = true
                    warningsAsErrors = true
                    checkDependencies = true
                    disable += setOf(
                        "OldTargetApi",
                        "AndroidGradlePluginVersion",
                        "NewerVersionAvailable",
                        "GradleDependency"
                    )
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
