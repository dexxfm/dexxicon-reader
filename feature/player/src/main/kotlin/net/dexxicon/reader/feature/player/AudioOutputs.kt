package net.dexxicon.reader.feature.player

import android.media.AudioDeviceInfo

/** What the output picker needs of an `AudioDeviceInfo`, kept plain so it can be tested. */
internal data class OutputPort(
    val id: Int,
    val type: Int,
    val address: String = "",
    val name: String? = null,
)

internal enum class OutputKind { SPEAKER, BLUETOOTH, WIRED, USB }

/** One row of the picker. [id] is -1 for the built-in speaker when the system names none. */
internal data class OutputRow(val id: Int, val label: String, val kind: OutputKind)

private const val SPEAKER_LABEL = "Phone speaker"

/** The kinds of output the picker offers, or null for one it leaves out (earpiece, calls…). */
internal fun outputKindOf(type: Int): OutputKind? = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputKind.SPEAKER
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    // issue #444 — hearing aids play media too.
    AudioDeviceInfo.TYPE_HEARING_AID,
    -> OutputKind.BLUETOOTH
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    -> OutputKind.WIRED
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_DEVICE,
    -> OutputKind.USB
    else -> null
}

private fun OutputPort.label(kind: OutputKind): String = when (kind) {
    OutputKind.SPEAKER -> SPEAKER_LABEL
    OutputKind.BLUETOOTH -> name?.takeIf { it.isNotBlank() } ?: "Bluetooth"
    OutputKind.WIRED -> "Wired headphones"
    OutputKind.USB -> "USB audio"
}

/**
 * The picker's rows: the phone speaker first, then each other output once. Earbuds that connect
 * both ways (classic Bluetooth and LE Audio) are listed twice by Android under one name, and
 * show as one row.
 */
internal fun outputRows(ports: List<OutputPort>): List<OutputRow> {
    val speaker = ports.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    val rows = mutableListOf(OutputRow(speaker?.id ?: -1, SPEAKER_LABEL, OutputKind.SPEAKER))
    for (port in ports) {
        val kind = outputKindOf(port.type)?.takeIf { it != OutputKind.SPEAKER } ?: continue
        val label = port.label(kind)
        if (rows.none { it.label == label }) rows += OutputRow(port.id, label, kind)
    }
    return rows
}

/**
 * issue #444 — the row for the output media is playing on, given as the system names it (Android
 * 13 and later): by type and address, which may be a second listing of a row's device.
 */
internal fun rowForRoute(type: Int, address: String, ports: List<OutputPort>, rows: List<OutputRow>): OutputRow? {
    if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return rows.firstOrNull { it.kind == OutputKind.SPEAKER }
    val port = ports.firstOrNull { it.type == type && it.address == address }
        ?: ports.firstOrNull { it.type == type }
        ?: return null
    val kind = outputKindOf(port.type) ?: return null
    return rows.firstOrNull { it.id == port.id } ?: rows.firstOrNull { it.label == port.label(kind) }
}

/**
 * Before Android 13 the system only says whether classic Bluetooth or a wired headset is on,
 * which is the best guess there.
 */
internal fun rowForLegacyRoute(bluetoothOn: Boolean, wiredOn: Boolean, rows: List<OutputRow>): OutputRow? = when {
    bluetoothOn -> rows.firstOrNull { it.kind == OutputKind.BLUETOOTH }
    wiredOn -> rows.firstOrNull { it.kind == OutputKind.WIRED || it.kind == OutputKind.USB }
    else -> null
} ?: rows.firstOrNull { it.kind == OutputKind.SPEAKER }
