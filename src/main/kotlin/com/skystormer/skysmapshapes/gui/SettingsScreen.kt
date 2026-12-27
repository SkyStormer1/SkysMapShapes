package com.skystormer.skysmapshapes.gui

import com.skystormer.skysmapshapes.VersionCompat
import com.skystormer.skysmapshapes.Colours
import com.skystormer.skysmapshapes.Config
import com.skystormer.skysmapshapes.MiniHudShapes
import com.skystormer.skysmapshapes.Shape
import com.skystormer.skysmapshapes.SpawnProofSetup
import com.skystormer.skysmapshapes.SpawnProofing
import me.shedaniel.clothconfig2.api.AbstractConfigListEntry
import me.shedaniel.clothconfig2.api.Requirement
import me.shedaniel.clothconfig2.gui.entries.BooleanListEntry
import me.shedaniel.clothconfig2.gui.entries.IntegerSliderEntry
import me.shedaniel.clothconfig2.gui.entries.SelectionListEntry
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.lang.ref.WeakReference
import kotlin.reflect.KMutableProperty0

/**
 * The settings screen: what is in `config/skysmapshapes.json`, built with Cloth Config. **Shapes**:
 * where shapes show, and how thick and how shaded they are. **Presets**: the circles offered when
 * adding a shape, by default vanilla's despawn distances, which any server may change. **Light
 * levels**, only with MiniHUD: which floors MiniHUD marks, and how spawn proofing covers them.
 * **Experimental**: settings still being tried out, off unless you turn them on.
 *
 * A change waits for **Save**, and a box with something wrong in it turns red and holds Save back
 * until it is fixed. The buttons act at once, and the screens they open come back to this one with
 * its changes kept. Opened from the Shapes panel's "Set" switch, or Mod Menu's cog.
 */
object SettingsScreen {

    fun create(parent: Screen?): Screen = Builder(parent).build().also { shown = WeakReference(it) }

    /** The screen made last, to tell it from other mods' Cloth Config screens. */
    private var shown = WeakReference<Screen>(null)

    /** Whether this mod's settings screen is the one up. */
    @JvmStatic
    fun isShown(): Boolean = Minecraft.getInstance().gui.screen().let { it != null && it === shown.get() }

    /** A typed preset radius, when it is one a preset may have; null otherwise. */
    internal fun presetRadius(text: String): Double? = text.trim().toDoubleOrNull()?.takeIf { Config.validPreset("", it) }

    /** What is wrong with a preset called [name] with [radius] typed, or null when it will do. One with neither is not used. */
    internal fun wrongPreset(name: String, radius: String): String? = when {
        name.isBlank() && radius.isBlank() -> null
        name.trim().length > Config.MAX_PRESET_NAME -> "A name of at most ${Config.MAX_PRESET_NAME} letters"
        name.isBlank() -> "Give it a name, or empty the radius"
        radius.isBlank() -> "Give it a radius, or empty the name"
        presetRadius(radius) == null -> "The radius is a number up to ${Shape.number(Shape.MAX_TYPED_SIZE)}"
        else -> null
    }

    private class Builder(parent: Screen?) : SettingsEntries(parent, "Sky's Map Shapes") {

        private lateinit var screen: Screen

        fun build(): Screen {
            shapesTab()
            presetsTab()
            if (MiniHudShapes.installed || SpawnProofing.installed) lightTab()
            experimentalTab()
            config.setSavingRunnable { save() }
            screen = config.build()
            return screen
        }

        // ---- Rows whose default is the setting's own ----

        private fun toggle(name: String, tip: String, setting: KMutableProperty0<Boolean>, needs: Requirement? = null): BooleanListEntry =
            toggle(name, tip, setting, Config.default(setting), needs)

        private fun percent(
            name: String, tip: String, setting: KMutableProperty0<Float>, min: Float, max: Float, needs: Requirement? = null, text: (Int) -> String = { "$it%" },
        ): IntegerSliderEntry = percent(name, tip, setting, min, max, Config.default(setting), needs, text)

        private fun slider(
            name: String, tip: String, setting: KMutableProperty0<Int>, min: Int, max: Int, needs: Requirement? = null,
            wrong: ((Int) -> String?)? = null, text: (Int) -> String,
        ): IntegerSliderEntry = slider(name, tip, setting.get(), min, max, Config.default(setting), needs, wrong, text) { setting.set(it) }

        /** One of the named colours, each written in its own colour; one set by hand in the file is a choice too. */
        private fun colour(name: String, tip: String, shown: Int, default: Int, needs: Requirement? = null, save: (Int) -> Unit): SelectionListEntry<Int> =
            entries.startSelector(Component.literal(name), (Colours.entries.map { it.argb } + shown).distinct().toTypedArray(), shown)
                .setDefaultValue(default)
                .setNameProvider { Component.literal(Colours.name(it)).withStyle { style -> style.withColor(it and 0xFFFFFF) } }
                .finish(shown, tip, needs, save = save)

