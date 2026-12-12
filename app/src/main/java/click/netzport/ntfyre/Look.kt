package click.netzport.ntfyre

/** What a topic can look and sound like. Topics store the index, so only append. */
val palette = listOf(0xFFF59E0B, 0xFF10B981, 0xFF3B82F6, 0xFFEF4444, 0xFF8B5CF6, 0xFFEC4899, 0xFF14B8A6)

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
)

val tones = listOf(
    "Siren" to R.raw.siren,
    "Klaxon" to R.raw.klaxon,
    "Beeps" to R.raw.beeps,
    "Two-tone" to R.raw.two_tone,
    "Sonar" to R.raw.sonar,
)

fun <T> List<T>.pick(index: Int): T = this[index.mod(size)]
