package com.skystormer.skysmapshapes

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.name

/**
 * The shapes for the server or single-player world you are in: one file per server in
 * `config/skysmapshapes/`, named after its address ([WorldFiles]), holding every dimension's
 * shapes. Loaded on joining, saved on every change.
 */
object ShapeStore {

    private val GSON = GsonBuilder().setPrettyPrinting().create()

    /** The file for the world you are in, or null when not in one. */
    private var file: Path? = null

    /** Which server or world, for the shapes list's title. */
    var worldName: String? = null
        private set

    /** What the world's file is named after ([WorldFiles]): the server's address, as MiniHUD names its files too. Null when not in a world. */
    var worldKey: String? = null
        private set

    /** Read by the render thread every frame, so replaced whole rather than changed in place. */
    @Volatile
    var all: List<Shape> = emptyList()
        private set(value) { field = value; version++ }

    /**
     * Goes up whenever the shapes or the hidden and shown notes are replaced, so lists made from
     * them can be kept until it changes.
     */
    @Volatile
    var version = 0
        private set

    /** Ids of MiniHUD shapes hidden on the map, whether or not they are on in MiniHUD. */
    @Volatile
    var hiddenMiniHud: Set<String> = emptySet()
        private set(value) { field = value; version++ }

    /** Ids of MiniHUD shapes shown on the map although they are switched off in MiniHUD. */
    @Volatile
    var shownMiniHud: Set<String> = emptySet()
        private set(value) { field = value; version++ }

    /**
     * What Hide all hid, so Show all brings back only those: each shape's id, with "map" when it
     * was hidden on the map and "minihud" when it was switched off in MiniHUD (or both).
     */
    var hiddenByHideAll: Map<String, Set<String>> = emptyMap()
        private set

    /**
     * What each shape does to MiniHUD's light levels, by id, for shapes not left at
     * [LightLevels.Role.SHOW]. Read on the render thread, so replaced whole.
     */
    @Volatile
    private var lightRoles: Map<String, LightLevels.Role> = emptyMap()

    /** The ids of shapes whose spawnable floors [SpawnProofing] covers. Read on the render thread, so replaced whole. */
    @Volatile
    private var spawnProofIds: Set<String> = emptySet()

    val isOpen: Boolean get() = file != null

    /**
     * Shapes in the file this version could not read (a kind from a newer version, a hand edit
     * gone wrong): written back exactly as they were on every save, so none is ever lost.
     */
    private var unread: List<JsonElement> = emptyList()

    /**
     * Shapes moved into MiniHUD that it has not written to its own file yet, which it only does as
     * you leave the dimension: kept in this file, and not drawn, so a crash before then loses nothing.
     */
    private var moved: List<Moved> = emptyList()

    /**
     * [shape], moved into MiniHUD, where it is [mark]: its id there alone is any shape of that size
     * in that place. [before] this world was joined, or since: only one from before can have been
     * lost, as one moved since is still in MiniHUD's memory.
     */
    class Moved(val shape: Shape, val mark: MiniHudMark, val before: Boolean = false)

    /**
     * Set when the file is there but could not be read, nor copied aside: it is never written over
     * this session, so shapes that are only out of reach for now are not lost for good.
     */
    var locked = false
        private set

    /** Whether moving all the shapes to another world of this server has been offered: once is enough ([offerMove]). */
    private var moveOffered = false

    /** What that offer was of, for the click on it. */
    internal var offer: Offer? = null
        private set

    /** The offer to move [shapes] (their ids) from the main world to the one in [to], by dimension. [code] is in the click, which so is good for no other offer. */
    class Offer(val code: String, val to: Map<String, String>, val shapes: Set<String>)

    /** Whether the player has been told again, at the first change they made, that nothing is saved. */
    private var toldLocked = false

    /** Set when the last save failed: [tick] tries again. */
    private var unsaved = false
    private val retry = Every(RETRY_EVERY)

    /** What could not be saved of worlds left since, by file: [tick] goes on trying, and going back into one takes it from here ([takeLeft]). */
    private val left = LinkedHashMap<Path, String>()
    private val retryLeft = Every(RETRY_EVERY)

    /** Raised on each [open] and [close], so a file read for a world since left is let go of. */
    @Volatile
    private var opened = 0

    fun open(minecraft: Minecraft) {
        val world = worldOf(minecraft)
        if (world == null) {
            Log.warn("Joined a world with no server address or single-player folder; shapes are off")
            return close()
        }
        val (name, key) = world
        val folder = FabricLoader.getInstance().configDir.resolve("skysmapshapes")
        val path = folder.resolve("$key.json")
        val takeOver = takingOver(minecraft, folder)
        fun read() = WorldFiles.read(path, takeOver)
        val run = ++opened
        takeLeft(path)?.let { return openLeft(path, name, it) }
        val there = Files.exists(path)
        val reading = read()
        if (reading !is JsonFiles.Reading.Held) return openWith(path, name, reading)
        // Held by another program for a moment: read once it is let go, without the game waiting for it.
        // Until then there is no world open here, so nothing can be added that the file would then replace.
        Log.warn("Could not read {} yet, trying again for a while: {}", path, reading.why.toString())
        Thread({
            val later = JsonFiles.readPatiently(path, read = ::read, heldBefore = reading.takeIf { there }) { run == opened }
            minecraft.execute { if (run == opened) openWith(path, name, later) }
        }, "Sky's Map Shapes open").apply { isDaemon = true }.start()
    }

