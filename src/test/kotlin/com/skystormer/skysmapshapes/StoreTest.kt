package com.skystormer.skysmapshapes

import com.google.gson.JsonParser
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

/** Opening, saving and opening again a world's shapes file, and that nothing in it is ever lost. */
class StoreTest {

    private val farm = Shape(id = "farm", label = "Farm", dimension = Dimensions.OVERWORLD, type = Shape.Type.CIRCLE,
        x = -250, z = 96, radius = 128.0, colour = Colours.RED.argb)

    @AfterEach
    fun leave() = ShapeStore.close()

    private fun open(file: Path) = ShapeStore.openAt(file, "server")

    private fun beside(file: Path) = Files.list(file.parent).use { all -> all.map { it.name }.toList() }.filter { it != file.name }.sorted()

    @Test
    fun aShapeIsThereAgainNextTime(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        open(file)
        assertFalse(Files.exists(file), "nothing is written until there is something to keep")
        ShapeStore.put(farm)
        ShapeStore.close()
        assertEquals(emptyList<Shape>(), ShapeStore.all)
        open(file)
        assertEquals(listOf(farm), ShapeStore.all)
        assertEquals("server", ShapeStore.worldKey)
    }

    /** A folder where the new contents are written first: every save of [file] fails until it is gone. */
    private fun blockSaves(file: Path): Path = Files.createDirectory(file.resolveSibling("${file.name}.tmp"))

    @Test
    fun whatCouldNotBeSavedOnLeavingIsSavedLater(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        open(file)
        ShapeStore.put(farm)
        val block = blockSaves(file)
        val wider = farm.copy(radius = 200.0)
        ShapeStore.put(wider)
        ShapeStore.close()
        ShapeStore.openAt(folder.resolve("other.json"), "other")
        assertEquals(emptyList<Shape>(), ShapeStore.all, "it stays with its own world")
        Files.delete(block)
        repeat(100) { ShapeStore.tick() }
        assertTrue("200.0" in Files.readString(file))
        open(file)
        assertEquals(listOf(wider), ShapeStore.all)
    }

    @Test
    fun aWorldGoneBackIntoHasWhatIsNotSavedYet(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        open(file)
        ShapeStore.put(farm)
        val block = blockSaves(file)
        val wider = farm.copy(radius = 200.0)
        ShapeStore.put(wider)
        ShapeStore.close()
        open(file)
        assertEquals(listOf(wider), ShapeStore.all, "not the older one in the file")
        ShapeStore.close()
        Files.delete(block)
        ShapeStore.stop()
        assertTrue("200.0" in Files.readString(file), "saved as the game closes")
    }

    @Test
    fun aFileThatCannotBeOpenedIsNeverWrittenOver(@TempDir folder: Path) {
        // A folder of that name cannot be read as a file: the same as one another program holds.
        val file = folder.resolve("server.json")
        Files.createDirectory(file)
        assertTrue(JsonFiles.read(file) is JsonFiles.Reading.Held)
        open(file)
        assertTrue(ShapeStore.locked)
        // The file comes free again; what was in it must still be there after a change and after leaving.
        Files.delete(file)
        Files.writeString(file, "good")
        ShapeStore.put(farm)
        ShapeStore.close()
        assertEquals("good", Files.readString(file))
        assertFalse(ShapeStore.locked, "the next world is not locked")
    }

    @Test
    fun aFileHeldForAMomentIsReadOnceItIsLetGo(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        Files.createDirectory(file)
        val seen = java.util.concurrent.CountDownLatch(1)
        val letGo = Thread { seen.await(); Files.delete(file); Thread.sleep(100); Files.writeString(folder.resolve("new"), "{}"); Files.move(folder.resolve("new"), file) }
        letGo.start()
        val read = { JsonFiles.read(file).also { if (it is JsonFiles.Reading.Held) seen.countDown() } }
        assertTrue(JsonFiles.readPatiently(file, tries = 200, wait = 20, read = read) is JsonFiles.Reading.Read, "gone for a moment is not a world without shapes")
        letGo.join()
        Files.delete(file)
        assertTrue(JsonFiles.readPatiently(file) is JsonFiles.Reading.Missing)
        val before = JsonFiles.Reading.Held(java.io.IOException("held"))
        assertTrue(JsonFiles.readPatiently(file, tries = 3, wait = 1, heldBefore = before) === before, "it was there a moment ago")
        Files.createDirectory(file)
        assertTrue(JsonFiles.readPatiently(file, tries = 3, wait = 1) is JsonFiles.Reading.Held, "but not for ever")
        assertTrue(JsonFiles.readPatiently(file, tries = 1000, wait = 1000) { false } is JsonFiles.Reading.Held, "nor once you have left")
    }

