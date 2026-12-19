package net.dexxicon.reader.shared.reader.xray

import com.google.common.truth.Truth.assertThat
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import org.junit.Test

/** issue #811, part 2 — Gemini Nano's errors as X-Ray handles them: wait, pause, halve, or give up on the piece. */
class GeminiNanoErrorsTest {
    @Test
    fun busyIsWaitedFor() {
        assertThat(GeminiNanoErrors.error(ErrorCode.BUSY)).isEqualTo(XRayModelError.BUSY)
    }

    @Test
    fun theDailyBatteryAllowancePausesUntilNextTime() {
        assertThat(GeminiNanoErrors.error(ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED)).isEqualTo(XRayModelError.QUOTA)
    }

    @Test
    fun beingInTheBackgroundWaitsForTheScreen() {
        assertThat(GeminiNanoErrors.error(ErrorCode.BACKGROUND_USE_BLOCKED)).isEqualTo(XRayModelError.BACKGROUND)
    }

    @Test
    fun aRequestTooLargeIsHalved() {
        assertThat(GeminiNanoErrors.error(ErrorCode.REQUEST_TOO_LARGE)).isEqualTo(XRayModelError.TOO_LONG)
    }

    @Test
    fun aModelThatWentAwayStopsTheReading() {
        listOf(ErrorCode.NOT_AVAILABLE, ErrorCode.NOT_SUPPORTED, ErrorCode.NEEDS_SYSTEM_UPDATE, ErrorCode.AICORE_INCOMPATIBLE, ErrorCode.NOT_ENOUGH_DISK_SPACE)
            .forEach { assertThat(GeminiNanoErrors.error(it)).isEqualTo(XRayModelError.UNAVAILABLE) }
    }

    @Test
    fun anythingElseIsAFailedAnswer() {
        listOf(ErrorCode.UNKNOWN, ErrorCode.RESPONSE_GENERATION_ERROR, ErrorCode.RESPONSE_PROCESSING_ERROR, 12345)
            .forEach { assertThat(GeminiNanoErrors.error(it)).isEqualTo(XRayModelError.OTHER) }
    }
}
