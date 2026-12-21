plugins {
    id("com.android.application") version "9.5.3" apply false
    // The Android plugin compiles Kotlin itself; this only chooses the Kotlin version.
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