    /** Opens the shapes file at [path] for the world called [name], here and now: outside the game, for a test. */
    internal fun openAt(path: Path, name: String) {
        close()
        takeLeft(path)?.let { return openLeft(path, name, it) }
        openWith(path, name, JsonFiles.read(path))
    }

    /** What is still not saved of the world at [path], left before; null when its file has everything. */
    private fun takeLeft(path: Path): String? {
        saveLeft()
        return left.remove(path)
    }

    /** Opens a world with what could not be saved of it ([text]), which is newer than its file, and goes on trying to save it. */
    private fun openLeft(path: Path, name: String, text: String) {
        openWith(path, name, JsonFiles.Reading.Read(JsonParser.parseString(text).asJsonObject))
        unsaved = true
        retry.restart()
    }

    /** Tries again to save what could not be of worlds left since. */
    private fun saveLeft() {
        left.entries.removeIf { (path, text) ->
            try {
                SafeFiles.writeString(path, text, tries = 1)
                Log.info("Saved the shapes of a world left before: {}", path.fileName)
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    /** The game is closing: the last chance to save, so a file another program holds for a moment is waited for a little. */
    fun stop() {
        close()
        for (i in 1..STOP_TRIES) {
            saveLeft()
            if (left.isEmpty()) return
            if (i < STOP_TRIES) Thread.sleep(STOP_WAIT)
        }
        Log.warn("Could not save the shapes of {}; what changed there since the last save is lost", left.keys.joinToString { it.fileName.toString() })
    }

    /** Takes in the file at [path], as [reading] found it. */
    private fun openWith(path: Path, name: String, reading: JsonFiles.Reading) {
        worldName = name
        worldKey = path.fileName.toString().removeSuffix(".json")
        locked = false
        toldLocked = false
        unsaved = false
        val contents = when (reading) {
            JsonFiles.Reading.Missing -> Contents()
            is JsonFiles.Reading.Read -> parse(reading.json)
            is JsonFiles.Reading.Damaged -> {
                Log.error("Could not read $path", reading.why)
                Contents(whole = false)
            }
            is JsonFiles.Reading.Held -> {
                Log.error("Could not read $path", reading.why)
                null
            }
        }
        // What cannot be read is copied aside first: the next save writes only what was.
        val copy = if (contents != null && !contents.whole) SafeFiles.keepAside(path) else null
        if (contents == null || (!contents.whole && copy == null)) {
            // Before anything can save: what is held now is nothing, and must never be written over it.
            locked = true
            sayLocked()
        } else if (copy != null) {
            Say.tell("Sky's Map Shapes could not read all of what it saved for $name. The file is kept as ${copy.fileName}; see the log.")
        }
        take(contents ?: Contents())
        Worlds.open(contents?.mains.orEmpty())
        file = path
        Log.info("Loaded {} shape(s) for {} from {}", all.size, name, path)
    }

    private fun take(contents: Contents) {
        unread = contents.unread
        moved = contents.moved
        hiddenMiniHud = contents.hiddenMiniHud
        shownMiniHud = contents.shownMiniHud
        hiddenByHideAll = contents.hiddenByHideAll
        lightRoles = contents.lightRoles
        spawnProofIds = contents.spawnProofIds
        moveOffered = contents.moveOffered
        offer = contents.offer
        all = contents.shapes
    }

    private fun sayLocked() {
        Say.tell("Sky's Map Shapes could not read your saved shapes for $worldName, so nothing you change here is saved, " +
            "and the file is left as it is. Leave and join again to try again; the log says more.")
    }

    /**
     * Drops notes about MiniHUD shapes in [dimensions] that are no longer there: not among [known].
     * A shape's id says where and how big it is, so one changed while this mod was not looking has a
     * new one and leaves the old note behind; without this they would pile up in the file forever.
     * Only for dimensions whose shapes are known for certain: a file that could not be read says
     * nothing about what is gone. Those on a shape still on its way there ([moved]) stay as well.
     */
    fun pruneHidden(known: Set<String>, dimensions: Set<String>) {
        val beginnings = dimensions.map { "$MINIHUD_ID$it:" }
        val coming = moved.mapTo(HashSet()) { it.mark.id }
        fun keep(id: String) = id in known || id in coming || beginnings.none(id::startsWith)
        val hidden = hiddenMiniHud.filterTo(HashSet(), ::keep)
        val shown = shownMiniHud.filterTo(HashSet(), ::keep)
        // Hide all's notes on this mod's own shapes are pruned as those shapes are deleted.
        val remembered = hiddenByHideAll.filterKeys(::keep)
        val roles = lightRoles.filterKeys(::keep)
        val proofed = spawnProofIds.filterTo(HashSet(), ::keep)
        if (hidden.size != hiddenMiniHud.size || shown.size != shownMiniHud.size || remembered.size != hiddenByHideAll.size ||
            roles.size != lightRoles.size || proofed.size != spawnProofIds.size
        ) {
            hiddenMiniHud = hidden
            shownMiniHud = shown
            hiddenByHideAll = remembered
            lightRoles = roles
            spawnProofIds = proofed
            save()
        }
    }

    /**
     * Gives the notes on shapes [changed] in MiniHUD, each from the id it had, to the id it has now; all from the notes
     * as they were before any of them, as one may have become what another was. [unchanged]: the ids of the shapes there that are as they were, which keep theirs.
     */
    fun followNotes(changed: List<Pair<String, String>>, unchanged: Set<String>) {
        if (changed.isEmpty()) return
        val moving = changed.flatMapTo(HashSet()) { (from, to) -> listOf(from, to) } - unchanged
        fun followed(ids: Set<String>): Set<String> = ids - moving + changed.filter { it.first in ids }.map { it.second }
        fun <V> followed(notes: Map<String, V>): Map<String, V> =
            notes - moving + changed.mapNotNull { (from, to) -> notes[from]?.let { to to it } }
        val before = listOf(hiddenMiniHud, shownMiniHud, hiddenByHideAll, lightRoles, spawnProofIds)
        hiddenMiniHud = followed(hiddenMiniHud)
        shownMiniHud = followed(shownMiniHud)
        hiddenByHideAll = followed(hiddenByHideAll)
        lightRoles = followed(lightRoles)
        spawnProofIds = followed(spawnProofIds)
        if (before == listOf(hiddenMiniHud, shownMiniHud, hiddenByHideAll, lightRoles, spawnProofIds)) return
        save()
        SpawnProofing.refresh()
    }

    /** Gives the notes on [from], one of this mod's shapes moved into MiniHUD or back, to [to]. With [keep], [from] has them still, as another just like it is there. */
    private fun carry(from: String, to: String, keep: Boolean): Boolean {
        var any = false
        fun carried(ids: Set<String>): Set<String> {
            if (from !in ids) return ids
            any = true
            return if (keep) ids + to else ids - from + to
        }
        fun <V> carried(notes: Map<String, V>): Map<String, V> {
            val note = notes[from] ?: return notes
            any = true
            return (if (keep) notes else notes - from) + (to to note)
        }
        hiddenMiniHud = carried(hiddenMiniHud)
        shownMiniHud = carried(shownMiniHud)
        hiddenByHideAll = carried(hiddenByHideAll)
        lightRoles = carried(lightRoles)
        spawnProofIds = carried(spawnProofIds)
        return any
    }

    /** Shapes in MiniHUD have been [changed] there, each from what it was to what it is now: those moved there are followed, each once. */
    fun followMoved(changed: List<Pair<MiniHudMark, MiniHudMark>>) {
        val now = moved.toMutableList()
        val done = HashSet<Int>()
        for ((from, to) in changed) {
            val index = moved.indices.firstOrNull { it !in done && moved[it].mark.fits(from) } ?: continue
            done += index
            now[index] = Moved(moved[index].shape, to, moved[index].before)
        }
        if (done.isEmpty()) return
        moved = now
        save()
    }

    /**
     * [shape] is MiniHUD's now, as [mark], with its notes. While MiniHUD [holds] it in memory
     * only, a copy stays in the file ([moved]).
     */
    fun movedIntoMiniHud(shape: Shape, mark: MiniHudMark, holds: Boolean) {
        val visible = byId(shape.id)?.visible ?: shape.visible
        carry(shape.id, mark.id, keep = false)
        if (!visible) noteOnMap(mark.id, visible = false, enabledInMiniHud = true)
        if (holds) moved = moved + Moved(shape.copy(visible = visible), mark)
        all = all.filter { it.id != shape.id }
        save()
    }

    /** Whether MiniHUD still has to write one of the shapes moved there to its file. */
    val hasMoved: Boolean get() = moved.isNotEmpty()

    /** Whether one of them is from [before][Moved.before] this world was joined, and MiniHUD's file still has to say whether it got there. */
    val hasMovedBefore: Boolean get() = moved.any { it.before }

    /** These [shapes] of MiniHUD's are in its files now, or were deleted there: no copy of them is needed. */
    fun dropMoved(shapes: Set<MiniHudMark>) {
        val left = moved.filter { one -> shapes.none(one.mark::fits) }
        if (left.size == moved.size) return
        moved = left
        save()
    }

    /**
     * With every shape in MiniHUD's files [known], other than those of the dimensions
     * that could not be read ([unknown]): a shape moved into MiniHUD before this world was joined that
     * never reached its file, as when the game crashed, is put back on this mod's map. Answers those put back.
     */
    fun settleMoved(known: Set<MiniHudMark>, unknown: Set<String>): List<Shape> {
        val (there, missing) = moved.filter { it.before }.partition { one -> known.any(one.mark::fits) }
        val lost = missing.filter { it.shape.dimension !in unknown }
        if (there.isEmpty() && lost.isEmpty()) return emptyList()
        // Another in the same place, of the same size, has the same notes.
        for (one in lost) carry(one.mark.id, one.shape.id, keep = known.any { it.id == one.mark.id })
        // Whether it is on the map is in the shape itself, for this mod's own.
        val ids = lost.mapTo(HashSet()) { it.shape.id }
        hiddenMiniHud = hiddenMiniHud - ids
        shownMiniHud = shownMiniHud - ids
        moved = moved - there.toSet() - lost.toSet()
        val back = lost.map { it.shape }.filter { byId(it.id) == null }
        all = all + back
        save()
        return back
    }

    /** Another world of the server is shown now ([Worlds]): what was made from the shapes is made again. */
    fun worldSwitched() {
        version++
    }

    /** A dimension's main world is known now, to be saved with the shapes: with none, there is nothing it would keep apart. */
    fun mainsChanged() {
        if (all.isNotEmpty() || unread.isNotEmpty()) save()
    }

    /** Called every client tick: tries again to save what could not be. */
    fun tick() {
        if (unsaved && retry.due()) save()
        if (left.isNotEmpty() && retryLeft.due()) saveLeft()
    }

    fun close() {
        opened++
        if (unsaved) save()
        val path = file
        if (unsaved && path != null) {
            left[path] = text()
            retryLeft.restart()
        }
        file = null
        worldName = null
        worldKey = null
        locked = false
        unsaved = false
        take(Contents())
        Worlds.leave()
    }

    /** Whether the shape with [id] is spawn-proofed. */
    fun spawnProof(id: String): Boolean = id in spawnProofIds

    fun setSpawnProof(id: String, on: Boolean) {
        spawnProofIds = if (on) spawnProofIds + id else spawnProofIds - id
        save()
        SpawnProofing.refresh()
    }

    /** What the shape with [id] does to MiniHUD's light levels. */
    fun lightRole(id: String): LightLevels.Role = lightRoles[id] ?: LightLevels.Role.SHOW

    fun setLightRole(id: String, role: LightLevels.Role) {
        lightRoles = if (role == LightLevels.Role.SHOW) lightRoles - id else lightRoles + (id to role)
        save()
        LightLevels.refresh()
    }

    /**
     * Whether a MiniHUD shape is drawn on the map: as it was last shown or hidden here, or else
     * as it is in MiniHUD (shapes switched off there only drawn when the settings ask).
     */
    fun miniHudOnMap(id: String, enabledInMiniHud: Boolean): Boolean = when (id) {
        in hiddenMiniHud -> false
        in shownMiniHud -> true
        else -> enabledInMiniHud || Config.miniHudIncludeDisabled
    }

    /**
     * Shows or hides [shape] on the map only. One of MiniHUD's is left as it is in MiniHUD, so
     * it stays in (or out of) the world.
     */
    fun setVisible(shape: MapShape, visible: Boolean) {
        when (shape) {
            is Shape -> byId(shape.id)?.let { put(it.copy(visible = visible)) }
            is MiniHudShape -> {
                noteOnMap(shape.id, visible, shape.enabledInMiniHud)
                save()
            }
            else -> {}
        }
    }

    /** Remembers whether a MiniHUD shape is on the map, noting only what differs from MiniHUD. */
    private fun noteOnMap(id: String, visible: Boolean, enabledInMiniHud: Boolean) {
        hiddenMiniHud = hiddenMiniHud - id
        shownMiniHud = shownMiniHud - id
        if (visible == miniHudOnMap(id, enabledInMiniHud)) return
        if (visible) shownMiniHud = shownMiniHud + id else hiddenMiniHud = hiddenMiniHud + id
    }

    /**
     * Switches [shape] on or off in MiniHUD, so it comes into or goes from the world, leaving it
     * on the map or off it as it was. Says whether MiniHUD took the change.
     */
    fun setInMiniHud(shape: MiniHudShape, on: Boolean): Boolean {
        val onMap = shape.visible
        // Switching on a shape MiniHUD cannot draw would crash the game, however it was made. Asked of
        // MiniHUD's own sizes: its outline says nothing of how tall it is.
        if (on) shape.whyTooBig()?.let { why ->
            Log.info("Left {} off in MiniHUD: {}", shape.name, why)
            MapMenus.say(why.substringBefore(" It stays") + " It stays off in MiniHUD.")
            return false
        }
        if (!MiniHudShapes.setEnabled(shape, on)) return false
        noteOnMap(shape.id, onMap, on)
        save()
        return true
    }

    /** Takes a deleted MiniHUD shape's notes away with it. */
    fun forgetMiniHud(id: String) {
        hiddenMiniHud = hiddenMiniHud - id
        shownMiniHud = shownMiniHud - id
        hiddenByHideAll = hiddenByHideAll - id
        lightRoles = lightRoles - id
        spawnProofIds = spawnProofIds - id
        save()
    }

    /**
     * Hides every one of [shapes] that is showing, and remembers which, so [showAll] brings back
     * only those. With [inMiniHudToo], MiniHUD's shapes are switched off in MiniHUD as well.
     */
    fun hideAll(shapes: List<MapShape>, inMiniHudToo: Boolean) = batch {
        val remembered = hiddenByHideAll.toMutableMap()
        for (shape in shapes) {
            val did = HashSet<String>()
            var switched: MapShape? = null
            if (shape is MiniHudShape && inMiniHudToo && shape.enabledInMiniHud && shape.changeable &&
                setInMiniHud(shape, false)) {
                did += IN_MINIHUD
                switched = shape.withEnabled(false)
            }
            // Switching it off in MiniHUD gave it a new state; MiniHUD is not read again until the end.
            val now = switched ?: latest(shape)
            if (now.visible) {
                setVisible(now, false)
                did += ON_MAP
            }
            if (did.isNotEmpty()) remembered[shape.id] = remembered[shape.id].orEmpty() + did
        }
        hiddenByHideAll = remembered
        save()
    }

    /**
     * Brings back what [hideAll] hid among [shapes], and only that. When it hid none of them,
     * shows every one of them on the map instead (and in MiniHUD with [inMiniHudToo]).
     * Says how many it brought back.
     */
    fun showAll(shapes: List<MapShape>, inMiniHudToo: Boolean): Int = batch {
        val remembered = shapes.filter { it.id in hiddenByHideAll }
        if (remembered.isEmpty()) {
            for (shape in shapes) {
                var switched: MapShape? = null
                if (shape is MiniHudShape && inMiniHudToo && !shape.enabledInMiniHud && shape.changeable &&
                    setInMiniHud(shape, true)) switched = shape.withEnabled(true)
                val now = switched ?: latest(shape)
                if (!now.visible) setVisible(now, true)
            }
            return@batch shapes.size
        }
        for (shape in remembered) {
            val did = hiddenByHideAll[shape.id].orEmpty()
            var switched: MapShape? = null
            if (shape is MiniHudShape && IN_MINIHUD in did && setInMiniHud(shape, true)) switched = shape.withEnabled(true)
            val now = switched ?: latest(shape)
            if (ON_MAP in did) setVisible(now, true)
        }
        hiddenByHideAll = hiddenByHideAll - remembered.map { it.id }.toSet()
        save()
        remembered.size
    }

    /** [shape] as last read: one of MiniHUD's gets a new state each time it is switched on or off there. */
    private fun latest(shape: MapShape): MapShape =
        if (shape is MiniHudShape) MiniHudShapes.all.firstOrNull { it.id == shape.id } ?: shape else shape

    /** How many of [shapes] Hide all hid and Show all would bring back. */
    fun hiddenByHideAll(shapes: List<MapShape>): Int = shapes.count { it.id in hiddenByHideAll }

    /** The shapes in [dimension] of the world you are in, in no particular order; [MapShapes.visibleIn] gives the drawing order. */
    fun inDimension(dimension: String): List<Shape> {
        val world = Worlds.of(dimension)
        return all.filter { it.dimension == dimension && it.world == world }
    }

    /** Whether [shape] is in the world of the server you are in: always, for one of MiniHUD's, which does not tell them apart. */
    fun inThisWorld(shape: MapShape): Boolean = shape !is Shape || shape.world == Worlds.of(shape.dimension)

    /** Whether [shape] is in another world of the server and can be moved to the one you are in: that one has to be known. */
    fun canMoveHere(shape: MapShape): Boolean = shape is Shape && !inThisWorld(shape) && Worlds.known(shape.dimension)

    /** Moves those of [shapes] that can be to the world you are in, at the places they have. Answers how many. */
    fun moveHere(shapes: List<Shape>): Int {
        val ids = shapes.filter(::canMoveHere).mapTo(HashSet()) { it.id }
        val count = all.count { it.id in ids }
        if (count == 0) return 0
        all = all.map { if (it.id in ids) it.copy(world = Worlds.of(it.dimension)) else it }
        save()
        return count
    }

    /**
     * The shapes [offerMove] offers to move: every one that can be, when they are all of one other world
     * and this one has none of its own. With shapes in both, moving them all would mix the two for
     * good, so then there are none, and each is moved from the Shapes list.
     */
    private fun allElsewhere(): List<Shape> {
        val shapes = all.filter { Worlds.known(it.dimension) }
        val apart = shapes.none(::inThisWorld) && shapes.groupBy { it.dimension }.values.all { of -> of.distinctBy { it.world }.size == 1 }
        return if (apart) shapes else emptyList()
    }

    /**
     * The click on [offerMove]'s line, with that offer's [code]: moves the shapes it was of to the world
     * it was made in, or in the world they came from takes them back, and says so. In any other
     * world, or for another server's offer, nothing moves.
     */
    fun moveAllHere(code: String): Int {
        val offer = offer?.takeIf { it.code == code }
        val places = offer?.to.orEmpty().filterKeys(Worlds::known)
        val meant = places.all { (dimension, world) -> Worlds.of(dimension) == world } || places.keys.all { Worlds.of(it) == null }
        val count = if (offer == null || !meant) 0 else moveHere(all.filter {
            it.id in offer.shapes && it.dimension in places && (it.world == null || it.world == places[it.dimension])
        })
        Say.tell(when {
            count > 0 -> "Moved $count shape${if (count == 1) "" else "s"} to this world. The same click in the world they came from takes them back."
            offer != null && places.isEmpty() -> "Xaero's map does not know yet which world this is. Try again in a moment."
            offer == null || !meant -> "That offer was for another world, so nothing was moved. $MOVE_ONE"
            else -> "There is nothing left to move to this world. $MOVE_ONE"
        })
        return count
    }

    private const val MOVE_ONE = "Single shapes can be moved from the Shapes list, under All dimensions."

    /**
     * Called every client tick: the first time you are in a second world of this server while every
     * shape is in the main one, offers to move them here. The main world is only the first you were
     * in since worlds were told apart, which may have been a lobby. Never moves anything by itself.
     * Answers whether it offered.
     */
    fun offerMove(): Boolean {
        if (moveOffered || locked || all.isEmpty() || Worlds.ids.isEmpty()) return false
        if (all.any { it.world != null }) return false
        val shapes = allElsewhere().ifEmpty { return false }
        val to = HashMap<String, String>()
        for (dimension in shapes.map { it.dimension }.distinct()) to[dimension] = Worlds.of(dimension) ?: return false
        val made = Offer(UUID.randomUUID().toString().take(8), to, shapes.mapTo(HashSet()) { it.id })
        offer = made
        moveOffered = true
        save()
        Say.offer("Your shapes on this server are kept with the world you were in first.", "[Move them all to this world]",
            "/${ShapeShare.COMMAND} $MOVE ${made.code}", "Nothing moves unless you click. The same click there takes them back.")
        return true
    }

    /** The subcommand of `/skysmapshapes` that runs [moveAllHere]. */
    const val MOVE = "move-here"

    fun byId(id: String): Shape? = all.firstOrNull { it.id == id }

    /** Adds [shape], or replaces the one with its id. */
    fun put(shape: Shape) {
        val index = all.indexOfFirst { it.id == shape.id }
        all = if (index < 0) all + shape else all.toMutableList().also { it[index] = shape }
        save()
    }

    fun remove(id: String) {
        all = all.filter { it.id != id }
        hiddenByHideAll = hiddenByHideAll - id
        lightRoles = lightRoles - id
        spawnProofIds = spawnProofIds - id
        save()
    }

    /**
     * A display name and a file name for the world: the server address as typed in the server
     * list, or the single-player world's name, its file named after its folder.
     */
    private fun worldOf(minecraft: Minecraft): Pair<String, String>? {
        minecraft.currentServer?.ip?.let { address ->
            val name = address.trim().lowercase()
            return name to WorldFiles.ofServer(name)
        }
        val server = minecraft.singleplayerServer ?: return null
        return server.worldData.levelName to WorldFiles.ofSave(saveFolder(server).name)
    }

    private fun saveFolder(server: MinecraftServer): Path = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()

    /**
     * Single player's files were named after the world's name in the list, which two can share: see
     * [WorldFiles.takeOver]. The game is asked here and now; what this answers does the work, on any thread.
     */
    private fun takingOver(minecraft: Minecraft, folder: Path): () -> Unit {
        val server = minecraft.singleplayerServer
        if (server == null || minecraft.currentServer != null) return {}
        val save = saveFolder(server)
        val name = server.worldData.levelName
        return {
            val saves = Files.list(save.parent).use { all -> all.filter(Files::isDirectory).map { it.name }.toList() }
            WorldFiles.takeOver(folder, save.name, name, saves)
        }
    }

    private const val MINIHUD_ID = "minihud:"
    private const val ON_MAP = "map"
    private const val IN_MINIHUD = "minihud"

    /** Ticks between tries to save what could not be: five seconds. */
    private const val RETRY_EVERY = 100

    /** Tries as the game closes ([stop]), and the milliseconds between them. */
    private const val STOP_TRIES = 5
    private const val STOP_WAIT = 200L

    /** What a shapes file holds: the shapes, and the notes kept beside them. */
    class Contents(
        val shapes: List<Shape> = emptyList(),
        /** Entries that could not be read, as they were. */
        val unread: List<JsonElement> = emptyList(),
        val moved: List<Moved> = emptyList(),
        val hiddenMiniHud: Set<String> = emptySet(),
        val shownMiniHud: Set<String> = emptySet(),
        val hiddenByHideAll: Map<String, Set<String>> = emptyMap(),
        val lightRoles: Map<String, LightLevels.Role> = emptyMap(),
        val spawnProofIds: Set<String> = emptySet(),
        /** Which of the server's worlds is the main one, by dimension ([Worlds.mains]). */
        val mains: Map<String, String> = emptyMap(),
        /** Whether moving them all to another world has been offered ([offerMove]). */
        val moveOffered: Boolean = false,
        val offer: Offer? = null,
        /** False when something in the file could be neither read nor kept as it was. */
        val whole: Boolean = true,
    )

    /**
     * The contents of a shapes file. A shape that cannot be read, or that no world could hold, is
     * kept as it was ([Contents.unread]); each note is read on its own, so one that is damaged
     * does not take the rest with it.
     */
    fun parse(json: JsonObject): Contents {
        var whole = true
        fun <T> note(name: String, none: T, read: (JsonElement) -> T): T {
            val element = json.get(name)?.takeUnless { it.isJsonNull } ?: return none
            return try {
                read(element)
            } catch (e: Exception) {
                Log.warn("Could not read \"{}\" in the shapes file: {}", name, e.toString())
                whole = false
                none
            }
        }
        fun shape(element: JsonElement) =
            fromJson(element.asJsonObject).also { require(it.isValid()) { "a size, place or dimension no shape can have" } }
        val unread = ArrayList<JsonElement>()
        val shapes = note("shapes", emptyList()) { list ->
            list.asJsonArray.mapNotNull { element ->
                try {
                    shape(element)
                } catch (e: Exception) {
                    Log.warn("Keeping a shape that could not be read, as it was: {}", e.toString())
                    unread += element
                    null
                }
            }
        }
        fun ids(element: JsonElement) = element.asJsonArray.map { it.asString }.toSet()
        return Contents(
            shapes = shapes,
            unread = unread,
            moved = note("movedIntoMiniHud", emptyList()) { list ->
                list.asJsonArray.map { it.asJsonObject }.map {
                    Moved(shape(it.get("shape")), MiniHudMark(it.get("as").asString, it.get("label")?.asString, it.get("colour")?.asInt), before = true)
                }
            },
            hiddenMiniHud = note("hiddenMiniHud", emptySet(), ::ids),
            shownMiniHud = note("shownMiniHud", emptySet(), ::ids),
            hiddenByHideAll = note("hiddenByHideAll", emptyMap()) { it.asJsonObject.entrySet().associate { (id, did) -> id to ids(did) } },
            lightRoles = note("lightLevels", emptyMap()) {
                it.asJsonObject.entrySet().mapNotNull { (id, role) -> LightLevels.Role.fromSaved(role.asString)?.let { id to it } }.toMap()
            },
            spawnProofIds = note("spawnProof", emptySet(), ::ids),
            mains = note("main_worlds", emptyMap()) { it.asJsonObject.entrySet().associate { (dimension, id) -> dimension to id.asString } },
            moveOffered = note("moveOffered", false) { it.asBoolean },
            offer = note("moveOffer", null) { it.asJsonObject.let { o ->
                Offer(o.get("code").asString, o.getAsJsonObject("to").entrySet().associate { (dimension, id) -> dimension to id.asString }, ids(o.get("shapes")))
            } },
            whole = whole,
        )
    }

    /** Above 0 while [batch] runs: saving waits until it ends. */
    private var batching = 0
    private var savePending = false

    /**
     * Runs [block], in which any number of shapes can be changed, saving the file once and
     * reading MiniHUD once at the end rather than after every shape.
     */
    internal fun <T> batch(block: () -> T): T {
        batching++
        try {
            return MiniHudShapes.batch(block)
        } finally {
            batching--
            if (batching == 0 && savePending) {
                savePending = false
                save()
            }
        }
    }

    private fun save() {
        if (batching > 0) {
            savePending = true
            return
        }
        val path = file ?: return
        if (locked) {
            if (!toldLocked) {
                toldLocked = true
                sayLocked()
            }
            return
        }
        try {
            // One that failed is tried again every few seconds: the game does not wait for it each time.
            if (unsaved) SafeFiles.writeString(path, text(), tries = 1) else SafeFiles.writeString(path, text())
            if (unsaved) Say.tell("Your shapes are saved again.")
            unsaved = false
        } catch (e: Exception) {
            // Said once, not on every try.
            if (unsaved) return
            unsaved = true
            retry.restart()
            Log.error("Could not save $path", e)
            Say.tell("Your shapes could not be saved: ${e.javaClass.simpleName}. Trying again every few seconds; the log says more.")
        }
    }

    /** The file's text, as everything is now. */
    private fun text() = write(Contents(all, unread, moved, hiddenMiniHud, shownMiniHud, hiddenByHideAll, lightRoles, spawnProofIds, Worlds.mains.orEmpty(), moveOffered, offer))

    /** A shapes file's text, with the shapes that could not be read put back unchanged. */
    fun write(contents: Contents): String {
        val json = JsonObject()
        json.addProperty("version", 1)
        if (contents.mains.isNotEmpty()) json.add("main_worlds", JsonObject().also { o -> contents.mains.toSortedMap().forEach(o::addProperty) })
        if (contents.moveOffered) json.addProperty("moveOffered", true)
        contents.offer?.let { offer ->
            json.add("moveOffer", JsonObject().apply {
                addProperty("code", offer.code)
                add("to", JsonObject().also { o -> offer.to.toSortedMap().forEach(o::addProperty) })
                add("shapes", JsonArray().also { a -> offer.shapes.sorted().forEach(a::add) })
            })
        }
        json.add("shapes", JsonArray().also { a ->
            contents.shapes.forEach { a.add(toJson(it)) }
            contents.unread.forEach(a::add)
        })
        if (contents.moved.isNotEmpty()) json.add("movedIntoMiniHud", JsonArray().also { a ->
            contents.moved.forEach { one -> 
                a.add(JsonObject().apply {
                    add("shape", toJson(one.shape))
                    addProperty("as", one.mark.id)
                    one.mark.label?.let { addProperty("label", it) }
                    one.mark.colour?.let { addProperty("colour", it) }
                })
            }
        })
        fun ids(name: String, ids: Set<String>) {
            if (ids.isNotEmpty()) json.add(name, JsonArray().also { a -> ids.sorted().forEach(a::add) })
        }
        ids("hiddenMiniHud", contents.hiddenMiniHud)
        ids("shownMiniHud", contents.shownMiniHud)
        if (contents.hiddenByHideAll.isNotEmpty()) json.add("hiddenByHideAll", JsonObject().also { o ->
            contents.hiddenByHideAll.toSortedMap().forEach { (id, did) -> o.add(id, JsonArray().also { a -> did.sorted().forEach(a::add) }) }
        })
        if (contents.lightRoles.isNotEmpty()) json.add("lightLevels", JsonObject().also { o ->
            contents.lightRoles.toSortedMap().forEach { (id, role) -> o.addProperty(id, role.saved) }
        })
        ids("spawnProof", contents.spawnProofIds)
        return GSON.toJson(json)
    }

    private fun toJson(shape: Shape) = JsonObject().apply {
        addProperty("id", shape.id)
        addProperty("label", shape.label)
        addProperty("dimension", shape.dimension)
        shape.world?.let { addProperty("world", it) }
        addProperty("type", shape.type.name.lowercase())
        addProperty("x", shape.x)
        addProperty("z", shape.z)
        shape.y?.let { addProperty("y", it) }
        when (shape.type.sized) {
            Shape.Sized.RADIUS -> addProperty("radius", shape.radius)
            Shape.Sized.WIDTH_LENGTH -> {
                addProperty("width", shape.width)
                addProperty("length", shape.length)
                if (shape.type == Shape.Type.RECTANGLE) addProperty("anchor", shape.anchor.name.lowercase())
            }
        }
        addProperty("colour", Colours.format(shape.colour))
        addProperty("fill", shape.fill)
        addProperty("visible", shape.visible)
        addProperty("lineWidth", shape.lineWidth)
    }

    private fun fromJson(json: JsonObject) = Shape(
        id = json.get("id")?.asString ?: UUID.randomUUID().toString(),
        label = json.get("label")?.asString ?: "",
        dimension = json.get("dimension").asString,
        world = json.get("world")?.takeIf { !it.isJsonNull }?.asString,
        type = Shape.Type.valueOf(json.get("type").asString.uppercase()),
        x = json.get("x").asInt,
        z = json.get("z").asInt,
        y = json.get("y")?.takeIf { !it.isJsonNull }?.asInt,
        radius = json.get("radius")?.asDouble ?: 0.0,
        width = json.get("width")?.asDouble ?: 0.0,
        length = json.get("length")?.asDouble ?: 0.0,
        anchor = json.get("anchor")?.asString?.let { Shape.Anchor.valueOf(it.uppercase()) } ?: Shape.Anchor.CENTRE,
        colour = Colours.parse(json.get("colour")?.asString) ?: Colours.RED.argb,
        fill = json.get("fill")?.asBoolean ?: false,
        visible = json.get("visible")?.asBoolean ?: true,
        lineWidth = (json.get("lineWidth")?.takeIf { !it.isJsonNull }?.asFloat ?: Config.DEFAULT_LINE_WIDTH)
            .coerceIn(Config.MIN_LINE_WIDTH, Config.MAX_LINE_WIDTH),
    )
}