        // ---- Shapes ----

        private fun shapesTab() = tab("Shapes") {
            val mod = +toggle("Mod on", "Off turns the whole mod off: no shapes drawn, no right-click options, no Shapes panel on the map. Your shapes are kept.",
                Config::enabled)
            +toggle("Shapes panel", "The Shapes panel on the world map: every shape in the dimension shown, to hide, show or right-click. " +
                "Drag it by its name to move it, or under another panel to dock it there.", Config::showPanel, on(mod))
            +button("All your shapes", "Shapes list…", "Show, hide, find, edit or delete them.") { minecraft.gui.setScreen(ShapeListScreen(screen)) }
            +group("Where shapes show") {
                +toggle("On the world map", "Draw shapes on Xaero's World Map.", Config::showOnWorldMap, on(mod))
                +toggle("On the minimap", "Draw shapes on Xaero's Minimap too.", Config::showOnMinimap, on(mod))
                +toggle("Labels", "Show each shape's label on the world map. Right-click a label to edit or delete its shape.", Config::showLabels, on(mod))
            }
            +group("How shapes look") {
                +percent("Thickness", "Makes every shape's outline thicker or thinner at once, on top of each shape's own thickness " +
                    "(set in its Edit screen). 100% draws them as set.", Config::thicknessScale, Config.MIN_SCALE, Config.MAX_SCALE)
                +percent("Fill", "How strongly the inside of a filled shape is shaded.", Config::fillOpacity, 0f, 1f)
            }
            if (MiniHudShapes.installed) +group("MiniHUD's shapes") {
                val miniHud = +toggle("Show on the map", "Show MiniHUD's shapes on the map as outlines, even with MiniHUD's own shape renderer off. " +
                    "Delete one in MiniHUD and it goes from the map too.", Config::showMiniHud, on(mod))
                +toggle("Also ones off in MiniHUD", "Also draw MiniHUD shapes that are switched off in MiniHUD. They are always in the shapes list, " +
                    "so they can be switched back on.", Config::miniHudIncludeDisabled, on(miniHud))
                +toggle("Hide all: in MiniHUD too", "On: Hide all and Show all in the Shapes list switch MiniHUD's shapes off and on in MiniHUD too, " +
                    "so they go from the world as well. Off: they only hide them on the map. One shape at a time, you choose each time.", Config::hideInMiniHud)
            }
        }

        // ---- Presets ----

        private class PresetDraft(var name: String, var radius: String, var colour: Int)

        private var presetsChanged = false
        private val presets = List(Config.MAX_PRESETS) { slot(Config.presets, it) }

        /** Preset [i] of [from] as typed; an empty one when there are not that many. */
        private fun slot(from: List<Config.Preset>, i: Int): PresetDraft =
            from.getOrNull(i)?.let { PresetDraft(it.name, Shape.number(it.radius), it.colour) } ?: PresetDraft("", "", Colours.entries[i % Colours.entries.size].argb)

        private fun presetsTab() = tab("Presets") {
            +hint("Circles offered when adding a shape. A preset with no name and no radius is not used.")
            val rows = ArrayList<AbstractConfigListEntry<*>>()
            +button("All of them", "Vanilla presets", "Back to vanilla's despawn distances: instant despawn beyond 128 blocks, no despawning within 32. " +
                "Kept once you save.") { rows.forEach(::reset) }
            val vanilla = Config.defaultPresets()
            presets.forEachIndexed { i, preset ->
                val default = slot(vanilla, i)
                +group("Preset ${i + 1}", i < 2 || preset.name.isNotEmpty()) {
                    val name = +box("Name", "What the button for it says, and the label of a shape made with it.", preset.name, default.name) { preset.name = it; presetsChanged = true }
                    val radius = +box("Radius", "In blocks, up to ${Shape.number(Shape.MAX_TYPED_SIZE)}.", preset.radius, default.radius, { wrongPreset(name.value, it) }) {
                        preset.radius = it
                        presetsChanged = true
                    }
                    val colour = +colour("Colour", "The colour of a shape made with it.", preset.colour, default.colour) { preset.colour = it; presetsChanged = true }
                    rows += listOf(name, radius, colour)
                }
            }
        }

        /** Presses the Reset button of [row], its last one. */
        private fun reset(row: AbstractConfigListEntry<*>) {
            row.children().filterIsInstance<Button>().lastOrNull()?.onPress(VersionCompat.NO_KEY)
        }

        // ---- Light levels and spawn proofing ----

