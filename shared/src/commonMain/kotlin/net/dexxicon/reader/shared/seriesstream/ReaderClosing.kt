package net.dexxicon.reader.shared.seriesstream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * issue #643 — a finished comic's reader is still closing over the app, so the page between
 * issues waits before it asks anything. A question put up while the reader still covered the app
 * (iOS, with a server that answered quickly) was never shown, and the page under it stopped
 * responding. The platform says when the reader has gone ([gone]); should it never say, the
 * questions show after [limitMillis] anyway rather than never.
 */
internal class ReaderClosing(
    private val scope: CoroutineScope,
    private val limitMillis: Long = LIMIT_MILLIS,
) {
    private val _closing = MutableStateFlow(false)

    /** True from the last page until the reader has gone. */
    val closing: StateFlow<Boolean> = _closing.asStateFlow()

    private var limit: Job? = null

    /** Past the last page: the reader closes next. */
    fun finished() {
        limit?.cancel()
        _closing.value = true
        limit = scope.launch {
            delay(limitMillis)
            _closing.value = false
        }
    }

    /** The reader has gone. */
    fun gone() {
        limit?.cancel()
        limit = null
        _closing.value = false
    }

    private companion object {
        /** Well past any close animation (iOS takes about 0.3 s). */
        const val LIMIT_MILLIS = 3_000L
    }
}
