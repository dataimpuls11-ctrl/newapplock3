package com.appblocker.timelock

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.LayoutInflater
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: AppListAdapter
    private lateinit var statusText: TextView
    private lateinit var statusDot: android.view.View
    private lateinit var statusCard: androidx.cardview.widget.CardView
    private lateinit var pinStatusCard: androidx.cardview.widget.CardView
    private lateinit var pinStatusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        recyclerView = findViewById(R.id.recyclerView)
        statusText = findViewById(R.id.statusText)
        statusDot = findViewById(R.id.statusDot)
        statusCard = findViewById(R.id.statusCard)
        pinStatusCard = findViewById(R.id.pinStatusCard)
        pinStatusText = findViewById(R.id.pinStatusText)

        recyclerView.layoutManager = LinearLayoutManager(this)
        val apps = loadLaunchableApps()
        adapter = AppListAdapter(this, apps) { appInfo -> showScheduleDialog(appInfo) }
        recyclerView.adapter = adapter

        statusCard.setOnClickListener {
            if (!isAccessibilityServiceEnabled()) openAccessibilitySettings()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatusBanner()
        updatePinCard()
        if (!isAccessibilityServiceEnabled()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.permission_needed_title)
                .setMessage(R.string.permission_needed_body)
                .setPositiveButton(R.string.enable_accessibility) { _, _ -> openAccessibilitySettings() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun updatePinCard() {
        val revealedPin = BlockRepository.getPinIfAllExpired(this)
        if (revealedPin != null) {
            pinStatusText.text = getString(R.string.pin_revealed_msg, revealedPin)
            pinStatusCard.setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("PIN", revealedPin))
                Toast.makeText(this, "PIN copied!", Toast.LENGTH_SHORT).show()
            }
        } else {
            pinStatusText.text = getString(R.string.pin_locked_msg)
            pinStatusCard.setOnClickListener(null)
        }
    }

    private fun updateStatusBanner() {
        val enabled = isAccessibilityServiceEnabled()
        statusText.setText(if (enabled) R.string.service_status_on else R.string.service_status_off)
        statusDot.setBackgroundResource(
            if (enabled) R.drawable.dot_shape_success else R.drawable.dot_shape
        )
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        Toast.makeText(this, "Find 'App Blocker' in the list and turn it ON", Toast.LENGTH_LONG).show()
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val expectedId = "$packageName/${AppBlockAccessibilityService::class.java.name}"
        val enabledServices = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            if (splitter.next().equals(expectedId, ignoreCase = true)) return true
        }
        return false
    }

    private fun loadLaunchableApps(): List<AppInfo> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return resolveInfos
            .filter { it.activityInfo.packageName != packageName }
            .map {
                AppInfo(
                    packageName = it.activityInfo.packageName,
                    label = it.loadLabel(pm).toString(),
                    icon = it.loadIcon(pm)
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun showScheduleDialog(appInfo: AppInfo) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_schedule, null)
        val appNameView = view.findViewById<TextView>(R.id.dialogAppName)
        val btnStart = view.findViewById<Button>(R.id.btnStartTime)
        val btnEnd = view.findViewById<Button>(R.id.btnEndTime)
        val btnStartDate = view.findViewById<Button>(R.id.btnStartDate)
        val btnEndDate = view.findViewById<Button>(R.id.btnEndDate)
        val btnDays = view.findViewById<Button>(R.id.btnActiveDays)

        appNameView.text = appInfo.label

        val existing = BlockRepository.getSchedules(this)[appInfo.packageName]
        var startMinute = existing?.startMinute ?: (22 * 60)
        var endMinute = existing?.endMinute ?: (6 * 60)
        var startDate: Long = existing?.startDate ?: 0L
        var endDate: Long = existing?.endDate ?: 0L
        val activeDays: MutableSet<Int> = existing?.activeDays?.toMutableSet() ?: mutableSetOf()

        val sdf = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
        fun fmtTime(m: Int) = String.format("%02d:%02d", m / 60, m % 60)
        fun fmtDate(ts: Long) = if (ts == 0L) getString(R.string.no_date) else sdf.format(Date(ts))

        val dayNames = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val dayValues = intArrayOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
        )

        fun updateDaysButton() {
            btnDays.text = if (activeDays.isEmpty()) getString(R.string.every_day)
            else dayValues.zip(dayNames.toList())
                .filter { it.first in activeDays }
                .joinToString(", ") { it.second }
        }

        btnStart.text = fmtTime(startMinute)
        btnEnd.text = fmtTime(endMinute)
        btnStartDate.text = fmtDate(startDate)
        btnEndDate.text = fmtDate(endDate)
        updateDaysButton()

        btnStart.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                startMinute = h * 60 + m
                btnStart.text = fmtTime(startMinute)
            }, startMinute / 60, startMinute % 60, true).show()
        }

        btnEnd.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                endMinute = h * 60 + m
                btnEnd.text = fmtTime(endMinute)
            }, endMinute / 60, endMinute % 60, true).show()
        }

        btnStartDate.setOnClickListener {
            val cal = if (startDate != 0L) Calendar.getInstance().apply { timeInMillis = startDate }
                      else Calendar.getInstance()
            DatePickerDialog(this, { _, y, m, d ->
                val c = Calendar.getInstance()
                c.set(y, m, d, 0, 0, 0); c.set(Calendar.MILLISECOND, 0)
                startDate = c.timeInMillis
                btnStartDate.text = fmtDate(startDate)
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
        }

        btnEndDate.setOnClickListener {
            val cal = if (endDate != 0L) Calendar.getInstance().apply { timeInMillis = endDate }
                      else Calendar.getInstance()
            DatePickerDialog(this, { _, y, m, d ->
                val c = Calendar.getInstance()
                c.set(y, m, d, 23, 59, 59); c.set(Calendar.MILLISECOND, 999)
                endDate = c.timeInMillis
                btnEndDate.text = fmtDate(endDate)
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
        }

        btnDays.setOnClickListener {
            val checked = BooleanArray(7) { dayValues[it] in activeDays }
            MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.active_days))
                .setMultiChoiceItems(dayNames, checked) { _, which, isChecked ->
                    if (isChecked) activeDays.add(dayValues[which])
                    else activeDays.remove(dayValues[which])
                }
                .setPositiveButton(R.string.save) { _, _ -> updateDaysButton() }
                .show()
        }

        MaterialAlertDialogBuilder(this)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ ->
                BlockRepository.setSchedule(
                    this, appInfo.packageName,
                    Schedule(startMinute, endMinute, startDate, endDate, activeDays.toSet())
                )
                adapter.refreshRow(appInfo.packageName)
            }
            .setNeutralButton(R.string.clear_schedule) { _, _ ->
                BlockRepository.setSchedule(this, appInfo.packageName, null)
                adapter.refreshRow(appInfo.packageName)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
