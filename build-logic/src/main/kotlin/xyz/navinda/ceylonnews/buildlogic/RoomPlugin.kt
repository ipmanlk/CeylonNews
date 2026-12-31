package xyz.navinda.ceylonnews.buildlogic

import androidx.room3.gradle.RoomExtension
import org.gradle.api.Plugin
import org.gradle.api.Project

/** Room, its schema export and the KSP compiler for a database module. */
class RoomPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.google.devtools.ksp")
            pluginManager.apply("androidx.room3")
            val schemas = layout.projectDirectory.dir("schemas")
            extensions.configure(RoomExtension::class.java) {
                schemaDirectory(schemas)
            }
            dependencies.add("implementation", library("androidx-room3-runtime"))
            dependencies.add("implementation", library("androidx-room3-paging"))
            dependencies.add("ksp", library("androidx-room3-compiler"))
        }
    }
}
