package studio.nopen.editor.ui

internal fun turkishRelativeTime(editedAt: Long, now: Long): String {
    val minutes = ((now - editedAt).coerceAtLeast(0) / 60_000)
    return when {
        minutes == 0L -> "az önce"
        minutes < 60 -> "$minutes dk önce"
        minutes < 1440 -> "${minutes / 60} sa önce"
        else -> "${minutes / 1440} gün önce"
    }
}
