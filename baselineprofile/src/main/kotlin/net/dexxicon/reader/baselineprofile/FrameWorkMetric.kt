package net.dexxicon.reader.baselineprofile

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.traceprocessor.TraceProcessor

/**
 * issue #710 — the processor time the app itself spends on each frame: on the main thread
 * ("frameMainMs") and on the thread that draws ("frameDrawMs"). FrameTimingMetric's durations
 * include waiting for the screen, and on an emulator that wait doubles from one start to the next,
 * so they can't be compared between two releases. These can.
 */
@OptIn(ExperimentalMetricApi::class)
internal class FrameWorkMetric : TraceMetric() {

    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: TraceProcessor.Session,
    ): List<Measurement> {
        fun perFrame(slice: String, thread: String) = traceSession.query(
            """
            SELECT SUM(MIN(sched.ts + sched.dur, slice.ts + slice.dur) - MAX(sched.ts, slice.ts)) AS busy
            FROM slice
            JOIN thread_track ON slice.track_id = thread_track.id
            JOIN thread USING (utid)
            JOIN process USING (upid)
            JOIN sched ON sched.utid = thread.utid
              AND sched.ts < slice.ts + slice.dur AND sched.ts + sched.dur > slice.ts
            WHERE process.name = '${captureInfo.targetPackageName}' AND slice.dur > 0
              AND slice.name GLOB '$slice*' AND $thread
            GROUP BY slice.id
            """.trimIndent(),
        ).map { (it["busy"] as Number).toDouble() / 1_000_000 }.toList()

        return listOf(
            Measurement("frameMainMs", perFrame("Choreographer#doFrame", "thread.is_main_thread")),
            Measurement("frameDrawMs", perFrame("DrawFrame", "thread.name = 'RenderThread'")),
        ).filter { it.data.isNotEmpty() }
    }
}
