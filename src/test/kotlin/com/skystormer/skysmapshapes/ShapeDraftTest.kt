package com.skystormer.skysmapshapes

import com.skystormer.skysmapshapes.gui.ShapeEditScreen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShapeDraftTest {

    @Test
    fun aTypedSizeIsReadTheSameInBothEditors() {
        assertEquals(128.0, ShapeDraft.size(" 128 "))
        assertEquals(0.5, ShapeDraft.size("0.5"))
        assertEquals(Shape.MAX_TYPED_SIZE, ShapeDraft.size(Shape.MAX_TYPED_SIZE.toString()))
    }

    /** Kotlin reads "NaN" as a number, and rounding it to a block crashed the game. */
    @Test
    fun aTypedPlaceIsARealNumber() {
        assertEquals(-12.5, ShapeDraft.place(" -12.5"))
        for (text in listOf("NaN", "Infinity", "-Infinity", "1e999", "", "-")) assertNull(ShapeDraft.place(text), text)
    }

    private fun between(type: Shape.Type, minX: Double, minZ: Double, maxX: Double, maxZ: Double) = ShapeDraft.between(
        Shape(label = "", dimension = "minecraft:overworld", type = type, x = 0, z = 0, colour = Colours.RED.argb), minX, minZ, maxX, maxZ)

    @Test
    fun aRectangleKeepsItsBlockEdges() {
        val b = between(Shape.Type.RECTANGLE, -12.0, 8.0, -8.0, 13.0).bounds
        assertEquals(listOf(-12.0, 8.0, -8.0, 13.0), listOf(b.minX, b.minZ, b.maxX, b.maxZ))
    }

    /** An ellipse is centred on a block, so one an even number wide moves by half: the editor follows what is drawn. */
    @Test
    fun whereAShapeComesOutIsWhereItStays() {
        for (type in listOf(Shape.Type.ELLIPSE, Shape.Type.RECTANGLE)) for (edges in listOf(
            listOf(8.0, 8.0, 12.0, 12.0), listOf(-12.0, -11.0, -8.0, -8.0), listOf(-12.0, 0.5, -8.0, 4.5), listOf(-3.25, 1.0, 9.0, 2.0),
        )) {
            val first = between(type, edges[0], edges[1], edges[2], edges[3]).bounds
            assertEquals(edges[0], first.minX, 0.5, "$type $edges")
            assertEquals(edges[2] - edges[0], first.maxX - first.minX, 1e-9)
            val again = between(type, first.minX, first.minZ, first.maxX, first.maxZ).bounds
            assertEquals(listOf(first.minX, first.minZ, first.maxX, first.maxZ), listOf(again.minX, again.minZ, again.maxX, again.maxZ), "$type $edges")
        }
    }

    @Test
    fun aShapeHiddenWhileItIsEditedStaysHidden() {
        val shape = Shape(id = "edited", label = "", dimension = "minecraft:overworld", type = Shape.Type.CIRCLE, x = 0, z = 0, radius = 5.0, colour = Colours.RED.argb)
        ShapeStore.put(shape)
        try {
            ShapeStore.setVisible(shape, false)
            assertNull(ShapeDraft().save(shape.copy(radius = 6.0), shape, null, "Save"))
            assertEquals(6.0, ShapeStore.byId("edited")!!.radius)
            assertFalse(ShapeStore.byId("edited")!!.visible)
        } finally {
            ShapeStore.close()
        }
    }

    @Test
    fun theLongestFormFitsAtTheBiggestGuiScale() {
        for (height in 200..400) assertTrue(ShapeEditScreen.longest(height) <= height, "$height high")
        assertEquals(20, ShapeEditScreen.rowHeight(270))
    }

    @Test
    fun aSizeThatCannotBeTypedIsRefused() {
        assertNull(ShapeDraft.size("0"))
        assertNull(ShapeDraft.size("-4"))
        assertNull(ShapeDraft.size("ten"))
        assertNull(ShapeDraft.size((Shape.MAX_TYPED_SIZE + 1).toString()))
    }
}
