package com.skystormer.skysmapshapes

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

/** Worlds behind one address kept apart the way Xaero's map tells them, and what each world's files are called. */
class WorldsTest {

    private val main = "mw\$default"
    private val lobby = "mw3,1,-2"
    private val overworld = Dimensions.OVERWORLD
    private val nether = Dimensions.NETHER

    private fun circle(id: String, world: String? = null) = Shape(id = id, label = id, dimension = overworld, type = Shape.Type.CIRCLE,
        x = 0, z = 0, radius = 8.0, colour = Colours.RED.argb, world = world)

    @BeforeEach
    fun open() = Worlds.open(mapOf(overworld to main))

    private fun settle(vararg ids: Pair<String, String>) = Worlds.take(WorldReading(mapOf(*ids), settled = true, byHand = false), overworld)

    private fun shown() = ShapeStore.inDimension(overworld).map { it.id }

    @AfterEach
    fun leave() = ShapeStore.close()

    @Test
    fun xaerosOnlyWorldIsTheMainOne() {
        settle(overworld to main, nether to "")
        assertTrue(Worlds.settled)
        assertNull(Worlds.of(overworld))
    }

    @Test
    fun nothingIsSettledUntilXaeroIs() {
        Worlds.take(null, overworld)
        assertFalse(Worlds.settled, "no map yet")
        Worlds.take(WorldReading(mapOf(overworld to "mw0,1,0"), settled = false, byHand = false), overworld)
        assertFalse(Worlds.settled)
        assertNull(Worlds.of(overworld), "an id from before it settled may be the last world's")
        repeat(400) { Worlds.take(WorldReading(emptyMap(), settled = false, byHand = true), overworld) }
        assertFalse(Worlds.settled, "picked by hand: it waits")
    }

    @Test
    fun withoutAMapItGoesOnAfterAWhile() {
        repeat(199) { Worlds.take(null, overworld) }
        assertFalse(Worlds.settled)
        Worlds.take(null, overworld)
        assertTrue(Worlds.settled)
        assertNull(Worlds.of(overworld))
    }

    @Test
    fun eachWorldShowsOnlyItsOwn() {
        ShapeStore.put(circle("main"))
        ShapeStore.put(circle("lobby", lobby))
        settle(overworld to main)
        assertEquals(listOf("main"), shown())
        val version = ShapeStore.version
        settle(overworld to main)
        assertEquals(version, ShapeStore.version, "nothing changed, so nothing is made again")
        settle(overworld to lobby)
        assertNotEquals(version, ShapeStore.version, "lists kept from before are made again")
        assertEquals(listOf("lobby"), shown())
        assertFalse(ShapeStore.inThisWorld(circle("main")))
    }

    @Test
    fun aNewShapeIsInTheWorldYouAreInAndAnEditedOneStaysInIts() {
        settle(overworld to lobby)
        assertNull(ShapeDraft().save(circle("draft"), null, null, "Create"))
        val made = ShapeStore.all.single()
        assertEquals(lobby, made.world)
        settle(overworld to main)
        assertNull(ShapeDraft().save(circle("draft").copy(radius = 9.0), made, null, "Save"))
        assertEquals(lobby, ShapeStore.all.single().world)
        assertEquals(9.0, ShapeStore.all.single().radius)
    }

    @Test
    fun theFirstWorldYouAreInIsTheMainOneWhateverItsId(@TempDir folder: Path) {
        // Saved before worlds were told apart, on a map that Xaero calls something else.
        val file = folder.resolve("net.json")
        ShapeStore.openAt(file, "net")
        ShapeStore.put(circle("old"))
        assertFalse(Files.readString(file).contains("\"world\":"), "a file with one world is as it always was")
        settle(overworld to "mw0,1,0", nether to "cm\$1")
        assertEquals(listOf("old"), shown(), "nothing leaves the map on updating")
        assertEquals(mapOf(overworld to "mw0,1,0"), Worlds.mains, "only where you are: the Nether's is not known by looking")
        // Remembered, though another world is the first one next time.
        ShapeStore.put(circle("lobby", lobby))
        ShapeStore.openAt(file, "net")
        settle(overworld to lobby)
        assertEquals(listOf("lobby"), shown())
        settle(overworld to "mw0,1,0")
        assertEquals(listOf("old"), shown())
    }

    @Test
    fun nothingIsSettledBeforeTheFileIsRead() {
        Worlds.leave()
        settle(overworld to main)
        assertFalse(Worlds.settled)
    }

    // File names

    @Test
    fun aWorldIsNamedByItsFolder() {
        assertEquals("singleplayer-New_World", WorldFiles.ofSave("New World"))
        assertNotEquals(WorldFiles.ofSave("New World"), WorldFiles.ofSave("New World (1)"))
        assertNotEquals(WorldFiles.ofSave("世界"), WorldFiles.ofSave("生存"))
        assertEquals("mc.example.net", WorldFiles.ofServer("mc.example.net"))
    }

    private fun files(folder: Path) = Files.list(folder).use { all -> all.map { it.name }.toList() }.sorted()

    @Test
    fun aRenamedWorldKeepsItsShapes(@TempDir folder: Path) {
        Files.writeString(folder.resolve("singleplayer-Castle.json"), "mine")
        Files.writeString(folder.resolve("singleplayer-Castle.json.unreadable-1"), "copy")
        Files.writeString(folder.resolve("singleplayer-Castles.json"), "another's")
        WorldFiles.takeOver(folder, WorldFiles.ofSave("New World"), "singleplayer-Castle", listOf("New World", "Castles"))
        assertEquals(listOf("singleplayer-Castles.json", "singleplayer-New_World.json", "singleplayer-New_World.json.unreadable-1"), files(folder))
        assertEquals("mine", Files.readString(folder.resolve("singleplayer-New_World.json")))
    }

    @Test
    fun aFileOfAnotherWorldIsNeverTaken(@TempDir folder: Path) {
        Files.writeString(folder.resolve("singleplayer-New_World.json"), "the first's")
        WorldFiles.takeOver(folder, WorldFiles.ofSave("New World (1)"), "singleplayer-New_World", listOf("New World", "New World (1)"))
        assertEquals(listOf("singleplayer-New_World.json"), files(folder))
        // Nor is one it has already written over.
        Files.writeString(folder.resolve("singleplayer-Mine.json"), "mine")
        WorldFiles.takeOver(folder, "singleplayer-Mine", "singleplayer-New_World", listOf("Mine"))
        assertEquals("mine", Files.readString(folder.resolve("singleplayer-Mine.json")))
    }
}
