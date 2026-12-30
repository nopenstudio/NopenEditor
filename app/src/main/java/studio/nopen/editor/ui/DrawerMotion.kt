package studio.nopen.editor.ui

internal object DrawerMotion {
    fun targetExpanded(
        startedExpanded: Boolean,
        expandedFraction: Float,
        upwardDpPerSecond: Float,
    ): Boolean {
        val fraction = expandedFraction.coerceIn(0f, 1f)
        val travel = if (startedExpanded) 1f - fraction else fraction
        if (travel >= 0.17f) {
            if (upwardDpPerSecond >= 600f) return true
            if (upwardDpPerSecond <= -600f) return false
        }
        return if (travel >= 0.28f) !startedExpanded else startedExpanded
    }
}
