package xyz.navinda.ceylonnews.buildlogic

import com.diffplug.gradle.spotless.SpotlessExtension
import org.gradle.api.Plugin
import org.gradle.api.Project

/** One ktlint configuration for every module. */
class SpotlessPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.diffplug.spotless")
            extensions.configure(SpotlessExtension::class.java) {
                kotlin {
                    target("src/**/*.kt")
                    ktlint().editorConfigOverride(
                        mapOf(
                            "ktlint_code_style" to "android_studio",
                            "max_line_length" to "100"
                        )
                    )
                }
                kotlinGradle {
                    target("*.gradle.kts")
                    ktlint()
                }
            }
        }
    }
}
