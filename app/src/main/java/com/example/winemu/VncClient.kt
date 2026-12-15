package com.example.winemu

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.util.concurrent.Executors

/** Client VNC (RFB 3.8) minimale: nessuna password, codifica Raw, resize dello schermo. */
class VncClient(
    private val host: String,
    private val port: Int,
    private val listener: Listener
) {
    interface Listener {
        fun onResize(w: Int, h: Int)
        fun onUpdate(x: Int, y: Int, w: Int, h: Int, pixels: IntArray)
    }

    private var socket: Socket? = null
    private var out: DataOutputStream? = null
    private val sender = Executors.newSingleThreadExecutor()
    @Volatile private var running = false

    /** Bloccante: connessione + ciclo di lettura. Lancia ConnectException se QEMU non è ancora pronto. */
    fun run() {
        val s = Socket(host, port)
        s.tcpNoDelay = true
        socket = s
        running = true
        val inp = DataInputStream(BufferedInputStream(s.getInputStream(), 1 shl 16))
        val o = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
        out = o

        // --- handshake ---
        inp.readFully(ByteArray(12))
        o.write("RFB 003.008\n".toByteArray()); o.flush()
        val n = inp.readUnsignedByte()
        if (n == 0) {
            val b = ByteArray(inp.readInt()); inp.readFully(b)
            throw IOException(String(b))
        }
        val types = ByteArray(n); inp.readFully(types)
        if (!types.contains(1.toByte())) throw IOException("Il server VNC richiede autenticazione")
        o.writeByte(1); o.flush()
        if (inp.readInt() != 0) throw IOException("Handshake VNC fallito")
        o.writeByte(1); o.flush() // ClientInit: shared

        var w = inp.readUnsignedShort()
        var h = inp.readUnsignedShort()
        inp.readFully(ByteArray(16))
        inp.readFully(ByteArray(inp.readInt()))
        listener.onResize(w, h)

        // --- formato pixel: 32 bit little-endian, R<<16 G<<8 B ---
        synchronized(o) {
            o.writeByte(0); o.write(ByteArray(3))
            o.writeByte(32); o.writeByte(24); o.writeByte(0); o.writeByte(1)
            o.writeShort(255); o.writeShort(255); o.writeShort(255)
            o.writeByte(16); o.writeByte(8); o.writeByte(0); o.write(ByteArray(3))
            // encodings: Raw, DesktopSize
            o.writeByte(2); o.writeByte(0); o.writeShort(2)
            o.writeInt(0); o.writeInt(-223)
            o.flush()
        }
        requestUpdate(false, w, h)

        var raw = ByteArray(0)
        while (running) {
            when (val t = inp.readUnsignedByte()) {
                0 -> {
                    inp.readByte()
                    val rects = inp.readUnsignedShort()
                    repeat(rects) {
                        val x = inp.readUnsignedShort(); val y = inp.readUnsignedShort()
                        val rw = inp.readUnsignedShort(); val rh = inp.readUnsignedShort()
                        when (val enc = inp.readInt()) {
                            0 -> {
                                val size = rw * rh * 4
                                if (raw.size < size) raw = ByteArray(size)
                                inp.readFully(raw, 0, size)
                                val px = IntArray(rw * rh)
                                for (i in px.indices) {
                                    val b = raw[i * 4].toInt() and 0xFF
                                    val g = raw[i * 4 + 1].toInt() and 0xFF
                                    val r = raw[i * 4 + 2].toInt() and 0xFF
                                    px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                                }
                                if (rw > 0 && rh > 0) listener.onUpdate(x, y, rw, rh, px)
                            }
                            -223 -> {
                                w = rw; h = rh
                                listener.onResize(w, h)
                            }
                            else -> throw IOException("Codifica VNC non supportata: $enc")
                        }
                    }
                    requestUpdate(true, w, h)
                }
                1 -> { inp.readByte(); inp.readUnsignedShort(); val c = inp.readUnsignedShort(); inp.readFully(ByteArray(c * 6)) }
                2 -> {}
                3 -> { inp.readFully(ByteArray(3)); inp.readFully(ByteArray(inp.readInt())) }
                else -> throw IOException("Messaggio VNC sconosciuto: $t")
            }
        }
    }

    private fun requestUpdate(incremental: Boolean, w: Int, h: Int) = send {
        it.writeByte(3); it.writeByte(if (incremental) 1 else 0)
        it.writeShort(0); it.writeShort(0); it.writeShort(w); it.writeShort(h)
    }

    fun pointer(mask: Int, x: Int, y: Int) = send {
        it.writeByte(5); it.writeByte(mask); it.writeShort(x); it.writeShort(y)
    }

    fun key(keysym: Int, down: Boolean) = send {
        it.writeByte(4); it.writeByte(if (down) 1 else 0); it.writeShort(0); it.writeInt(keysym)
    }

    private fun send(block: (DataOutputStream) -> Unit) {
        val o = out ?: return
        sender.execute {
            try { synchronized(o) { block(o); o.flush() } } catch (_: IOException) { }
        }
    }

    fun close() {
        running = false
        runCatching { socket?.close() }
        sender.shutdown()
    }
}
