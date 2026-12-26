package io.github.quer3q.ps5_dump_forge

import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal enum class UpdateKind { DOWNLOAD, INSTALL }

internal class UpdateOperation(val kind: UpdateKind) {
    private val cancelled = AtomicBoolean(false)
    var connection: HttpURLConnection? = null
    fun cancel() { cancelled.set(true) }
    fun isCancelled(): Boolean = cancelled.get()
    fun check() { if (isCancelled()) throw UpdateFailure("cancelled") }
}

internal object AndroidUpdatePolicy {
    const val APPLICATION_ID = "io.github.quer3q.ps5_dump_forge"
    const val REPOSITORY = "sarbazips-del/ps5-dump-forge"
    const val MAX_APK = 512L * 1024 * 1024
    const val MAX_CODE = 2_100_000_000L
    private val stable = Regex("^(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})$")
    private val hash = Regex("^[a-fA-F0-9]{64}$")

    data class Version(val major: Long, val minor: Long, val patch: Long) : Comparable<Version> {
        val code: Long get() = major * 1_000_000 + minor * 1_000 + patch
        override fun compareTo(other: Version): Int = compareValuesBy(this, other, Version::major, Version::minor, Version::patch)
    }

    fun version(value: String?): Version? {
        val m = value?.let(stable::matchEntire) ?: return null
        val version = Version(m.groupValues[1].toLong(), m.groupValues[2].toLong(), m.groupValues[3].toLong())
        return if (version.major <= 2100 && version.minor <= 999 && version.patch <= 999 && version.code in 1..MAX_CODE) version else null
    }

    fun asset(version: String): String = "ps5-dump-forge-$version-android-arm64-v8a.apk"
    fun url(version: String): String = "https://github.com/$REPOSITORY/releases/download/v$version/${asset(version)}"
    fun checksumUrl(version: String): String = "${url(version)}.sha256"

    fun checksum(value: String?): String? = value?.takeIf(hash::matches)?.lowercase(Locale.ROOT)

    fun candidate(installedVersion: String?, installedCode: Long, targetVersion: String, expectedChecksum: String?, size: Long): Version {
        val old = version(installedVersion) ?: throw UpdateFailure("package")
        val next = version(targetVersion) ?: throw UpdateFailure("invalid")
        if (installedCode < 1 || installedCode > MAX_CODE || installedCode != old.code || next <= old || next.code <= installedCode) throw UpdateFailure("package")
        if (checksum(expectedChecksum) == null || size !in 1..MAX_APK) throw UpdateFailure("invalid")
        return next
    }

    fun safeRedirect(current: URI, location: String?): URI? {
        if (location == null || location.isBlank()) return null
        val next = try { current.resolve(location) } catch (_: Exception) { return null }
        val host = next.host?.lowercase(Locale.ROOT) ?: return null
        val allowed = host == "github.com" || host == "release-assets.githubusercontent.com" || host == "objects.githubusercontent.com" || host == "github-releases.githubusercontent.com"
        if (next.scheme != "https" || !allowed || next.userInfo != null || next.rawFragment != null || next.port !in listOf(-1, 443)) return null
        if (host == "github.com" && next.path != current.path) return null
        return next
    }

    fun digest(stream: InputStream, check: () -> Unit = {}): String = stream.use { input ->
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { check(); val read = input.read(buf); if (read < 0) break; md.update(buf, 0, read) }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    fun arm64Only(libs: List<String>): Boolean =
        libs.contains("lib/arm64-v8a/libps5_dump_forge_gui.so") && libs.all { it.startsWith("lib/arm64-v8a/") }

    fun metadata(packageId: String?, name: String?, code: Long, expectedName: String, debuggable: Boolean, split: Boolean): Boolean {
        val expected = version(expectedName) ?: return false
        return packageId == APPLICATION_ID && name == expectedName && code == expected.code && !debuggable && !split
    }

    fun privateDirectory(dir: File, cache: File): Boolean = dir.canonicalFile == File(cache.canonicalFile, dir.name) && dir.isDirectory

    fun privateFile(file: File, dir: File): Boolean = file.canonicalFile == File(dir.canonicalFile, file.name)

    fun path(dir: File, version: String): File = File(dir, asset(version))
}

internal class UpdateFailure(val code: String) : RuntimeException(code)
