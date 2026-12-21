package net.dexxicon.reader.shared.reader.xray

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * issue #848 — Apple Intelligence on this iPhone, from `SystemLanguageModel.default.availability`
 * as Swift reports it (a code: [AVAILABLE] or the reason it's unavailable). Pure, so it's tested on
 * its own. Only a phone that can't have it ([NOT_ELIGIBLE], or no Foundation Models at all) is
 * [NONE] and gets X-Ray's own model offer; every other reason waits for Apple's.
 */
enum class AppleAiStatus {
    /** Ready: X-Ray reads with it. */
    READY,

    /** Its model is still downloading, or a reason newer than this app: X-Ray waits. */
    GETTING_READY,

    /** Switched off in Settings: X-Ray waits, and says where to turn it on. */
    TURNED_OFF,

    /** This phone can't have it: X-Ray's own model (6 GB phones and up) or the plain way. */
    NONE,
    ;

    /** The phone's own AI as X-Ray picks how to read; [model] answers once it's ready, [wait] follows it till then. */
    fun builtIn(model: () -> XRayModel, wait: () -> XRayBuiltInDownload): XRayBuiltIn = when (this) {
        READY -> XRayBuiltIn.Ready(model())
        GETTING_READY, TURNED_OFF -> XRayBuiltIn.Coming(model(), wait())
        NONE -> XRayBuiltIn.None
    }

    companion object {
        /** No Foundation Models: before iOS 26, or Swift handed nothing over. */
        const val NO_FRAMEWORK = -1
        const val AVAILABLE = 0

        /** `.unavailable(.deviceNotEligible)`. */
        const val NOT_ELIGIBLE = 1

        /** `.unavailable(.appleIntelligenceNotEnabled)`. */
        const val NOT_ENABLED = 2

        /** `.unavailable(.modelNotReady)`. */
        const val NOT_READY = 3

        /** `.unavailable` for a reason this app doesn't know. */
        const val OTHER = 4

        fun of(code: Int): AppleAiStatus = when (code) {
            AVAILABLE -> READY
            NOT_ELIGIBLE, NO_FRAMEWORK -> NONE
            NOT_ENABLED -> TURNED_OFF
            else -> GETTING_READY
        }

        /**
         * issue #874 — [code] in words, with the code, for the log and Report a problem's device
         * block, so a report says what X-Ray saw (issue #871 hung on this).
         */
        fun describe(code: Int): String = when (code) {
            NO_FRAMEWORK -> "not on this iOS version (needs iOS 26)"
            AVAILABLE -> "available"
            NOT_ELIGIBLE -> "this device can't run it"
            NOT_ENABLED -> "turned off in Settings"
            NOT_READY -> "its model is still downloading"
            else -> "unavailable for a reason this app doesn't know"
        } + " (code $code)"

        /** What the download pill shows while X-Ray waits. A phone that stops being eligible (it can't) still waits. */
        fun state(code: Int): XRayModelState = when (of(code)) {
            READY -> XRayModelState.Ready(0)
            TURNED_OFF -> XRayModelState.Waiting(XRayWaitReason.TURNED_OFF)
            GETTING_READY, NONE -> XRayModelState.Waiting(XRayWaitReason.GETTING_READY)
        }
    }
}

/**
 * issue #848 — waiting for Apple Intelligence on an iPhone that has it but not ready. Apple gives
 * apps no way to start its download or turn it on, so X-Ray only looks again: every [pollMs] while
 * it's turned on and waiting, on the open book's [scope] (it stops when the book closes, and once
 * it's ready). Asking is a property read, so it costs next to nothing. The pill says why it waits.
 */
class XRayAppleWait(
    private val availability: () -> Int,
    private val scope: CoroutineScope,
    private val pollMs: Long = POLL_MS,
) : XRayBuiltInDownload {
    private val _state = MutableStateFlow(AppleAiStatus.state(availability()))
    override val state: StateFlow<XRayModelState> = _state.asStateFlow()
    private var job: Job? = null

    override fun start() {
        if (_state.value is XRayModelState.Ready || job?.isActive == true) return
        job = scope.launch {
            while (true) {
                val now = AppleAiStatus.state(availability())
                _state.value = now
                if (now is XRayModelState.Ready) break
                delay(pollMs)
            }
        }
    }

    override suspend fun awaitReady() {
        state.first { it is XRayModelState.Ready }
    }

    companion object {
        const val POLL_MS = 5_000L
    }
}
