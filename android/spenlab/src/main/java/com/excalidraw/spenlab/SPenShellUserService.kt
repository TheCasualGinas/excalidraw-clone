package com.excalidraw.spenlab

import android.content.Context
import android.os.RemoteException
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged `shell` (UID 2000) process — NO ROOT required!
 * Because UID 2000 (`shell`) belongs to Linux group `input`, `getevent -l` can stream
 * hardware S Pen switch interrupts (`EV_SW SW_PEN_INSERTED`) with ~0ms latency, and
 * `am start` can launch apps from the background without BAL restrictions.
 */
class SPenShellUserService : ISPenShellService.Stub {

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

    override fun probeHardware(): String {
        val sb = StringBuilder()
        sb.appendLine("=== SHIZUKU SHELL HARDWARE PROBE ===")
        sb.appendLine("id: ${runCommand("id").trim()}")

        val penNode = discoverPenEventDevice()
        sb.appendLine("Detected S Pen evdev node: ${penNode ?: "(chưa thấy node tên pen — sẽ nghe tất cả EV_SW)"}")

        sb.appendLine("\n--- Input devices matching pen / w1 / SW ---")
        val geteventP = runCommand("getevent -lp")
        var currentDev = ""
        var currentName = ""
        val matchedBlocks = mutableListOf<String>()
        val blockBuf = StringBuilder()
        var blockInteresting = false

        fun flushBlock() {
            if (currentDev.isNotEmpty() && blockInteresting) {
                matchedBlocks.add("$currentDev ($currentName)\n${blockBuf.toString().trim()}")
            }
            blockBuf.setLength(0)
            blockInteresting = false
        }

        for (line in geteventP.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("add device")) {
                flushBlock()
                currentDev = trimmed.substringAfter(":").trim()
                currentName = ""
            } else if (trimmed.startsWith("name:")) {
                currentName = trimmed.substringAfter("name:").trim().trim('"')
                val lower = currentName.lowercase()
                if (lower.contains("pen") || lower.contains("w1") || lower.contains("stylus")) {
                    blockInteresting = true
                }
            } else if (trimmed.contains("SW_PEN") || trimmed.contains("0013") || trimmed.contains("001a") || trimmed.startsWith("SW ")) {
                blockInteresting = true
                blockBuf.appendLine("  $trimmed")
            }
        }
        flushBlock()

        if (matchedBlocks.isEmpty()) {
            sb.appendLine("(Không thấy SW_PEN trong getevent -lp; dump danh sách device:)")
            for (line in geteventP.lineSequence()) {
                val t = line.trim()
                if (t.startsWith("add device") || t.startsWith("name:")) {
                    sb.appendLine("  $t")
                }
            }
        } else {
            matchedBlocks.forEach { sb.appendLine(it) }
        }

        sb.appendLine("\n--- Sysfs S Pen nodes ---")
        val sysfsCandidates = listOf(
            "/sys/class/sec/sec_epen/epen_connection",
            "/sys/class/sec/sec_epen/epen_insert_state",
            "/sys/class/sec/sec_epen/epen_ble_charging_mode",
            "/sys/class/switch/w1/state",
            "/sys/devices/virtual/switch/w1/state"
        )
        for (path in sysfsCandidates) {
            val f = File(path)
            if (f.exists()) {
                val content = runCatching { f.readText().trim() }.getOrElse { "ERR: ${it.message}" }
                sb.appendLine("  $path = $content")
            }
        }
        val secEpenDir = File("/sys/class/sec/sec_epen")
        if (secEpenDir.isDirectory) {
            val names = secEpenDir.list()?.sorted()?.joinToString(", ").orEmpty()
            sb.appendLine("  /sys/class/sec/sec_epen entries: $names")
        }

        return sb.toString()
    }

    override fun startWatching(devicePath: String?, callback: ISPenCallback?): String {
        stopWatching()
        if (callback == null) return "ERROR: callback null"

        val targetPath = devicePath?.takeIf { it.isNotBlank() } ?: discoverPenEventDevice()
        val cmd = if (targetPath != null) {
            arrayOf("getevent", "-l", targetPath)
        } else {
            // Listen across all input devices and filter EV_SW in memory
            arrayOf("getevent", "-l")
        }

        watching.set(true)
        watchThread = Thread({
            try {
                safeLog(callback, "Bắt đầu chạy: ${cmd.joinToString(" ")}")
                val proc = ProcessBuilder(*cmd)
                    .redirectErrorStream(true)
                    .start()
                watchProcess = proc

                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    while (watching.get()) {
                        val line = reader.readLine() ?: break
                        val sw = EvdevPenParser.parseSwitchLine(line, targetPath.orEmpty())
                        if (sw != null) {
                            try {
                                callback.onPenEvent(sw.devicePath, sw.code, sw.value, sw.rawLine)
                            } catch (_: RemoteException) {
                                // Client died -> stop watching cleanly
                                break
                            }
                        } else if (line.contains("could not open", ignoreCase = true) ||
                            line.contains("Permission denied", ignoreCase = true)
                        ) {
                            safeLog(callback, "getevent err: $line")
                        }
                    }
                }
                val code = runCatching { proc.waitFor() }.getOrDefault(-1)
                safeLog(callback, "getevent kết thúc (exit=$code)")
            } catch (e: Exception) {
                if (watching.get()) {
                    safeLog(callback, "Lỗi getevent: ${e.message}")
                }
            } finally {
                watching.set(false)
                watchProcess = null
            }
        }, "Shizuku-SPen-Evdev").apply {
            isDaemon = true
            start()
        }

        return targetPath ?: "ALL_DEVICES (EV_SW)"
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

    override fun launchActivity(componentOrPkg: String?, wakeScreen: Boolean): Boolean {
        if (componentOrPkg.isNullOrBlank()) return false
        return try {
            if (wakeScreen) {
                runCommand("input keyevent 224") // KEYCODE_WAKEUP
            }
            val cmd = if (componentOrPkg.contains("/")) {
                "am start --activity-single-top --activity-reorder-to-front -n $componentOrPkg"
            } else {
                "monkey -p $componentOrPkg -c android.intent.category.LAUNCHER 1"
            }
            val out = runCommand(cmd)
            !out.contains("Error:", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun discoverPenEventDevice(): String? {
        val out = runCommand("getevent -lp")
        var currentDev: String? = null
        var currentName = ""
        var hasPenSwitch = false
        var fallbackPenNameDev: String? = null

        fun checkPrevious(): String? {
            val dev = currentDev ?: return null
            if (hasPenSwitch) return dev
            val lower = currentName.lowercase()
            if (fallbackPenNameDev == null &&
                (lower.contains("sec_e-pen") || lower.contains("epen") || lower == "w1")
            ) {
                fallbackPenNameDev = dev
            }
            return null
        }

        for (line in out.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("add device")) {
                checkPrevious()?.let { return it }
                currentDev = t.substringAfter(":").trim()
                currentName = ""
                hasPenSwitch = false
            } else if (t.startsWith("name:")) {
                currentName = t.substringAfter("name:").trim().trim('"')
            } else if (t.contains("SW_PEN_INSERTED") || t.contains("0013") || t.contains("001a")) {
                hasPenSwitch = true
            }
        }
        checkPrevious()?.let { return it }
        return fallbackPenNameDev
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

    private fun safeLog(callback: ISPenCallback, msg: String) {
        try {
            callback.onLog(msg)
        } catch (_: RemoteException) {
            // ignore
        }
    }
}
