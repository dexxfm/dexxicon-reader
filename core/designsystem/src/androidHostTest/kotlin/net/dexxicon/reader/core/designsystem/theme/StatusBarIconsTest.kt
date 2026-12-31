package net.dexxicon.reader.core.designsystem.theme

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #922 — the clock and icons must stand out from the status bar behind them. */
class StatusBarIconsTest {

    @Test
    fun `light icons on the dark blue bar before Android 15, whatever the theme`() {
        for (sdk in 29..34) {
            assertThat(darkStatusBarIcons(darkTheme = false, sdk = sdk)).isFalse()
            assertThat(darkStatusBarIcons(darkTheme = true, sdk = sdk)).isFalse()
        }
    }

    @Test
    fun `icons follow the theme from Android 15`() {
        for (sdk in 35..37) {
            assertThat(darkStatusBarIcons(darkTheme = false, sdk = sdk)).isTrue()
            assertThat(darkStatusBarIcons(darkTheme = true, sdk = sdk)).isFalse()
        }
    }
}
