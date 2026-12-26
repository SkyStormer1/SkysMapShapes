package com.skystormer.skysmapshapes

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlin.io.path.name

/**
 * Writing a file so that a crash or a full disk part-way through never leaves it half written: the
 * new contents go to a file beside it, which is then moved over it in one step.
 */
object SafeFiles {

    fun write(path: Path, bytes: ByteArray) {
        Files.createDirectories(path.parent)
        val temporary = path.resolveSibling(path.fileName.toString() + ".tmp")
        // On the disk before the swap: else a power cut just after it can leave the file empty.
        FileChannel.open(temporary, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { out ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) out.write(buffer)
            out.force(true)
        }
        try {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun writeString(path: Path, text: String) = write(path, text.toByteArray(Charsets.UTF_8))

    /**
     * Copies [path] beside itself, named for when, so nothing in it is lost once it is written over.
     * Answers the copy (an earlier one, when that holds the same), or null when it could not be made:
     * then the file must not be written over.
     */
    fun keepAside(path: Path): Path? = try {
        val beginning = "${path.fileName}.unreadable-"
        val earlier = Files.list(path.toAbsolutePath().parent).use { all -> all.filter { it.name.startsWith(beginning) }.toList() }
            .firstOrNull { Files.mismatch(it, path) == -1L }
        earlier ?: path.resolveSibling(beginning + System.currentTimeMillis()).also {
            Files.copy(path, it)
            Log.warn("Kept a copy of {} as {}", path.fileName, it.fileName)
        }
    } catch (e: Exception) {
        Log.error("Could not keep a copy of $path", e)
        null
    }
}
