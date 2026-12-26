package io.github.quer3q.ps5_dump_forge

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import app.tauri.annotation.Command
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile

@TauriPlugin
class AndroidUpdatePlugin(private val host: Activity) : Plugin(host) {
    private val executor = Executors.newSingleThreadExecutor()
    private val checksumExecutor = Executors.newSingleThreadExecutor()
    private val done = AtomicLong(0)
    private val total = AtomicLong(0)
    private val lock = Any()
    private var operation: UpdateOperation? = null

    private fun begin(kind: UpdateKind, size: Long = 0): UpdateOperation? = synchronized(lock) {
        if (operation != null) return@synchronized null
        val next = UpdateOperation(kind)
        operation = next
        if (kind == UpdateKind.DOWNLOAD) { done.set(0); total.set(size) }
        next
    }

    private fun finish(current: UpdateOperation) = synchronized(lock) {
        if (operation === current) operation = null
    }

    private fun check(current: UpdateOperation) { current.check() }

    private fun reject(invoke: Invoke, e: Exception) {
        val code = (e as? UpdateFailure)?.code ?: when (e) {
            is SocketTimeoutException -> "timeout"
            is ActivityNotFoundException -> "installer"
            is java.io.IOException -> "offline"
            else -> "unsupported"
        }
        invoke.reject(code, code, null, null)
    }

    private fun args(invoke: Invoke): Triple<String, String, Long> {
        val a = invoke.getArgs()
        val version = a.getString("version", null) ?: throw UpdateFailure("invalid")
        val checksum = a.getString("checksum", null) ?: throw UpdateFailure("invalid")
        val size = a.optLong("size", -1)
        return Triple(version, checksum, size)
    }

    private fun info(): JSObject {
        val p = host.packageManager.getPackageInfo(host.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
        return JSObject().put("versionName", p.versionName ?: "").put("versionCode", code)
            .put("arm64", Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }).put("applicationId", p.packageName)
    }

    private fun installed(): Pair<String, Long> {
        val p = host.packageManager.getPackageInfo(host.packageName, 0)
        if (p.packageName != AndroidUpdatePolicy.APPLICATION_ID) throw UpdateFailure("package")
        val code = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
        return (p.versionName ?: "") to code
    }