    @Test
    fun aDamagedFileIsKeptAsideOnceAndTheModGoesOn(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        val broken = "{\"shapes\": [ {\"id\": "
        Files.writeString(file, broken)
        open(file)
        assertFalse(ShapeStore.locked)
        open(file)
        val copy = beside(file).single()
        assertEquals(broken, Files.readString(folder.resolve(copy)))
        ShapeStore.put(farm)
        open(file)
        assertEquals(listOf(farm), ShapeStore.all)
    }

    /** Read as text all the same, the bad letter was replaced, and the next save kept the replacement. */
    @Test
    fun aFileWithBytesThatAreNoTextIsDamaged(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        val bytes = "{\"shapes\":[],\"note\":\"?\"}".toByteArray().also { it[it.indexOf('?'.code.toByte())] = 0xE9.toByte() }
        Files.write(file, bytes)
        assertTrue(JsonFiles.read(file) is JsonFiles.Reading.Damaged)
        open(file)
        ShapeStore.put(farm)
        assertTrue(bytes.contentEquals(Files.readAllBytes(folder.resolve(beside(file).single()))))
        Files.writeString(file, "{\"note\":\"é世\"}")
        assertEquals("é世", (JsonFiles.read(file) as JsonFiles.Reading.Read).json.get("note").asString)
    }

    @Test
    fun shapesThatCannotBeTakenOverYetAreNotTakenForNone(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        var tries = 0
        val takeOver = {
            if (++tries < 3) throw java.io.IOException("held")
            Files.writeString(file, "{\"shapes\":[]}")
            Unit
        }
        assertTrue(WorldFiles.read(file, takeOver) is JsonFiles.Reading.Held)
        assertTrue(JsonFiles.readPatiently(file, tries = 5, wait = 1, read = { WorldFiles.read(file, takeOver) }) is JsonFiles.Reading.Read)
        assertEquals(3, tries)
    }

    @Test
    fun aShapeThatCannotBeReadIsKeptAsItWas(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        val odd = """{"id":"new","type":"spiral","dimension":"minecraft:overworld","turns":4}"""
        val far = """{"id":"far","type":"circle","dimension":"minecraft:overworld","x":2000000000,"z":0,"radius":5}"""
        Files.writeString(file, """{"version":1,"shapes":[$odd,$far]}""")
        open(file)
        assertEquals(emptyList<Shape>(), ShapeStore.all)
        ShapeStore.put(farm)
        val saved = JsonParser.parseString(Files.readString(file)).asJsonObject.getAsJsonArray("shapes")
        assertEquals(3, saved.size())
        assertTrue(saved.contains(JsonParser.parseString(odd)))
        assertTrue(saved.contains(JsonParser.parseString(far)))
        assertEquals(emptyList<String>(), beside(file), "so there is no need of a copy on every join")
    }

    @Test
    fun oneDamagedNoteDoesNotTakeTheOthersWithIt(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        Files.writeString(file, """{"shapes":[],"hiddenMiniHud":5,"lightLevels":{"a":"none"},"spawnProof":["b"]}""")
        open(file)
        assertEquals(LightLevels.Role.NO_LIGHT, ShapeStore.lightRole("a"))
        assertTrue(ShapeStore.spawnProof("b"))
        assertEquals(1, beside(file).size, "what is lost is in the copy")
    }

    @Test
    fun aSaveThatFailedIsTriedAgain(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        open(file)
        val inTheWay = folder.resolve("server.json.tmp")
        Files.createDirectory(inTheWay)
        ShapeStore.put(farm)
        assertFalse(Files.exists(file))
        Files.delete(inTheWay)
        repeat(100) { ShapeStore.tick() }
        assertTrue(Files.exists(file))
        open(file)
        assertEquals(listOf(farm), ShapeStore.all)
    }

    // Shapes moved into MiniHUD

    private val sphere = "minihud:minecraft:overworld:sphere_blocky:radius=128.0"

