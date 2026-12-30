package net.dexxicon.reader.shared.profile

import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory
import net.dexxicon.reader.core.common.profile.profileSupportDirectory
import net.dexxicon.reader.core.data.profile.ProfileRegistry
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.di.PlatformContext
import net.dexxicon.reader.shared.di.createAppContainer
import net.dexxicon.reader.shared.watchAppLifecycle
import okio.Path.Companion.toPath
import platform.Foundation.NSFileManager
import platform.Foundation.NSRecursiveLock

/**
 * issue #937 — the app's container on iOS, which belongs to the profile it was made for. iOS has
 * no way to start an app again, so changing profiles closes the container and makes another; the
 * app is drawn afresh from it, and Swift's own objects ask for theirs again ([onOpened]).
 */
internal object OpenProfile : ProfileHost {
    private val lock = NSRecursiveLock()
    private val _container = MutableStateFlow<AppContainer?>(null)
    val container: StateFlow<AppContainer?> = _container.asStateFlow()

    private val listeners = mutableListOf<() -> Unit>()

    @OptIn(ExperimentalTime::class)
    val registry: ProfileRegistry by lazy {
        ProfileRegistry(
            path = "${profileDocumentsDirectory(ProfileSpace.FIRST)}/${ProfileRegistry.FILE_NAME}".toPath(),
            now = { Clock.System.now().toEpochMilliseconds() },
        )
    }

    /** The open profile's container, made the first time anything needs it. */
    fun current(): AppContainer = _container.value ?: locked {
        _container.value ?: open().also { _container.value = it }
    }

    /** [onOpened] runs each time another profile has been opened, on the main thread. */
    fun onOpened(onOpened: () -> Unit) {
        listeners += onOpened
    }

    @OptIn(DelicateCoilApi::class)
    private fun open(): AppContainer {
        val profile = registry.current.active.id
        ProfileSpace.active = profile
        ProfileCookies.follow(profile)
        return createAppContainer(PlatformContext()).also { container ->
            // issue #173 — Coil3's Android integration auto-discovers a `SingletonImageLoader
            // .Factory` by checking whether `Application` implements it (see
            // `DexxiconApplication.newImageLoader`); there's no such auto-detection on iOS (or any
            // other non-Android target), so without registering one explicitly here, the first
            // `AsyncImage` call lazily builds a bare default `ImageLoader` with no network fetcher
            // at all — every cover request fails silently. `container.imageLoader` already wires
            // Coil to this same `AppContainer`'s authenticated Ktor client (see that property's
            // own doc comment on why cover images reuse it rather than a second, unauthenticated
            // one). `setUnsafe` replaces the loader of a profile open before (issue #937).
            SingletonImageLoader.setUnsafe { container.imageLoader }
            // issue #534 — reading time stops while the app is in the background.
            watchAppLifecycle(container.readingSessions)
        }
    }

    /** The old container's downloads end with it ([AppContainer.close]). */
    override suspend fun stopWork() = Unit

    override suspend fun reopen() = withContext(Dispatchers.Main) {
        locked {
            val old = _container.value
            old?.close()
            val next = open()
            if (old != null) {
                // Set once by Swift, for the one player and the one screen there are.
                next.onMiniPlayerPlayPause = old.onMiniPlayerPlayPause
                next.onMiniPlayerDismiss = old.onMiniPlayerDismiss
                next.onMiniPlayerReopen = old.onMiniPlayerReopen
                next.playerActions = old.playerActions
            }
            _container.value = next
        }
        listeners.toList().forEach { it() }
    }

    @OptIn(ExperimentalForeignApi::class)
    override suspend fun deleteFiles(id: String) = withContext(Dispatchers.Default) {
        if (id == ProfileSpace.FIRST || id == ProfileSpace.active) return@withContext
        val files = NSFileManager.defaultManager
        files.removeItemAtPath(profileDocumentsDirectory(id), error = null)
        files.removeItemAtPath(profileSupportDirectory(id), error = null)
        CredentialStore(id).clearProfile()
    }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}
