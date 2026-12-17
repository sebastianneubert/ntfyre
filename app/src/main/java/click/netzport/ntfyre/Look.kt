package click.netzport.ntfyre

import androidx.compose.ui.graphics.luminance

/** What a topic can look and sound like. Topics store the index, so only append. */
private val mainColors = listOf(
    0xFFEAB308, 0xFF16A34A, 0xFF3B82F6, 0xFFEF4444, 0xFFA855F7, 0xFFEC4899, 0xFF06B6D4,
    0xFFF97316, 0xFF84CC16, 0xFF4F46E5,
)


/**
 * One row per color, from light to dark, in the order of the rainbow. The main colors keep the
 * indexes they always had and the new shades follow them: only append rows, never reorder.
 */
private val families = listOf(
    listOf(0xFFFCA5A5, 0xFFF87171, 0xFFEF4444, 0xFFDC2626, 0xFFB91C1C), // red
    listOf(0xFFFDBA74, 0xFFFB923C, 0xFFF97316, 0xFFEA580C, 0xFFC2410C), // orange
    listOf(0xFFFDE047, 0xFFFACC15, 0xFFEAB308, 0xFFCA8A04, 0xFFA16207), // yellow
    listOf(0xFFBEF264, 0xFFA3E635, 0xFF84CC16, 0xFF65A30D, 0xFF4D7C0F), // lime
    listOf(0xFF4ADE80, 0xFF22C55E, 0xFF16A34A, 0xFF15803D, 0xFF166534), // green
    listOf(0xFF67E8F9, 0xFF22D3EE, 0xFF06B6D4, 0xFF0891B2, 0xFF0E7490), // cyan
    listOf(0xFF93C5FD, 0xFF60A5FA, 0xFF3B82F6, 0xFF2563EB, 0xFF1D4ED8), // blue
    listOf(0xFF818CF8, 0xFF6366F1, 0xFF4F46E5, 0xFF4338CA, 0xFF3730A3), // indigo
    listOf(0xFFD8B4FE, 0xFFC084FC, 0xFFA855F7, 0xFF9333EA, 0xFF7E22CE), // purple
    listOf(0xFFF9A8D4, 0xFFF472B6, 0xFFEC4899, 0xFFDB2777, 0xFFBE185D), // pink
    // Fire orange: the middle of the flame in the logo, from amber to coral.
    listOf(0xFFFFC08A, 0xFFFFA06B, 0xFFFF864D, 0xFFE8692F, 0xFFC2501F),
)

val palette: List<Long> = mainColors + families.flatten().filter { it !in mainColors }

/**
 * The rows offered: fire orange, red, yellow, green, blue and purple. The others stay in [palette],
 * so that topics which already have one of their colors keep it.
 */
private val offered = listOf(10, 0, 2, 4, 6, 8)

/** The whole row of a color that is not offered, so that a topic that has it can still see it and change away. */
fun rowOf(index: Int): List<Int>? =
    families.firstOrNull { palette.getOrNull(index.mod(palette.size)) in it }?.map { palette.indexOf(it) }

/** What a new topic starts with: fire orange, the color of the logo. */
val DEFAULT_COLOR = palette.indexOf(0xFFFF864D)

/** The indexes into [palette], one list per color, light to dark. */
val shades: List<List<Int>> = offered.map { families[it].map { color -> palette.indexOf(color) } }

val icons = listOf(
    R.drawable.sym_notifications_active,
    R.drawable.sym_warning,
    R.drawable.sym_dns,
    R.drawable.sym_storage,
    R.drawable.sym_database,
    R.drawable.sym_cloud,
    R.drawable.sym_home,
    R.drawable.sym_lan,
    R.drawable.sym_router,
    R.drawable.sym_wifi,
    R.drawable.sym_security,
    R.drawable.sym_lock,
    R.drawable.sym_backup,
    R.drawable.sym_bug_report,
    R.drawable.sym_build,
    R.drawable.sym_terminal,
    R.drawable.sym_memory,
    R.drawable.sym_thermostat,
    R.drawable.sym_bolt,
    R.drawable.sym_videocam,
    R.drawable.sym_mail,
    R.drawable.sym_shopping_cart,
    R.drawable.sym_rocket_launch,
    R.drawable.sym_local_fire_department,
    R.drawable.sym_water_drop,
    R.drawable.sym_monitor_heart,
    R.drawable.sym_update,
    R.drawable.sym_schedule,
    R.drawable.sym_ntfyre,
    R.drawable.sym_ntfy,
    R.drawable.sym_sensors,
    R.drawable.sym_battery_alert,
    R.drawable.sym_speed,
    R.drawable.sym_print,
    R.drawable.sym_door_front,
)

val tones = listOf(
    R.string.tone_siren to R.raw.siren,
    R.string.tone_klaxon to R.raw.klaxon,
    R.string.tone_beeps to R.raw.beeps,
    R.string.tone_two_tone to R.raw.two_tone,
    R.string.tone_sonar to R.raw.sonar,
    R.string.tone_chime to R.raw.chime,
    R.string.tone_pulse to R.raw.pulse,
    R.string.tone_rising to R.raw.rising,
    R.string.tone_digital to R.raw.digital,
    R.string.tone_submarine to R.raw.submarine,
    R.string.tone_radar to R.raw.radar,
    R.string.tone_ntfyre to R.raw.ntfyre,
)

/** The tone a new topic starts with: the one composed for Ntfyre. */
const val DEFAULT_TONE = 11

/** The tones in the order they are offered, the one of the app first. The list shows them in two columns. */
val toneOrder = listOf(DEFAULT_TONE, 0, 1, 3, 4, 9, 10, 2, 6, 8, 7, 5)

/** The flame with the bell: what a topic shows until another icon is chosen. */
const val DEFAULT_ICON = 28

/** The icons in the order they are offered: the default one first, then the ntfy prompt, then the ones added later. */
val iconOrder = listOf(DEFAULT_ICON, 29) + (0 until DEFAULT_ICON) + (30 until icons.size)

/** Black on a light color, white on a dark one. */
fun onColor(color: androidx.compose.ui.graphics.Color) =
    if (color.luminance() > 0.4f) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White

fun <T> List<T>.pick(index: Int): T = this[index.mod(size)]

/**
 * Topics used to store any number, taken modulo the 7 colors and 28 icons of that time. Turned
 * into plain indexes, they keep their look when the lists grow. An icon still equal to the one
 * made up from the name was never chosen, so it becomes the default.
 */
fun Topic.withPlainLook() = copy(
    color = color.mod(7),
    symbol = if (symbol == name.hashCode().mod(1000)) DEFAULT_ICON else symbol.mod(28),
)

/** A quiet sender shows the heartbeat, to tell it from what the topic itself sends. */
fun Alert.icon(topic: Topic?) = if (about.isNotEmpty()) R.drawable.sym_monitor_heart else icons.pick(topic?.symbol ?: 0)
