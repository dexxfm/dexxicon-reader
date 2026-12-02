package net.dexxicon.reader.feature.player

import android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
import android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
import android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
import android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
import android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
import android.media.AudioDeviceInfo.TYPE_HEARING_AID
import android.media.AudioDeviceInfo.TYPE_USB_HEADSET
import android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AudioOutputsTest {
    private val speaker = OutputPort(1, TYPE_BUILTIN_SPEAKER)
    private val earpiece = OutputPort(2, TYPE_BUILTIN_EARPIECE)
    private val budsClassic = OutputPort(10, TYPE_BLUETOOTH_A2DP, "AA:BB", "Galaxy Buds")
    private val budsCalls = OutputPort(11, TYPE_BLUETOOTH_SCO, "AA:BB", "Galaxy Buds")
    private val budsLe = OutputPort(12, TYPE_BLE_HEADSET, "CC:DD", "Galaxy Buds")
    private val hearingAid = OutputPort(20, TYPE_HEARING_AID, "EE:FF", "Left aid")
    private val wired = OutputPort(30, TYPE_WIRED_HEADPHONES)
    private val usb = OutputPort(31, TYPE_USB_HEADSET)

    @Test
    fun `the speaker comes first, then each output once`() {
        val rows = outputRows(listOf(earpiece, budsClassic, budsCalls, budsLe, speaker, wired, usb))
        assertThat(rows.map { it.label })
            .containsExactly("Phone speaker", "Galaxy Buds", "Wired headphones", "USB audio").inOrder()
        assertThat(rows.first().id).isEqualTo(1)
    }

    @Test
    fun `a speaker the system doesn't name is still offered`() {
        assertThat(outputRows(emptyList())).containsExactly(OutputRow(-1, "Phone speaker", OutputKind.SPEAKER))
    }

    @Test
    fun `hearing aids are offered`() {
        assertThat(outputRows(listOf(speaker, hearingAid)).map { it.label }).contains("Left aid")
    }

    @Test
    fun `LE Audio earbuds mark the row their classic listing made`() {
        val ports = listOf(speaker, budsClassic, budsLe)
        val rows = outputRows(ports)
        assertThat(rowForRoute(TYPE_BLE_HEADSET, "CC:DD", ports, rows)?.id).isEqualTo(10)
    }

    @Test
    fun `a hearing aid in use is marked`() {
        val ports = listOf(speaker, hearingAid)
        assertThat(rowForRoute(TYPE_HEARING_AID, "EE:FF", ports, outputRows(ports))?.label).isEqualTo("Left aid")
    }

    @Test
    fun `the speaker in use is marked, named or not`() {
        assertThat(rowForRoute(TYPE_BUILTIN_SPEAKER, "", listOf(speaker), outputRows(listOf(speaker)))?.id).isEqualTo(1)
        assertThat(rowForRoute(TYPE_BUILTIN_SPEAKER, "", emptyList(), outputRows(emptyList()))?.id).isEqualTo(-1)
    }

    @Test
    fun `a route the picker doesn't offer marks nothing`() {
        val ports = listOf(speaker, earpiece)
        assertThat(rowForRoute(TYPE_BUILTIN_EARPIECE, "", ports, outputRows(ports))).isNull()
    }

    @Test
    fun `before Android 13 the old checks decide`() {
        val rows = outputRows(listOf(speaker, budsClassic, usb))
        assertThat(rowForLegacyRoute(bluetoothOn = true, wiredOn = false, rows)?.id).isEqualTo(10)
        assertThat(rowForLegacyRoute(bluetoothOn = false, wiredOn = true, rows)?.id).isEqualTo(31)
        assertThat(rowForLegacyRoute(bluetoothOn = false, wiredOn = false, rows)?.id).isEqualTo(1)
    }
}
