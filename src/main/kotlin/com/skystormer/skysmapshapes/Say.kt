package com.skystormer.skysmapshapes

import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

/** Telling the player something that must not be missed, in chat, where only they see it and it stays. */
object Say {

    fun tell(message: String) {
        // No game at all in the unit tests.
        val minecraft: Minecraft? = Minecraft.getInstance()
        minecraft?.player?.sendSystemMessage(Component.literal(message).withStyle { it.withColor(0xFFD27A) })
    }
}
