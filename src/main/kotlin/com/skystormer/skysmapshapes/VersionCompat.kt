package com.skystormer.skysmapshapes

import com.mojang.blaze3d.platform.InputConstants
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
//? if <26.4
import net.minecraft.SharedConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.FormattedText

/**
 * Small things that are spelt differently from one Minecraft version to the next, kept in one place
 * so the code that uses them reads the same on every version.
 */
object VersionCompat {

    /** A key of the keyboard, not a mouse button. */
    //? if >=26.3 {
    val KEYBOARD = InputConstants.Type.KEYBOARD
    //?} else {
    /*val KEYBOARD = InputConstants.Type.KEYSYM
    *///?}

    /** A press of no key in particular, for pressing a button from code. */
    //? if >=26.4 {
    /*val NO_KEY = KeyEvent(0, 0, 0, false)
    *///?} else {
    val NO_KEY = KeyEvent(0, 0, 0)
    //?}

    /** Runs [draw] once [screen] has drawn everything of its own, with where the mouse is on it. */
    fun afterDrawing(screen: Screen, draw: (GuiGraphicsExtractor, Int, Int) -> Unit) {
        //? if >=26.4 {
        /*ScreenEvents.afterExtract(screen).register { _, graphics -> draw(graphics, graphics.mouseX(), graphics.mouseY()) }
        *///?} else {
        ScreenEvents.afterExtract(screen).register { _, graphics, mouseX, mouseY, _ -> draw(graphics, mouseX, mouseY) }
        //?}
    }

    /**
     * For a development client with MaLiLib: turns the game's stricter checks for one back off. Answers
     * whether there was anything to turn off; 26.4 has no such switch.
     */
    fun notInIde(): Boolean {
        //? if >=26.4 {
        /*return false
        *///?} else {
        SharedConstants.IS_RUNNING_IN_IDE = false
        return true
        //?}
    }
}

/** Draws a widget inside a panel that is scaled, with the mouse at ([x], [y]) in the panel's own units. */
fun AbstractWidget.drawInPanel(graphics: GuiGraphicsExtractor, x: Int, y: Int, partialTick: Float) {
    //? if >=26.4 {
    /*// A widget reads the mouse from the graphics, on the whole screen: elsewhere than on the panel's scale.
    graphics.extractWithoutMouse { extractRenderState(graphics) }
    *///?} else {
    extractRenderState(graphics, x, y, partialTick)
    //?}
}

/** All of its text, however long. */
val FormattedText.whole: String
    //? if >=26.4 {
    /*get() = getString(Int.MAX_VALUE)
    *///?} else {
    get() = string
    //?}

/** Whether a widget is drawn and takes the mouse: a public field before 26.4. */
val AbstractWidget.isShown: Boolean
    //? if >=26.4 {
    /*get() = isVisible
    *///?} else {
    get() = visible
    //?}
