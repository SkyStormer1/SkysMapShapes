package com.skystormer.skysmapshapes.gui

import com.skystormer.skysmapshapes.Colours
import com.skystormer.skysmapshapes.Config
import com.skystormer.skysmapshapes.Dimensions
import com.skystormer.skysmapshapes.MapMenus
import com.skystormer.skysmapshapes.MiniHudGeometry
import com.skystormer.skysmapshapes.MiniHudShapes
import com.skystormer.skysmapshapes.Shape
import com.skystormer.skysmapshapes.ShapeDraft
import com.skystormer.skysmapshapes.ShapeShare
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.CycleButton
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.MultiLineTextWidget
import net.minecraft.client.gui.components.StringWidget
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import xaero.map.mods.SupportMods
import kotlin.math.floor

/**
 * Adding or editing one shape: its label, kind, colour, where it is (typed, from a waypoint or
 * from where you stand) and its size in blocks. Presets fill in a circle's radius and colour in
 * one click.
 */
class ShapeEditScreen private constructor(
    private val parent: Screen?,
    /** The shape being edited, or null for a new one. */
    private val existing: Shape?,
    private val dimension: String,
    x: Int,
    z: Int,
    label: String,
    /** A shape to copy the settings of into a new one, as a shared shape does. */
    template: Shape? = null,
    /** How a shared shape was made in MiniHUD, when it was: its kind and the height it sat at. */
    private val sharedMiniHudType: String? = null,
    private val sharedY: Int? = null,
    /** The shared MiniHUD shape's own sizes, for making the same one again ([MiniHudGeometry.forMiniHud]). */
    private val sharedSizes: com.google.gson.JsonObject? = null,
    /** Whether it came with sizes that make another shape than the one shown, which were dropped. */
    private val sizesDropped: Boolean = false,
) : Screen(Component.literal(if (existing == null) "Add a shape" else "Edit shape")) {

    /** Where the fields start from: the shape being edited, or one being copied. */
    private val from: Shape? = existing ?: template

    // What is being edited, kept across rebuildWidgets (which changing the kind of shape causes).
    private var label = label
    private var type = from?.type ?: Shape.Type.CIRCLE
    private var colour = from?.colour ?: Config.presets.firstOrNull()?.colour ?: Colours.RED.argb
    private var fill = from?.fill ?: false
    private var anchor = from?.anchor ?: Shape.Anchor.CENTRE
    private var lineWidth: Float = from?.lineWidth ?: Config.DEFAULT_LINE_WIDTH

    /**
     * How many blocks MiniHUD would draw for a shared MiniHUD shape whose own sizes make it much
     * bigger than the outline shown; null for any other. Those sizes are never shown in the line or
     * on the map, so such a shape does not start out going into MiniHUD.
     */
    private val inflatedBlocks: Double? = template?.takeIf { existing == null && sharedMiniHudType != null && sharedSizes != null }?.let { shown ->
        val real = MiniHudGeometry.forMiniHud(shown, sharedY ?: 0, sharedMiniHudType, null, sharedSizes)
            ?.let(MiniHudGeometry::blocksOf) ?: return@let null
        val outline = MiniHudGeometry.forMiniHud(shown, sharedY ?: 0, sharedMiniHudType, null, null)?.let(MiniHudGeometry::blocksOf)
        real.takeIf { outline == null || it > outline * BIGGER_THAN_OUTLINE }
    }

    /** A new shape can be made in MiniHUD instead, when MiniHUD is installed. */
    private var inMiniHud = sharedMiniHudType != null && inflatedBlocks == null && Config.showMiniHud && MiniHudShapes.canReach(dimension)

    /** How a shape made in MiniHUD stands up in the world; kept to the kinds the shape has. */
    private var form: MiniHudGeometry.Form? = null

    /** The shape last warned about being big enough to slow the game, so a second Save makes it. */
    private val draft = ShapeDraft()

    private var xText = x.toString()
    private var zText = z.toString()
    private var radiusText = from?.takeIf { it.type.sized == Shape.Sized.RADIUS }?.radius?.let(Shape::number)
        ?: Config.presets.firstOrNull()?.radius?.let(Shape::number) ?: "128"
    private var widthText = from?.takeIf { it.type.sized == Shape.Sized.WIDTH_LENGTH }?.width?.let(Shape::number) ?: "32"
    private var lengthText = from?.takeIf { it.type.sized == Shape.Sized.WIDTH_LENGTH }?.length?.let(Shape::number) ?: "32"
    private var message: Component = when {
        existing != null || template == null -> Component.empty()
        sizesDropped && MiniHudShapes.installed ->
            Component.literal("Its MiniHUD sizes were for another shape than the one shown, so they are left out.")
        inflatedBlocks != null && MiniHudShapes.installed ->
            Component.literal("Its MiniHUD sizes are larger than the shape shown: about ${MiniHudGeometry.aboutBlocks(inflatedBlocks)} blocks of it.")
        else -> sharedMessage(template)
    }

    /** What is said about a shared shape: where it is for, and how big it is in MiniHUD when it is going there. */
    private fun sharedMessage(shown: Shape): Component {
        val where = "Shared with you, for the ${Dimensions.name(shown.dimension)}. "
        if (sharedMiniHudType == null || !MiniHudShapes.installed) return Component.literal(where + "Add keeps it on your map.")
        if (!inMiniHud) return Component.literal(where + "It came from MiniHUD, so it can go in your world too.")
        val blocks = miniHudJson(shown)?.let(MiniHudGeometry::blocksOf)
            ?: return Component.literal(where + "It came from MiniHUD, so it goes in your world too.")
        return Component.literal(where + "In MiniHUD it is about ${MiniHudGeometry.aboutBlocks(blocks)} blocks.")
    }

    /**
     * What MiniHUD would be asked to make for [shape]: with the shared sizes while the outline is
     * still the one shared, as [save] makes it.
     */
    private fun miniHudJson(shape: Shape) = MiniHudGeometry.forMiniHud(
        shape, sharedY ?: MapMenus.miniHudY(shape), sharedMiniHudType, form,
        sharedSizes?.takeIf { from != null && sameOutline(shape, from) },
    )

    private lateinit var labelBox: EditBox
    private lateinit var xBox: EditBox
    private lateinit var zBox: EditBox
    private var radiusBox: EditBox? = null
    private var widthBox: EditBox? = null
    private var lengthBox: EditBox? = null
    private lateinit var messageWidget: MultiLineTextWidget

    /** How tall each row is, here ([rowHeight]). */
    private var row = 20

    override fun init() {
        row = rowHeight(height)
        val left = width / 2 - WIDTH / 2
        val third = (WIDTH - GAP * 2) / 3
        var y = maxOf(4, (height - 296) / 2)

        addRenderableWidget(StringWidget(left, y, WIDTH, font.lineHeight, title, font))
        y += font.lineHeight + GAP * 2

        label(left, y, LABEL, "Label")
        labelBox = field(left + LABEL, y, WIDTH - LABEL, label, "optional, e.g. AFK spot", 64)
        y += row + GAP

        addRenderableWidget(
            CycleButton.builder<Shape.Type>({ Component.literal(it.title) }, type)
                .withValues(Shape.Type.entries)
                .create(left, y, third, row, Component.literal("Shape")) { _, value -> keepEdits(); type = value; rebuildWidgets() }
        )
        addRenderableWidget(Widgets.colourButton(left + third + GAP, y, third, "Colour", colour, height = row) { colour = it })
        addRenderableWidget(
            CycleButton.onOffBuilder(fill)
                .create(left + (third + GAP) * 2, y, third, row, Component.literal("Fill")) { _, on -> fill = on }
                .also { it.setTooltip(Tooltip.create(Component.literal("Shade the inside as well as drawing the outline. How strongly is in the settings."))) }
        )
        y += row + GAP

        val positionName = if (type == Shape.Type.RECTANGLE && anchor == Shape.Anchor.CORNER) "Corner" else "Centre"
        val boxWidth = 60
        label(left, y, LABEL, "$positionName X")
        xBox = field(left + LABEL, y, boxWidth, xText, "X", 12)
        label(left + LABEL + boxWidth + 6, y, 12, "Z")
        zBox = field(left + LABEL + boxWidth + 18, y, boxWidth, zText, "Z", 12)
        val hereLeft = left + LABEL + boxWidth * 2 + 18 + GAP
        addRenderableWidget(
            Button.builder(Component.literal("Where I am")) { useMyPosition() }
                .bounds(hereLeft, y, left + WIDTH - hereLeft, row)
                .tooltip(Tooltip.create(Component.literal("Use the block you are standing on.")))
                .build()
        )
        y += row + GAP

        val waypoints = waypoints()
        if (waypoints.isNotEmpty()) {
            addRenderableWidget(
                CycleButton.builder<Int>({ i -> Component.literal(if (i < 0) "Pick a waypoint…" else waypoints[i].first) }, -1)
                    .withValues(listOf(-1) + waypoints.indices)
                    .displayOnlyValue()
                    .create(left, y, WIDTH, row, Component.literal("Waypoint")) { _, i -> if (i >= 0) useWaypoint(waypoints[i]) }
                    .also { it.setTooltip(Tooltip.create(Component.literal("Centre the shape on one of your waypoints on this map, including ones saved from BlueMap by Sky's Map Exposer."))) }
            )
            y += row + GAP
        }

        radiusBox = null
        widthBox = null
        lengthBox = null
        when (type.sized) {
            Shape.Sized.RADIUS -> {
                val (name, explanation) = when (type) {
                    Shape.Type.CIRCLE -> "Radius" to "Distance from the centre to the edge, in blocks."
                    Shape.Type.RHOMBUS -> "Centre to point" to "Distance from the centre to each of the four points (north, east, south, west), in blocks."
                    Shape.Type.OCTAGON -> "Centre to edge" to "Distance from the centre to each flat side, in blocks."
                    else -> "Centre to edge" to "Distance from the centre to each side, in blocks: a square twice this wide."
                }
                label(left, y, LABEL, name)
                radiusBox = field(left + LABEL, y, boxWidth, radiusText, "blocks", 10)
                    .also { it.setTooltip(Tooltip.create(Component.literal(explanation))) }
                label(left + LABEL + boxWidth + 6, y, 60, "blocks")
            }
            Shape.Sized.WIDTH_LENGTH -> {
                label(left, y, LABEL, "Width (X)")
                widthBox = field(left + LABEL, y, boxWidth, widthText, "blocks", 10)
                label(left + LABEL + boxWidth + 6, y, 60, "Length (Z)")
                lengthBox = field(left + LABEL + boxWidth + 66, y, boxWidth, lengthText, "blocks", 10)
                if (type == Shape.Type.RECTANGLE) {
                    y += row + GAP
                    addRenderableWidget(
                        CycleButton.builder<Shape.Anchor>({ Component.literal(it.title) }, anchor)
                            .withValues(Shape.Anchor.entries)
                            .create(left, y, WIDTH, row, Component.literal("X and Z are the")) { _, value -> keepEdits(); anchor = value; rebuildWidgets() }
                            .also { it.setTooltip(Tooltip.create(Component.literal("Centre: the rectangle is centred on X, Z. North-west corner: it starts at X, Z and goes east and south, for lining up with block or chunk edges."))) }
                    )
                }
            }
        }
        y += row + GAP

        addRenderableWidget(ConfigScreen.Slider(left, y, WIDTH, Thickness.toSlider(lineWidth), { "Thickness: ${Thickness.format(Thickness.of(it))}" },
            "How thick this shape's outline is drawn, whatever the zoom. The Thickness scale in the settings makes every shape thicker or thinner at once.", row) {
            lineWidth = Thickness.of(it)
        })
        y += row + GAP

        // Presets are for shaping a new one; editing an existing shape keeps the screen shorter.
        val presets = Config.presets
        if (existing == null && presets.isNotEmpty()) {
            val each = (WIDTH - GAP * (presets.size - 1)) / presets.size
            presets.forEachIndexed { i, preset ->
                addRenderableWidget(
                    Button.builder(Component.literal("${preset.name} ${Shape.number(preset.radius)}")) { usePreset(preset) }
                        .bounds(left + (each + GAP) * i, y, each, row)
                        .tooltip(Tooltip.create(Component.literal("A ${Colours.name(preset.colour).lowercase()} circle of radius ${Shape.number(preset.radius)}. Change presets in the settings.")))
                        .build()
                )
            }
            y += row + GAP
        }

        // Where a new shape goes: here, or MiniHUD, which draws it in the world too.
        if (existing == null && MiniHudShapes.installed && Config.showMiniHud) {
            val inThisDimension = Dimensions.ofPlayer() == dimension
            // Another dimension's shapes go into MiniHUD's file for it, which MiniHUD loads on arriving there.
            val reachable = MiniHudShapes.canReach(dimension)
            // A shared MiniHUD shape comes back as the kind it was, so only a shape of your own gets the choice.
            val choose = inMiniHud && reachable && sharedMiniHudType == null
            val whereWidth = if (choose) (WIDTH - GAP) / 2 else WIDTH
            addRenderableWidget(
                CycleButton.builder<Boolean>({ Component.literal(if (it) "Make it in MiniHUD" else "Make it in Sky's Map Shapes") }, inMiniHud)
                    .withValues(listOf(false, true))
                    .displayOnlyValue()
                    .create(left, y, whereWidth, row, Component.literal("Where")) { _, value ->
                        keepEdits()
                        inMiniHud = value
                        // A shared shape says how big it really is in MiniHUD whenever it is going there.
                        if (sharedMiniHudType != null) readShape {}?.let { message = sharedMessage(it) }
                        rebuildWidgets()
                    }
                    .also {
                        it.active = reachable
                        it.setTooltip(Tooltip.create(Component.literal(
                            when {
                                !reachable -> "MiniHUD's files for the ${Dimensions.name(dimension)} could not be found."
                                inThisDimension ->
                                    "MiniHUD: it becomes an ordinary MiniHUD shape, shown in the world as well as on the map, and edited in MiniHUD. " +
                                        "A flat shape needs a height, so it is put at ${if (sharedY != null) "height $sharedY" else "your feet"}. Change it afterwards in MiniHUD's editor."
                                else ->
                                    "MiniHUD: it becomes an ordinary MiniHUD shape, shown in the world as well as on the map. " +
                                        "You are not in the ${Dimensions.name(dimension)}, so it goes into MiniHUD's file for it, at height ${sharedY ?: MapMenus.SEA_LEVEL}, " +
                                        "and MiniHUD has it when you go there. Change it afterwards in MiniHUD's editor."
                            }
                        )))
                    }
            )
            if (choose) {
                val forms = MiniHudGeometry.forms(type)
                val current = form?.takeIf { it in forms } ?: forms.first()
                form = current
                fun tip(f: MiniHudGeometry.Form) = Tooltip.create(Component.literal(
                    "How it stands up in the world. " + MiniHudGeometry.formTip(f) +
                        if (forms.size == 1) "\nMiniHUD has only this for a ${type.title.lowercase()}." else ""
                ))
                addRenderableWidget(
                    CycleButton.builder<MiniHudGeometry.Form>({ Component.literal(MiniHudGeometry.formName(type, it)) }, current)
                        .withValues(forms)
                        .create(left + whereWidth + GAP, y, WIDTH - whereWidth - GAP, row, Component.literal("As")) { button, value ->
                            form = value
                            button.setTooltip(tip(value))
                        }
                        .also {
                            it.active = forms.size > 1
                            it.setTooltip(tip(current))
                        }
                )
            }
            y += row + GAP
        }

        messageWidget = MultiLineTextWidget(left, y + 2, message, font).setMaxWidth(WIDTH).setMaxRows(2)
        addRenderableWidget(messageWidget)
        y += font.lineHeight * 2 + GAP * 2

        // What can be done with a shape already kept: its own row, above the usual buttons.
        if (existing != null) {
            val toMiniHud = MiniHudShapes.installed && Config.showMiniHud
            val shareWidth = if (toMiniHud) (WIDTH - GAP) / 2 else WIDTH
            addRenderableWidget(
                Button.builder(Component.literal("Share in chat…")) { MapMenus.confirmShare(this, existing) }
                    .bounds(left, y, shareWidth, row)
                    .tooltip(Tooltip.create(Component.literal("Send this shape to everyone in chat. Anyone with this mod can click to add it to their own map.")))
                    .build()
            )
            if (toMiniHud) {
                // Greyed out when MiniHUD cannot take it, and the tooltip says why.
                val why = MapMenus.whyNotMoveToMiniHud(existing)
                addRenderableWidget(
                    // Back to the map or list, not here: the shape is gone from this mod once moved.
                    Button.builder(Component.literal("Move into MiniHUD…")) { MapMenus.confirmMoveToMiniHud(parent, existing) }
                        .bounds(left + shareWidth + GAP, y, WIDTH - shareWidth - GAP, row)
                        .tooltip(Tooltip.create(Component.literal(
                            "Turn this into a MiniHUD shape, shown in the world as well as on the map instead of here. " +
                                "It is put at ${if (Dimensions.ofPlayer() == existing.dimension) "your feet" else "height ${MapMenus.miniHudY(existing)}"}, " +
                                "and can be changed afterwards in MiniHUD's editor." +
                                if (why != null) "\n\n" + why else ""
                        )))
                        .build()
                        .also { it.active = why == null }
                )
            }
            y += row + GAP
        }

        // Keep, undo, and the one that throws it away, always in the same places.
        val keep = Button.builder(Component.literal(if (existing == null) "Add" else "Save")) { save() }
        val extra: Button.Builder? =
            if (existing != null) Button.builder(Component.literal("Delete…")) { MapMenus.confirmDelete(parent, existing) } else null
        if (extra == null) {
            val half = (WIDTH - GAP) / 2
            addRenderableWidget(keep.bounds(left, y, half, row).build())
            addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL) { onClose() }.bounds(left + half + GAP, y, WIDTH - half - GAP, row).build())
        } else {
            addRenderableWidget(keep.bounds(left, y, third, row).build())
            addRenderableWidget(extra.bounds(left + third + GAP, y, third, row).build())
            addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL) { onClose() }.bounds(left + (third + GAP) * 2, y, third, row).build())
        }
    }

    /** The waypoints on Xaero's world map for this dimension, as names and block positions. */
    private fun waypoints(): List<Triple<String, Int, Int>> = try {
        if (!SupportMods.minimap() || Dimensions.ofMap() != dimension) emptyList()
        else SupportMods.xaeroMinimap.waypointsSorted.orEmpty()
            .map { Triple(it.name, floor(it.renderX).toInt(), floor(it.renderZ).toInt()) }
    } catch (e: Throwable) {
        emptyList()
    }

    private fun useWaypoint(waypoint: Triple<String, Int, Int>) {
        xBox.value = waypoint.second.toString()
        zBox.value = waypoint.third.toString()
        if (labelBox.value.isBlank()) labelBox.value = waypoint.first
        show("Centred on ${waypoint.first}.")
    }

    private fun useMyPosition() {
        val player = minecraft.player ?: return
        if (Dimensions.ofPlayer() != dimension) return show("You are in another dimension from this map.")
        xBox.value = player.blockX.toString()
        zBox.value = player.blockZ.toString()
        show("Using where you stand: ${player.blockX}, ${player.blockZ}.")
    }

    private fun usePreset(preset: Config.Preset) {
        keepEdits()
        type = Shape.Type.CIRCLE
        radiusText = Shape.number(preset.radius)
        colour = preset.colour
        if (label.isBlank() || Config.presets.any { it.name == label }) label = preset.name
        message = Component.literal("${preset.name}: radius ${Shape.number(preset.radius)}.")
        rebuildWidgets()
    }

    /** Copies what is typed into the fields above, before the widgets are thrown away. */
    private fun keepEdits() {
        label = labelBox.value
        xText = xBox.value
        zText = zBox.value
        radiusBox?.let { radiusText = it.value }
        widthBox?.let { widthText = it.value }
        lengthBox?.let { lengthText = it.value }
    }

    private fun save() {
        keepEdits()
        val shape = (readShape(::show) ?: return).copy(y = existing?.y ?: sharedY)
        val miniHud = if (existing == null && inMiniHud) ShapeDraft.InMiniHud(
            sharedY ?: MapMenus.miniHudY(shape), form, sharedMiniHudType,
            // The shared sizes hold only while the outline is still the one shared.
            sharedSizes?.takeIf { from != null && sameOutline(shape, from) },
        ) else null
        draft.save(shape, existing, miniHud, "Save")?.let { return show(it) }
        if (miniHud != null) {
            MapMenus.say("Made ${shape.name} in MiniHUD" + (form?.let { " as a " + MiniHudGeometry.formName(type, it).lowercase() } ?: "") +
                if (Dimensions.ofPlayer() == dimension) "" else ", there when you next go to the ${Dimensions.name(dimension)}")
        }
        minecraft.gui.setScreen(parent)
    }

    /** The shape as typed into the fields, or null after telling [say] what is wrong with them. */
    private fun readShape(say: (String) -> Unit): Shape? {
        fun wrong(text: String): Shape? { say(text); return null }
        val x = xText.toIntOrNull() ?: return wrong("Type a whole number for X.")
        val z = zText.toIntOrNull() ?: return wrong("Type a whole number for Z.")
        return when (type.sized) {
            Shape.Sized.RADIUS -> {
                val radius = ShapeDraft.size(radiusText) ?: return wrong("Type a size in blocks, more than 0.")
                Shape(label = label.trim(), dimension = dimension, type = type, x = x, z = z, radius = radius, colour = colour, fill = fill, lineWidth = lineWidth)
            }
            Shape.Sized.WIDTH_LENGTH -> {
                val w = ShapeDraft.size(widthText) ?: return wrong("Type a width in blocks, more than 0.")
                val l = ShapeDraft.size(lengthText) ?: return wrong("Type a length in blocks, more than 0.")
                Shape(label = label.trim(), dimension = dimension, type = type, x = x, z = z, width = w, length = l, anchor = if (type == Shape.Type.RECTANGLE) anchor else Shape.Anchor.CENTRE, colour = colour, fill = fill, lineWidth = lineWidth)
            }
        }
    }

    private fun sameOutline(a: Shape, b: Shape) = a.type == b.type && a.x == b.x && a.z == b.z && a.radius == b.radius &&
        a.width == b.width && a.length == b.length && a.anchor == b.anchor

    private fun show(text: String) {
        message = Component.literal(text)
        messageWidget.setMessage(message)
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    private fun label(x: Int, y: Int, width: Int, text: String) {
        addRenderableWidget(StringWidget(x, y + (row - 8) / 2, width, font.lineHeight, Component.literal(text), font))
    }

    private fun field(x: Int, y: Int, width: Int, value: String, hint: String, maxLength: Int): EditBox =
        addRenderableWidget(Widgets.field(font, x, y, width, value, hint, maxLength, row))

    companion object {
        /** A shape someone shared in chat, to look at before it is kept. */
        fun forShared(parent: Screen?, shared: ShapeShare.Shared) = ShapeEditScreen(
            parent, null, shared.shape.dimension, shared.shape.x, shared.shape.z, shared.shape.label,
            shared.shape, shared.miniHudType, shared.y, ShapeShare.honestSizes(shared),
            sizesDropped = shared.miniHudSizes != null && ShapeShare.honestSizes(shared) == null,
        )

        fun forNew(parent: Screen?, dimension: String, x: Int, z: Int, label: String, y: Int? = null) =
            ShapeEditScreen(parent, null, dimension, x, z, label, sharedY = y)

        fun forExisting(parent: Screen?, shape: Shape) =
            ShapeEditScreen(parent, shape, shape.dimension, shape.x, shape.z, shape.label)

        private const val WIDTH = 300
        private const val GAP = 2

        /** The most rows there are: a new or shared rectangle's, with waypoints, presets and MiniHUD, its buttons included. */
        private const val MOST_ROWS = 10

        /** What the title and the two lines of message take, with the gaps around them and the edges. */
        private const val REST = 47

        /**
         * How tall each row is on a screen [height] high: 20 as in vanilla, less where the longest
         * form would not fit, as at 240 high (a 1440p window at the biggest GUI scale), where Add
         * and Cancel were below the bottom edge.
         */
        internal fun rowHeight(height: Int): Int = ((height - REST) / MOST_ROWS - GAP).coerceIn(12, 20)

        /** Where the longest form ends, from the top of a screen [height] high. */
        internal fun longest(height: Int): Int = (rowHeight(height) + GAP) * MOST_ROWS + REST
        private const val LABEL = 72

        /** How many times its outline's size a shared MiniHUD shape may be before it starts out of MiniHUD. */
        private const val BIGGER_THAN_OUTLINE = 1.5
    }
}
