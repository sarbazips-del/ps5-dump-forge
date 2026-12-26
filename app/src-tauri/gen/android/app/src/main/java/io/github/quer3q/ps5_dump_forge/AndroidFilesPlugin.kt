package io.github.quer3q.ps5_dump_forge

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.result.ActivityResult
import app.tauri.annotation.ActivityCallback
import app.tauri.annotation.Command
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors

@TauriPlugin
class AndroidFilesPlugin(private val host: Activity) : Plugin(host) {
    private val executor = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private var picking = false
    private var exporting = false
    private var exportPath: File? = null

    private fun external(): List<File> = host.getExternalFilesDirs(null).filterNotNull().mapNotNull { dir ->
        try { if ((dir.isDirectory || dir.mkdirs()) && dir.canRead() && dir.canWrite()) dir.canonicalFile else null } catch (_: Exception) { null }
    }.distinct()

    private fun fallback(): File = File(host.filesDir, "files").apply { if (!isDirectory && !mkdirs()) throw FilesFailure("storage") }.canonicalFile

    private fun primary(): File = external().firstOrNull() ?: fallback()

    private fun roots(): List<File> = external().ifEmpty { listOf(fallback()) }

    private fun managed(path: String?): File? {
        if (path == null) return null
        val file = File(path)
        if (!file.isAbsolute || !AndroidFilesPolicy.under(file, roots())) throw FilesFailure("permission")
        return file
    }

    private fun reject(invoke: Invoke, e: Exception) {
        val code = (e as? FilesFailure)?.code ?: when (e) {
            is ActivityNotFoundException -> "picker"
            is SecurityException -> "permission"
            is IOException -> "storage"
            else -> "unsupported"
        }
        invoke.reject(code, code, null, null)
    }

    private fun begin(export: Boolean): Boolean = synchronized(lock) {
        if (picking || exporting) return@synchronized false
        if (export) exporting = true else picking = true
        true
    }

    private fun end(export: Boolean) = synchronized(lock) {
        if (export) { exporting = false; exportPath = null } else picking = false
    }

    @Command fun roots(invoke: Invoke) {
        try {
            val available = external()
            val home = (available.firstOrNull() ?: fallback()).canonicalPath
            val volumes = available.drop(1).map { it.canonicalPath }
            invoke.resolve(JSObject().put("home", home).put("volumes", JSArray(volumes)))
        } catch (e: Exception) { reject(invoke, e) }
    }

