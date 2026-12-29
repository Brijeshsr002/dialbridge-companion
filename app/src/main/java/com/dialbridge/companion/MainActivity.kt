package com.dialbridge.companion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val requiredPermissions: Array<String>
        get() {
            val base = mutableListOf(
                Manifest.permission.CALL_PHONE,
                Manifest.permission.ANSWER_PHONE_CALLS,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.READ_SMS,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                base.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            return base.toTypedArray()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val serverInput = findViewById<EditText>(R.id.inputServerUrl)
        val apiKeyInput = findViewById<EditText>(R.id.inputApiKey)
        val roomInfo = findViewById<TextView>(R.id.textRoomInfo)
        val statusText = findViewById<TextView>(R.id.textStatus)
        val btnPermissions = findViewById<Button>(R.id.btnPermissions)
        val btnStart = findViewById<Button>(R.id.btnStartBridge)
        val btnStop = findViewById<Button>(R.id.btnStopBridge)

        serverInput.setText(BridgeConfig.getServerUrl(this))
        apiKeyInput.setText(BridgeConfig.getApiKey(this))
        roomInfo.text = "Room: ${BridgeConfig.DEFAULT_ROOM_ID}  |  Code: ${BridgeConfig.DEFAULT_PAIRING_CODE}"

        if (BridgeService.isRunning) statusText.text = "Bridge service running"

        val aiSwitch = findViewById<Switch>(R.id.switchAiAnswer)
        val pcInput = findViewById<EditText>(R.id.inputPcAddress)
        val codeInput = findViewById<EditText>(R.id.inputLinkCode)
        val onlyInput = findViewById<EditText>(R.id.inputOnlyNumber)
        val btnTestPc = findViewById<Button>(R.id.btnTestPc)

        aiSwitch.isChecked = BridgeConfig.isAiAnswerOn(this)
        pcInput.setText(BridgeConfig.getPcAddress(this))
        codeInput.setText(BridgeConfig.getLinkCode(this))
        onlyInput.setText(BridgeConfig.getOnlyNumber(this))

        fun saveAi(): Boolean {
            val on = aiSwitch.isChecked
            val pc = pcInput.text.toString().trim()
            val code = codeInput.text.toString().trim()
            val only = onlyInput.text.toString().trim()
            val problem = when {
                on && !PcLink.isValidAddress(pc) -> "Enter the PC address shown by AI Desk, like 192.168.1.5:8788"
                on && code.isBlank() -> "Enter the link code from AI Desk"
                only.isNotBlank() && only.count { it.isDigit() } < 10 -> "Enter the full test number, or leave it empty"
                else -> null
            }
            if (problem != null) {
                Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
                return false
            }
            BridgeConfig.saveAi(this, on, pc, code, only)
            return true
        }

        // Switching off takes effect at once. Switching on needs valid settings.
        aiSwitch.setOnCheckedChangeListener { button, checked ->
            if (!checked) {
                BridgeConfig.setAiAnswer(this, false)
            } else if (!saveAi()) {
                button.isChecked = false
            }
        }

        btnTestPc.setOnClickListener {
            if (!saveAi()) return@setOnClickListener
            statusText.text = "Checking the PC link..."
            Thread {
                val problem = PcLink.send(applicationContext, "test")
                runOnUiThread { statusText.text = problem ?: "PC link works" }
            }.start()
        }

        btnPermissions.setOnClickListener {
            ActivityCompat.requestPermissions(this, requiredPermissions, 42)
        }

        btnStart.setOnClickListener {
            if (!hasAllPermissions()) {
                Toast.makeText(this, "Grant all permissions first", Toast.LENGTH_SHORT).show()
                ActivityCompat.requestPermissions(this, requiredPermissions, 42)
                return@setOnClickListener
            }

            if (!saveAi()) return@setOnClickListener

            val url = serverInput.text.toString().trim()
            val key = apiKeyInput.text.toString().trim()
            BridgeConfig.save(this, url, key, 1)

            val serviceIntent = Intent(this, BridgeService::class.java)
            ContextCompat.startForegroundService(this, serviceIntent)
            statusText.text = "Bridge service running"
        }

        btnStop.setOnClickListener {
            stopService(Intent(this, BridgeService::class.java))
            statusText.text = "Bridge service stopped"
        }
    }

    private fun hasAllPermissions(): Boolean {
        return requiredPermissions.all { perm ->
            ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
        }
    }
}