    private fun moveFarm(file: Path) {
        open(file)
        ShapeStore.put(farm.copy(visible = false))
        ShapeStore.setSpawnProof(farm.id, true)
        ShapeStore.movedIntoMiniHud(farm, MiniHudMark(sphere, "Farm", farm.colour), holds = true)
    }

    @Test
    fun aShapeMovedIntoMiniHudTakesItsNotesAlong(@TempDir folder: Path) {
        moveFarm(folder.resolve("server.json"))
        assertEquals(emptyList<Shape>(), ShapeStore.all, "there is one of it, not two")
        assertTrue(ShapeStore.spawnProof(sphere))
        assertFalse(ShapeStore.spawnProof(farm.id))
        assertFalse(ShapeStore.miniHudOnMap(sphere, enabledInMiniHud = true), "hidden before, hidden still")
    }

    @Test
    fun aShapeMiniHudNeverSavedComesBack(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        moveFarm(file)
        // The game crashes: MiniHUD had it in memory only.
        open(file)
        assertEquals(emptyList<Shape>(), ShapeStore.settleMoved(emptySet(), setOf(Dimensions.OVERWORLD)), "not while MiniHUD's file cannot be read")
        assertTrue(ShapeStore.hasMoved)
        assertEquals(listOf("farm"), ShapeStore.settleMoved(emptySet(), emptySet()).map { it.id })
        open(file)
        assertEquals(listOf(farm.copy(visible = false)), ShapeStore.all)
        assertTrue(ShapeStore.spawnProof(farm.id))
        assertFalse(ShapeStore.hasMoved)
        assertEquals(emptySet<String>(), ShapeStore.hiddenMiniHud)
    }

    @Test
    fun aShapeMiniHudSavedDoesNotComeBack(@TempDir folder: Path) {
        val file = folder.resolve("server.json")
        moveFarm(file)
        open(file)
        assertEquals(emptyList<Shape>(), ShapeStore.settleMoved(setOf(MiniHudMark(sphere, "Farm", farm.colour)), emptySet()))
        assertFalse(ShapeStore.hasMoved)
        assertTrue(ShapeStore.spawnProof(sphere))
    }

    // Settings

    @Test
    fun settingsThatCannotBeReadAreNotReplacedByTheDefaults(@TempDir folder: Path) {
        val file = folder.resolve("settings.json")
        try {
            Files.createDirectory(file)
            Config.load(file, tries = 1)
            Files.delete(file)
            Files.writeString(file, "mine")
            Config.save(file)
            assertEquals("mine", Files.readString(file), "held as it was read: left alone")

            Config.load(file)
            Config.save(file)
            assertEquals("mine", Files.readString(folder.resolve(beside(file).single())), "damaged: kept aside before it is written over")
            assertNotNull(JsonParser.parseString(Files.readString(file)).asJsonObject.get("presets"))
        } finally {
            Config.load(folder.resolve("none.json"))
        }
    }

    @Test
    fun oneBadPresetLeavesTheOthers(@TempDir folder: Path) {
        val file = folder.resolve("settings.json")
        Files.writeString(file, """{"presets":[{"name":"Bad","radius":"abc"},{"radius":4},7,{"name":"Good","radius":64,"colour":"#123456"}]}""")
        val before = Config.presets
        try {
            Config.load(file)
            assertEquals(listOf("Good"), Config.presets.map { it.name })
            assertNull(Colours.of(Config.presets[0].colour))
        } finally {
            Config.presets = before
        }
    }

    /** Windows does not let a file be put in the place of one that is held open: a virus scanner's moment is waited out. */
    @Test
    fun aFileHeldOpenForAMomentIsStillSaved(@TempDir folder: Path) {
        val file = folder.resolve("settings.json")
        Files.writeString(file, "old")
        val held = java.io.RandomAccessFile(file.toFile(), "r")
        if ("win" in System.getProperty("os.name").lowercase()) {
            assertThrows(java.io.IOException::class.java) { SafeFiles.writeString(file, "too soon", tries = 1) }
            assertEquals("old", Files.readString(file))
        }
        val letGo = Thread { Thread.sleep(60); held.close() }.also { it.start() }
        SafeFiles.writeString(file, "new")
        letGo.join()
        assertEquals("new", Files.readString(file))
    }
}
