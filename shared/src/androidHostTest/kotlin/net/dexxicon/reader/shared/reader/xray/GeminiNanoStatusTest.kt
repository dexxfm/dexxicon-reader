package net.dexxicon.reader.shared.reader.xray

import com.google.common.truth.Truth.assertThat
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import org.junit.Test

/**
 * issue #844 — what X-Ray makes of Gemini Nano's status on a phone (a Galaxy Z Fold 8 said
 * DOWNLOADABLE and was offered X-Ray's own model), and of ML Kit's download news on the pill.
 */
class GeminiNanoStatusTest {
    @Test
    fun aPhoneWithGeminiNanoReadsWithIt() {
        assertThat(GeminiNanoStatus.of(FeatureStatus.AVAILABLE)).isEqualTo(GeminiNanoStatus.READY)
    }

    @Test
    fun geminiNanoStillToDownloadIsDownloadedNotSwappedForTheModel() {
        assertThat(GeminiNanoStatus.of(FeatureStatus.DOWNLOADABLE)).isEqualTo(GeminiNanoStatus.COMING)
        assertThat(GeminiNanoStatus.of(FeatureStatus.DOWNLOADING)).isEqualTo(GeminiNanoStatus.COMING)
    }

    @Test
    fun aPhoneWithoutGeminiNanoGetsTheModelOffer() {
        assertThat(GeminiNanoStatus.of(FeatureStatus.UNAVAILABLE)).isEqualTo(GeminiNanoStatus.NONE)
        assertThat(GeminiNanoStatus.of(99)).isEqualTo(GeminiNanoStatus.NONE)
    }

    @Test
    fun thePillShowsNoSizesUntilMlKitSaysOne() {
        val starting = GeminiNanoDownloads.starting(XRayModelState.Absent)
        assertThat(starting).isEqualTo(XRayModelState.Downloading(0, 0))
        assertThat(XRayText.downloadingSub(0, 0)).isEqualTo("You can keep reading.")
    }

    @Test
    fun theDownloadsProgressIsShownAgainstItsSize() {
        var state = GeminiNanoDownloads.starting(XRayModelState.Absent)
        state = GeminiNanoDownloads.next(state, DownloadStatus.DownloadStarted(1_000_000_000))
        assertThat(state).isEqualTo(XRayModelState.Downloading(0, 1_000_000_000))
        state = GeminiNanoDownloads.next(state, DownloadStatus.DownloadProgress(400_000_000))
        assertThat(state).isEqualTo(XRayModelState.Downloading(400_000_000, 1_000_000_000))
        assertThat(XRayText.downloading(((state as XRayModelState.Downloading).fraction * 100).toInt()))
            .isEqualTo("Downloading X-Ray's AI model · 40%")
        state = GeminiNanoDownloads.next(state, DownloadStatus.DownloadCompleted)
        assertThat(state).isEqualTo(XRayModelState.Ready(1_000_000_000))
    }

    @Test
    fun aStoppedDownloadSaysWhyAndCanBeTriedAgain() {
        val under = XRayModelState.Downloading(400, 1_000)
        val noSpace = GeminiNanoDownloads.next(under, DownloadStatus.DownloadFailed(GenAiException("full", null, ErrorCode.NOT_ENOUGH_DISK_SPACE)))
        assertThat(noSpace).isEqualTo(XRayModelState.Failed(XRayDownloadProblem.SPACE, 0, 1_000))
        val other = GeminiNanoDownloads.next(under, DownloadStatus.DownloadFailed(GenAiException("gone", null, ErrorCode.UNKNOWN)))
        assertThat(other).isEqualTo(XRayModelState.Failed(XRayDownloadProblem.NETWORK, 0, 1_000))
        // Try again starts from the size already known.
        assertThat(GeminiNanoDownloads.starting(other)).isEqualTo(XRayModelState.Downloading(0, 1_000))
    }

    @Test
    fun aDownloadThatEndsWithoutSayingIsCheckedWithThePhone() {
        val under = XRayModelState.Downloading(1_000, 1_000)
        assertThat(GeminiNanoDownloads.ended(under, here = true)).isEqualTo(XRayModelState.Ready(1_000))
        assertThat(GeminiNanoDownloads.ended(under, here = false)).isEqualTo(XRayModelState.Failed(XRayDownloadProblem.NETWORK, 0, 1_000))
    }
}
