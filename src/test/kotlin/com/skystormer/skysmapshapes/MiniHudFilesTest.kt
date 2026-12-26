package com.skystormer.skysmapshapes

import com.google.gson.JsonParser
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** MiniHUD's saved files, and the notes this mod keeps on the shapes in them. */
class MiniHudFilesTest {

    private fun sphere(radius: Double, handle: Any? = null) = MiniHudShapes.parse(
        JsonParser.parseString("""{"type":"sphere_blocky","center":[-10.5,64.0,3.5],"radius":$radius}""").asJsonObject, Dimensions.NETHER, handle)!!

    @AfterEach
    fun leave() {
        ShapeStore.close()
        MiniHudShapes.clear()
    }

    @Test
    fun aFileThatCannotBeReadSaysNothingOfWhatIsGone(@TempDir folder: Path) {
        val good = folder.resolve("good.json")
        Files.writeString(good, """{"shapes":{"shapes":[{"type":"sphere_blocky","center":[1,2,3],"radius":4}]}}""")
        assertTrue(MiniHudShapes.readFile(good, Dimensions.NETHER).whole)

        val half = folder.resolve("half.json")
        Files.writeString(half, """{"shapes":{"shapes":[{"type":"sphere_blocky","center":["x",2,3],"radius":4},{"type":"sphere_blocky","center":[1,2,3],"radius":4}]}}""")
        val read = MiniHudShapes.readFile(half, Dimensions.NETHER)
        assertEquals(1, read.shapes.size, "one bad shape leaves the others")
        assertFalse(read.whole)

        val damaged = folder.resolve("damaged.json")
        Files.writeString(damaged, "{\"shapes\":")
        assertFalse(MiniHudShapes.readFile(damaged, Dimensions.NETHER).whole)

        val held = folder.resolve("held.json")
        Files.createDirectory(held)
        assertFalse(MiniHudShapes.readFile(held, Dimensions.NETHER).whole)
        // And it is not remembered as empty: once let go of, it is read, whatever its time says.
        val time = Files.getLastModifiedTime(held)
        Files.delete(held)
        Files.copy(good, held)
        Files.setLastModifiedTime(held, time)
        assertEquals(1, MiniHudShapes.readFile(held, Dimensions.NETHER).shapes.size)
    }

    @Test
    fun notesAreOnlyDroppedForDimensionsThatAreKnown() {
        val here = sphere(8.0).id
        val gone = sphere(9.0).id
        val elsewhere = here.replace(Dimensions.NETHER, Dimensions.END)
        for (id in listOf(here, gone, elsewhere)) ShapeStore.setSpawnProof(id, true)
        ShapeStore.pruneHidden(setOf(here), setOf(Dimensions.NETHER))
        assertTrue(ShapeStore.spawnProof(here))
        assertFalse(ShapeStore.spawnProof(gone))
        assertTrue(ShapeStore.spawnProof(elsewhere), "the End's file was not read")
        ShapeStore.pruneHidden(emptySet(), emptySet())
        assertTrue(ShapeStore.spawnProof(here))
    }

    @Test
    fun aShapeChangedInMiniHudKeepsItsNotes() {
        val handle = Any()
        val before = sphere(8.0, handle)
        val after = sphere(9.0, handle)
        ShapeStore.setSpawnProof(before.id, true)
        ShapeStore.setLightRole(before.id, LightLevels.Role.NO_LIGHT)
        ShapeStore.setVisible(before, false)
        MiniHudShapes.followEdits(listOf(before))
        MiniHudShapes.followEdits(listOf(after))
        assertTrue(ShapeStore.spawnProof(after.id))
        assertEquals(LightLevels.Role.NO_LIGHT, ShapeStore.lightRole(after.id))
        assertFalse(after.visible)
        assertFalse(ShapeStore.spawnProof(before.id))
    }

    @Test
    fun oneOfTwoJustAlikeChangedLeavesTheOtherItsNotes() {
        val first = Any()
        val second = Any()
        ShapeStore.setSpawnProof(sphere(8.0).id, true)
        MiniHudShapes.followEdits(listOf(sphere(8.0, first), sphere(8.0, second)))
        MiniHudShapes.followEdits(listOf(sphere(9.0, first), sphere(8.0, second)))
        assertTrue(ShapeStore.spawnProof(sphere(8.0).id))
        assertTrue(ShapeStore.spawnProof(sphere(9.0).id))
    }

    @Test
    fun aMovedShapeDeletedInMiniHudIsNotKept(@TempDir folder: Path) {
        val shape = Shape(id = "own", label = "", dimension = Dimensions.NETHER, type = Shape.Type.CIRCLE, x = 0, z = 0, radius = 8.0, colour = Colours.RED.argb)
        ShapeStore.openAt(folder.resolve("server.json"), "server")
        ShapeStore.put(shape)
        val handle = Any()
        ShapeStore.movedIntoMiniHud(shape, sphere(8.0).id, holds = true)
        MiniHudShapes.followEdits(listOf(sphere(8.0, handle)))
        MiniHudShapes.followEdits(listOf(sphere(9.0, handle)))
        assertTrue(ShapeStore.hasMoved, "changed there, it is still only in memory")
        MiniHudShapes.followEdits(emptyList())
        assertFalse(ShapeStore.hasMoved)
    }

    @Test
    fun aFilesDimensionIsOneTheServerHas() {
        val dimensions = listOf("minecraft:overworld", "my_mod:caves", "my_mod:deep_caves")
        assertEquals("my_mod:caves", MiniHudShapes.dimensionFromFile("my_mod_caves", dimensions))
        assertEquals("my_mod:deep_caves", MiniHudShapes.dimensionFromFile("my_mod_deep_caves", dimensions))
        assertEquals(Dimensions.NETHER, MiniHudShapes.dimensionFromFile("minecraft_the_nether", emptyList()))
    }

    /** MiniHUD draws a box over 10,000 blocks on any side as one block at 0, 0, 0. */
    @Test
    fun aBoxTooLongForMiniHudStaysOnTheMap() {
        fun box(width: Double) = Shape(label = "", dimension = "minecraft:overworld", type = Shape.Type.RECTANGLE, x = -9, z = 4, width = width, length = 5.0, colour = Colours.RED.argb)
        assertNull(MiniHudGeometry.whyTooBig(box(10_000.0)))
        assertNotNull(MiniHudGeometry.whyTooBig(box(10_001.0)))
        assertNull(MiniHudGeometry.whyTooBig(MiniHudGeometry.toMiniHudJson(box(10_000.0), 64)!!))
        val tall = JsonParser.parseString("""{"type":"box","corner1":[0,-6000,0],"corner2":[5,6000,5]}""").asJsonObject
        assertNotNull(MiniHudGeometry.whyTooBig(tall))
    }

    /** Switched back on by its real height, not the 256 a new one is given. */
    @Test
    fun whetherMiniHudCanDrawAShapeIsAskedOfItsOwnSizes() {
        fun cylinder(radius: Int, height: Int) = MiniHudShapes.parse(JsonParser.parseString(
            """{"type":"circle","center":[0.5,64.0,0.5],"main_axis":"UP","radius":$radius.0,"height":$height,"max_radius":1000}""").asJsonObject, "minecraft:overworld")!!
        assertNull(cylinder(990, 1).whyTooBig(), "wide and flat")
        assertNotNull(cylinder(100, 5000).whyTooBig(), "narrow and very tall")
    }
}
