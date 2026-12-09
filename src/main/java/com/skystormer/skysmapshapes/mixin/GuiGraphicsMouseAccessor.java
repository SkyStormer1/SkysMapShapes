package com.skystormer.skysmapshapes.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Since 26.4 a widget reads the mouse from the graphics it draws with. The add-shape window draws
 * its boxes scaled inside a map panel, so for them the mouse is moved into the panel's own units
 * and put back afterwards ({@code DockPanel.withMouse}).
 */
@Mixin(GuiGraphicsExtractor.class)
public interface GuiGraphicsMouseAccessor {
    @Accessor("mouseX")
    int skysmapshapes$mouseX();

    @Accessor("mouseY")
    int skysmapshapes$mouseY();

    @Mutable
    @Accessor("mouseX")
    void skysmapshapes$setMouseX(int x);

    @Mutable
    @Accessor("mouseY")
    void skysmapshapes$setMouseY(int y);
}
