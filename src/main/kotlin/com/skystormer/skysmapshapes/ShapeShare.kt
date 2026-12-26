package com.skystormer.skysmapshapes

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.skystormer.skysmapshapes.gui.ShapeEditScreen
import java.util.Base64
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent

/**
 * Sharing a shape in chat, the way Xaero shares a waypoint and Sky's Structure Map shares a
 * structure: one plain line anyone can read, such as
 * `Map shape AFK spot: circle r128 at 250 -96 (Nether) · orange · filled`. Players without this
 * mod see just that; anyone with it sees an [Add to my map] button beside it, which opens the shape
 * for them to look at before keeping it. The coded form only lives in that button's command and
 * never goes into chat. (1.2.0 and earlier put a coded string on the end of the line instead; those
 * lines are no longer read, since their code skipped the checks a readable line goes through.)
 *
 * Everything in a shared line comes from someone else, so it is checked before it is used: sizes
 * no bigger than the add screens take, only MiniHUD kinds and sizes this mod knows how to make
 * ([MiniHudGeometry.checkedSizes]), and private shares only to names a player can really have.
 *
 * The line carries the shape's own dimension, so it always lands on the right map: a Nether shape
 * shared while the other player is in the Overworld is added to their Nether map, at the Nether
 * coordinates it had here. Nothing is scaled and nothing is added without the other player
 * clicking. A MiniHUD shape also carries MiniHUD's own kind of shape, the height it sits at and
 * its own sizes, so someone with MiniHUD gets exactly the same shape in their world.
 */
object ShapeShare {

    /** Where a shared line starts. */
    private const val START = "Map shape "

    /** Between the readable parts of a shared line. */
    private const val SEP = " · "

    private val encoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder: Base64.Decoder = Base64.getUrlDecoder()

    /**
     * A shared shape: the outline for the map, and what MiniHUD needs to make it in the world: its
     * kind, the height it sits at, and its own sizes ([MiniHudGeometry.sizes]), without which a
     * cylinder came out 256 high, a box from the bottom of the world to the top, a pyramid a box.
     */
    class Shared(val shape: Shape, val miniHudType: String?, val y: Int?, val miniHudSizes: JsonObject? = null)

    /** The outline as one of our own shapes; null for one that cannot be shared, such as a line. */
    fun asShape(shape: MapShape): Shape? = when (shape) {
        is Shape -> shape
        is MiniHudShape -> shape.asOwnShape()
        else -> null
    }

    /** What [shape] is shared as: its outline, and MiniHUD's kind and height when it came from there. */
    fun sharedOf(shape: MapShape): Shared? {
        val own = asShape(shape) ?: return null
        return if (shape is MiniHudShape) Shared(own, shape.typeId, shape.centreY, shape.sizes) else Shared(own, null, own.y)
    }

    /**
     * The chat line for [shape]: every word of it readable. Empty for one that cannot be shared.
     * Without MiniHUD's sizes when they would make it longer than there is [room] for ([fitsWhole]).
     */
    fun message(shape: MapShape, room: Int = MAX_CHAT): String {
        val shared = sharedOf(shape) ?: return ""
        return line(shared).takeIf { it.length <= room } ?: line(Shared(shared.shape, shared.miniHudType, shared.y))
    }

    /** Whether [shape]'s line has all there is to say of it in [room] letters: without MiniHUD's sizes it is made with standard ones. */
    internal fun fitsWhole(shape: MapShape, room: Int): Boolean =
        sharedOf(shape)?.let { it.miniHudSizes == null || line(it).length <= room } ?: true

    /** The letters left for the line in a private message to [player]: the command and their name go before it. */
    internal fun roomFor(player: String): Int = MAX_COMMAND - "${Config.privateShareCommand} $player ".length

    /** [shared]'s own MiniHUD sizes, when they make the shape shown ([MiniHudGeometry.sameOutline]); null otherwise. */
    fun honestSizes(shared: Shared): JsonObject? =
        shared.miniHudSizes?.takeIf { shared.miniHudType != null && MiniHudGeometry.sameOutline(shared.shape, shared.miniHudType, it) }

