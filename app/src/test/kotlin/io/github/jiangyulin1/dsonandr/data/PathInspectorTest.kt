package io.github.jiangyulin1.dsonandr.data

import android.app.Application
import io.github.jiangyulin1.dsonandr.channel.PathInspector
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PathInspectorTest {
    @Test fun actualFileContentsAndRecursiveManifestHaveStableRevisions() {
        val root = Files.createTempDirectory("path-inspector-test").toFile()
        try {
            val file = root.resolve("demo.conf").apply { writeText("old=true\n") }
            val original = PathInspector.inspect(file.path,true,false)
            assertTrue(original.ok)
            assertEquals("old=true\n",original.content)
            assertEquals(original.revision,PathInspector.inspect(file.path,true,false).revision)
            file.writeText("new=false\n")
            assertNotEquals(original.revision,PathInspector.inspect(file.path,true,false).revision)
            root.resolve("another.txt").writeText("abcd")
            val manifest = PathInspector.inspect(root.path,false,true)
            assertTrue(manifest.ok)
            assertEquals(14L,manifest.sizeBytes)
            assertEquals(3,manifest.entries.size)
            assertTrue(manifest.entries.any { it.path == file.canonicalPath })
        } finally { root.deleteRecursively() }
    }

    @Test fun unreadableOrOversizedTextNeverProducesAnIncompletePreview() {
        val root = Files.createTempDirectory("path-inspector-test").toFile()
        try {
            val file = root.resolve("large.conf").apply { writeBytes(ByteArray(65_537)) }
            assertFalse(PathInspector.inspect(file.path,true,false).ok)
            assertTrue(PathInspector.inspect(root.resolve("missing.conf").path,true,false).ok)
            assertFalse(PathInspector.inspect(root.resolve("missing.conf").path,true,false).exists)
        } finally { root.deleteRecursively() }
    }
}
