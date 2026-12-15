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
            f.readLines().takeLast(40).joinToString("\n").ifBlank { "(log vuoto)" }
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

        val engine = engineFile(ctx)
        if (!engine.exists()) {
            L("ERRORE: libqemu.so non trovato in ${engine.absolutePath}")
            logFile(ctx).writeText(log.toString())
            throw IllegalStateException("libqemu.so mancante")
        }
        L("Engine: ${engine.absolutePath} (${engine.length()} bytes)")
        L("nativeLibraryDir: ${ctx.applicationInfo.nativeLibraryDir}")

        val data = prepareData(ctx)
        val biosList = data.list()?.joinToString(", ") ?: "(vuota)"
        L("qemu-data: ${data.absolutePath}")
        L("BIOS: $biosList")

        val iso = isoFile(ctx)
        if (!iso.exists() || iso.length() == 0L) {
            L("ERRORE: ISO mancante: ${iso.absolutePath}")
            logFile(ctx).writeText(log.toString())
            throw IllegalStateException("ISO di Windows non trovata")
        }
        L("ISO: ${iso.absolutePath} (${iso.length() / 1024 / 1024} MB)")

        val disk = diskFile(ctx)
        if (!disk.exists()) {
            L("Creo disco sparse ${diskGb} GB...")
            RandomAccessFile(disk, "rw").use { it.setLength(diskGb * 1024L * 1024L * 1024L) }
        }
        L("Disco: ${disk.absolutePath}")

        // Parametri compatibili con QEMU 5.1 (Limbo)
        val args = listOf(
            engine.absolutePath,
            "-L", data.absolutePath,
            "-machine", "pc,accel=tcg",
            "-cpu", "qemu64",
            "-m", ramMb.toString(),
            "-smp", cpus.toString(),
            "-drive", "file=${disk.absolutePath},format=raw,if=ide,index=0,media=disk",
            "-drive", "file=${iso.absolutePath},format=raw,if=ide,index=1,media=cdrom,readonly=on",
            "-boot", "order=dc",
            "-vga", "std",
            "-usb",
            "-device", "usb-tablet",
            "-netdev", "user,id=n0",
            "-device", "e1000,netdev=n0",
            "-display", "none",
            "-vnc", "127.0.0.1:0",
            "-serial", "none",
            "-parallel", "none",
            "-monitor", "none"
        )
        L("Comando: ${args.joinToString(" ")}")

        try {
            val pb = ProcessBuilder(args)
            pb.directory(ctx.filesDir)
            pb.environment()["LD_LIBRARY_PATH"] = ctx.applicationInfo.nativeLibraryDir
            pb.redirectErrorStream(true)
            // salva il pre-log, poi QEMU appende / sovrascrive: teniamo pre-log in memoria e lo uniamo dopo
            val preLog = log.toString()
            val outFile = logFile(ctx)
            outFile.writeText(preLog)
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(outFile))
            process = pb.start()
            L("Processo avviato")
            Thread.sleep(1000)
            if (process?.isAlive != true) {
                val code = runCatching { process?.exitValue() }.getOrNull()
                outFile.appendText("\nQEMU terminato subito. exitCode=$code\n")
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
