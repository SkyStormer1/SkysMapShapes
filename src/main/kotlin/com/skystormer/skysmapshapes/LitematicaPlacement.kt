package com.skystormer.skysmapshapes

import fi.dy.masa.litematica.config.Configs
import fi.dy.masa.litematica.data.DataManager
import fi.dy.masa.litematica.schematic.LitematicaSchematic
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager
import fi.dy.masa.litematica.selection.AreaSelection
import fi.dy.masa.litematica.selection.Box
import fi.dy.masa.litematica.util.PositionUtils
import fi.dy.masa.litematica.world.SchematicWorldHandler
import fi.dy.masa.malilib.util.LayerMode
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.Vec3i
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.Mirror
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.state.BlockState

/**
 * [SpawnProofing]'s blocks as a Litematica placement, which Easy Place then puts down. Built in
 * memory and never saved: it goes when you leave, and Litematica does not keep it in its list of
 * placements to load next time. Only touched when Litematica is installed.
 *
 * The placement covers the spots with room to spare ([MARGIN] blocks each way, [MARGIN_Y] up and
 * down), and while the spots stay inside it, it is changed in place: the spots that come and go
 * are written straight into Litematica's schematic world and only their chunks are drawn again,
 * the old picture showing until the new one is ready. Making a new placement clears and redraws
 * every chunk it touches, which made the blocks blink each time you moved; now that only happens
 * when you walk out of the box.
 *
 * Everywhere but the spots it holds structure void, which Litematica passes over, and it leaves out
 * the spots your own placements have a block at. Litematica lays placements over each other, ours
 * last: filled with air, it wiped out the ghost blocks of whatever you were building nearby.
 */
internal object LitematicaPlacement {

    private var placement: SchematicPlacement? = null
    private var container: LitematicaBlockStateContainer? = null
    private var shownState: BlockState? = null
    private val shown = LongOpenHashSet()

    /**
     * The placement's box: min x, y, z, then max x, y, z; null when there is none. Also read by
     * Litematica's chunk builder threads ([inBox]).
     */
    @Volatile
    private var box: IntArray? = null

    /** Shows [state] at every one of [spots] (packed block positions), replacing what was shown. */
    fun show(spots: LongArray, state: BlockState) {
        if (spots.isEmpty()) return clear()
        if (state == shownState && changeInPlace(spots)) return
        rebuild(spots, state)
    }

    /**
     * Swaps the spots that changed, in the placement and in Litematica's schematic world, when
     * every one of [spots] fits the current box. False when it cannot, and a new placement is needed.
     */
    private fun changeInPlace(spots: LongArray): Boolean {
        val box = box ?: return false
        val container = container ?: return false
        val world = SchematicWorldHandler.getSchematicWorld() ?: return false
        if (spots.any { !inside(box, BlockPos.getX(it), BlockPos.getY(it), BlockPos.getZ(it)) }) return false
        val wanted = LongOpenHashSet(spots)
        val state = shownState ?: return false
        val chunks = LongOpenHashSet()
        val again = LongOpenHashSet()
        val pos = BlockPos.MutableBlockPos()
        val gone = shown.longIterator()
        while (gone.hasNext()) {
            val spot = gone.nextLong()
            if (spot in wanted) continue
            pos.set(spot)
            // What your own placement has there now is for Litematica to put back, from all of them.
            if (coveredByAnother(pos.x, pos.y, pos.z)) {
                container.set(pos.x - box[0], pos.y - box[1], pos.z - box[2], NOTHING)
                again.add(chunkKey(pos.x shr 4, pos.z shr 4))
            } else set(container, world, box, pos, Blocks.AIR.defaultBlockState(), chunks, inPlacement = NOTHING)
            gone.remove()
        }
        for (spot in spots) {
            if (shown.add(spot)) set(container, world, box, pos.set(spot), state, chunks)
        }
        val each = chunks.longIterator()
        while (each.hasNext()) {
            val chunk = each.nextLong()
            world.scheduleChunkRenders(chunkX(chunk), chunkZ(chunk))
        }
        val anew = again.longIterator()
        while (anew.hasNext()) {
            val chunk = anew.nextLong()
            DataManager.getSchematicPlacementManager().markChunkForRebuild(chunkX(chunk), chunkZ(chunk))
        }
        return true
    }

    private fun set(
        container: LitematicaBlockStateContainer, world: fi.dy.masa.litematica.world.WorldSchematic,
        box: IntArray, pos: BlockPos, state: BlockState, chunks: LongOpenHashSet, inPlacement: BlockState = state,
    ) {
        container.set(pos.x - box[0], pos.y - box[1], pos.z - box[2], inPlacement)
        world.setBlock(pos, state, 0)
        chunks.add(chunkKey(pos.x shr 4, pos.z shr 4))
    }