    @Command fun pick(invoke: Invoke) {
        if (!begin(false)) { reject(invoke, FilesFailure("busy")); return }
        try {
            val args = invoke.getArgs()
            val directory = args.optBoolean("directory", false)
            val intent = if (directory) Intent(Intent.ACTION_OPEN_DOCUMENT_TREE) else Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, args.optBoolean("multiple", false))
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivityForResult(invoke, intent, "picked")
        } catch (e: Exception) { end(false); reject(invoke, e) }
    }

    @ActivityCallback fun picked(invoke: Invoke, result: ActivityResult) {
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) { end(false); invoke.resolve(JSObject().put("paths", JSArray())); return }
        val uris = mutableListOf<Uri>()
        data.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(uris::add) }
        if (uris.isEmpty()) data.data?.let(uris::add)
        if (uris.isEmpty()) { end(false); invoke.resolve(JSObject().put("paths", JSArray())); return }
        val directory = invoke.getArgs().optBoolean("directory", false)
        val multiple = invoke.getArgs().optBoolean("multiple", false)
        val destination = invoke.getArgs().getString("destination", null)
        executor.execute {
            try {
                val base = managed(destination) ?: managed(File(primary(), AndroidFilesPolicy.IMPORTS).absolutePath) ?: throw FilesFailure("storage")
                if (!base.isDirectory && !base.mkdirs()) throw FilesFailure("storage")
                val selected = if (multiple) uris else uris.take(1)
                val paths = selected.map { uri ->
                    val name = if (directory) treeName(uri) else documentName(uri)
                    val out = AndroidFilesPolicy.unique(base, name ?: if (directory) "folder" else "file")
                    if (directory) copyTree(uri, out) else copyFile(uri, out)
                    out.canonicalPath
                }
                invoke.resolve(JSObject().put("paths", JSArray(paths)))
            } catch (e: Exception) { reject(invoke, e) }
            finally { end(false) }
        }
    }

    @Command fun export(invoke: Invoke) {
        if (!begin(true)) { reject(invoke, FilesFailure("busy")); return }
        try {
            val file = managed(invoke.getArgs().getString("path", null)) ?: throw FilesFailure("invalid")
            if (!file.exists() || file.isDirectory && !file.canRead()) throw FilesFailure("storage")
            synchronized(lock) { exportPath = file }
            val intent = if (file.isDirectory) Intent(Intent.ACTION_OPEN_DOCUMENT_TREE) else Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_TITLE, file.name)
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            startActivityForResult(invoke, intent, "exported")
        } catch (e: Exception) { end(true); reject(invoke, e) }
    }

    @ActivityCallback fun exported(invoke: Invoke, result: ActivityResult) {
        val uri = result.data?.data
        val path = synchronized(lock) { exportPath }
        if (result.resultCode != Activity.RESULT_OK || uri == null || path == null) { end(true); invoke.resolve(JSObject().put("saved", false)); return }
        executor.execute {
            try {
                if (path.isDirectory) {
                    val id = DocumentsContract.getTreeDocumentId(uri)
                    val parent = DocumentsContract.buildDocumentUriUsingTree(uri, id)
                    val child = DocumentsContract.createDocument(host.contentResolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, path.name) ?: throw FilesFailure("storage")
                    writeTree(path, child, 0)
                } else writeFile(path, uri)
                invoke.resolve(JSObject().put("saved", true))
            } catch (e: Exception) { reject(invoke, e) }
            finally { end(true) }
        }
    }

    private fun documentName(uri: Uri): String? {
        val cursor = try { host.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null) } catch (_: Exception) { null }
        return cursor?.use { if (it.moveToFirst()) AndroidFilesPolicy.name(it.getString(0)) else null }
    }

    private fun treeName(uri: Uri): String? {
        val id = DocumentsContract.getTreeDocumentId(uri)
        val document = DocumentsContract.buildDocumentUriUsingTree(uri, id)
        return documentName(document) ?: AndroidFilesPolicy.name(id.substringAfterLast('/').substringAfterLast(':'))
    }

    private fun copyFile(uri: Uri, out: File) {
        val input = host.contentResolver.openInputStream(uri) ?: throw FilesFailure("permission")
        try {
            input.use { src -> FileOutputStream(out).use { dst -> src.copyTo(dst) } }
        } catch (e: Exception) { out.delete(); throw e }
    }

    private fun copyTree(uri: Uri, out: File) {
        if (!out.mkdirs()) throw FilesFailure("storage")
        try { copyChildren(uri, out) } catch (e: Exception) { out.deleteRecursively(); throw e }
    }

    private fun copyChildren(tree: Uri, out: File) {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        copyChildrenAt(tree, document, out, 0, mutableSetOf())
    }

    private fun copyChildrenAt(tree: Uri, parent: Uri, out: File, depth: Int, seen: MutableSet<String>) {
        val id = DocumentsContract.getDocumentId(parent)
        if (depth > 64 || !seen.add(id)) throw FilesFailure("storage")
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val cursor = host.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null) ?: throw FilesFailure("permission")
        cursor.use {
            while (it.moveToNext()) {
                val name = AndroidFilesPolicy.name(it.getString(1)) ?: continue
                val child = DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0))
                val target = File(out, name)
                if (AndroidFilesPolicy.symlink(target) || target.exists() || target.canonicalFile != File(out.canonicalFile, name)) throw FilesFailure("exists")
                if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (!target.mkdirs()) throw FilesFailure("storage")
                    copyChildrenAt(tree, child, target, depth + 1, seen)
                } else copyFile(child, target)
            }
        }
    }

    private fun writeFile(file: File, uri: Uri) {
        val output = host.contentResolver.openOutputStream(uri, "wt") ?: throw FilesFailure("permission")
        file.inputStream().use { input -> output.use { input.copyTo(it) } }
    }

    private fun writeTree(file: File, uri: Uri, depth: Int) {
        if (depth > 64) throw FilesFailure("storage")
        for (child in file.listFiles() ?: throw FilesFailure("storage")) {
            val name = AndroidFilesPolicy.name(child.name) ?: continue
            if (AndroidFilesPolicy.symlink(child) || child.canonicalFile != File(file.canonicalFile, name)) continue
            if (child.isDirectory) {
                val next = DocumentsContract.createDocument(host.contentResolver, uri, DocumentsContract.Document.MIME_TYPE_DIR, name) ?: throw FilesFailure("storage")
                writeTree(child, next, depth + 1)
            } else if (child.isFile) {
                val next = DocumentsContract.createDocument(host.contentResolver, uri, "application/octet-stream", name) ?: throw FilesFailure("storage")
                writeFile(child, next)
            }
        }
    }
}
