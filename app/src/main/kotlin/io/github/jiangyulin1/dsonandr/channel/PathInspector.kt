package io.github.jiangyulin1.dsonandr.channel

import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.BlacklistPolicy
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes

object PathInspector {
    fun inspect(path: String, includeContent: Boolean, recursive: Boolean): PathInspection = try {
        require(path.startsWith('/') && '\u0000' !in path)
        val file = File(path).canonicalFile
        check(!BlacklistPolicy().isTargetForbidden(file.path, true))
        if (!file.exists()) PathInspection(true, file.path)
        else {
            val root = file.toPath()
            val entries = mutableListOf<InspectedEntry>()
            var pathChars = 0
            val paths = if (recursive && file.isDirectory) Files.walk(root) else java.util.stream.Stream.of(root)
            paths.use { stream ->
                val iterator = stream.iterator()
                while (iterator.hasNext()) {
                    val item = iterator.next()
                    check(entries.size < 2000)
                    pathChars += item.toString().length
                    check(pathChars <= 180_000)
                    check(!BlacklistPolicy().isTargetForbidden(item.toFile().canonicalPath, true))
                    val attr = Files.readAttributes(item, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                    val kind = if (attr.isSymbolicLink) "link" else if (attr.isDirectory) "directory" else "file"
                    entries += InspectedEntry(item.toString(), kind, if (attr.isDirectory) 0 else attr.size(),
                        "${attr.lastModifiedTime()}:${attr.fileKey()}")
                }
            }
            val sorted = entries.sortedBy { it.path }
            val raw = if (includeContent) {
                check(file.isFile && file.length() <= 65_536)
                file.readBytes().also { check(it.size <= 65_536) }
            } else null
            val text = raw?.let { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(it)).toString() }
            val hash = raw?.let(::contentDigest)
            PathInspection(true, file.path, true, file.isDirectory, sorted.sumOf { it.sizeBytes },
                contentDigest((sorted.joinToString("\n") { "${it.path}|${it.kind}|${it.sizeBytes}|${it.modified}" } + "|$hash").toByteArray()),
                hash, text, sorted)
        }
    } catch (_: Exception) { PathInspection(false, path, errorCode = "ERR_PATH_INSPECTION_FAILED") }
}
