package com.autobot.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Разрешение на уведомления (Android 13+) — для фонового режима
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val prefs = Prefs(this)
        status = findViewById(R.id.tvStatus)
        val etPkg = findViewById<EditText>(R.id.etPackage)
        val etLike = findViewById<EditText>(R.id.etLike)
        val etSkip = findViewById<EditText>(R.id.etSkip)
        val etChance = findViewById<EditText>(R.id.etChance)
        val etComments = findViewById<EditText>(R.id.etComments)

        etPkg.setText(prefs.targetPackage)
        etLike.setText(prefs.likeEvery.toString())
        etSkip.setText(prefs.skipEvery.toString())
        etChance.setText(prefs.commentChance.toString())
        etComments.setText(prefs.customComments)

        fun save() {
            prefs.targetPackage = etPkg.text.toString().trim()
            prefs.likeEvery = etLike.text.toString().toIntOrNull() ?: 2
            prefs.skipEvery = etSkip.text.toString().toIntOrNull() ?: 6
            prefs.commentChance = etChance.text.toString().toIntOrNull() ?: 55
            prefs.customComments = etComments.text.toString()
        }

        findViewById<Button>(R.id.btnAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnAppInfo).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }

        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        findViewById<Button>(R.id.btnCalib).setOnClickListener {
            val svc = BotService.instance
            if (svc == null) {
                Toast.makeText(this, "Сначала включите службу спецвозможностей", Toast.LENGTH_LONG).show()
            } else {
                svc.startCalibration()
                Toast.makeText(this, "Откройте ленту: калибровка начнётся через 5 секунд", Toast.LENGTH_LONG).show()
            }
        }

        findViewById<Button>(R.id.btnCalibReset).setOnClickListener {
            prefs.calib = ""
            prefs.calibratedSend = ""
            Toast.makeText(this, "Калибровка сброшена", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            save()
            Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnStart).setOnClickListener {
            save()
            val svc = BotService.instance
            if (svc == null) {
                Toast.makeText(this, "Сначала включите службу спецвозможностей", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                svc.startBot(5000)
                Toast.makeText(this, "Старт через 5 секунд — откройте ленту", Toast.LENGTH_LONG).show()
                updateStatus()
            }
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            BotService.instance?.stopBot()
            updateStatus()
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val svc = BotService.instance
        val s = if (svc == null) "Служба: выключена" else "Служба: включена"
        val b = if (BotService.isRunning) "Бот: работает" else "Бот: остановлен"
        status.text = "$s\n$b"
    }
}
