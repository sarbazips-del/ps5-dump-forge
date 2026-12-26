package io.github.quer3q.ps5_dump_forge

import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidUpdatePolicyTest {
    private val hash = "a".repeat(64)
    private val lib = "lib/arm64-v8a/libps5_dump_forge_gui.so"

    @Test fun versionsAreStableAndMonotonic() {
        assertEquals(7002L, AndroidUpdatePolicy.version("0.7.2")?.code)
        assertEquals(8000L, AndroidUpdatePolicy.version("0.8.0")?.code)
        assertEquals(1_002_003L, AndroidUpdatePolicy.version("1.2.3")?.code)
        assertEquals(AndroidUpdatePolicy.MAX_CODE, AndroidUpdatePolicy.version("2100.0.0")?.code)
        for (bad in listOf("0.0.0", "01.2.3", "1.02.3", "1.2.03", "1.2.3-pre", "1.2.3+build", "1.1000.0", "2100.0.1", "2101.0.0", "-1.2.3", "1.2", "")) assertNull(bad, AndroidUpdatePolicy.version(bad))
        assertTrue(AndroidUpdatePolicy.version("0.10.0")!! > AndroidUpdatePolicy.version("0.9.99")!!)
    }

    @Test fun rejectsDowngradesAndBadCandidates() {
        assertEquals(8000L, AndroidUpdatePolicy.candidate("0.7.2", 7002, "0.8.0", hash, 100).code)
        for ((version, code) in listOf("0.8.0" to 8000L, "0.9.0" to 9000L, "0.7.2" to 7003L, "0.8.0" to 8001L, "0.8.0" to 0L)) {
            failure("package") { AndroidUpdatePolicy.candidate(version, code, "0.8.0", hash, 100) }
        }
        failure("invalid") { AndroidUpdatePolicy.candidate("0.7.2", 7002, "0.8.0", "bad", 100) }
        failure("invalid") { AndroidUpdatePolicy.candidate("0.7.2", 7002, "0.8.0", hash, 0) }
        failure("invalid") { AndroidUpdatePolicy.candidate("0.7.2", 7002, "0.8.0", hash, AndroidUpdatePolicy.MAX_APK + 1) }
    }

    @Test fun fixedAssetAndRedirectHosts() {
        assertEquals("ps5-dump-forge-0.8.0-android-arm64-v8a.apk", AndroidUpdatePolicy.asset("0.8.0"))
        val apk = URI(AndroidUpdatePolicy.url("0.8.0"))
        assertEquals("https://github.com/sarbazips-del/ps5-dump-forge/releases/download/v0.8.0/ps5-dump-forge-0.8.0-android-arm64-v8a.apk", apk.toString())
        assertEquals("$apk.sha256", AndroidUpdatePolicy.checksumUrl("0.8.0"))
        for (host in listOf("release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")) assertNotNull(AndroidUpdatePolicy.safeRedirect(apk, "https://$host/file?token=x"))
        for (bad in listOf("http://github.com/file", "https://evil.test/file", "https://github.com/another", "https://github.com$apk", "https://user@github.com/file", "https://release-assets.githubusercontent.com:444/file", "https://release-assets.githubusercontent.com/file#part", "//evil.test/file")) assertNull(bad, AndroidUpdatePolicy.safeRedirect(apk, bad))
        assertNotNull(AndroidUpdatePolicy.safeRedirect(apk, apk.path))
        assertNotNull(AndroidUpdatePolicy.safeRedirect(apk, "${apk.path}?download=1"))
    }

    @Test fun verifiesChecksumMetadataAndAbi() {
        assertEquals(hash, AndroidUpdatePolicy.checksum(hash.uppercase()))
        assertNull(AndroidUpdatePolicy.checksum("bad"))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", AndroidUpdatePolicy.digest(ByteArrayInputStream("abc".toByteArray())))
        assertTrue(AndroidUpdatePolicy.metadata(AndroidUpdatePolicy.APPLICATION_ID, "0.8.0", 8000, "0.8.0", false, false))
        assertFalse(AndroidUpdatePolicy.metadata("other", "0.8.0", 8000, "0.8.0", false, false))
        assertFalse(AndroidUpdatePolicy.metadata(AndroidUpdatePolicy.APPLICATION_ID, "0.8.1", 8000, "0.8.0", false, false))
        assertFalse(AndroidUpdatePolicy.metadata(AndroidUpdatePolicy.APPLICATION_ID, "0.8.0", 8001, "0.8.0", false, false))
        assertFalse(AndroidUpdatePolicy.metadata(AndroidUpdatePolicy.APPLICATION_ID, "0.8.0", 8000, "0.8.0", true, false))
        assertFalse(AndroidUpdatePolicy.metadata(AndroidUpdatePolicy.APPLICATION_ID, "0.8.0", 8000, "0.8.0", false, true))
        assertTrue(AndroidUpdatePolicy.arm64Only(listOf(lib, "lib/arm64-v8a/libextra.so")))
        assertFalse(AndroidUpdatePolicy.arm64Only(listOf(lib, "lib/x86/libextra.so")))
        assertFalse(AndroidUpdatePolicy.arm64Only(listOf("lib/arm64-v8a/libextra.so")))
    }

    @Test fun cancellationBelongsToOneOperationAndStopsHashing() {
        val old = UpdateOperation(UpdateKind.DOWNLOAD)
        val next = UpdateOperation(UpdateKind.DOWNLOAD)
        old.cancel()
        assertTrue(old.isCancelled())
        assertFalse(next.isCancelled())
        failure("cancelled") { old.check() }
        next.check()
        var reads = 0
        val stream = object : ByteArrayInputStream(ByteArray(128 * 1024)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int { reads++; return super.read(b, off, len) }
        }
        failure("cancelled") { AndroidUpdatePolicy.digest(stream) { if (reads == 1) old.check() } }
        assertEquals(1, reads)
    }

    @Test fun cachePathsStayPrivate() {
        val cache = Files.createTempDirectory("forge-cache").toFile()
        val dir = File(cache, "updates").apply { mkdir() }
        val file = File(dir, AndroidUpdatePolicy.asset("0.8.0")).apply { writeText("test") }
        try {
            assertTrue(AndroidUpdatePolicy.privateDirectory(dir, cache))
            assertTrue(AndroidUpdatePolicy.privateFile(file, dir))
            assertFalse(AndroidUpdatePolicy.privateDirectory(File(cache, "missing"), cache))
            assertFalse(AndroidUpdatePolicy.privateFile(File(cache, file.name), dir))
        } finally { file.delete(); dir.delete(); cache.delete() }
    }

    private fun failure(code: String, action: () -> Unit) {
        try { action(); throw AssertionError("expected $code") }
        catch (e: UpdateFailure) { assertEquals(code, e.code) }
    }
}
