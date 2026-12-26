package com.skystormer.skysmapshapes

import com.skystormer.skysmapshapes.xaero.XaeroWorld
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel

/**
 * What the map mod says of the worlds of the server you are on: its id for each dimension's world,
 * whether it has settled on the one you are in, and whether the player picks it by hand.
 */
class WorldReading(val ids: Map<String, String>, val settled: Boolean, val byHand: Boolean)

/**
 * Which world of a server you are in, dimension by dimension, as the map mod tells them apart
 * ([XaeroWorld]). One address can front several worlds, a lobby and a survival world, say, whose
 * dimensions have the same names. Each shape is saved with its world ([Shape.world]) and shown only
 * on that world's map, so the shapes always go with the map they are drawn on.
 *
 * The main world is null: the first one you were in, in each dimension, since worlds were told
 * apart ([mains], kept in the shapes file). Everything saved before is taken to be in it, so an
 * update never takes a shape off your map, whatever id the map mod has for your only world.
 *
 * MiniHUD's own shapes are kept by address alone, by MiniHUD, so they show in every world of it.
 */
object Worlds {

    /** Ticks to wait for the map mod to settle, before going by the last world known. */
    private const val NO_MAP_TICKS = 200
    private const val UNSETTLED_TICKS = 600

    /** The world of each dimension that is not the main one. Replaced whole: read from any thread. */
    @Volatile
    var ids: Map<String, String> = emptyMap()
        private set(value) {
            if (value == field) return
            field = value
            ShapeStore.worldSwitched()
        }

    /** Whether the world you are in is known. */
    @Volatile
    var settled = false
        private set

    /** The map mod's id of each dimension's main world; null while the shapes file is not read yet. */
    @Volatile
    var mains: Map<String, String>? = null
        private set

    /** The map mod's id for each dimension, main or not. */
    private var read: Map<String, String> = emptyMap()

    /** Whether the map mod says so of the world you are in right now, and it is not only the last one known. */
    private var sure = false

    /** Ticks the map mod has not been [sure]. */
    private var unsure = 0

    /** Whether it can still be another world than [ids] says, as the map mod has not chosen yet, and may be about to. */
    private var pending = true
    private var byHand = false

    private var level: ClientLevel? = null
    private var waited = 0
    private val guard = Guard("shapes go by the server's address alone")

    /** The shapes file has been read: [mains] is what it says. */
    fun open(mains: Map<String, String>) {
        this.mains = mains
    }

    /** [dimension]'s world, null for the main one. */
    fun of(dimension: String): String? = ids[dimension]

    /** Whether it is certain which of the server's worlds [dimension]'s map is of: only then is a shape moved to it. */
    fun known(dimension: String): Boolean = sure && !read[dimension].isNullOrEmpty() && mains.orEmpty().containsKey(dimension)

    /** Every dimension that is [known]. */
    fun allKnown(): Set<String> = read.keys.filterTo(HashSet(), ::known)

    /**
     * Why a new shape in [dimension] cannot be saved yet, for the player; null when it can. Saved
     * before it is known which world this is, it would go to the main one, and be gone from this one's
     * map a moment later. Not for ever: a map mod that never says is not waited for, unless it waits for the player.
     */
    fun whyNotYet(dimension: String): String? = when {
        pending && byHand -> "Pick this world's map on Xaero's world map first."
        pending -> "Xaero's map is still finding which world this is. Try again in a moment."
        // In another world than the main one, and which one this dimension's map is of is not known.
        ids.isNotEmpty() && read[dimension].isNullOrEmpty() && mains.orEmpty().containsKey(dimension) ->
            "Go to the ${Dimensions.name(dimension)} first: Xaero's map does not know which world's it is."
        else -> null
    }

    /** Each tick, before the shapes are looked at. */
    fun tick(minecraft: Minecraft) {
        val now = minecraft.level ?: return
        if (now !== level) {
            level = now
            settled = false
            sure = false
            waited = 0
            unsure = 0
            pending = true
        }
        // A world on this computer has a file of its own.
        if (minecraft.hasSingleplayerServer()) {
            settled = true
            pending = false
            return
        }
        take(guard.run("ask Xaero's World Map which world this is", null) { XaeroWorld.read(now) }, now.dimension().identifier().toString())
    }

    /** [tick] apart from the game: takes in [reading] for the dimension you are in, [here]. */
    fun take(reading: WorldReading?, here: String) {
        // What is saved comes first: it says which world is the main one.
        val known = mains ?: return
        sure = reading?.settled == true
        byHand = reading?.byHand == true
        unsure = if (sure) 0 else unsure + 1
        pending = !sure && (byHand || unsure < patience(reading))
        if (reading != null && (reading.settled || settled)) {
            read = read + reading.ids
            val id = read[here]
            if (reading.settled && id != null && here !in known) {
                mains = known + (here to id)
                ShapeStore.mainsChanged()
            }
            ids = others(read, mains.orEmpty())
        }
        if (!settled) settled = reading?.settled == true || waitedEnough(reading)
    }

    private fun waitedEnough(reading: WorldReading?): Boolean {
        waited++
        if (reading?.byHand == true) {
            if (waited == NO_MAP_TICKS) Say.tell("Pick this world's map on Xaero's world map: your shapes are kept with it")
            return false
        }
        if (waited < patience(reading)) return false
        Log.warn("Xaero's World Map has not settled on a world; shapes go by the last one known")
        return true
    }

    private fun patience(reading: WorldReading?) = if (reading == null) NO_MAP_TICKS else UNSETTLED_TICKS

    /** On leaving, and on joining again without having left. */
    fun leave() {
        ids = emptyMap()
        read = emptyMap()
        mains = null
        settled = false
        sure = false
        level = null
        waited = 0
        unsure = 0
        pending = true
        byHand = false
    }

    /** Of the worlds [read], those that are not their dimension's main one. A dimension with none known to be, or that the map mod has no world for yet, is in it. */
    fun others(read: Map<String, String>, mains: Map<String, String>): Map<String, String> =
        read.filter { (dimension, id) -> id.isNotEmpty() && mains[dimension].let { it != null && it != id } }
}
