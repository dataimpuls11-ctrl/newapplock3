package com.appblocker.timelock

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * Full-screen PIN gate shown when user tries to uninstall a blocked app.
 * The correct PIN comes from BlockRepository — it was set when the schedule
 * was created and is revealed only after all block periods expire.
 */
class PinRequiredActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PACKAGE = "extra_package"
    }

    private var targetPackage = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        targetPackage = intent.getStringExtra(EXTRA_PACKAGE) ?: run { finish(); return }
        setContentView(R.layout.activity_pin_required)

        val appLabel = getAppLabel(targetPackage)
        findViewById<TextView>(R.id.tvPinAppName).text =
            "\"$appLabel\" is blocked. Enter PIN to uninstall."

        val etPin = findViewById<EditText>(R.id.etPin)
        val tvError = findViewById<TextView>(R.id.tvPinError)
        val btnConfirm = findViewById<Button>(R.id.btnPinConfirm)

        btnConfirm.setOnClickListener {
            val entered = etPin.text.toString().trim()
            val correct = BlockRepository.getOrCreatePin(this)
            if (entered == correct) {
                tvError.visibility = View.GONE
                launchUninstaller(targetPackage)
            } else {
                tvError.visibility = View.VISIBLE
                etPin.text.clear()
            }
        }
    }

    // Disable back — user must enter PIN or leave the app installed
    override fun onBackPressed() { /* blocked */ }

    private fun launchUninstaller(pkg: String) {
        val uri = Uri.fromParts("package", pkg, null)
        startActivity(Intent(Intent.ACTION_DELETE, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun getAppLabel(pkg: String): String {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (e: Exception) { pkg }
    }
}
