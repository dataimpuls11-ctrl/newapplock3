package com.appblocker.timelock

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class BlockedOverlayActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PACKAGE = "extra_package"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_blocked_overlay)

        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: ""
        val label = getAppLabel(pkg)

        findViewById<TextView>(R.id.tvOverlayAppName).text =
            "\"$label\" is blocked right now"

        // Auto-dismiss after 2 seconds
        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 2000)
    }

    override fun onBackPressed() {
        // Prevent dismissal via back button
    }

    private fun getAppLabel(pkg: String): String {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (e: Exception) {
            pkg
        }
    }
}
