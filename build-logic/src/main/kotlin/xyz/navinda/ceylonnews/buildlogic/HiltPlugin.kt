package xyz.navinda.ceylonnews.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project

/** Hilt and KSP wiring for Android modules with injectable entry points. */
class HiltPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.google.devtools.ksp")
            pluginManager.apply("com.google.dagger.hilt.android")
            dependencies.add("implementation", library("hilt-android"))
            dependencies.add("ksp", library("hilt-compiler"))
        }
    }
}
