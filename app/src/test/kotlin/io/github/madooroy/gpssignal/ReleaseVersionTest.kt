package io.github.madooroy.gpssignal

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The version is written in app/build.gradle.kts (the KarooExtension constructor takes it from BuildConfig) and in
 * app/manifest.json, the update manifest attached to each GitHub release, which Karoo compares with the installed
 * version. This keeps them in step. Unit tests run with the app module as working directory.
 */
class ReleaseVersionTest {
    private fun find(file: String, regex: String): String {
        val text = File(file).readText()
        return Regex(regex).find(text)?.groupValues?.get(1) ?: error("No match for $regex in $file")
    }

    @Test
    fun versionsAgree() {
        val name = find("build.gradle.kts", """versionName\s*=\s*"([^"]+)"""")
        val code = find("build.gradle.kts", """versionCode\s*=\s*(\d+)""")
        assertEquals("manifest.json latestVersion", name, find("manifest.json", """"latestVersion"\s*:\s*"([^"]+)""""))
        assertEquals("manifest.json latestVersionCode", code, find("manifest.json", """"latestVersionCode"\s*:\s*(\d+)"""))
        assertEquals(
            "manifest.json latestApkUrl",
            "https://github.com/madooroy/KarooGPSSignal/releases/download/v$name/karoo-gps-signal-$name.apk",
            find("manifest.json", """"latestApkUrl"\s*:\s*"([^"]+)""""),
        )
    }

    @Test
    fun serviceTakesTheVersionFromTheBuild() {
        find(
            "src/main/kotlin/io/github/madooroy/gpssignal/extension/GpsSignalExtensionService.kt",
            """(KarooExtension\(EXTENSION_ID,\s*BuildConfig\.VERSION_NAME\))""",
        )
    }
}