    private fun line(shared: Shared): String {
        val shape = shared.shape
        val size = when (shape.type.sized) {
            Shape.Sized.RADIUS -> "r${Shape.number(shape.radius)}"
            Shape.Sized.WIDTH_LENGTH -> "${Shape.number(shape.width)}x${Shape.number(shape.length)}" +
                if (shape.type == Shape.Type.RECTANGLE && shape.anchor == Shape.Anchor.CORNER) " from corner" else ""
        }
        val text = StringBuilder()
        text.append(START).append(shape.name).append(": ")
            .append(shape.type.title.lowercase()).append(' ').append(size)
            .append(" at ").append(shape.x).append(' ').append(shape.z)
            .append(" (").append(Dimensions.name(shape.dimension)).append(')')
        text.append(SEP).append(Colours.of(shape.colour)?.title?.lowercase() ?: Colours.format(shape.colour))
        if (shape.fill) text.append(SEP).append("filled")
        if (shape.lineWidth != Config.DEFAULT_LINE_WIDTH) text.append(SEP).append(Shape.number(shape.lineWidth.toDouble())).append("px")
        if (shared.miniHudType != null) {
            text.append(SEP).append("MiniHUD ").append(shared.miniHudType)
            shared.y?.let { text.append(" y ").append(it) }
            shared.miniHudSizes?.let { text.append(' ').append(MiniHudGeometry.sizesText(it)) }
        } else if (shared.y != null) {
            text.append(SEP).append("y ").append(shared.y)
        }
        return text.toString()
    }

    /** The words for each kind of shape, as [line] writes them. */
    private val KINDS: Map<String, Shape.Type> = Shape.Type.entries.associateBy { it.title.lowercase() }

    private const val CORNER = " from corner"
    private const val AT = " at "

    /**
     * A shared shape in a readable line of chat, and the part of the line to show beside its
     * button, or null when the line holds none.
     *
     * Read piece by piece rather than with one big pattern: chat carries anything anyone types,
     * and a pattern loose enough to find a shape inside a sentence is also one that can take a
     * very long time over a line that has none.
     */
    fun readLine(text: String): Pair<String, Shared>? {
        if (text.length > MAX_LINE) return null
        val start = text.indexOf(START)
        if (start < 0) return null
        val said = text.substring(start + START.length).trimEnd()

        // "<name>: <kind> ...": the kind is one of ours, and a name may hold anything, so the
        // last place a kind follows a colon is where the shape begins.
        var at = -1
        var type: Shape.Type? = null
        for ((word, kind) in KINDS) {
            val found = said.lastIndexOf(": $word ")
            if (found > at) {
                at = found
                type = kind
            }
        }
        val kind = type ?: return null
        val name = said.substring(0, at).trim()
        var rest = said.substring(at + 2 + kind.title.length + 1)

        // Everything after the first "·" describes the shape rather than places it.
        val extrasAt = rest.indexOf(SEP)
        val extras = if (extrasAt < 0) "" else rest.substring(extrasAt)
        if (extrasAt >= 0) rest = rest.substring(0, extrasAt)

        // "<size>[ from corner] at <x> <z> (<Dimension>)"
        val atAt = rest.lastIndexOf(AT)
        if (atAt < 0 || !rest.endsWith(")")) return null
        val where = rest.substring(atAt + AT.length)
        val openBracket = where.lastIndexOf(" (")
        if (openBracket < 0) return null
        val coordinates = where.substring(0, openBracket).split(' ')
        if (coordinates.size != 2) return null
        val x = coordinates[0].toIntOrNull() ?: return null
        val z = coordinates[1].toIntOrNull() ?: return null
        val dimension = Dimensions.id(where.substring(openBracket + 2, where.length - 1))

        var sizeText = rest.substring(0, atAt)
        val fromCorner = sizeText.endsWith(CORNER)
        if (fromCorner) sizeText = sizeText.dropLast(CORNER.length)
        var radius = 0.0
        var width = 0.0
        var length = 0.0
        if (kind.sized == Shape.Sized.RADIUS) {
            radius = sizeText.removePrefix("r").toDoubleOrNull() ?: return null
            if (!sizeText.startsWith("r") || radius <= 0) return null
        } else {
            val sides = sizeText.split('x')
            if (sides.size != 2) return null
            width = sides[0].toDoubleOrNull() ?: return null
            length = sides[1].toDoubleOrNull() ?: return null
            if (width <= 0 || length <= 0) return null
        }

        var colour = Colours.RED.argb
        var fill = false
        var lineWidth = Config.DEFAULT_LINE_WIDTH
        var miniHudType: String? = null
        var y: Int? = null
        var sizes: JsonObject? = null
        for (part in extras.split(SEP.trim()).map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                part == "filled" -> fill = true
                part.endsWith("px") -> part.removeSuffix("px").toFloatOrNull()?.let {
                    lineWidth = it.coerceIn(Config.MIN_LINE_WIDTH, Config.MAX_LINE_WIDTH)
                }
                part.startsWith("MiniHUD ") -> {
                    val words = part.removePrefix("MiniHUD ").split(' ')
                    // A kind this mod does not know is not passed on to MiniHUD: the shape is
                    // still offered for the map, without its MiniHUD part.
                    miniHudType = MiniHudGeometry.shareableType(words.firstOrNull()) ?: continue
                    if (words.size >= 3 && words[1] == "y") y = words[2].toIntOrNull()
                    sizes = MiniHudGeometry.parseSizes(words.drop(1))
                }
                part.startsWith("y ") -> y = part.removePrefix("y ").trim().toIntOrNull()
                part.startsWith("#") -> Colours.parse(part)?.let { colour = it }
                else -> Colours.entries.firstOrNull { it.title.equals(part, ignoreCase = true) }?.let { colour = it.argb }
            }
        }

