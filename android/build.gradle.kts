buildscript {
    dependencies {
        // Same toolchain as the Virtual Seeker apps (AGP 9 + Kotlin 2.4 compiler).
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    }
}

plugins {
    id("com.android.application") version "9.1.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}
