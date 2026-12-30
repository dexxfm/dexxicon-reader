package net.dexxicon.reader.core.data.profile

import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.profile.ProfileSpace
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path

/**
 * issue #937 — the device's profiles, in one small file ([path]) that belongs to none of them.
 *
 * It's read at once, before anything else is opened, since which profile is active decides where
 * everything else is. With no file there's one profile, the first, which has the app's data from
 * before profiles: nobody updating sees anything change.
 *
 * Changes come from one screen at a time, on the main thread.
 */
class ProfileRegistry(
    private val path: Path,
    private val now: () -> Long,
    private val fs: FileSystem = FileSystem.SYSTEM,
    private val random: Random = Random.Default,
) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ProfileList> = _state.asStateFlow()

    val current: ProfileList get() = _state.value

    fun create(name: String, color: Int): Profile {
        val profile = Profile(newId(), tidy(name), color)
        change { it.copy(profiles = it.profiles + profile) }
        return profile
    }

    fun edit(id: String, name: String, color: Int) = changeOne(id) { it.copy(name = tidy(name), color = color) }

    fun setPin(id: String, pin: String) =
        changeOne(id) { it.copy(pin = ProfilePins.make(pin, random.nextBytes(16).toByteString())) }

    fun removePin(id: String) = changeOne(id) { it.copy(pin = null) }

    /** Tries [entered] for [id]; a profile with no PIN is always open. */
    fun checkPin(id: String, entered: String): PinCheck {
        val pin = current.find(id)?.pin ?: return PinCheck.Right
        val (result, noted) = ProfilePins.check(pin, entered, now())
        if (noted != pin) changeOne(id) { it.copy(pin = noted) }
        return result
    }

    fun waitLeft(id: String): Int? = current.find(id)?.pin?.let { ProfilePins.waitLeft(it, now()) }

    fun setAskAtStart(on: Boolean) = change { it.copy(askAtStart = on) }

    /** The app runs as [id] from its next start (Android) or its next container (iOS). */
    fun activate(id: String) = change { list ->
        if (list.find(id) == null) list else list.copy(activeId = id, switchedAt = now())
    }

    /**
     * Takes [id] off the list; its files are the caller's to delete. Never the active profile, nor
     * the first, whose files are the app's own.
     */
    fun remove(id: String): Boolean {
        if (!canRemove(id)) return false
        change { list -> list.copy(profiles = list.profiles.filter { it.id != id }) }
        return true
    }

    fun canRemove(id: String): Boolean =
        id != ProfileSpace.FIRST && id != current.activeId && current.find(id) != null

    private fun changeOne(id: String, change: (Profile) -> Profile) =
        change { list -> list.find(id)?.let { list.with(change(it)) } ?: list }

    private fun change(change: (ProfileList) -> ProfileList) {
        val next = change(current)
        if (next == current) return
        write(next)
        _state.value = next
    }

    private fun tidy(name: String): String =
        name.trim().replace(Regex("\\s+"), " ").take(ProfileList.MAX_NAME).trim().ifEmpty { ProfileList.DEFAULT_NAME }

    private fun newId(): String {
        while (true) {
            val id = random.nextBytes(4).toByteString().hex()
            if (current.find(id) == null) return id
        }
    }

    private fun read(): ProfileList {
        if (!fs.exists(path)) return ProfileList()
        return try {
            val list = json.decodeFromString<ProfileList>(fs.read(path) { readUtf8() })
            require(list.find(ProfileSpace.FIRST) != null) { "No first profile" }
            if (list.find(list.activeId) != null) list else list.copy(activeId = ProfileSpace.FIRST)
        } catch (e: Exception) {
            // Kept, not overwritten: it's the only record of whose folder is whose.
            Logger.w(TAG, "The profile list couldn't be read: ${e.message}")
            runCatching { fs.atomicMove(path, unreadable()) }
            ProfileList()
        }
    }

    private fun unreadable(): Path = requireNotNull(path.parent) / "${path.name}.unreadable"

    /** Written beside the file and moved over it, so a crash leaves the old list or the new one. */
    private fun write(list: ProfileList) {
        val folder = requireNotNull(path.parent)
        fs.createDirectories(folder)
        val fresh = folder / "${path.name}.new"
        fs.write(fresh) { writeUtf8(json.encodeToString(list)) }
        fs.atomicMove(fresh, path)
    }

    companion object {
        const val FILE_NAME = "profiles.json"
        private const val TAG = "ProfileRegistry"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
