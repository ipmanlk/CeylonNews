plugins {
    `kotlin-dsl`
}

group = "xyz.navinda.ceylonnews.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    compileOnly("com.android.tools.build:gradle:${libs.versions.agp.get()}")
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    compileOnly("com.google.devtools.ksp:symbol-processing-gradle-plugin:${libs.versions.ksp.get()}")
    compileOnly("androidx.room3:room3-gradle-plugin:${libs.versions.room3.get()}")
    compileOnly("com.diffplug.spotless:spotless-plugin-gradle:${libs.versions.spotless.get()}")
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = "ceylonnews.android.application"
            implementationClass = "xyz.navinda.ceylonnews.buildlogic.AndroidApplicationPlugin"
        }
        register("androidLibrary") {
            id = "ceylonnews.android.library"
            implementationClass = "xyz.navinda.ceylonnews.buildlogic.AndroidLibraryPlugin"
        }
        register("androidCompose") {
            id = "ceylonnews.android.compose"
            implementationClass = "xyz.navinda.ceylonnews.buildlogic.ComposePlugin"
        }
        register("androidHilt") {
            id = "ceylonnews.android.hilt"
            implementationClass = "xyz.navinda.ceylonnews.buildlogic.HiltPlugin"
        }
        register("androidRoom") {
            id = "ceylonnews.android.room"
            implementationClass = "xyz.navinda.ceylonnews.buildlogic.RoomPlugin"
        }
        register("jvmLibrary") {
            id = "ceylonnews.jvm.library"
            implementationClass = "xyz.navinda.ceylonnews.buildlogic.JvmLibraryPlugin"
        }
        register("spotless") {
            id = "ceylonnews.spotless"
            implementationClass = "xyz.navinda.ceylonnews.buildlogic.SpotlessPlugin"
        }
        register("robolectric") {
            id = "ceylonnews.robolectric"
            implementationClass = "xyz.navinda.ceylonnews.buildlogic.RobolectricPlugin"
        }
    }
}
