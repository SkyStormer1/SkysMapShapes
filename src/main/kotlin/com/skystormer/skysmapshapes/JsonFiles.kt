package com.skystormer.skysmapshapes

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reading one of this mod's files, or MiniHUD's, told apart by what went wrong: a file another
 * program holds for a moment is a perfectly good one, and must never be taken for an empty one and
 * written over.
 */
object JsonFiles {

    sealed interface Reading {
        object Missing : Reading

        class Read(val json: JsonObject) : Reading

        /** It was opened, but what is in it is not what such a file holds. */
        class Damaged(val why: Exception) : Reading

        /** It is there and could not be opened: held by another program, say. */
        class Held(val why: Exception) : Reading
    }

    fun read(path: Path): Reading {
        if (!Files.exists(path)) return Reading.Missing
        val bytes = try {
            Files.readAllBytes(path)
        } catch (e: IOException) {
            return Reading.Held(e)
        }
        return try {
            // A new decoder says so when the bytes are not text; String puts a mark in their place, which the next save would keep.
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            Reading.Read(JsonParser.parseString(text).asJsonObject)
        } catch (e: Exception) {
            Reading.Damaged(e)
        }
    }

    /** [read] of [path], tried up to [tries] times, [wait] milliseconds apart, while the file is held and [wanted] says to go on. [heldBefore]: what a read before this came to, of a file that was there. */
    fun readPatiently(path: Path, tries: Int = 40, wait: Long = 500L, read: () -> Reading = { read(path) }, heldBefore: Reading.Held? = null, wanted: () -> Boolean = { true }): Reading {
        // Seen there once, it is not a world without one when it is gone for a moment: it is being replaced, say.
        var held = heldBefore
        fun gone(reading: Reading) = reading is Reading.Missing && held != null
        for (i in 1 until tries) {
            val there = Files.exists(path)
            val reading = read()
            if (reading !is Reading.Held && !gone(reading)) return reading
            if (reading is Reading.Held) {
                if (i == 1) Log.warn("Could not read {} yet, trying again for a while: {}", path, reading.why.toString())
                if (there) held = reading
            }
            if (!wanted()) return reading
            Thread.sleep(wait)
        }
        return read().let { if (gone(it)) held!! else it }
    }
}
