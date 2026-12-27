package com.skystormer.skysmapshapes.mixin.litematica;

import com.skystormer.skysmapshapes.SpawnProofing;
import fi.dy.masa.litematica.render.schematic.ChunkMeshDataSchematic;
import fi.dy.masa.litematica.render.schematic.ChunkRenderDataSchematic;
//? if >=26.4 {
/*import fi.dy.masa.litematica.render.schematic.ChunkRenderDispatcherBufferPack;
import fi.dy.masa.litematica.render.schematic.block.BlockModelRendererSchematic;
import fi.dy.masa.litematica.render.schematic.block.FluidModelRendererSchematic;
import fi.dy.masa.litematica.render.schematic.block.IBlockOutputSchematic;
*///?} else {
import fi.dy.masa.litematica.render.schematic.BlockModelRendererSchematic;
import fi.dy.masa.litematica.render.schematic.ChunkRenderDispatcherBuffers;
import fi.dy.masa.litematica.render.schematic.FluidModelRendererSchematic;
import fi.dy.masa.litematica.render.schematic.IBlockOutputSchematic;
//?}
import fi.dy.masa.litematica.util.OverlayType;
import fi.dy.masa.malilib.util.position.IntBoundingBox;
import fi.dy.masa.malilib.util.position.LayerRange;
import net.minecraft.core.BlockPos;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Leaves out Litematica's overlay box on spawn proofing's own spots, which get this mod's overlay
 * instead, in the colour, opacity and height you set, and on spots you have already covered, which
 * Litematica would mark as extra blocks (see {@link SpawnProofing#ownsLitematicaOverlay}); and,
 * when the setting hides them, Litematica's ghost blocks on the spots (see
 * {@link SpawnProofing#hidesLitematicaBlock}).
 * Your other placements keep Litematica's overlay.
 *
 * <p>Also the drawing half of the render layer bypass: spawn proofing's spots are drawn whatever
 * your render layers say, so the layers you set for building are left alone. Litematica skips a
 * chunk that misses the layers, and walks only the part of each placement box inside them; a
 * chunk or box holding a spot is built and walked whole, and then every block outside the layers
 * that is not a spot is left out again, one by one (see {@link SpawnProofing#litematicaBoxHasSpot}).
 *
 * <p>Only applied when Litematica is installed (see {@link com.skystormer.skysmapshapes.plugin.LitematicaMixinPlugin}).
 */
@Pseudo
@Mixin(targets = "fi.dy.masa.litematica.render.schematic.ChunkRendererSchematicVbo", remap = false)
public abstract class ChunkRendererSchematicVboMixin {

    // Litematica's names for the same things: its block renderers moved, and its buffers were renamed, with 26.4.
    //? if >=26.4 {
    /*private static final String BLOCK = "Lfi/dy/masa/litematica/render/schematic/block/";
    private static final String BUFFERS = "Lfi/dy/masa/litematica/render/schematic/ChunkRenderDispatcherBufferPack;";
    @Unique
    private static final Class<?> BUFFERS_CLASS = ChunkRenderDispatcherBufferPack.class;
    *///?} else {
    private static final String BLOCK = "Lfi/dy/masa/litematica/render/schematic/";
    private static final String BUFFERS = "Lfi/dy/masa/litematica/render/schematic/ChunkRenderDispatcherBuffers;";
    @Unique
    private static final Class<?> BUFFERS_CLASS = ChunkRenderDispatcherBuffers.class;
    //?}

    private static final String REBUILD = "rebuildChunk(Lfi/dy/masa/litematica/render/schematic/ChunkRenderTaskSchematic;" + BUFFERS + ")V";

    /**
     * The layers to filter the current box's blocks by, when it is walked whole for a spot; null
     * when Litematica's own clamping stands. Set before each box is walked, on the thread building
     * this chunk.
     */
    @Unique
    private LayerRange skysmapshapes$filterLayers;

    /** Whether {@link #skysmapshapes$hideGhostBlockOnSpawnProofing} is in place; null until looked. */
    @Unique
    private static Boolean skysmapshapes$filters;

    /**
     * A box is only walked whole when what your layers hide is left out of it again, by the other
     * hook. Each is optional: were Litematica to change that one's method, whole schematics would show
     * outside your layers. So this looks whether the method is as the hook wants it.
     */
    @Unique
    private boolean skysmapshapes$canFilter() {
        Boolean known = skysmapshapes$filters;
        if (known == null) {
            known = false;
            for (java.lang.reflect.Method method : getClass().getDeclaredMethods()) {
                if (method.getName().equals("renderBlocksAndOverlay") && method.getReturnType() == void.class
                        && java.util.Arrays.equals(method.getParameterTypes(), new Class<?>[]{BlockModelRendererSchematic.class, FluidModelRendererSchematic.class,
                                BlockPos.class, ChunkRenderDataSchematic.class, ChunkMeshDataSchematic.class, BUFFERS_CLASS,
                                IBlockOutputSchematic.class, Vec3.class, VisGraph.class})) known = true;
            }
            skysmapshapes$filters = known;
        }
        return known;
    }

    @Redirect(
            method = REBUILD,
            at = @At(value = "INVOKE", target = "Lfi/dy/masa/malilib/util/position/LayerRange;intersectsBox(IIIIII)Z"),
            require = 0
    )
    private boolean skysmapshapes$buildChunkWithSpots(LayerRange range, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (range.intersectsBox(minX, minY, minZ, maxX, maxY, maxZ)) return true;
        if (!skysmapshapes$canFilter()) return false;
        if (!SpawnProofing.litematicaBoxHasSpot(minX, minY, minZ, maxX, maxY, maxZ)) return false;
        SpawnProofing.layerBypassUsed("schematic chunks built");
        return true;
    }

    @Redirect(
            method = REBUILD,
            at = @At(value = "INVOKE", target = "Lfi/dy/masa/malilib/util/position/LayerRange;getClampedRenderBoundingBox(Lfi/dy/masa/malilib/util/position/IntBoundingBox;)Lfi/dy/masa/malilib/util/position/IntBoundingBox;"),
            require = 0
    )
    private IntBoundingBox skysmapshapes$walkBoxWithSpots(LayerRange range, IntBoundingBox box) {
        IntBoundingBox clamped = range.getClampedRenderBoundingBox(box);
        if (!box.equals(clamped) && skysmapshapes$canFilter() && SpawnProofing.litematicaBoxHasSpot(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
            skysmapshapes$filterLayers = range;
            return box;
        }
        skysmapshapes$filterLayers = null;
        return clamped;
    }

    @Inject(
            method = "renderOverlay(Lfi/dy/masa/litematica/util/OverlayType;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;ZLfi/dy/masa/litematica/render/schematic/ChunkRenderDataSchematic;Lfi/dy/masa/litematica/render/schematic/ChunkMeshDataSchematic;" + BUFFERS + ")V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void skysmapshapes$ownOverlayOnSpawnProofing(OverlayType type, BlockPos pos, BlockState stateSchematic, boolean missing,
            ChunkRenderDataSchematic data, ChunkMeshDataSchematic mesh, @Coerce Object buffers, CallbackInfo ci) {
        if (SpawnProofing.ownsLitematicaOverlay(pos, stateSchematic.isAir())) ci.cancel();
    }

    @Inject(
            method = "renderBlocksAndOverlay(" + BLOCK + "BlockModelRendererSchematic;" + BLOCK + "FluidModelRendererSchematic;Lnet/minecraft/core/BlockPos;Lfi/dy/masa/litematica/render/schematic/ChunkRenderDataSchematic;Lfi/dy/masa/litematica/render/schematic/ChunkMeshDataSchematic;" + BUFFERS + BLOCK + "IBlockOutputSchematic;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/chunk/VisGraph;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void skysmapshapes$hideGhostBlockOnSpawnProofing(BlockModelRendererSchematic blocks, FluidModelRendererSchematic fluids, BlockPos pos,
            ChunkRenderDataSchematic data, ChunkMeshDataSchematic mesh, @Coerce Object buffers, IBlockOutputSchematic output,
            Vec3 offset, VisGraph visibility, CallbackInfo ci) {
        LayerRange layers = skysmapshapes$filterLayers;
        if (layers != null && !layers.isPositionWithinRange(pos)) {
            // Walked only because the box holds a spot: everything else outside your layers stays hidden.
            if (!SpawnProofing.coversLitematicaOverlay(pos)) {
                ci.cancel();
                return;
            }
            SpawnProofing.layerBypassUsed("schematic blocks drawn");
        }
        if (SpawnProofing.hidesLitematicaBlock(pos)) ci.cancel();
    }
}
