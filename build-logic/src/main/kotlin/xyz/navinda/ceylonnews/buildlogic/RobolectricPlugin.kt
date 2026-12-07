package xyz.navinda.ceylonnews.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test

/** Opens the JDK internals Robolectric needs on JDK 17 and newer. */
class RobolectricPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            tasks.withType(Test::class.java).configureEach {
                jvmArgs(
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
                    "--add-opens=java.base/java.text=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED"
                )
            }
        }
    }
}
