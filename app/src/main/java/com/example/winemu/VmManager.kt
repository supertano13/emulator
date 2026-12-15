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
        runCatching { logFile(ctx).readLines().takeLast(15).joinToString("\n") }.getOrDefault("")

    /** Copia nei file dell'app i BIOS/ROM di QEMU messi in assets/qemu-data. */
    private fun prepareData(ctx: Context): File {
        val dir = File(ctx.filesDir, "qemu-data")
        val marker = File(dir, ".ok")
        if (!marker.exists()) {
            dir.mkdirs()
            ctx.assets.list("qemu-data")?.forEach { name ->
                ctx.assets.open("qemu-data/$name").use { i ->
                    File(dir, name).outputStream().use { o -> i.copyTo(o) }
                }
            }
            marker.writeText("ok")
        }
        return dir
    }

    @Synchronized
    fun start(ctx: Context, ramMb: Int, diskGb: Int, cpus: Int) {
        if (isRunning()) return
        val data = prepareData(ctx)

        val disk = diskFile(ctx)
        if (!disk.exists()) {
            // file "sparse": occupa spazio reale solo man mano che Windows scrive
            RandomAccessFile(disk, "rw").use { it.setLength(diskGb * 1024L * 1024L * 1024L) }
        }

        val args = listOf(
            engineFile(ctx).absolutePath,
            "-L", data.absolutePath,
            "-machine", "pc",
            "-accel", "tcg,thread=multi",
            "-cpu", "max",
            "-m", ramMb.toString(),
            "-smp", cpus.toString(),
            "-drive", "file=${disk.absolutePath},format=raw,if=ide,index=0",
            "-drive", "file=${isoFile(ctx).absolutePath},media=cdrom,if=ide,index=1,readonly=on",
            "-boot", "order=dc",
            "-vga", "std",
            "-usb", "-device", "usb-tablet",
            "-netdev", "user,id=n0",
            "-device", "e1000,netdev=n0,romfile=",
            "-display", "none",
            "-vnc", "127.0.0.1:0"
        )

        val pb = ProcessBuilder(args)
        pb.environment()["LD_LIBRARY_PATH"] = ctx.applicationInfo.nativeLibraryDir
        pb.redirectErrorStream(true)
        pb.redirectOutput(logFile(ctx))
        process = pb.start()
    }

    fun stop() {
        process?.destroy()
        process = null
    }
}
