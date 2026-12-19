package net.dexxicon.reader.shared.reader.xray

import android.os.StatFs
import java.io.File

/** issue #811 — MemTotal from /proc/meminfo: what ActivityManager's totalMem reports, without a Context. */
internal actual fun xrayReportedMemory(): Long = runCatching {
    File("/proc/meminfo").useLines { lines ->
        lines.firstOrNull { it.startsWith("MemTotal:") }
            ?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull()?.times(1024)
    }
}.getOrNull() ?: 0L

internal actual fun xrayFreeBytes(path: String): Long? = runCatching {
    val dir = File(path).let { if (it.exists()) it else it.parentFile ?: it }
    StatFs(dir.absolutePath).availableBytes
}.getOrNull()