    /** A new placement around [spots], with room to spare. */
    private fun rebuild(spots: LongArray, state: BlockState) {
        clear()
        val level = Minecraft.getInstance().level ?: return
        var minX = Int.MAX_VALUE; var minY = Int.MAX_VALUE; var minZ = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE; var maxY = Int.MIN_VALUE; var maxZ = Int.MIN_VALUE
        for (spot in spots) {
            val x = BlockPos.getX(spot); val y = BlockPos.getY(spot); val z = BlockPos.getZ(spot)
            if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
            if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
        }
        minX -= MARGIN; minZ -= MARGIN; maxX += MARGIN; maxZ += MARGIN
        minY = maxOf(minY - MARGIN_Y, level.minY); maxY = minOf(maxY + MARGIN_Y, level.maxY)
        val origin = BlockPos(minX, minY, minZ)
        val area = AreaSelection()
        area.setName(NAME)
        area.addSubRegionBox(Box(origin, BlockPos(maxX, maxY, maxZ), REGION), false)
        val schematic = LitematicaSchematic.createEmptySchematic(area, AUTHOR)
            ?: return Log.warn("Litematica would not make an empty schematic for spawn proofing")
        val made = schematic.getSubRegionContainer(REGION)
            ?: return Log.warn("Litematica's spawn proofing schematic has no region")
        empty(made)
        for (spot in spots) {
            made.set(BlockPos.getX(spot) - minX, BlockPos.getY(spot) - minY, BlockPos.getZ(spot) - minZ, state)
        }
        val manager = DataManager.getSchematicPlacementManager()
        // Adding a placement selects it; your own selection is put back.
        val selected = manager.selectedSchematicPlacement
        val added = SchematicPlacement.createFor(schematic, origin, NAME, true, true)
        added.setShouldBeSaved(false)
        if (added.shouldRenderEnclosingBox()) added.toggleRenderEnclosingBox()
        manager.addSchematicPlacement(added, false)
        manager.setSelectedSchematicPlacement(selected)
        placement = added
        container = made
        shownState = state
        shown.clear()
        shown.addAll(spots.asList())
        box = intArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
    }

    /**
     * Makes a new [container] structure void throughout. All of it is the palette's first entry, so
     * that is changed from air: setting a big box block by block would take a good part of a second.
     */
    internal fun empty(container: LitematicaBlockStateContainer) {
        container.palette.setMapping(listOf(NOTHING))
    }

    /** What the placement holds where it wants nothing: Litematica leaves whatever else is there. */
    private val NOTHING: BlockState get() = Blocks.STRUCTURE_VOID.defaultBlockState()

    /** [spots] without those one of your own placements has a block at: that is what goes there. */
    fun free(spots: LongArray): LongArray {
        val manager = DataManager.getSchematicPlacementManager()
        if (manager.allSchematicsPlacements.none { it !== placement && it.isEnabled }) return spots
        return spots.filterNot { blockOfAnother(BlockPos.getX(it), BlockPos.getY(it), BlockPos.getZ(it)) }.toLongArray()
    }

    /** The parts of your own placements that take in block [x], [y], [z]. Also asked by Litematica's chunk builder threads. */
    private fun othersAt(x: Int, y: Int, z: Int): List<SchematicPlacementManager.PlacementPart> =
        DataManager.getSchematicPlacementManager().getPlacementPartsInChunk(x shr 4, z shr 4).filter { part ->
            val b = part.box
            part.placement !== placement && x >= b.minX && x <= b.maxX && y >= b.minY && y <= b.maxY && z >= b.minZ && z <= b.maxZ
        }

    /** Whether one of your own placements takes in block [x], [y], [z], whatever it has there. */
    fun coveredByAnother(x: Int, y: Int, z: Int): Boolean = othersAt(x, y, z).isNotEmpty()

    private fun blockOfAnother(x: Int, y: Int, z: Int): Boolean = othersAt(x, y, z).any { part ->
        val placement = part.placement
        val region = placement.getRelativeSubRegionPlacement(part.subRegionName) ?: return@any false
        val size = placement.schematic.getAreaSizeAsVec3i(part.subRegionName) ?: return@any false
        val container = placement.schematic.getSubRegionContainer(part.subRegionName) ?: return@any false
        val at = within(BlockPos(x, y, z), placement.origin, placement.mirror, placement.rotation, region.pos, region.mirror, region.rotation, size)
        val held = container.size
        if (at.x !in 0 until held.x || at.y !in 0 until held.y || at.z !in 0 until held.z) return@any false
        val state = container.get(at.x, at.y, at.z)
        !state.isAir && !state.`is`(Blocks.STRUCTURE_VOID)
    }

