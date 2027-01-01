package com.twix.assistant

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private val models = listOf(
        "rg-nvidia-nemotron-3.5-super-vl-free",
        "rg-nvidia-nemotron-3-ultra-550b-a55b-free",
        "rg-google-gemma-4-31b-it-free",
        "rg-openrouter-free"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Твикс — Панель управления"
            textSize = 22f
        }

        val apiKeyInput = EditText(this).apply {
            hint = rgk-zr4yz7fvrax77huosjbq-6fwdor2qzuv4glgup6auxmpm6w6pc5keqr6q6bkfftuo34khfilq
            setText(prefs.getString("api_key", ""))
        }

        val modelLabel = TextView(this).apply {
            text = "\nАктивная модель (с авто-резервом):"
        }

        val modelSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, models)
            setSelection(prefs.getInt("model_index", 0))
        }

        val saveBtn = Button(this).apply {
            text = "Сохранить настройки"
            setOnClickListener {
                prefs.edit()
                    .putString("api_key", apiKeyInput.text.toString().trim())
                    .putInt("model_index", modelSpinner.selectedItemPosition)
                    .apply()
                Toast.makeText(this@MainActivity, "Настройки сохранены!", Toast.LENGTH_SHORT).show()
            }
        }

        val launchCircleBtn = Button(this).apply {
            text = "Запустить кружочек Твикса"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    startForegroundService(Intent(this@MainActivity, OverlayService::class.java))
                    Toast.makeText(this@MainActivity, "Кружочек запущен!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        layout.addView(title)
        layout.addView(apiKeyInput)
        layout.addView(modelLabel)
        layout.addView(modelSpinner)
        layout.addView(saveBtn)
        layout.addView(launchCircleBtn)

        setContentView(layout)
    }
}
