package net.dexxicon.reader.shared.profile

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.profile.PinCheck
import net.dexxicon.reader.core.data.profile.Profile
import net.dexxicon.reader.core.data.profile.ProfileList
import net.dexxicon.reader.core.data.profile.ProfileRegistry

/** issue #937 — what each platform does to change profiles. */
interface ProfileHost {
    /** Stops the background work of the open profile, before another becomes the active one. */
    suspend fun stopWork()

    /** Opens the app again as the active profile. On Android it doesn't return: the app restarts. */
    suspend fun reopen()

    /** Deletes everything profile [id] has on this device. */
    suspend fun deleteFiles(id: String)
}

/** issue #937 — the profiles as the screens use them: who there is, switching, and PINs. */
class ProfilesController(
    private val registry: ProfileRegistry,
    private val host: ProfileHost,
    /** The profile the app is running as. */
    val activeId: String,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val stopPlayback: () -> Unit,
) {
    val list: StateFlow<ProfileList> = registry.state

    private val _asking = MutableStateFlow(false)

    /** "Who's reading?", because the app was just opened with that turned on. */
    val asking: StateFlow<Boolean> = _asking.asStateFlow()

    private val _opening = MutableStateFlow<Profile?>(null)

    /** The profile being switched to, while that takes its moment. */
    val opening: StateFlow<Profile?> = _opening.asStateFlow()

    private var seen = false

    val active: Profile get() = list.value.find(activeId) ?: list.value.active

    /**
     * The app came to the screen: [fresh] when it was opened, not brought back as it was (a
     * rotation, or Android restoring it).
     */
    fun appOpened(fresh: Boolean) {
        if (fresh || !seen) _asking.value = registry.current.asksAt(now())
        seen = true
    }

    /** Opens [profile]; its PIN, if it has one, has been given by now. */
    fun open(profile: Profile) {
        if (_opening.value != null) return
        if (profile.id == activeId) {
            _asking.value = false
            return
        }
        _opening.value = profile
        scope.launch {
            stopPlayback()
            // The player saves its place as it stops.
            delay(SAVE_PLACE_MS)
            runCatching { host.stopWork() }
            registry.activate(profile.id)
            host.reopen()
        }
    }

    fun checkPin(profile: Profile, pin: String): PinCheck = registry.checkPin(profile.id, pin)

    fun waitLeft(profile: Profile): Int? = registry.waitLeft(profile.id)

    fun create(name: String, color: Int): Profile = registry.create(name, color)

    fun edit(profile: Profile, name: String, color: Int) = registry.edit(profile.id, name, color)

    fun setPin(profile: Profile, pin: String) = registry.setPin(profile.id, pin)

    fun removePin(profile: Profile) = registry.removePin(profile.id)

    fun setAskAtStart(on: Boolean) = registry.setAskAtStart(on)

    fun canDelete(profile: Profile): Boolean = registry.canRemove(profile.id)

    fun delete(profile: Profile) {
        if (registry.remove(profile.id)) scope.launch { runCatching { host.deleteFiles(profile.id) } }
    }

    private companion object {
        const val SAVE_PLACE_MS = 600L
    }
}
