package com.kushal.focusorb.sync.health

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class RationaleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            val inset = (24 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset, inset, inset)
            textSize = 18f
            text = "Focus Orb reads sleep sessions, heart rate and resting heart rate from Health Connect. " +
                "History access imports older records. Background access keeps them updated while the app is closed. " +
                "The phone queues these records locally and uploads them only to your own configured server."
        })
    }
}
