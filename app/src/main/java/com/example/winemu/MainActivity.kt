package com.example.winemu

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var ram: EditText
    private lateinit var disk: EditText
    private lateinit var cpus: EditText

    private val pickIso = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyIso(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        fun field(label: String, value: String): EditText {
            root.addView(TextView(this).apply { text = label })
            return EditText(this).apply {
                setText(value)
                inputType = InputType.TYPE_CLASS_NUMBER
                root.addView(this)
            }
        }

        root.addView(TextView(this).apply { text = "WinEmu"; textSize = 26f })
        root.addView(Button(this).apply {
            text = "Scegli ISO di Windows"
            setOnClickListener { pickIso.launch(arrayOf("*/*")) }
        })
        ram = field("RAM (MB)", "2048")
        disk = field("Disco virtuale (GB, creato solo la prima volta)", "32")
        cpus = field("Core CPU", "2")
        root.addView(Button(this).apply {
            text = "Avvia"
            setOnClickListener { startVm() }
        })
        status = TextView(this)
        root.addView(status)

        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    private fun refresh() {
        val iso = VmManager.isoFile(this)
        val lines = mutableListOf<String>()
        lines += if (iso.exists()) "ISO pronta (${iso.length() shr 20} MB)" else "Nessuna ISO selezionata"
        if (!VmManager.engineFile(this).exists()) {
            lines += "Motore QEMU mancante: vedi README.md (libqemu.so in jniLibs)"
        }
        status.text = lines.joinToString("\n")
    }

    private fun startVm() {
        if (!VmManager.isoFile(this).exists()) { status.text = "Scegli prima un'ISO"; return }
        if (!VmManager.engineFile(this).exists()) { refresh(); return }
        startActivity(Intent(this, VmActivity::class.java).apply {
            putExtra("ram", ram.text.toString().toIntOrNull() ?: 2048)
            putExtra("disk", disk.text.toString().toIntOrNull() ?: 32)
            putExtra("cpus", cpus.text.toString().toIntOrNull() ?: 2)
        })
    }

    /** QEMU ha bisogno di un percorso reale: copio l'ISO nei file dell'app. */
    private fun copyIso(uri: Uri) {
        status.text = "Copia ISO in corso…"
        Thread {
            try {
                val tmp = File(filesDir, "windows.iso.tmp")
                contentResolver.openInputStream(uri)!!.use { i ->
                    tmp.outputStream().use { o ->
                        val buf = ByteArray(1 shl 20)
                        var total = 0L
                        var chunks = 0
                        var n: Int
                        while (i.read(buf).also { n = it } > 0) {
                            o.write(buf, 0, n)
                            total += n
                            if (++chunks % 32 == 0) runOnUiThread { status.text = "Copia ISO… ${total shr 20} MB" }
                        }
                    }
                }
                tmp.renameTo(VmManager.isoFile(this))
                runOnUiThread { refresh() }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Errore: ${e.message}" }
            }
        }.start()
    }
}
