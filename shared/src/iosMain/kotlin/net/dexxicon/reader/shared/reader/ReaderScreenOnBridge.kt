package net.dexxicon.reader.shared.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ReaderPreferencesStore
import net.dexxicon.reader.shared.reader.readalong.ScreenOnRequests

class ReaderScreenOnBridge internal constructor(preferences: ReaderPreferencesStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val owner = Any()
    private val controller = ReaderScreenOnController(scope) { ScreenOnRequests.set(owner, it) }

    init {
        scope.launch {
            preferences.preferences.collect { controller.setEnabled(it.keepScreenOnWhileReading) }
        }
    }

    fun setForeground(foreground: Boolean) = controller.setForeground(foreground)
    fun activity() = controller.activity()
    fun close() {
        controller.setForeground(false)
        scope.cancel()
    }
}
