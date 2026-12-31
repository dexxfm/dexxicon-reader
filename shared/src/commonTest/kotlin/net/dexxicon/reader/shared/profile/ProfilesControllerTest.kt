package net.dexxicon.reader.shared.profile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.data.profile.Profile
import net.dexxicon.reader.core.data.profile.ProfileRegistry
import okio.FileSystem

/** issue #937 — what happens, in what order, when the profile changes, and when the app asks who's reading. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfilesControllerTest {
    private val file = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "profiles-${Random.nextLong()}" / "profiles.json"
    private var clock = 1_000_000L
    private val registry = ProfileRegistry(file, now = { clock })
    private val steps = mutableListOf<String>()

    private val host = object : ProfileHost {
        override suspend fun stopWork() { steps += "stop work in ${registry.current.activeId}" }
        override suspend fun reopen() { steps += "reopen as ${registry.current.activeId}" }
        override suspend fun deleteFiles(id: String) { steps += "delete $id" }
    }

    private fun TestScope.controller(active: String = "") = ProfilesController(
        registry, host, active, this, now = { clock }, stopPlayback = { steps += "stop the player" },
    )

    @Test
    fun theOldProfilesWorkStopsBeforeTheNewOneOpens() = runTest {
        val kids = registry.create("Kids", 1)
        val profiles = controller()

        profiles.open(kids)
        assertEquals(kids, profiles.opening.value)
        advanceUntilIdle()

        assertEquals(listOf("stop the player", "stop work in ", "reopen as ${kids.id}"), steps)
    }

    @Test
    fun aSecondTapWhileOneOpensDoesNothing() = runTest {
        val kids = registry.create("Kids", 1)
        val other = registry.create("Sam", 2)
        val profiles = controller()

        profiles.open(kids)
        profiles.open(other)
        advanceUntilIdle()

        assertEquals(kids.id, registry.current.activeId)
    }

    @Test
    fun askingAtStartEndsWithPickingTheOpenProfile() = runTest {
        registry.create("Kids", 1)
        registry.setAskAtStart(true)
        val profiles = controller()

        profiles.appOpened(fresh = true)
        assertTrue(profiles.asking.value)
        profiles.open(profiles.active)

        assertFalse(profiles.asking.value)
        assertNull(profiles.opening.value)
        assertTrue(steps.isEmpty())
    }

    @Test
    fun turningTheScreenDoesNotAskAgain() = runTest {
        registry.create("Kids", 1)
        registry.setAskAtStart(true)
        val profiles = controller()
        profiles.appOpened(fresh = true)
        profiles.open(profiles.active)

        profiles.appOpened(fresh = false)

        assertFalse(profiles.asking.value)
    }

    @Test
    fun theStartRightAfterASwitchDoesNotAsk() = runTest {
        val kids = registry.create("Kids", 1)
        registry.setAskAtStart(true)
        registry.activate(kids.id)
        clock += 3_000

        val profiles = controller(kids.id)
        profiles.appOpened(fresh = true)
        assertFalse(profiles.asking.value)

        clock += 60_000
        profiles.appOpened(fresh = true)
        assertTrue(profiles.asking.value)
    }

    @Test
    fun deletingTakesTheFilesTooButNeverTheOpenProfiles() = runTest {
        val kids = registry.create("Kids", 1)
        val profiles = controller()

        profiles.delete(profiles.active)
        profiles.delete(kids)
        advanceUntilIdle()

        assertEquals(listOf("delete ${kids.id}"), steps)
        assertEquals(1, registry.current.profiles.size)
    }

    @Test
    fun aNewProfileGetsAColourNobodyHas() {
        val taken = listOf(Profile("", "Alex", 0), Profile("a", "Kids", 1))
        assertEquals(2, nextProfileColor(taken))
        assertEquals(0, nextProfileColor(profileColors.indices.map { Profile("$it", "p$it", it) }))
    }

    @Test
    fun theInitialIsOneLetterOrOneEmoji() {
        assertEquals("K", profileInitial(" kids"))
        assertEquals("\uD83E\uDD8A", profileInitial("\uD83E\uDD8A Fox"))
        assertEquals("?", profileInitial("  "))
    }

    @Test
    fun onlyAnAddedProfileThatIsntOpenCanBeDeleted() {
        val first = Profile("", "Alex")
        val kids = Profile("a", "Kids")
        assertNotNull(whyNotDelete(first, active = false))
        assertNotNull(whyNotDelete(kids, active = true))
        assertNull(whyNotDelete(kids, active = false))
    }
}
