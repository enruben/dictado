package app.dictado

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Setup screen: microphone permission, accessibility service, and a field to try the bubble. */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var micBtn: Button
    private lateinit var a11yBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 16f }
        micBtn = Button(this).apply {
            text = "1. Permitir micrófono"
            setOnClickListener { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
        }
        a11yBtn = Button(this).apply {
            text = "2. Activar la burbuja (Accesibilidad → Dictado)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val test = EditText(this).apply { hint = "Prueba aquí: toca el campo y luego la burbuja"; minLines = 4; gravity = Gravity.TOP }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 3, pad, pad)
            addView(TextView(context).apply { text = "Dictado"; textSize = 28f })
            addView(status)
            addView(micBtn)
            addView(a11yBtn)
            addView(test)
        })
        // Unpack and load the model in advance so the first dictation starts fast.
        Asr.thread.execute { runCatching { Asr.ensureLoaded(applicationContext) } }
    }

    override fun onResume() {
        super.onResume()
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.contains("$packageName/") == true
        micBtn.isEnabled = !mic
        status.text = buildString {
            append(if (mic) "✓ Micrófono\n" else "✗ Micrófono\n")
            append(if (enabled) "✓ Burbuja activa\n" else "✗ Burbuja inactiva\n")
            append("Modelo: TinyASR es (sin conexión)\n")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        onResume()
    }
}
