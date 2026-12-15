package com.example.winemu

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.net.ConnectException

class VmActivity : AppCompatActivity(), VncClient.Listener {
    private lateinit var vnc: VncView
    private lateinit var status: TextView
    private var client: VncClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        vnc = VncView(this)
        status = TextView(this).apply {
            text = "Avvio della macchina virtuale…"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        fun btn(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            textSize = 12f
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btn("Tastiera") { vnc.showKeyboard() })
            addView(btn("Ctrl+Alt+Canc") { vnc.ctrlAltDel() })
            addView(btn("Click destro") { vnc.rightClickNext = true })
            addView(btn("Stop") {
                VmManager.stop()
                client?.close()
                finish()
            })
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(vnc, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(-1, -2))
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(col, FrameLayout.LayoutParams(-1, -1))
            addView(status, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(root)

        val ram = intent.getIntExtra("ram", 2048)
        val disk = intent.getIntExtra("disk", 32)
        val cpus = intent.getIntExtra("cpus", 2)
        Thread { boot(ram, disk, cpus) }.start()
    }

    private fun boot(ram: Int, disk: Int, cpus: Int) {
        try {
            VmManager.start(this, ram, disk, cpus)
        } catch (e: Exception) {
            say("Impossibile avviare QEMU: ${e.message}")
            return
        }
        repeat(60) {
            if (!VmManager.isRunning()) {
                say("QEMU si è fermato:\n" + VmManager.logTail(this))
                return
            }
            try {
                val c = VncClient("127.0.0.1", 5900, this)
                client = c
                runOnUiThread { vnc.client = c }
                c.run()
                return
            } catch (e: ConnectException) {
                Thread.sleep(1000) // QEMU non è ancora pronto
            } catch (e: Exception) {
                say("Connessione persa: ${e.message}\n" + VmManager.logTail(this))
                return
            }
        }
        say("QEMU non risponde sulla porta VNC.\n" + VmManager.logTail(this))
    }

    private fun say(msg: String) = runOnUiThread {
        status.visibility = View.VISIBLE
        status.text = msg
    }

    override fun onResize(w: Int, h: Int) {
        vnc.resizeFb(w, h)
        runOnUiThread { status.visibility = View.GONE }
    }

    override fun onUpdate(x: Int, y: Int, w: Int, h: Int, pixels: IntArray) = vnc.update(x, y, w, h, pixels)

    override fun onDestroy() {
        super.onDestroy()
        client?.close() // la VM resta attiva finché non premi Stop
    }
}