    /**
     * Where in a region's own blocks the world's block [pos] is: Litematica's way of placing it
     * (`SchematicPlacingUtils.placeBlocksWithinChunk`) taken backwards, the region turned about its
     * own corner, then the whole about the placement's [origin]. A region can have a negative [size].
     */
    internal fun within(
        pos: BlockPos, origin: BlockPos, mirror: Mirror, rotation: Rotation,
        regionPos: BlockPos, regionMirror: Mirror, regionRotation: Rotation, size: Vec3i,
    ): BlockPos {
        val end = PositionUtils.getRelativeEndPositionFromAreaSize(size)
        val corner = PositionUtils.getMinCorner(BlockPos.ZERO, end)
        val moved = pos.subtract(origin).subtract(PositionUtils.getTransformedBlockPos(regionPos, mirror, rotation))
        val unturned = PositionUtils.getReverseTransformedBlockPos(moved, regionMirror, regionRotation)
        return PositionUtils.getReverseTransformedBlockPos(unturned, mirror, rotation).subtract(corner)
    }

    /** Draws every chunk of the placement again, after a setting changed how Litematica draws it. */
    fun redraw() {
        val box = box ?: return
        val world = SchematicWorldHandler.getSchematicWorld() ?: return
        for (cx in (box[0] shr 4)..(box[3] shr 4)) {
            for (cz in (box[2] shr 4)..(box[5] shr 4)) world.scheduleChunkRenders(cx, cz)
        }
    }

    /** Whether [other] is spawn proofing's placement. */
    fun owns(other: SchematicPlacement): Boolean = other === placement

    /** Whether Litematica's Easy Place is on. */
    fun easyPlaceOn(): Boolean = Configs.Generic.EASY_PLACE_MODE.booleanValue

    fun turnOnEasyPlace() = Configs.Generic.EASY_PLACE_MODE.setBooleanValue(true)

    /** Whether Litematica draws at all: its main rendering switch and its schematic rendering switch. */
    fun renderingOn(): Boolean = Configs.Visuals.ENABLE_RENDERING.booleanValue && Configs.Visuals.ENABLE_SCHEMATIC_RENDERING.booleanValue

    fun turnOnRendering() {
        Configs.Visuals.ENABLE_RENDERING.setBooleanValue(true)
        Configs.Visuals.ENABLE_SCHEMATIC_RENDERING.setBooleanValue(true)
    }

    /** Whether Litematica's render layers take in the block at [packed] (a packed block position). */
    fun inLayers(packed: Long): Boolean = DataManager.getRenderLayerRange().isPositionWithinRange(packed)

    /** Sets Litematica's render layers to All. */
    fun showAllLayers() = DataManager.getRenderLayerRange().setLayerMode(LayerMode.ALL)

    /**
     * Asks Litematica to work out again which chunks it draws. It leaves out whole chunks that miss
     * your render layers (with X or Z layers), and only looks again when asked; the bypass lets
     * chunks with spots in, but Litematica has to look for it to count.
     */
    fun recheckVisibleChunks() = DataManager.getSchematicPlacementManager().setVisibleSubChunksNeedsUpdate()

    fun clear() {
        val old = placement ?: return
        placement = null
        container = null
        shownState = null
        shown.clear()
        box = null
        val manager = DataManager.getSchematicPlacementManager()
        // Removing one while none is selected selects the first there is; none stays none.
        val selected = manager.selectedSchematicPlacement.takeIf { it !== old }
        manager.removeSchematicPlacement(old, false)
        // Selecting one, even the one that is, clears its material list.
        if (manager.selectedSchematicPlacement !== selected) manager.setSelectedSchematicPlacement(selected)
    }

    /** Whether x, y, z is inside the placement's box. */
    fun inBox(x: Int, y: Int, z: Int): Boolean = inside(box ?: return false, x, y, z)

    private fun inside(box: IntArray, x: Int, y: Int, z: Int): Boolean =
        x >= box[0] && y >= box[1] && z >= box[2] && x <= box[3] && y <= box[4] && z <= box[5]

    private fun chunkKey(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)
    private fun chunkX(key: Long): Int = (key shr 32).toInt()
    private fun chunkZ(key: Long): Int = key.toInt()

    /** Room to spare around the spots, so walking about changes the placement in place. */
    private const val MARGIN = 16
    private const val MARGIN_Y = 6

    private const val NAME = "Spawn proofing (Sky's Map Shapes)"
    private const val REGION = "spawn proofing"
    private const val AUTHOR = "Sky's Map Shapes"
}
