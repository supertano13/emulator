package com.example.winemu

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

object VmManager {
    @Volatile private var process: Process? = null

    fun isRunning() = process?.isAlive == true

    fun engineFile(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libqemu.so")
    fun isoFile(ctx: Context) = File(ctx.filesDir, "windows.iso")
    private fun diskFile(ctx: Context) = File(ctx.filesDir, "disk.img")
    private fun logFile(ctx: Context) = File(ctx.filesDir, "qemu.log")
    private fun libsDir(ctx: Context) = File(ctx.filesDir, "qemu-libs")

    fun logTail(ctx: Context): String =
        runCatching {
            val f = logFile(ctx)
            if (!f.exists()) return "Nessun log creato."
            f.readLines().takeLast(50).joinToString("\n").ifBlank { "(log vuoto)" }
        }.getOrDefault("Errore lettura log")

    /** Copia ricorsivamente una cartella di assets (BIOS + cartella keymaps). */
    private fun copyAssetDir(ctx: Context, assetPath: String, dest: File) {
        dest.mkdirs()
        val children = ctx.assets.list(assetPath) ?: return
        for (name in children) {
            if (name.isBlank()) continue
            val child = "$assetPath/$name"
            val sub = ctx.assets.list(child)
            if (sub != null && sub.isNotEmpty()) {
                copyAssetDir(ctx, child, File(dest, name))
            } else {
                try {
                    ctx.assets.open(child).use { i ->
                        File(dest, name).outputStream().use { o -> i.copyTo(o) }
                    }
                } catch (_: Exception) { }
            }
        }
    }

    private fun prepareData(ctx: Context): File {
        val dir = File(ctx.filesDir, "qemu-data")
        copyAssetDir(ctx, "qemu-data", dir)
        return dir
    }

    /**
     * Estrae le .so di supporto da assets in filesDir (LD_LIBRARY_PATH).
     * - Si rifà l'estrazione ad ogni nuova installazione/aggiornamento dell'APK
     *   (prima il vecchio contenuto restava e le librerie nuove venivano ignorate).
     * - Crea gli alias senza versione: "libopus.so.0" -> "libopus.so", perché il
     *   linker Android cerca il nome esatto scritto nelle dipendenze.
     */
    private fun prepareLibs(ctx: Context): File {
        val dir = libsDir(ctx)
        val stamp = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime.toString()
        }.getOrDefault("0")
        val marker = File(dir, ".ok")
        if (marker.exists() && marker.readText() == stamp) return dir

        dir.deleteRecursively()
        dir.mkdirs()
        val names = ctx.assets.list("qemu-libs") ?: emptyArray()
        names.forEach { name ->
            if (name.isNullOrBlank() || name.startsWith(".")) return@forEach
            try {
                ctx.assets.open("qemu-libs/$name").use { i ->
                    File(dir, name).outputStream().use { o -> i.copyTo(o) }
                }
                File(dir, name).setReadable(true, false)
            } catch (_: Exception) { }
        }
        val versioned = Regex("^(lib.+\\.so)\\.[0-9][0-9.]*$")
        dir.list()?.forEach { name ->
            val base = versioned.find(name)?.groupValues?.get(1) ?: return@forEach
            val target = File(dir, base)
            if (!target.exists()) {
                File(dir, name).copyTo(target)
                target.setReadable(true, false)
            }
        }
        marker.writeText(stamp)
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

        val libs = prepareLibs(ctx)
        L("Libs: ${libs.absolutePath} count=${libs.list()?.size}")

        val data = prepareData(ctx)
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

        val mem = ramMb.coerceIn(512, 4096)
        val smp = cpus.coerceIn(1, 4)

        val args = listOf(
            engine.absolutePath,
            "-L", data.absolutePath,
            "-M", "pc",
            "-accel", "tcg,thread=multi",
            "-cpu", "max",
            "-m", mem.toString(),
            "-smp", smp.toString(),
            "-drive", "file=${disk.absolutePath},format=raw,if=ide,index=0,media=disk",
            "-drive", "file=${iso.absolutePath},format=raw,if=ide,index=1,media=cdrom,readonly=on",
            "-boot", "order=dc",
            "-vga", "std",
            "-display", "none",
            "-vnc", "127.0.0.1:0"
        )
        L("Comando: ${args.joinToString(" ")}")

        try {
            val pb = ProcessBuilder(args)
            pb.directory(ctx.filesDir)
            val lp = listOf(libs.absolutePath, ctx.applicationInfo.nativeLibraryDir).joinToString(":")
            pb.environment()["LD_LIBRARY_PATH"] = lp
            pb.environment()["SDL_VIDEODRIVER"] = "dummy"
            pb.environment()["QEMU_AUDIO_DRV"] = "none"
            pb.redirectErrorStream(true)
            val outFile = logFile(ctx)
            outFile.writeText(log.toString())
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(outFile))
            process = pb.start()
            Thread.sleep(2500)
            if (process?.isAlive != true) {
                val code = runCatching { process?.exitValue() }.getOrNull()
                outFile.appendText("\nQEMU terminato subito. exitCode=$code\n")
            } else {
                outFile.appendText("\nQEMU ancora in esecuzione dopo 2.5s\n")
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