        val shape = Shape(
            label = if (name == kind.title) "" else name,
            dimension = dimension,
            type = kind,
            x = x,
            z = z,
            radius = radius,
            width = width,
            length = length,
            anchor = if (fromCorner) Shape.Anchor.CORNER else Shape.Anchor.CENTRE,
            colour = colour,
            fill = fill,
            lineWidth = lineWidth,
            y = y,
        )
        if (!shape.isValid() || !typedSize(shape)) return null
        // What to show beside the button: the line up to its dimension, without the extras.
        val shown = text.substring(0, text.length - extras.length).trimEnd()
        return shown to Shared(shape, miniHudType, y, sizes)
    }

    /** The code the add button's command carries. It never goes into chat. */
    fun encode(shared: Shared): String {
        val shape = shared.shape
        val json = JsonObject()
        shared.miniHudType?.let { json.addProperty("m", it) }
        shared.y?.let { json.addProperty("y", it) }
        shared.miniHudSizes?.let { json.add("h", it) }
        json.addProperty("l", shape.label)
        json.addProperty("d", shape.dimension)
        json.addProperty("t", shape.type.name.lowercase())
        json.addProperty("x", shape.x)
        json.addProperty("z", shape.z)
        when (shape.type.sized) {
            Shape.Sized.RADIUS -> json.addProperty("r", shape.radius)
            Shape.Sized.WIDTH_LENGTH -> {
                json.addProperty("w", shape.width)
                json.addProperty("g", shape.length)
                if (shape.anchor == Shape.Anchor.CORNER) json.addProperty("a", "corner")
            }
        }
        json.addProperty("c", Colours.format(shape.colour))
        if (shape.fill) json.addProperty("f", 1)
        if (shape.lineWidth != Config.DEFAULT_LINE_WIDTH) json.addProperty("n", shape.lineWidth)
        return encoder.encodeToString(json.toString().toByteArray(Charsets.UTF_8))
    }

    /** A shared shape from a code, or null if it is not one of ours or is damaged. */
    fun decode(code: String): Shared? = try {
        if (code.length > MAX_CODE) throw IllegalArgumentException("too long")
        val json = JsonParser.parseString(String(decoder.decode(code.trim()), Charsets.UTF_8)).asJsonObject
        val type = Shape.Type.valueOf(json.get("t").asString.uppercase())
        // The same checks as a line of chat: a server can send a click that runs the command
        // with any code it likes, without a readable line ever being shown.
        val miniHudType = MiniHudGeometry.shareableType(json.get("m")?.asString)
        val y = json.get("y")?.asInt
        Shared(
            miniHudType = miniHudType,
            y = y,
            miniHudSizes = if (miniHudType == null) null
                else MiniHudGeometry.checkedSizes(json.get("h")?.takeIf { it.isJsonObject }?.asJsonObject),
            shape = Shape(
                label = json.get("l")?.asString ?: "",
                dimension = json.get("d").asString,
                type = type,
                x = json.get("x").asInt,
                z = json.get("z").asInt,
                radius = json.get("r")?.asDouble ?: 0.0,
                width = json.get("w")?.asDouble ?: 0.0,
                length = json.get("g")?.asDouble ?: 0.0,
                anchor = if (json.get("a")?.asString == "corner") Shape.Anchor.CORNER else Shape.Anchor.CENTRE,
                colour = Colours.parse(json.get("c")?.asString) ?: Colours.RED.argb,
                fill = json.get("f") != null,
                lineWidth = json.get("n")?.asFloat?.coerceIn(Config.MIN_LINE_WIDTH, Config.MAX_LINE_WIDTH) ?: Config.DEFAULT_LINE_WIDTH,
                y = y,
            ),
        ).takeIf { it.shape.isValid() && typedSize(it.shape) }
    } catch (e: Exception) {
        null
    }

    /**
     * Whether a shared shape is no bigger than one typed into the add screens. [Shape.isValid]
     * allows more, for shapes saved in files, but a shared one between the two opened in the add
     * screen and then could not be saved from it.
     */
    private fun typedSize(shape: Shape): Boolean =
        shape.radius <= Shape.MAX_TYPED_SIZE && shape.width <= Shape.MAX_TYPED_SIZE && shape.length <= Shape.MAX_TYPED_SIZE

    /** Sends [shape] to everyone as one line of chat. Only called from the Share screen, by a click. */
    fun share(shape: MapShape): Boolean {
        val connection = Minecraft.getInstance().connection ?: return false
        val line = message(shape)
        if (line.isEmpty()) {
            MapMenus.say("${shape.name} is a kind of shape that cannot be shared.")
            return false
        }
        if (line.length > MAX_CHAT) {
            MapMenus.say("That shape's name is too long to share; shorten it a little.")
            return false
        }
        connection.sendChat(line)
        Log.info("Shared {} with everyone", shape.name)
        return true
    }

    /**
     * Called for every line of chat. A shared shape is shown as a tidy message with an add
     * button in place of the line; anything else is left alone.
     *
     * @return whether the original line should still be shown.
     */
    fun onChat(text: String): Boolean {
        // The message put in its place reads as a shared shape too, so without this it would be
        // read, replaced, read again, and so on until the game gave up.
        if (showing || !Config.enabled || !Config.shareInChat) return true
        val (said, shared) = readLine(text) ?: return true
        val shape = shared.shape
        showing = true
        try {
            Minecraft.getInstance().gui.chatListener().handleSystemMessage(
                Component.literal("$said  ").append(
                    Component.literal("[Add to my map]")
                        .withStyle {
                            it.withColor(shape.colour and 0xFFFFFF).withBold(true)
                                .withClickEvent(ClickEvent.RunCommand("/$COMMAND ${encode(shared)}"))
                                .withHoverEvent(HoverEvent.ShowText(Component.literal(
                                    "${shape.name}\n${shape.describeSize()}\n${shape.describePosition()}\n${Dimensions.name(shape.dimension)}" +
                                        (if (shared.miniHudType != null && MiniHudShapes.installed) "\nMade in MiniHUD as well, if you want" else "") +
                                        "\nClick to look at it before adding"
                                )))
                        }
                ),
                false,
            )
        } finally {
            showing = false
        }
        return false
    }

    /** Whether the message that replaces a shared line is being shown right now. */
    private var showing = false

    /** Opens the shared shape in the add-a-shape screen, so it is looked at before it is kept. */
    fun accept(code: String) {
        val minecraft = Minecraft.getInstance()
        val shared = decode(code) ?: return MapMenus.say("That shape code could not be read.")
        if (!ShapeStore.isOpen) return MapMenus.say("Join a world first.")
        minecraft.gui.setScreen(ShapeEditScreen.forShared(minecraft.gui.screen(), shared))
    }

    /** The client-side command the add button runs. */
    const val COMMAND = "skysmapshapes"

    /** Private messages still to send, one every [SEND_EVERY] ticks. */
    private val waiting = ArrayDeque<Pair<String, String>>()

    /**
     * Sends [shape] privately to each of [players]. They go one at a time rather than all at
     * once, because a burst of messages looks like spam to a server and can get you kicked.
     */
    fun shareWith(shape: MapShape, players: List<String>): Boolean {
        if (Minecraft.getInstance().connection == null) return false
        // Measured for each: a long name leaves less room.
        val lines = players.associateWith { message(shape, roomFor(it)) }
        if (lines.values.any { it.isEmpty() }) return false
        if (lines.any { (player, line) -> line.length > roomFor(player) }) {
            MapMenus.say("That shape's name is too long to send privately; shorten it a little.")
            return false
        }
        return lines.entries.sumOf { (player, line) -> queue(line, listOf(player)) } > 0
    }

    /**
     * Queues [line] for each of [players] whose name a player can really have, and says how many.
     * The names come from the server's player list, which a server or plugin can fill with
     * anything: a "player" called `@a` would turn `/tell @a` into a message to everyone.
     */
    internal fun queue(line: String, players: List<String>): Int {
        var queued = 0
        for (player in players) {
            if (!isPlayerName(player)) continue
            waiting.addLast(player to line)
            queued++
        }
        return queued
    }

    /** How many private messages are still to send. */
    internal val waitingCount: Int get() = waiting.size

    /** Whether [name] is one a player can have: Mojang's rule, 1 to 16 letters, digits and underscores. */
    fun isPlayerName(name: String): Boolean = PLAYER_NAME.matches(name)

    private val PLAYER_NAME = Regex("[A-Za-z0-9_]{1,16}")

    private val sending = Every(SEND_EVERY)

    /** Called every client tick: sends the next waiting message. */
    fun tick() {
        if (waiting.isEmpty()) return
        if (!sending.due()) return
        val connection = Minecraft.getInstance().connection ?: run { waiting.clear(); return }
        val (player, line) = waiting.removeFirst()
        val command = "${Config.privateShareCommand} $player $line"
        if (command.length > MAX_COMMAND) {
            // Only if the command was changed since: just this one is not sent.
            Log.warn("Did not send a shape to {}: the message is too long", player)
            return
        }
        connection.sendCommand(command)
        Log.info("Sent a shape to {}", player)
    }

    /** Nothing left to send when leaving a world. */
    fun clear() = waiting.clear()

    /** Says where a shared shape went, on the action bar. */
    fun saidWhereItWent(shape: MapShape, players: List<String>) {
        val whole = if (players.isEmpty()) fitsWhole(shape, MAX_CHAT) else players.all { fitsWhole(shape, roomFor(it)) }
        MapMenus.say(when {
            players.isEmpty() -> "Shared ${shape.name} with everyone"
            players.size == 1 -> "Sent ${shape.name} to ${players[0]}"
            else -> "Sending ${shape.name} to ${players.size} players"
        } + if (whole) "" else ", without its own MiniHUD sizes: with that name they are too long for chat")
    }

    /** What a server will take in one line of chat, and in one command. */
    internal const val MAX_CHAT = 256

    /** Beyond this a line cannot be one of ours, whatever it holds. */
    private const val MAX_LINE = 512

    /** The longest code read. Coded, a line grows: letters outside English to three bytes, and every three bytes to four letters. */
    private const val MAX_CODE = 4096
    private const val MAX_COMMAND = 256

    /** Ticks between private messages: half a second, which no server counts as spam. */
    private const val SEND_EVERY = 10
}
