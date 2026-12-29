package com.pt2vhf.meshanalyzer

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.pt2vhf.meshanalyzer.core.Check
import com.pt2vhf.meshanalyzer.core.LoraSettings
import com.pt2vhf.meshanalyzer.core.PrivateArea
import com.pt2vhf.meshanalyzer.core.Problem
import com.pt2vhf.meshanalyzer.core.Trouble
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class Radio(val address: String, val name: String?)

/** Something the person turns on and off. */
class Option(private val prefs: SharedPreferences, private val key: String, usual: Boolean = false) {
    private val _on = MutableStateFlow(prefs.getBoolean(key, usual))
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(on: Boolean) {
        prefs.edit { putBoolean(key, on) }
        _on.value = on
    }
}

/** Something the person picks, kept as text. [read] gives null for what it does not understand, which counts as [usual]. */
class Choice<T : Any>(private val prefs: SharedPreferences, private val key: String, val usual: T, private val write: (T) -> String, read: (String) -> T?) {
    private val _value = MutableStateFlow(prefs.getString(key, null)?.let(read) ?: usual)
    val value: StateFlow<T> = _value.asStateFlow()

    fun set(value: T) {
        prefs.edit { putString(key, write(value)) }
        _value.value = value
    }
}

private inline fun <reified E : Enum<E>> SharedPreferences.oneOf(key: String, usual: E) =
    Choice(this, key, usual, { it.name }) { name -> enumValues<E>().find { it.name == name } }

private inline fun <reified E : Enum<E>> SharedPreferences.someOf(key: String, usual: Set<E>) =
    Choice(this, key, usual, { some -> some.joinToString(" ") { it.name } }) { names -> enumValues<E>().filterTo(mutableSetOf()) { it.name in names.split(' ') } }

private fun SharedPreferences.number(key: String, usual: Int) = Choice(this, key, usual, Int::toString, String::toIntOrNull)

enum class MapTheme { AUTO, LIGHT, DARK }

/** Which of the two kinds of network the map shows. */
enum class MapNetwork { ALL, MESHTASTIC, MESHCORE }

/** How the map shows the coverage: from the most confirmed to the least, by the signal of each place, or by the noise under it. */
enum class MapLook { HEAT, POINTS, NOISE }

enum class LineKind { SOLID, DASHED, DOTTED }

/** How links are drawn on the map. */
data class LineLook(val color: Int, val width: Int, val kind: LineKind)

private fun SharedPreferences.look(key: String, usual: LineLook) =
    Choice(this, key, usual, { "${it.color} ${it.width} ${it.kind.name}" }) { text ->
        val (color, width, kind) = text.split(' ').takeIf { it.size == 3 } ?: return@Choice null
        LineLook(color.toIntOrNull() ?: return@Choice null, width.toIntOrNull() ?: return@Choice null, LineKind.entries.find { it.name == kind } ?: return@Choice null)
    }

