package com.skystormer.skysmapshapes

import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

/** What this mod's files for a server or a world on this computer are named after. */
object WorldFiles {

    fun ofServer(address: String): String = safe(address)

    /**
     * The key of the world on this computer in the save folder [folder]. By its folder and not its
     * name in the list, which two worlds can share. A name with anything no file name here keeps
     * gets a few digits of its own, or `世界` and `生存` would both be `__`, and `New World` and
     * `New_World` the same.
     */
    fun ofSave(folder: String): String =
        "singleplayer-${safe(folder)}" + if (folder.all(::kept)) "" else "-%08x".format(folder.hashCode())

    /** What [ofSave] was for a folder with spaces in its name, while those got no digits; null for one it was no other for. */
    private fun ofSaveUnmarked(folder: String): String? =
        "singleplayer-${safe(folder)}".takeIf { ' ' in folder && folder.all { it == ' ' || kept(it) } }

    /** What [ofSave] was before it went by the folder: the world's name in the list. */
    private fun ofSaveBefore(name: String): String = "singleplayer-${safe(name)}"

    /**
     * Gives the world in the save folder [save], called [name] in the list, the files kept in
     * [folder] under a name it had before, once: when it has none of its own yet.
     *
     * Those under its folder's name without the digits are its own. When another of [saves] (all the
     * save folders' names) wrote there too, it gets a copy, as which of the two a shape is from is not
     * known. Those under its name in the list are left alone when they are another's by its folder.
     */
    fun takeOver(folder: Path, save: String, name: String, saves: List<String>) {
        val key = ofSave(save)
        val target = folder.resolve("$key.json")
        if (Files.exists(target)) return
        val others = saves.filter { it != save }.flatMap { listOfNotNull(ofSave(it), ofSaveUnmarked(it)) }
        val unmarked = ofSaveUnmarked(save)
        for (before in listOfNotNull(unmarked, ofSaveBefore(name)).distinct()) {
            val old = folder.resolve("$before.json")
            if (before == key || !Files.exists(old)) continue
            if (before !in others) return move(folder, before, key, others)
            if (before == unmarked) {
                // Never over one there by now: a slower try at this than the one that made it.
                val copy = folder.resolve("$key.json.copy-${System.nanoTime()}")
                try {
                    SafeFiles.write(copy, Files.readAllBytes(old))
                    Files.move(copy, target)
                } catch (e: FileAlreadyExistsException) {
                    return
                } finally {
                    Files.deleteIfExists(copy)
                }
                Log.info("{} was shared with another world; this one goes on with a copy, {}.json", old, key)
                return
            }
            Log.info("{} stays with the world whose folder has that name; this one starts its own, {}.json", old, key)
        }
    }

    private fun move(folder: Path, before: String, key: String, others: List<String>) {
        val old = folder.resolve("$before.json")
        // What this mod keeps beside it goes along. Not all that starts the same: `Test.21.json` is a world's called Test.21.
        val longer = others.filter { it.startsWith("$before.") }
        val files = Files.list(folder).use { all ->
            all.filter { Files.isRegularFile(it) && (it == old || it.name.startsWith("$before.json.") && longer.none { other -> it.name.startsWith("$other.") }) }.toList()
        }
        // The shapes last: until they are there, this is tried again.
        for (file in files.sortedBy { it == old }) {
            val to = folder.resolve(key + file.name.removePrefix(before))
            // A copy kept aside that is there already must not keep the shapes from coming.
            if (file == old || !Files.exists(to)) Files.move(file, to)
        }
        Log.info("Took over {} file(s) kept as {} for this world, now {}", files.size, before, key)
    }

    /**
     * Reads the shapes file at [path] once [takeOver] has seen to the files under older names. When
     * that fails, the file is not there yet though the shapes are: held, and never taken for a world without any.
     */
    fun read(path: Path, takeOver: () -> Unit): JsonFiles.Reading {
        try {
            takeOver()
        } catch (e: Exception) {
            return JsonFiles.Reading.Held(e)
        }
        return JsonFiles.read(path)
    }

    private fun kept(letter: Char) = SAFE.matches(letter.toString())

    private val SAFE = Regex("[A-Za-z0-9._-]")
    private val UNSAFE = Regex("[^A-Za-z0-9._-]")

    fun safe(text: String): String = text.replace(UNSAFE, "_").ifEmpty { "_" }
}
