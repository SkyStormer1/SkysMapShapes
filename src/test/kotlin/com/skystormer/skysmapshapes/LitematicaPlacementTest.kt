package com.skystormer.skysmapshapes

import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer
import fi.dy.masa.litematica.util.PositionUtils
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.Vec3i
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.Mirror
import net.minecraft.world.level.block.Rotation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Spawn proofing's placement leaves your own alone, asked of Litematica's own classes. */
class LitematicaPlacementTest {

    init {
        SharedConstants.tryDetectVersion()
        Bootstrap.bootStrap()
    }

    /** Litematica passes over structure void; air wipes out what another placement has there. */
    @Test
    fun allButTheSpotsIsStructureVoid() {
        val container = LitematicaBlockStateContainer(20, 9, 20)
        LitematicaPlacement.empty(container)
        val slab = Blocks.STONE_SLAB.defaultBlockState()
        container.set(3, 1, 4, slab)
        container.set(19, 8, 19, slab)
        container.set(19, 8, 19, Blocks.STRUCTURE_VOID.defaultBlockState())
        for (x in 0 until 20) for (y in 0 until 9) for (z in 0 until 20) {
            val expected = if (x == 3 && y == 1 && z == 4) Blocks.STONE_SLAB else Blocks.STRUCTURE_VOID
            assertEquals(expected, container.get(x, y, z).block, "$x $y $z")
        }
    }

    /** Every way a placement and a region in it can be turned and mirrored, taken there and back. */
    @Test
    fun aBlockOfYourOwnPlacementIsFoundHoweverItIsTurned() {
        val origin = BlockPos(-103, 64, 37)
        val regionPos = BlockPos(5, -2, -7)
        for (size in listOf(Vec3i(4, 3, 6), Vec3i(-4, 3, -6))) for (mirror in Mirror.entries) for (rotation in Rotation.entries)
            for (regionMirror in Mirror.entries) for (regionRotation in Rotation.entries) {
                val corner = PositionUtils.getMinCorner(BlockPos.ZERO, PositionUtils.getRelativeEndPositionFromAreaSize(size))
                val local = BlockPos(3, 1, 4)
                // As Litematica places it: the main transform, then the region's, from the region's own place.
                val turned = PositionUtils.getTransformedBlockPos(PositionUtils.getTransformedBlockPos(local.offset(corner), mirror, rotation), regionMirror, regionRotation)
                val world = turned.offset(PositionUtils.getTransformedBlockPos(regionPos, mirror, rotation)).offset(origin)
                assertEquals(local, LitematicaPlacement.within(world, origin, mirror, rotation, regionPos, regionMirror, regionRotation, size),
                    "$size $mirror $rotation $regionMirror $regionRotation")
            }
    }
}
