package net.dexxicon.reader.core.data.profile

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.common.profile.ProfileSpace
import okio.Path.Companion.toOkioPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** issue #937 — the list of profiles, their PINs, and what's left when its file is missing or broken. */
@RunWith(RobolectricTestRunner::class)
class ProfileRegistryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var clock = 1_000_000L
    private val path by lazy { folder.root.resolve("profiles.json").toOkioPath() }

    private fun registry() = ProfileRegistry(path, now = { clock })

    @Test
    fun `an app from before profiles has one, with the app's own files, and nothing is written`() {
        val list = registry().current
        assertThat(list.profiles).containsExactly(Profile(ProfileSpace.FIRST, "My profile"))
        assertThat(list.activeId).isEqualTo(ProfileSpace.FIRST)
        assertThat(list.several).isFalse()
        assertThat(folder.root.list()).isEmpty()
    }

    @Test
    fun `profiles and the active one are still there at the next start`() {
        val kids = registry().run {
            edit(ProfileSpace.FIRST, "  Alex  ", 2)
            create("Kids", 1).also { activate(it.id) }
        }
        val next = registry().current
        assertThat(next.profiles.map { it.name }).containsExactly("Alex", "Kids").inOrder()
        assertThat(next.active).isEqualTo(kids)
        assertThat(kids.id).matches("[0-9a-f]{8}")
    }

    @Test
    fun `a PIN is never kept as it was typed`() {
        val r = registry()
        r.setPin(ProfileSpace.FIRST, "4821")
        assertThat(folder.root.resolve("profiles.json").readText()).doesNotContain("4821")
        assertThat(registry().checkPin(ProfileSpace.FIRST, "4821")).isEqualTo(PinCheck.Right)
        assertThat(registry().checkPin(ProfileSpace.FIRST, "4822")).isEqualTo(PinCheck.Wrong)
    }

    @Test
    fun `after five wrong tries there's a wait that closing the app doesn't end`() {
        registry().setPin(ProfileSpace.FIRST, "4821")
        repeat(4) { assertThat(registry().checkPin(ProfileSpace.FIRST, "0000")).isEqualTo(PinCheck.Wrong) }
        assertThat(registry().checkPin(ProfileSpace.FIRST, "0000")).isEqualTo(PinCheck.Wait(30))

        clock += 10_000
        assertThat(registry().checkPin(ProfileSpace.FIRST, "4821")).isEqualTo(PinCheck.Wait(20))

        clock += 20_000
        assertThat(registry().waitLeft(ProfileSpace.FIRST)).isNull()
        assertThat(registry().checkPin(ProfileSpace.FIRST, "4821")).isEqualTo(PinCheck.Right)
    }

    @Test
    fun `the right PIN forgets the wrong tries before it`() {
        val r = registry()
        r.setPin(ProfileSpace.FIRST, "4821")
        repeat(4) { r.checkPin(ProfileSpace.FIRST, "0000") }
        r.checkPin(ProfileSpace.FIRST, "4821")
        assertThat(r.checkPin(ProfileSpace.FIRST, "0000")).isEqualTo(PinCheck.Wrong)
    }

    @Test
    fun `a clock set back doesn't lock anyone out for longer`() {
        val r = registry()
        r.setPin(ProfileSpace.FIRST, "4821")
        repeat(5) { r.checkPin(ProfileSpace.FIRST, "0000") }
        clock -= 24 * 60 * 60 * 1000L
        assertThat(r.checkPin(ProfileSpace.FIRST, "4821")).isEqualTo(PinCheck.Right)
    }

    @Test
    fun `the first profile and the open one can't be removed`() {
        val r = registry()
        val kids = r.create("Kids", 1)
        r.activate(kids.id)
        assertThat(r.remove(ProfileSpace.FIRST)).isFalse()
        assertThat(r.remove(kids.id)).isFalse()
        r.activate(ProfileSpace.FIRST)
        assertThat(r.remove(kids.id)).isTrue()
        assertThat(registry().current.profiles).hasSize(1)
    }

    @Test
    fun `asking at start needs a second profile`() {
        val r = registry()
        r.setAskAtStart(true)
        assertThat(r.current.asksAt(clock)).isFalse()
        r.create("Kids", 1)
        assertThat(r.current.asksAt(clock)).isTrue()
    }

    @Test
    fun `a broken list is put aside, not written over`() {
        path.toFile().writeText("{ not json")
        val r = registry()
        assertThat(r.current.profiles).hasSize(1)
        r.create("Kids", 1)
        assertThat(folder.root.resolve("profiles.json.unreadable").readText()).isEqualTo("{ not json")
    }
}
