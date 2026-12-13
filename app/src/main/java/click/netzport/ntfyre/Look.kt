package click.netzport.ntfyre

/** What a topic can look and sound like. Topics store the index, so only append. */
val palette = listOf(
    0xFFEAB308, 0xFF16A34A, 0xFF3B82F6, 0xFFEF4444, 0xFFA855F7, 0xFFEC4899, 0xFF06B6D4,
    0xFFF97316, 0xFF84CC16, 0xFF4F46E5,
)

/** The colors in the order of the rainbow, from red to violet, with pink closing the circle. */
val rainbow = listOf(3, 7, 0, 8, 1, 6, 2, 9, 4, 5)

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
)

val tones = listOf(
    "Siren" to R.raw.siren,
    "Klaxon" to R.raw.klaxon,
    "Beeps" to R.raw.beeps,
    "Two-tone" to R.raw.two_tone,
    "Sonar" to R.raw.sonar,
)

/** The flame with the bell: what a topic shows until another icon is chosen. */
const val DEFAULT_ICON = 28

/** The icons in the order they are offered: the default one first, then the ntfy prompt. */
val iconOrder = listOf(DEFAULT_ICON, 29) + (0 until DEFAULT_ICON)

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
