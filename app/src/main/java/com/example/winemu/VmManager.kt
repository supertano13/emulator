package com.example.winemu

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/** Avvia e ferma il processo QEMU (binario fornito come libqemu.so in jniLibs). */
object VmManager {
    @Volatile private var process: Process? = null

    fun isRunning() = process?.isAlive == true

    fun engineFile(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libqemu.so")
    fun isoFile(ctx: Context) = File(ctx.filesDir, "windows.iso")
    private fun diskFile(ctx: Context) = File(ctx.filesDir, "disk.img")
    private fun logFile(ctx: Context) = File(ctx.filesDir, "qemu.log")

    fun logTail(ctx: Context): String =
        runCatching {
            val f = logFile(ctx)
            if (!f.exists()) return "Nessun log creato."
            f.readLines().takeLast(50).joinToString("\n").ifBlank { "(log vuoto)" }
        }.getOrDefault("Errore lettura log")

    private fun prepareData(ctx: Context): File {
        val dir = File(ctx.filesDir, "qemu-data")
        dir.mkdirs()
        ctx.assets.list("qemu-data")?.forEach { name ->
            if (name.isNullOrBlank()) return@forEach
            try {
                ctx.assets.open("qemu-data/$name").use { i ->
                    File(dir, name).outputStream().use { o -> i.copyTo(o) }
                }
            } catch (_: Exception) { }
        }
        return dir
    }

    @Synchronized
    fun start(ctx: Context, ramMb: Int, diskGb: Int, cpus: Int) {
        if (isRunning()) return

        val log = StringBuilder()
        fun L(s: String) { log.append(s).append('\n') }

        val libDir = File(ctx.applicationInfo.nativeLibraryDir)
        L("nativeLibraryDir: ${libDir.absolutePath}")
        L("Libs presenti: ${libDir.list()?.joinToString(", ") ?: "(nessuna)"}")

        val engine = engineFile(ctx)
        if (!engine.exists()) {
            L("ERRORE: libqemu.so non trovato")
            logFile(ctx).writeText(log.toString())
            throw IllegalStateException("libqemu.so mancante")
        }
        L("Engine: ${engine.absolutePath} (${engine.length()} bytes) canExecute=${engine.canExecute()}")

        val data = prepareData(ctx)
        L("qemu-data: ${data.absolutePath}")
        L("BIOS: ${data.list()?.joinToString(", ") ?: "(vuota)"}")

        val iso = isoFile(ctx)
        if (!iso.exists() || iso.length() == 0L) {
            L("ERRORE: ISO mancante")
            logFile(ctx).writeText(log.toString())
            throw IllegalStateException("ISO di Windows non trovata")
        }
        L("ISO: ${iso.length() / 1024 / 1024} MB")

        val disk = diskFile(ctx)
        if (!disk.exists()) {
            val gb = minOf(diskGb, 16)
            L("Creo disco sparse ${gb} GB...")
            RandomAccessFile(disk, "rw").use { it.setLength(gb * 1024L * 1024L * 1024L) }
        }
        L("Disco: ${disk.absolutePath}")

        // RAM moderata: 2048 su molti telefoni è al limite con TCG
        val mem = ramMb.coerceIn(512, 2048)
        val smp = cpus.coerceIn(1, 2)

        val args = listOf(
            engine.absolutePath,
            "-L", data.absolutePath,
            "-M", "pc-i440fx-2.12",
            "-cpu", "qemu64",
            "-m", mem.toString(),
            "-smp", smp.toString(),
            "-drive", "file=${disk.absolutePath},format=raw,if=ide,index=0,media=disk",
            "-drive", "file=${iso.absolutePath},format=raw,if=ide,index=1,media=cdrom,readonly=on",
            "-boot", "order=dc",
            "-vga", "std",
            "-display", "none",
            "-vnc", "127.0.0.1:0",
            "-serial", "file:${File(ctx.filesDir, "serial.log").absolutePath}"
        )
        L("Comando: ${args.joinToString(" ")}")

        try {
            val pb = ProcessBuilder(args)
            pb.directory(data) // working dir = bios folder
            pb.environment()["LD_LIBRARY_PATH"] = libDir.absolutePath
            pb.environment()["SDL_VIDEODRIVER"] = "dummy"
            pb.environment()["SDL_AUDIODRIVER"] = "dummy"
            pb.environment()["QEMU_AUDIO_DRV"] = "none"
            pb.redirectErrorStream(true)
            val outFile = logFile(ctx)
            outFile.writeText(log.toString())
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(outFile))
            process = pb.start()
            Thread.sleep(2000)
            if (process?.isAlive != true) {
                val code = runCatching { process?.exitValue() }.getOrNull()
                outFile.appendText("\nQEMU terminato subito. exitCode=$code\n")
                // serial log se presente
                val serial = File(ctx.filesDir, "serial.log")
                if (serial.exists()) {
                    outFile.appendText("serial.log:\n${serial.readText().takeLast(2000)}\n")
                }
            } else {
                outFile.appendText("\nQEMU ancora in esecuzione dopo 2s\n")
            }
        } catch (e: Exception) {
            logFile(ctx).appendText("ERRORE avvio: ${e.javaClass.simpleName}: ${e.message}\n")
            throw e
        }
    }

    fun stop() {
        process?.destroy()
        process = null
    }
}