        private fun lightTab() = tab("Light levels") {
            if (MiniHudShapes.installed) {
                +toggle("Light levels only in shapes", "With MiniHUD's light level overlay on, only show light levels inside your shapes. " +
                    "Right-click a shape to choose how it counts: show (the default), none (dark inside, even within another shape) or ignore. " +
                    "MiniHUD shapes count while they are on in MiniHUD, at their real size and height; " +
                    "this mod's own count while shown on the map, at every height. Needs MiniHUD shapes on.", Config::lightInsideShapes)
                +toggle("Nether spawns by biome", "In the Nether, MiniHUD's light level overlay marks a floor when a mob of that biome can spawn on it. " +
                    "Magma counts where fire-immune mobs spawn (wastes, crimson forest, soul sand valley, basalt deltas); " +
                    "red nether wart blocks do not count in a crimson forest. " +
                    "The colours still follow light: only wither skeletons, skeletons and endermen need the dark.", Config::netherBiomeSpawns)
            }
            if (!SpawnProofing.installed) return@tab
            +group("Spawn proofing with Easy Place") {
                val proofing = +toggle("Spawn proofing", "With MiniHUD's light level overlay on, the floors it marks where mobs could spawn get a Litematica block " +
                    "(a bottom slab, say) for Easy Place to put down. Only inside shapes you right-click and set to spawn proofing, " +
                    "unless Everywhere is on. In the Overworld and the End a lit floor is left alone; in the Nether light does not stop " +
                    "spawns, so every marked floor counts. MiniHUD's light level hotkey switches it on and off with the overlay.", Config::spawnProofing)
                val needs = on(proofing)
                +toggle("Everywhere", "On: every floor the overlay marks counts, not only those inside spawn-proofed shapes.", Config::spawnProofEverywhere, needs)
                +slider("Distance", "How far from you, in blocks each way, spawn proofing puts blocks. At the top it goes as far as MiniHUD's light levels: " +
                    "MiniHUD's Light Level Range setting, 24 blocks unless you change it, at most 64. Turn it down if the game slows.",
                    Config::spawnProofRange, Config.MIN_SPAWN_PROOF_RANGE, Config.MAX_SPAWN_PROOF_RANGE, needs) {
                    if (it >= Config.MAX_SPAWN_PROOF_RANGE) "As far as MiniHUD" else "$it blocks"
                }
                +button("Accepted blocks", "Blocks…", "Which slabs, trapdoors, buttons, carpets, pressure plates and rails it may use. " +
                    "The one in your hand is used when it is accepted; Easy Placing a spot with any other block swaps in an accepted one you carry.",
                ) { minecraft.gui.setScreen(SpawnProofBlocksScreen(screen)) }
            }
            +group("How its spots look") {
                val overlay = "Spawn proofing's spots get this mod's overlay instead of Litematica's: "
                +toggle("Litematica blocks", "Litematica's see-through blocks on the spots. Off: only this mod's overlay marks them, and Easy Place still puts " +
                    "the blocks down. Only spawn proofing's spots: your other placements are left alone.", Config::spawnProofGhostBlocks)
                +toggle("Show through blocks", "Each patch of spots still to cover gets one outline, in the overlay colour, drawn through blocks, so you can see " +
                    "spots behind walls. Only spawn proofing's spots: Litematica's settings and your other placements are left alone.", Config::spawnProofRenderThrough)
                +colour("Overlay colour", overlay + "its colour, also used for the through-blocks outline. Your other Litematica placements keep Litematica's colours.",
                    Config.spawnProofColour, Config.default(Config::spawnProofColour)) { Config.spawnProofColour = it }
                +percent("Overlay opacity", overlay + "how solid it is. At off only Litematica's ghost blocks show where to place.",
                    Config::spawnProofOpacity, 0f, 1f) { if (it == 0) "Off" else "$it%" }
                +slider("Overlay height", overlay + "how tall it is, from a thin sheet on the floor up to a whole block.",
                    Config::spawnProofHeight, Config.MIN_SPAWN_PROOF_HEIGHT, Config.MAX_SPAWN_PROOF_HEIGHT) {
                    when (it) {
                        16 -> "1 block"
                        8 -> "Half a block"
                        else -> "$it/16 of a block"
                    }
                }
            }
            +group("What it needs", SpawnProofSetup.firstFailing() != null) {
                +hint("The fixes switch things on in MiniHUD and Litematica, at once and only when you press them.")
                SpawnProofSetup.Check.entries.forEach { +check(it) }
                val fixable = Cached { SpawnProofSetup.fixable() }
                +ButtonsEntry(Component.literal("Every fix above"), RowButton({ "Fix all" }, { "Switches on what spawn proofing needs in MiniHUD and Litematica." },
                    { fixable.get().isNotEmpty() }) { SpawnProofSetup.fixable().forEach { SpawnProofSetup.fix(it) } })
            }
        }