class Settings(context: Context, name: String = "settings") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private val _radio = MutableStateFlow(prefs.getString("radio", null)?.let { Radio(it, prefs.getString("radio_name", null)) })
    val radio: StateFlow<Radio?> = _radio.asStateFlow()

    private val _knownRadios = MutableStateFlow(
        // One per line: the address, a space, the name.
        prefs.getString("known_radios", null).orEmpty().lines().filter { it.isNotEmpty() }.map { line ->
            Radio(line.substringBefore(' '), line.substringAfter(' ', "").ifEmpty { null })
        },
    )

    /** The radios that have connected, the latest first. */
    val knownRadios: StateFlow<List<Radio>> = _knownRadios.asStateFlow()

    private val _share = MutableStateFlow(prefs.getBoolean("share", true))

    /** Whether readings go to the public map. Nothing is recorded before [accepted], so nothing is sent either. */
    val share: StateFlow<Boolean> = _share.asStateFlow()

    private val _accepted = MutableStateFlow(prefs.getBoolean("accepted", false))

    /** Whether the person has accepted what the app collects and what it changes on the radio. */
    val accepted: StateFlow<Boolean> = _accepted.asStateFlow()

    /** Whoever had turned on the dark map keeps it. */
    val mapTheme = prefs.oneOf("map_theme", if (prefs.getBoolean("dark_map", false)) MapTheme.DARK else MapTheme.AUTO)

    /** Whether the map turns to the direction of travel, instead of keeping the north up. */
    val headingUp = Option(prefs, "heading_up")
    val screenOn = Option(prefs, "screen_on")
    val soundHeard = Option(prefs, "sound_heard")
    val soundLost = Option(prefs, "sound_lost")
    val colorBlind = Option(prefs, "color_blind")

    /** Whether the radio may transmit test signals. On from the moment the person accepts what that does. */
    val active = Option(prefs, "active_mode")

    /** Whether the person has already said yes or no to the test signals. */
    val activeAnswered get() = prefs.contains("active_mode")

    /** Whether the radio transmits a signal now and then also with the phone still, and every how many minutes. It is another yes than that of [active]. */
    val beacon = Option(prefs, "beacon")
    val beaconMinutes = prefs.number("beacon_minutes", 15)

    /** Up to 0.4.0 there was no beacon, so whoever accepted the test signals then is asked. */
    val asksBeacon get() = accepted.value && active.on.value && !prefs.contains("beacon")

    /** Whether the public map is told where the network heard this radio. Up to 0.1.3 that stayed on the phone, so whoever used the app then is asked. */
    val shareHeard = Option(prefs, "share_heard")

    /** Whether to ask about [shareHeard]: only when there would be something to tell. */
    val asksShareHeard get() = accepted.value && share.value && active.on.value && !prefs.contains("share_heard")

    /** Whether the person knows that the colours of the coverage no longer tell the signal alone, as they did up to 0.4.0. */
    val heatTold = Option(prefs, "heat_told")

    /** What the app may ask the nodes by itself. Each makes the radio transmit, so they are off until accepted. */
    val checkPresence = Option(prefs, "check_presence")
    val fillIn = Option(prefs, "fill_in")
    val fillInWith = prefs.someOf("fill_in_with", Check.entries.toSet() - Check.PRESENCE)

    /** Whether a message that does not arrive goes again by itself. */
    val keepUndelivered = Option(prefs, "keep_undelivered", usual = true)
    val soundPrivate = Option(prefs, "sound_private", usual = true)
    val soundChannel = Option(prefs, "sound_channel", usual = true)

    /** What goes wrong in the network that the person wants to be told of, and what they were already told. */
    val alerts = Trouble.entries.associateWith { Option(prefs, "alert_${it.name}", usual = true) }
    val toldProblems = Choice(prefs, "told_problems", emptySet(), { it.joinToString(" ") }, { text -> text.split(' ').mapNotNull(Problem::of).toSet() })
    val alertMention = Option(prefs, "alert_mention", usual = true)

    /** Whether a call of "teste" gets an answer. It makes the radio transmit, so it is off until accepted. */
    val autoReply = Option(prefs, "auto_reply")

    /** Whether the person agreed with the rules for what is written to others. Nothing can be written before. */
    val rulesAccepted = Option(prefs, "rules_accepted")

    /** For how many days each kind is kept, 0 being for ever. */
    val keptDays = Kept.entries.associateWith { prefs.number("kept_days_${it.name}", 0) }
    val keptPackets = prefs.number("kept_packets", 100_000)

    val nodeColumns = prefs.someOf("node_columns", NodeColumn.usual)
    val nodeOrder = prefs.oneOf("node_order", NodeColumn.HEARD)
    val nodeOrderUp = Option(prefs, "node_order_up")
    val onlineOnly = Option(prefs, "online_only")

    /** Whether the app leaves the packets to the official app, and so has no nodes nor messages. */
    val coverageOnly = Option(prefs, "coverage_only")

    val showCoverage = Option(prefs, "show_coverage", usual = true)
    val mapLook = prefs.oneOf("map_look", MapLook.HEAT)
    val showPublic = Option(prefs, "show_public", usual = true)
    val showNodes = Option(prefs, "show_nodes", usual = true)
    val showLinks = Option(prefs, "show_links", usual = true)
    val showMqtt = Option(prefs, "show_mqtt", usual = true)
    val showNames = Option(prefs, "show_names", usual = true)
    val showMarks = Option(prefs, "show_marks", usual = true)
    val showTraffic = Option(prefs, "show_traffic", usual = true)

    /** For how many seconds each packet shows on the map, and how fast that goes, in percent. */
    val trafficSeconds = prefs.number("traffic_seconds", 2)
    val trafficSpeed = prefs.number("traffic_speed", 100)
    val showRoutes = Option(prefs, "show_routes", usual = true)
    val showRadar = Option(prefs, "show_radar")
    /** The ground above a height, painted over the map. In metres and in percent. */
    val showRelief = Option(prefs, "show_relief")
    val reliefCut = prefs.number("relief_cut", 1_000)
    val reliefTop = prefs.number("relief_top", 3_000)
    val reliefOpacity = prefs.number("relief_opacity", 65)
    val reliefColor = prefs.number("relief_color", RELIEF_COLOR)

    /** Whether the person knows where the heights of the ground come from, and what is told to have them. */
    val terrainTold = Option(prefs, "terrain_told")
    val mapNetwork = prefs.oneOf("map_network", MapNetwork.ALL)

    /** In percent. */
    val radarOpacity = prefs.number("radar_opacity", 45)

    /** How many hours back the map goes, 0 being everything still kept. */
    val mapHours = prefs.number("map_hours", 0)
    val radioLinks = prefs.look("radio_links", LineLook(0xFFFFFF00.toInt(), 2, LineKind.SOLID))
    val mqttLinks = prefs.look("mqtt_links", LineLook(0xFFFF3322.toInt(), 3, LineKind.DOTTED))

    private val _ownNode = MutableStateFlow(if (prefs.contains("own_node")) prefs.getInt("own_node", 0) else null)

    /** The number of the latest radio whose packets were read, whose conversations are the ones on screen. */
    val ownNode: StateFlow<Int?> = _ownNode.asStateFlow()

    fun setOwnNode(num: Int) {
        prefs.edit { putInt("own_node", num) }
        _ownNode.value = num
    }

    /** When this app last had the radio [own], which from now on is [now]; the same now when it never had. */
    fun lastWith(own: Int, now: Long): Long = prefs.getLong("last_with_$own", now).also { prefs.edit { putLong("last_with_$own", now) } }

    private val _privateAreas = MutableStateFlow(
        // One per line: the latitude, the longitude and the radius in metres.
        prefs.getString("private_areas", null).orEmpty().lines().filter { it.isNotEmpty() }.map { line ->
            val (lat, lon, radius) = line.split(' ')
            PrivateArea(lat.toDouble(), lon.toDouble(), radius.toInt())
        },
    )

    /** Where nothing is recorded. They never leave the phone. */
    val privateAreas: StateFlow<List<PrivateArea>> = _privateAreas.asStateFlow()

    fun setPrivateAreas(areas: List<PrivateArea>) {
        prefs.edit { putString("private_areas", areas.joinToString("\n") { "${it.lat} ${it.lon} ${it.radiusM}" }) }
        _privateAreas.value = areas
    }

    /** Random, and tied to nothing but this installation. */
    val installId: String
        get() = synchronized(this) {
            prefs.getString("install_id", null)
                ?: UUID.randomUUID().toString().also { prefs.edit { putString("install_id", it) } }
        }

    fun setRadio(radio: Radio?) {
        prefs.edit { putString("radio", radio?.address).putString("radio_name", radio?.name) }
        _radio.value = radio
    }

    /** The notice accepted also tells about [shareHeard]. */
    fun accept() {
        if (!prefs.contains("share_heard")) shareHeard.set(true)
        heatTold.set(true)
        prefs.edit { putBoolean("accepted", true) }
        _accepted.value = true
    }

    /** Null when the radio at [address] has not been set up to send its log. */
    fun logSetup(address: String): LogSetup? =
        // Versions before 0.5.0 did not keep the preset, so they have to read it once more.
        if (!prefs.contains("log_preset_$address")) null
        else LogSetup(
            prefs.getInt("log_node_$address", 0),
            LoraSettings(prefs.getInt("log_sf_$address", 0), prefs.getString("log_preset_$address", null)),
        )

    fun setLogSetup(address: String, setup: LogSetup?) = prefs.edit {
        if (setup == null) {
            remove("log_node_$address")
            remove("log_sf_$address")
            remove("log_preset_$address")
        } else {
            putInt("log_node_$address", setup.ownNode)
            putInt("log_sf_$address", setup.lora.spreadFactor)
            putString("log_preset_$address", setup.lora.preset)
        }
    }

    /**
     * Whether the radio on the cable at [address] is a MeshCore one, as its maker's numbers do not tell; null when that is not
     * known. Those used before the app knew MeshCore were all Meshtastic.
     */
    fun isCableMeshCore(address: String): Boolean? = when (prefs.getString("cable_$address", null)) {
        "meshcore" -> true
        "meshtastic" -> false
        null -> if (knownRadios.value.any { it.address == address }) false else null
        else -> null
    }

    fun setCableMeshCore(address: String, isCore: Boolean?) =
        prefs.edit { putString("cable_$address", if (isCore == null) "unknown" else if (isCore) "meshcore" else "meshtastic") }

    /** Drops the radio at [address], and what was read from it. */
    fun forgetRadio(address: String) {
        saveKnown(_knownRadios.value.filter { it.address != address })
        setLogSetup(address, null)
        prefs.edit { remove("cable_$address") }
        if (radio.value?.address == address) setRadio(_knownRadios.value.firstOrNull())
    }

    /** Puts a radio that has just connected ahead of the others, and makes it the chosen one. */
    fun rememberRadio(radio: Radio) {
        saveKnown(listOf(radio) + _knownRadios.value.filter { it.address != radio.address })
        setRadio(radio)
    }

    private fun saveKnown(known: List<Radio>) {
        prefs.edit {
            putString("known_radios", known.joinToString("\n") { "${it.address} ${it.name.orEmpty().replace('\n', ' ')}" })
        }
        _knownRadios.value = known
    }

    /** The chosen radio, then the others that have worked. One chosen for the first time is tried alone. */
    fun radiosToTry(): List<Radio> {
        val chosen = radio.value ?: return knownRadios.value
        val known = knownRadios.value
        return if (known.any { it.address == chosen.address }) listOf(chosen) + known.filter { it.address != chosen.address }
        else listOf(chosen)
    }

    fun setShare(on: Boolean) {
        prefs.edit { putBoolean("share", on) }
        _share.value = on
    }
}
