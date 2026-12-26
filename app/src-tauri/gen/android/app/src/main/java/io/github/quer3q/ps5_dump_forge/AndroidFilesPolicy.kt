package io.github.quer3q.ps5_dump_forge

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File

/** Paths and names that Android's file picker may hand to the Rust core. */
internal object AndroidFilesPolicy {
    const val IMPORTS = "Imports"

    fun name(value: String?): String? = value?.takeIf {
        it.isNotEmpty() && it != "." && it != ".." && it.none { c -> c == '/' || c == '\\' || c == '\u0000' }
    }

    fun symlink(file: File): Boolean {
        try {
            Os.readlink(file.absolutePath)
            return true
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.ENOENT || e.errno == OsConstants.EINVAL) return false
            throw FilesFailure("permission")
        } catch (_: SecurityException) { throw FilesFailure("permission")
        } catch (_: RuntimeException) { /* Android's JVM test stub; use Java's fallback below. */ }
        val parent = file.parentFile ?: return false
        if (file.canonicalFile != File(parent.canonicalFile, file.name)) return true
        // Java canonicalizes a dangling link to its own spelling; listing its parent still sees it.
        return !file.exists() && parent.list()?.contains(file.name) == true
    }

    fun under(path: File, roots: List<File>): Boolean {
        if (path.path.split(File.separatorChar).contains("..")) return false
        val real = path.canonicalFile
        return roots.any {
            val root = it.canonicalFile
            val inside = real == root || real.path.startsWith(root.path.trimEnd(File.separatorChar) + File.separator)
            if (!inside) return@any false
            var at: File? = path.absoluteFile
            while (at != null && at != root) {
                if (symlink(at)) return@any false
                if (at.canonicalFile == root) break
                at = at.parentFile
            }
            true
        }
    }

    fun unique(parent: File, value: String): File {
        val base = name(value) ?: throw FilesFailure("invalid")
        var n = 0
        while (true) {
            val name = if (n == 0) base else {
                val dot = base.lastIndexOf('.')
                if (dot > 0 && dot < base.length - 1) "${base.substring(0, dot)}-$n${base.substring(dot)}" else "$base-$n"
            }
            val file = File(parent, name)
            if (!symlink(file) && !file.exists() && !file.canonicalFile.exists() && file.canonicalFile == File(parent.canonicalFile, name)) return file
            n++
        }
    }
}

internal class FilesFailure(val code: String) : RuntimeException(code)