        /** One line of what spawn proofing needs: whether it is met (? when it cannot tell), why it matters, and its fix. */
        private fun check(check: SpawnProofSetup.Check): ButtonsEntry {
            val passes = Cached { SpawnProofSetup.passes(check) }
            val label = Cached {
                val (mark, colour) = when (passes.get()) {
                    true -> "✔" to PASS
                    false -> "✘" to FAIL
                    null -> "?" to UNKNOWN
                }
                Component.literal("$mark ").withStyle { it.withColor(colour) }.append(Component.literal(SpawnProofSetup.line(check)))
            }
            return ButtonsEntry({ label.get() }, listOf(RowButton(
                text = {
                    when (passes.get()) {
                        true -> "Fine"
                        false -> if (SpawnProofSetup.canFix(check)) "Fix" else "See here"
                        null -> "Cannot tell"
                    }
                },
                tip = {
                    check.why + when (passes.get()) {
                        true -> ""
                        false -> "\n\nNow: " + SpawnProofSetup.problem(check) + "." + (SpawnProofSetup.advice(check)?.let { " $it" } ?: "")
                        null -> "\n\nCannot tell with this version of MiniHUD or Litematica."
                    }
                },
                active = { passes.get() == false && SpawnProofSetup.canFix(check) },
            ) { SpawnProofSetup.fix(check) }))
        }

        // ---- Experimental ----

        private fun experimentalTab() = tab("Experimental") {
            +hint("Still being tried out: these may change or go in a later version.")
            +group("Beacons: what is drawn") {
                +toggle("Beams", "Draws a beam straight up from every beacon near you, lit or not.", Config::beaconBeams)
                val blocked = +toggle("Blocked", "Outlines in red every block in a beacon's way: the ones to break to light it. As in the game, only full solid " +
                    "blocks stop it: glass, leaves, slabs, stairs, anvils, chains, honey and bedrock let it through, but tinted glass does not.", Config::beaconOutlines)
                +toggle("Blocked: through walls", "On: the blocks in a beam's way are outlined through everything in front of them. Off: only where you can see them.",
                    Config::beaconThroughWalls, on(blocked))
                // On means the game draws its beams; off hides them, so only this mod's show.
                +toggle("Game beams", "The game's own beacon beams. Off hides them, so only the beams above show, or none at all.",
                    !Config.hideGameBeams, !Config.default(Config::hideGameBeams)) { Config.hideGameBeams = !it }
            }
            +group("Beacons: how far") {
                +slider("Distance", "How far out beacons are looked for, in chunks, as a circle around you. Never past the chunks the game has loaded (your render distance).",
                    Config::beaconDistance, Config.MIN_BEACON_DISTANCE, Config.MAX_BEACON_DISTANCE) { if (it == 1) "1 chunk" else "$it chunks" }
                +steps("Up to", "How many beacons get a beam at most, the nearest to you first. More costs more to draw.",
                    (Config.MIN_BEACON_LIMIT..Config.MAX_BEACON_LIMIT step BEACON_STEP).toList(), Config.beaconLimit, Config.default(Config::beaconLimit),
                    text = { "$it beacons" }) { Config.beaconLimit = it }
            }
            +group("Beacons: heights drawn") {
                val from = +slider("From Y", "The lowest height beams and the blocks in their way are drawn at. At 128, only what is above the Nether's roof shows.",
                    Config::beaconMinY, Config.LOWEST_Y, Config.HIGHEST_Y) { "Y $it" }
                +slider("To Y", "The highest height beams and the blocks in their way are drawn at.",
                    Config::beaconMaxY, Config.LOWEST_Y, Config.HIGHEST_Y, wrong = { if (it < from.value) "Not below From Y" else null }) { "Y $it" }
            }
        }

        // ---- Saving ----

        /** What spawn proofing places by, and whether Litematica draws it: looked at again only when changed. */
        private fun placing() = listOf(Config.spawnProofing, Config.spawnProofEverywhere, Config.spawnProofRange, Config.spawnProofRenderThrough, Config.spawnProofOpacity <= 0f)
        private val placingBefore = placing()
        private val ghostBefore = Config.spawnProofGhostBlocks

        /** **Save**, after each entry has put its value where it goes. */
        private fun save() {
            if (presetsChanged) Config.presets = presets.mapNotNull { draft ->
                val radius = presetRadius(draft.radius) ?: return@mapNotNull null
                if (draft.name.isBlank()) null else Config.Preset(draft.name.trim(), radius, draft.colour)
            }
            Config.save()
            if (placing() != placingBefore) SpawnProofing.refresh()
            if (Config.spawnProofGhostBlocks != ghostBefore) SpawnProofing.redrawLitematica()
        }
    }

    private const val BEACON_STEP = 50
    private const val PASS = 0x55FF55
    private const val FAIL = 0xFF5555
    private const val UNKNOWN = 0xAAAAAA
}
