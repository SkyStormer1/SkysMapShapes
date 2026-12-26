package com.skystormer.skysmapshapes

import net.minecraft.client.Minecraft
import xaero.map.WorldMapSession

/**
 * Which dimension a thing belongs to, and what to call it.
 *
 * Shapes are kept per dimension by its id (`minecraft:the_nether`), and read out to people by its
 * name ("Nether"), including in the lines shared in chat, which is why both directions live here.
 */
object Dimensions {

    const val OVERWORLD = "minecraft:overworld"
    const val NETHER = "minecraft:the_nether"
    const val END = "minecraft:the_end"

    /** "Nether" for `minecraft:the_nether`; anything else keeps its own id, without `minecraft:`. */
    fun name(id: String): String = when (id) {
        OVERWORLD -> "Overworld"
        NETHER -> "Nether"
        END -> "End"
        else -> id.removePrefix("minecraft:")
    }

    /** The id behind a name from [name], for reading a shared line back. */
    fun id(name: String): String = when (name) {
        "Overworld" -> OVERWORLD
        "Nether" -> NETHER
        "End" -> END
        else -> if (':' in name) name else "minecraft:$name"
    }

    private val ID = Regex("[a-z0-9_.-]{1,64}:[a-z0-9_.-]{1,128}")

    /**
     * Whether [id] is a dimension id that is safe everywhere this mod uses one, including in
     * MiniHUD's file names: Minecraft's own characters, without the `/` its ids also allow, and
     * never `..`.
     */
    fun isId(id: String): Boolean = ID.matches(id) && ".." !in id

    /** The dimension you are standing in, which is the only one MiniHUD holds shapes for. */
    fun ofPlayer(): String? =
        Minecraft.getInstance().player?.level()?.dimension()?.identifier()?.toString()

    /** The dimension Xaero's world map is showing, which is not always the one you are in. */
    fun ofMap(): String? = guard.run("ask Xaero's World Map which dimension it shows", null) {
        WorldMapSession.getCurrentSession()?.mapProcessor?.mapWorld?.currentDimension?.dimId?.identifier()?.toString()
    }

    /** Asked every tick, map open or not, so a changed Xaero must not take the game down here. */
    private val guard = Guard("no shapes are shown on the world map")
}
