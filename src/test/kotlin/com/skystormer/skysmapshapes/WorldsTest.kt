package com.skystormer.skysmapshapes

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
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
    fun aShapeIsMovedToTheWorldYouAreInAndBack() {
        ShapeStore.put(circle("a"))
        ShapeStore.put(circle("b"))
        settle(overworld to lobby)
        val a = ShapeStore.byId("a")!!
        assertTrue(ShapeStore.canMoveHere(a))
        assertEquals(1, ShapeStore.moveHere(listOf(a)))
        assertEquals(listOf("a"), shown())
        assertEquals(0, ShapeStore.moveHere(ShapeStore.all.filter { it.id == "a" }), "it is here already")
        settle(overworld to main)
        assertEquals(listOf("b"), shown())
        assertEquals(1, ShapeStore.moveHere(ShapeStore.all))
        assertEquals(listOf(circle("a"), circle("b")), ShapeStore.all, "just as they were")
    }

    @Test
    fun nothingMovesToAWorldThatIsNotKnown() {
        Worlds.open(mapOf(overworld to main, nether to main))
        val there = circle("n").copy(dimension = nether, world = lobby)
        ShapeStore.put(circle("a"))
        ShapeStore.put(there)
        settle(overworld to lobby, nether to "")
        assertFalse(ShapeStore.canMoveHere(there), "the map has no world for the Nether yet")
        assertNull(Worlds.of(nether), "and none is not another one")
        // Xaero is choosing again, as when a map is being picked by hand.
        Worlds.take(WorldReading(mapOf(overworld to lobby), settled = false, byHand = true), overworld)
        assertEquals(0, ShapeStore.moveHere(ShapeStore.all))
        assertFalse(ShapeStore.offerMove())
    }

    @Test
    fun movingThemAllIsOfferedOnceAndMovesNothingByItself(@TempDir folder: Path) {
        val file = folder.resolve("net.json")
        ShapeStore.openAt(file, "net")
        ShapeStore.put(circle("a"))
        ShapeStore.put(circle("n").copy(dimension = nether))
        settle(overworld to main)
        assertFalse(ShapeStore.offerMove(), "one world so far")
        settle(overworld to lobby)
        assertTrue(ShapeStore.offerMove())
        assertEquals(emptyList<String>(), shown(), "not moved by asking")
        assertFalse(ShapeStore.offerMove())
        ShapeStore.openAt(file, "net")
        settle(overworld to lobby)
        assertFalse(ShapeStore.offerMove(), "nor asked again next time")
        // The line in chat can still be clicked. The Nether's stays: which world its map is of is not known.
        val code = ShapeStore.offer!!.code
        ShapeStore.put(circle("later"))
        assertEquals(0, ShapeStore.moveAllHere("another"), "another server's offer")
        settle(overworld to "mw9,1,9")
        assertEquals(0, ShapeStore.moveAllHere(code), "not the world it was offered for")
        settle(overworld to lobby)
        assertEquals(1, ShapeStore.moveAllHere(code), "only what was offered")
        assertEquals(listOf("a"), shown())
        assertNull(ShapeStore.byId("n")!!.world)
        settle(overworld to main)
        assertEquals(1, ShapeStore.moveAllHere(code), "and back with the same click")
        assertEquals(listOf("a", "later"), shown())
    }

    @Test
    fun shapesInBothWorldsAreNeverMixedByOneClick() {
        ShapeStore.put(circle("main"))
        ShapeStore.put(circle("lobby", lobby))
        settle(overworld to lobby)
        assertFalse(ShapeStore.offerMove())
        assertNull(ShapeStore.offer)
        settle(overworld to "mw9,1,9")
        assertFalse(ShapeStore.offerMove(), "nor those of two others")
    }

    @Test
    fun aNewShapeWaitsUntilItIsKnownWhichWorldItIsIn() {
        fun add() = ShapeDraft().save(circle("draft"), null, null, "Create")
        Worlds.take(WorldReading(mapOf(overworld to main), settled = false, byHand = true), overworld)
        assertNotNull(add())
        assertEquals(emptyList<Shape>(), ShapeStore.all)
        settle(overworld to lobby)
        assertNull(add())
        assertEquals(lobby, ShapeStore.all.single().world)
        // The map being chosen again, as when a server moves you on.
        Worlds.take(WorldReading(mapOf(overworld to lobby), settled = false, byHand = false), overworld)
        assertNotNull(add())
        repeat(600) { Worlds.take(WorldReading(mapOf(overworld to lobby), settled = false, byHand = false), overworld) }
        assertNull(add(), "but not for ever")
    }

    @Test
    fun aNewShapeIsNotPutInADimensionWhoseWorldIsNotKnown() {
        Worlds.open(mapOf(overworld to main, nether to main))
        settle(overworld to lobby)
        assertNotNull(Worlds.whyNotYet(nether))
        settle(overworld to main)
        assertNull(Worlds.whyNotYet(nether), "in the main world there is no doubt")
    }

    @Test
    fun whichDimensionsAreKnownFollowsTheMap() {
        settle(overworld to lobby, nether to "")
        assertEquals(setOf(overworld), Worlds.allKnown())
        Worlds.take(WorldReading(emptyMap(), settled = false, byHand = false), overworld)
        assertEquals(emptySet<String>(), Worlds.allKnown())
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
        assertEquals("singleplayer-New_World", WorldFiles.ofSave("New_World"))
        assertNotEquals(WorldFiles.ofSave("New World"), WorldFiles.ofSave("New_World"))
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
        val key = WorldFiles.ofSave("New World")
        WorldFiles.takeOver(folder, "New World", "Castle", listOf("New World", "Castles"))
        assertEquals(listOf("singleplayer-Castles.json", "$key.json", "$key.json.unreadable-1"), files(folder))
        assertEquals("mine", Files.readString(folder.resolve("$key.json")))
    }

    @Test
    fun aWorldWithASpaceInItsNameKeepsWhatItSavedWithoutOne(@TempDir folder: Path) {
        val old = folder.resolve("singleplayer-New_World.json")
        Files.writeString(old, "mine")
        WorldFiles.takeOver(folder, "New World", "Renamed", listOf("New World", "New World (1)"))
        assertEquals(listOf(WorldFiles.ofSave("New World") + ".json"), files(folder))
        // Shared with a world that goes by that very name: each goes on with all of it.
        Files.writeString(old, "both")
        WorldFiles.takeOver(folder, "New World", "New World", listOf("New World", "New_World"))
        assertEquals("mine", Files.readString(folder.resolve(WorldFiles.ofSave("New World") + ".json")), "what it has is never replaced")
        Files.delete(folder.resolve(WorldFiles.ofSave("New World") + ".json"))
        WorldFiles.takeOver(folder, "New World", "New World", listOf("New World", "New_World"))
        assertEquals("both", Files.readString(folder.resolve(WorldFiles.ofSave("New World") + ".json")))
        assertEquals("both", Files.readString(old))
    }

    @Test
    fun aWorldWhoseNameGoesOnAfterADotKeepsItsFile(@TempDir folder: Path) {
        // Both as they were named by the list, their folders called something else.
        Files.writeString(folder.resolve("singleplayer-Test.json"), "mine")
        Files.writeString(folder.resolve("singleplayer-Test.21.json"), "another's")
        WorldFiles.takeOver(folder, "New World", "Test", listOf("New World", "Another"))
        assertEquals(listOf("singleplayer-Test.21.json", "${WorldFiles.ofSave("New World")}.json").sorted(), files(folder))
    }

    @Test
    fun aFileOfAnotherWorldIsNeverTaken(@TempDir folder: Path) {
        Files.writeString(folder.resolve("singleplayer-New_World.json"), "the first's")
        WorldFiles.takeOver(folder, "New World (1)", "New World", listOf("New World", "New World (1)"))
        assertEquals(listOf("singleplayer-New_World.json"), files(folder))
        // Nor is one it has already written over.
        Files.writeString(folder.resolve("singleplayer-Mine.json"), "mine")
        WorldFiles.takeOver(folder, "Mine", "New World", listOf("Mine"))
        assertEquals("mine", Files.readString(folder.resolve("singleplayer-Mine.json")))
    }
}
