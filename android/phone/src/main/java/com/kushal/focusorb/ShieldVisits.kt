package com.kushal.focusorb

/** A visit is continuous only within the same blocked app and the same session. */
internal class ShieldVisits {
    enum class Hit { VISIT, TICK }

    private var session = 0L
    private var app: String? = null
    private var lastHit = 0L

    fun poll(id: Long, blockedApp: String?, elapsed: Long): Hit? {
        val changed = id != session || blockedApp != app
        session = id
        app = blockedApp
        if (blockedApp == null || (!changed && elapsed - lastHit < 5_000L)) return null
        lastHit = elapsed
        return if (changed) Hit.VISIT else Hit.TICK
    }
}
