package com.skystormer.skysmapshapes

import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent

/** Telling the player something that must not be missed, in chat, where only they see it and it stays. */
object Say {

    fun tell(message: String) {
        send(Component.literal(message).withStyle { it.withColor(COLOUR) })
    }

    /** [message], then [button], which runs [command] when clicked and shows [tip] under the mouse. */
    fun offer(message: String, button: String, command: String, tip: String) {
        send(Component.literal("$message ").withStyle { it.withColor(COLOUR) }.append(Component.literal(button).withStyle {
            it.withColor(0x55FF55).withBold(true)
                .withClickEvent(ClickEvent.RunCommand(command))
                .withHoverEvent(HoverEvent.ShowText(Component.literal(tip)))
        }))
    }

    private fun send(message: Component) {
        // No game at all in the unit tests.
        val minecraft: Minecraft? = Minecraft.getInstance()
        minecraft?.player?.sendSystemMessage(message)
    }

    private const val COLOUR = 0xFFD27A
}