    private fun checkArm64() {
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) throw UpdateFailure("incompatible")
    }

    private fun directory(): File = File(host.cacheDir, "updates").apply {
        if (!isDirectory && !mkdirs()) throw UpdateFailure("unsupported")
        if (!AndroidUpdatePolicy.privateDirectory(this, host.cacheDir)) throw UpdateFailure("unsupported")
        setReadable(true, true); setWritable(true, true); setExecutable(true, true)
    }

    private fun purge(dir: File, keep: File? = null) {
        dir.listFiles()?.forEach { if (it != keep && it.isFile) it.delete() }
    }

    @Command fun info(invoke: Invoke) { try { invoke.resolve(info()) } catch (e: Exception) { reject(invoke, e) } }

    @Command fun cancel(invoke: Invoke) {
        val current = synchronized(lock) {
            operation?.takeIf { it.kind == UpdateKind.DOWNLOAD }?.also { it.cancel() }
        }
        if (current != null) {
            val connection = synchronized(lock) { current.connection }
            connection?.disconnect()
        }
        invoke.resolve()
    }

    @Command fun status(invoke: Invoke) {
        val active = synchronized(lock) { operation?.kind == UpdateKind.DOWNLOAD }
        invoke.resolve(JSObject().put("done", done.get()).put("total", total.get()).put("active", active))
    }

    @Command fun checksum(invoke: Invoke) {
        val version = invoke.getArgs().getString("version", null)
        if (AndroidUpdatePolicy.version(version) == null) { reject(invoke, UpdateFailure("invalid")); return }
        checksumExecutor.execute {
            try { invoke.resolve(JSObject().put("text", checksumText(version!!))) } catch (e: Exception) { reject(invoke, e) }
        }
    }

    private fun checksumText(version: String): String {
        var uri = URI(AndroidUpdatePolicy.checksumUrl(version))
        var redirects = 0
        while (true) {
            val current = uri.toURL().openConnection() as HttpURLConnection
            current.instanceFollowRedirects = false
            current.connectTimeout = 15_000
            current.readTimeout = 15_000
            current.setRequestProperty("Accept", "text/plain")
            current.setRequestProperty("User-Agent", "PS5-Dump-Forge-Android")
            try {
                val status = current.responseCode
                if (status in listOf(301, 302, 303, 307, 308)) {
                    if (++redirects > 5) throw UpdateFailure("invalid")
                    uri = AndroidUpdatePolicy.safeRedirect(uri, current.getHeaderField("Location")) ?: throw UpdateFailure("invalid")
                    continue
                }
                if (status == 404) throw UpdateFailure("not-found")
                if (status == 403 || status == 429) throw UpdateFailure("rate-limit")
                if (status != 200) throw UpdateFailure("http")
                if (current.contentLengthLong > 4096) throw UpdateFailure("invalid")
                val data = ByteArray(4097)
                val size = current.inputStream.use { input ->
                    var count = 0
                    while (count < data.size) { val n = input.read(data, count, data.size - count); if (n < 0) break; count += n }
                    count
                }
                if (size > 4096) throw UpdateFailure("invalid")
                return String(data, 0, size, Charsets.UTF_8)
            } finally { current.disconnect() }
        }
    }

    @Command fun openRepo(invoke: Invoke) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${AndroidUpdatePolicy.REPOSITORY}"))
            host.startActivity(intent)
            invoke.resolve()
        } catch (e: Exception) { reject(invoke, e) }
    }

    @Command fun download(invoke: Invoke) {
        val request = try { args(invoke) } catch (e: Exception) { reject(invoke, e); return }
        val current = begin(UpdateKind.DOWNLOAD, request.third) ?: run { reject(invoke, UpdateFailure("busy")); return }
        try {
            executor.execute {
                var failure: Exception? = null
                try {
                    val (version, sum, size) = request
                    check(current)
                    checkArm64()
                    val old = installed()
                    AndroidUpdatePolicy.candidate(old.first, old.second, version, sum, size)
                    val dir = directory()
                    val target = AndroidUpdatePolicy.path(dir, version)
                    purge(dir, target)
                    check(current)
                    if (!AndroidUpdatePolicy.privateFile(target, dir)) { target.delete(); throw UpdateFailure("invalid") }
                    var cached = false
                    if (target.isFile) {
                        try { verify(target, version, old, sum, size, current); cached = true }
                        catch (_: Exception) { check(current); if (target.exists()) target.delete() }
                    }
                    if (cached) {
                        check(current)
                        done.set(size)
                    } else {
                        val tmp = File.createTempFile("forge-", ".part", dir)
                        tmp.setReadable(true, true); tmp.setWritable(true, true); tmp.setExecutable(false, false)
                        try {
                            val digest = fetch(current, version, size, tmp)
                            if (!digest.equals(sum, ignoreCase = true)) throw UpdateFailure("checksum")
                            verify(tmp, version, old, sum, size, current)
                            check(current)
                            if (target.exists() && !target.delete()) throw UpdateFailure("unsupported")
                            if (!tmp.renameTo(target)) throw UpdateFailure("unsupported")
                            target.setReadable(true, true); target.setWritable(true, true); target.setExecutable(false, false)
                        } finally { if (tmp.exists()) tmp.delete() }
                    }
                } catch (e: Exception) { failure = if (current.isCancelled()) UpdateFailure("cancelled") else e }
                finally { finish(current) }
                if (failure != null) reject(invoke, failure!!) else invoke.resolve()
            }
        } catch (e: Exception) { finish(current); reject(invoke, e) }
    }

    private fun fetch(operation: UpdateOperation, version: String, expected: Long, tmp: File): String {
        var uri = URI(AndroidUpdatePolicy.url(version))
        var redirects = 0
        while (true) {
            check(operation)
            val current = uri.toURL().openConnection() as HttpURLConnection
            synchronized(lock) {
                if (operation.isCancelled()) { current.disconnect(); throw UpdateFailure("cancelled") }
                operation.connection = current
            }
            current.instanceFollowRedirects = false
            current.connectTimeout = 15_000
            current.readTimeout = 15_000
            current.setRequestProperty("Accept", "application/octet-stream")
            current.setRequestProperty("User-Agent", "PS5-Dump-Forge-Android")
            try {
                val status = current.responseCode
                check(operation)
                if (status in listOf(301, 302, 303, 307, 308)) {
                    if (++redirects > 5) throw UpdateFailure("invalid")
                    val next = AndroidUpdatePolicy.safeRedirect(uri, current.getHeaderField("Location")) ?: throw UpdateFailure("invalid")
                    uri = next
                    continue
                }
                if (status == 404) throw UpdateFailure("not-found")
                if (status == 403 || status == 429) throw UpdateFailure("rate-limit")
                if (status != 200) throw UpdateFailure("http")
                val length = current.contentLengthLong
                if (length >= 0 && length != expected) throw UpdateFailure("invalid")
                val md = MessageDigest.getInstance("SHA-256")
                FileOutputStream(tmp).use { out ->
                    current.inputStream.use { input ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            check(operation)
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > expected || total > AndroidUpdatePolicy.MAX_APK) throw UpdateFailure("invalid")
                            out.write(buf, 0, n); md.update(buf, 0, n); done.set(total)
                        }
                        if (total != expected) throw UpdateFailure("invalid")
                    }
                }
                check(operation)
                return md.digest().joinToString("") { "%02x".format(it) }
            } finally {
                current.disconnect()
                synchronized(lock) { if (operation.connection === current) operation.connection = null }
            }
        }
    }

    private fun packageInfo(file: File, flags: Long): PackageInfo? = if (Build.VERSION.SDK_INT >= 33) {
        host.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags))
    } else {
        @Suppress("DEPRECATION") host.packageManager.getPackageArchiveInfo(file.absolutePath, flags.toInt())
    }

    private fun signatures(info: PackageInfo): Array<Signature> = if (Build.VERSION.SDK_INT >= 28) {
        info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } ?: emptyArray()
    } else {
        @Suppress("DEPRECATION") info.signatures ?: emptyArray()
    }

    private fun signer(info: PackageInfo): String? = signatures(info).takeIf { it.size == 1 }?.single()?.let { s ->
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun verify(file: File, version: String, installed: Pair<String, Long>, checksum: String, size: Long, operation: UpdateOperation) {
        check(operation)
        if (file.length() != size || AndroidUpdatePolicy.digest(file.inputStream()) { check(operation) } != checksum.lowercase()) throw UpdateFailure("checksum")
        check(operation)
        AndroidUpdatePolicy.candidate(installed.first, installed.second, version, checksum, size)
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES.toLong() else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES.toLong()
        val apk = packageInfo(file, flags) ?: throw UpdateFailure("package")
        check(operation)
        val code = if (Build.VERSION.SDK_INT >= 28) apk.longVersionCode else @Suppress("DEPRECATION") apk.versionCode.toLong()
        val application = apk.applicationInfo ?: throw UpdateFailure("package")
        if (!AndroidUpdatePolicy.metadata(apk.packageName, apk.versionName, code, version, application.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0, apk.splitNames?.isNotEmpty() == true) || code <= installed.second) throw UpdateFailure("package")
        val current = if (Build.VERSION.SDK_INT >= 33) host.packageManager.getPackageInfo(host.packageName, PackageManager.PackageInfoFlags.of(flags)) else @Suppress("DEPRECATION") host.packageManager.getPackageInfo(host.packageName, flags.toInt())
        if (signer(current) == null || signer(apk) == null || signer(current) != signer(apk)) throw UpdateFailure("signature")
        if (Build.VERSION.SDK_INT >= 28) {
            val signing = apk.signingInfo ?: throw UpdateFailure("signature")
            if (signing.hasMultipleSigners() || signing.hasPastSigningCertificates()) throw UpdateFailure("signature")
        }
        val libs = ZipFile(file).use { z -> z.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") && it.endsWith(".so") }.toList() }
        if (!AndroidUpdatePolicy.arm64Only(libs)) throw UpdateFailure("incompatible")
    }

    @Command fun install(invoke: Invoke) {
        val request = try { args(invoke) } catch (e: Exception) { reject(invoke, e); return }
        val current = begin(UpdateKind.INSTALL) ?: run { reject(invoke, UpdateFailure("busy")); return }
        try {
            executor.execute {
                try {
                    val (version, sum, size) = request
                    checkArm64()
                    val installed = installed()
                    val dir = directory()
                    val file = AndroidUpdatePolicy.path(dir, version)
                    if (!file.isFile || !AndroidUpdatePolicy.privateFile(file, dir)) throw UpdateFailure("invalid")
                    verify(file, version, installed, sum, size, current)
                    val uri = FileProvider.getUriForFile(host, "${host.packageName}.fileprovider", file)
                    host.runOnUiThread {
                        try {
                            if (Build.VERSION.SDK_INT >= 26 && !host.packageManager.canRequestPackageInstalls()) {
                                val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${host.packageName}"))
                                settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                host.startActivity(settings)
                                throw UpdateFailure("permission")
                            }
                            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            intent.clipData = android.content.ClipData.newRawUri("APK", uri)
                            host.startActivity(intent)
                            invoke.resolve()
                        } catch (e: Exception) { reject(invoke, e) }
                        finally { finish(current) }
                    }
                } catch (e: Exception) { finish(current); reject(invoke, e) }
            }
        } catch (e: Exception) { finish(current); reject(invoke, e) }
    }
}
