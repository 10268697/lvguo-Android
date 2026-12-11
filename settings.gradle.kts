pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "lvguo-core-mobile"

include(":mobile")
project(":mobile").projectDir = file("hosts/android-mobile-kt")
