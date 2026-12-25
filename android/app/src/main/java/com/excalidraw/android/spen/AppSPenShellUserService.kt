package com.excalidraw.android.spen

import android.content.Context
import android.os.RemoteException
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Shizuku UserService running in shell (UID 2000) process — No Root required.
 * Streams kernel EV_SW (SW_PEN_INSERTED) interrupts via `getevent -l` and launches
 * Excalidraw Sketch immediately via `am start` with optional screen wakeup.
 */
class AppSPenShellUserService : IAppSPenShellService.Stub {

    @Suppress("unused")
    constructor() : super()

    @Suppress("unused", "UNUSED_PARAMETER")
    constructor(context: Context) : super()

    private val watching = AtomicBoolean(false)
    @Volatile private var watchProcess: Process? = null
    @Volatile private var watchThread: Thread? = null

    override fun destroy() {
        stopWatching()
        exitProcess(0)
    }

    override fun startWatching(callback: IAppSPenCallback?): String {
        stopWatching()
        if (callback == null) return "ERROR: callback null"

        val targetPath = discoverPenEventDevice()
        val cmd = if (targetPath != null) {
            arrayOf("getevent", "-l", targetPath)
        } else {
            arrayOf("getevent", "-l")
        }

        watching.set(true)
        watchThread = Thread({
            try {
                safeStatus(callback, "Đang nghe ${targetPath ?: "EV_SW"}")
                val proc = ProcessBuilder(*cmd)
                    .redirectErrorStream(true)
                    .start()
                watchProcess = proc

                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    while (watching.get()) {
                        val line = reader.readLine() ?: break
                        val parsed = parseSwitchLine(line)
                        if (parsed != null) {
                            try {
                                callback.onPenSwitch(parsed.first, parsed.second, line.trim())
                            } catch (_: RemoteException) {
                                break
                            }
                        }
                    }
                }
                runCatching { proc.waitFor() }
            } catch (_: Exception) {
                // ignore when stopped
            } finally {
                watching.set(false)
                watchProcess = null
            }
        }, "Excalidraw-SPen-Evdev").apply {
            isDaemon = true
            start()
        }

        return targetPath ?: "ALL_DEVICES"
    }

    override fun stopWatching() {
        watching.set(false)
        watchProcess?.let { proc ->
            runCatching { proc.destroy() }
            runCatching { proc.destroyForcibly() }
        }
        watchProcess = null
        watchThread?.interrupt()
        watchThread = null
    }

    override fun launchExcalidraw(componentName: String?, wakeScreen: Boolean): Boolean {
        if (componentName.isNullOrBlank()) return false
        return try {
            if (wakeScreen) {
                runCommand("input keyevent 224")
            }
            val out = runCommand(
                "am start --activity-single-top --activity-reorder-to-front --activity-clear-top -n $componentName --ez spen_auto_launch true"
            )
            !out.contains("Error:", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    override fun copyRecentScreenshotTo(destPath: String?, maxAgeSeconds: Long): String {
        if (destPath.isNullOrBlank()) return ""
        return try {
            val nowMs = System.currentTimeMillis()
            val maxAgeMs = maxAgeSeconds.coerceIn(5L, 120L) * 1000L
            val dirs = listOf(
                java.io.File("/storage/emulated/0/Pictures/Screenshots"),
                java.io.File("/storage/emulated/0/DCIM/Screenshots")
            )
            var newest: java.io.File? = null
            var newestTime = 0L
            for (dir in dirs) {
                if (!dir.isDirectory) continue
                val files = dir.listFiles() ?: continue
                for (f in files) {
                    if (!f.isFile) continue
                    val n = f.name.lowercase()
                    if (n.startsWith(".") || n.contains(".pending")) continue
                    if (!(n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp"))) continue
                    if (f.length() < 1024L) continue
                    val mt = f.lastModified()
                    val age = nowMs - mt
                    if (age in -3_000L..maxAgeMs && mt > newestTime) {
                        newest = f
                        newestTime = mt
                    }
                }
            }
            val target = newest ?: return ""
            val dest = java.io.File(destPath)
            dest.parentFile?.mkdirs()
            target.inputStream().use { input ->
                dest.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            "$newestTime|${target.name}"
        } catch (_: Exception) {
            ""
        }
    }

    private fun discoverPenEventDevice(): String? {
        val out = runCommand("getevent -lp")
        var currentDev: String? = null
        var currentName = ""
        var hasPenSwitch = false
        var fallbackDev: String? = null

        fun checkPrev(): String? {
            val dev = currentDev ?: return null
            if (hasPenSwitch) return dev
            val lower = currentName.lowercase()
            if (fallbackDev == null && (lower.contains("sec_e-pen") || lower.contains("epen") || lower == "w1")) {
                fallbackDev = dev
            }
            return null
        }

        for (line in out.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("add device")) {
                checkPrev()?.let { return it }
                currentDev = t.substringAfter(":").trim()
                currentName = ""
                hasPenSwitch = false
            } else if (t.startsWith("name:")) {
                currentName = t.substringAfter("name:").trim().trim('"')
            } else if (t.contains("SW_PEN_INSERTED") || t.contains("0013") || t.contains("001a")) {
                hasPenSwitch = true
            }
        }
        checkPrev()?.let { return it }
        return fallbackDev
    }

    private fun parseSwitchLine(line: String): Pair<String, String>? {
        val trimmed = line.trim()
        if (!trimmed.contains("EV_SW")) return null
        val parts = trimmed.split(Regex("\\s+"))
        var idx = if (parts.isNotEmpty() && parts[0].startsWith("/dev/")) 1 else 0
        if (parts.size < idx + 3) return null
        if (parts[idx].removeSuffix(":") != "EV_SW") return null
        var code = parts[idx + 1]
        var value = parts[idx + 2]
        if (code == "SW" && parts.size >= idx + 4) {
            code = parts[idx + 2]
            value = parts[idx + 3]
        }
        return code to value
    }

    private fun runCommand(command: String): String {
        return try {
            val proc = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val text = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor()
            text
        } catch (e: Exception) {
            "ERROR: ${e.message}"
        }
    }

    private fun safeStatus(callback: IAppSPenCallback, msg: String) {
        try {
            callback.onStatus(msg)
        } catch (_: RemoteException) {
            // ignore
        }
    }
}
