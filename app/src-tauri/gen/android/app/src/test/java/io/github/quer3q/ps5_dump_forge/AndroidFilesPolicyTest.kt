package io.github.quer3q.ps5_dump_forge

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidFilesPolicyTest {
    @Test fun providerNamesCannotEscape() {
        assertEquals("game.pkg", AndroidFilesPolicy.name("game.pkg"))
        assertEquals("a folder", AndroidFilesPolicy.name("a folder"))
        for (bad in listOf(null, "", ".", "..", "../game", "a/b", "a\\b", "a\u0000b")) assertNull(AndroidFilesPolicy.name(bad))
    }

    @Test fun managedPathsAndCollisionNames() {
        val base = Files.createTempDirectory("forge-android-files").toFile()
        val root = File(base, "files").apply { mkdir() }
        val outside = File(base, "outside").apply { mkdir() }
        try {
            assertTrue(AndroidFilesPolicy.under(root, listOf(root)))
            assertTrue(AndroidFilesPolicy.under(File(root, "game.pkg"), listOf(root)))
            assertFalse(AndroidFilesPolicy.under(outside, listOf(root)))
            assertFalse(AndroidFilesPolicy.under(File(base, "files-other"), listOf(root)))
            assertFalse(AndroidFilesPolicy.under(File(root, "sub/../game.pkg"), listOf(root)))
            try {
                val link = File(root, "link")
                Files.createSymbolicLink(link.toPath(), outside.toPath())
                assertFalse(AndroidFilesPolicy.under(File(link, "game.pkg"), listOf(root)))
                val self = File(root, "self")
                Files.createSymbolicLink(self.toPath(), root.toPath())
                assertFalse(AndroidFilesPolicy.under(self, listOf(root)))
                assertFalse(AndroidFilesPolicy.under(File(self, "game.pkg"), listOf(root)))
                val dangling = File(outside, "missing")
                Files.createSymbolicLink(File(root, "dangling.pkg").toPath(), dangling.toPath())
                assertFalse(AndroidFilesPolicy.under(File(root, "dangling.pkg"), listOf(root)))
                assertEquals("dangling-1.pkg", AndroidFilesPolicy.unique(root, "dangling.pkg").name)
            } catch (_: UnsupportedOperationException) { /* no symlinks on some hosts */ }
            val first = AndroidFilesPolicy.unique(root, "game.pkg")
            assertEquals("game.pkg", first.name)
            first.writeText("one")
            val second = AndroidFilesPolicy.unique(root, "game.pkg")
            assertEquals("game-1.pkg", second.name)
            second.writeText("two")
            assertEquals("game-2.pkg", AndroidFilesPolicy.unique(root, "game.pkg").name)
            assertTrue(File(root, "folder").mkdir())
            assertEquals("folder-1", AndroidFilesPolicy.unique(root, "folder").name)
            assertEquals("one", first.readText())
        } finally { base.deleteRecursively() }
    }
}
