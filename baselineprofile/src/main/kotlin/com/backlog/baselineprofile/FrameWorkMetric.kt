package com.backlog.baselineprofile

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.Metric
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.traceprocessor.TraceProcessor

/**
 * What the app itself does to draw a journey's frames: the time its main and
 * render threads run, in all (`frameWorkTotalMs`) and in the heaviest frame
 * (`frameWorkLongestMs`), and the frames it dropped or finished late
 * (`framesMissed`).
 *
 * [androidx.benchmark.macro.FrameTimingMetric] also counts waiting for a free
 * buffer. On the emulator the queue can fill at a journey's first frames and
 * stay full, and then every frame waits 10 to 25 ms and counts as janky, though
 * all are shown. The profile makes that likelier, so the two can't be compared
 * by it (8.5's Notes).
 */
@OptIn(ExperimentalMetricApi::class)
internal class FrameWorkMetric : TraceMetric() {
    override fun getMeasurements(
        captureInfo: Metric.CaptureInfo,
        traceSession: TraceProcessor.Session,
    ): List<Metric.Measurement> {
        val app = captureInfo.targetPackageName
        val work = traceSession.query(
            """
            WITH frame AS (
              SELECT CAST(substr(s.name, instr(s.name, ' ') + 1) AS INT) AS id, s.ts, s.ts + s.dur AS te, t.utid
              FROM slice s
              JOIN thread_track t ON s.track_id = t.id
              JOIN thread USING (utid)
              JOIN process p USING (upid)
              WHERE p.name = '$app' AND s.dur > 0
                AND (s.name GLOB 'Choreographer#doFrame [0-9]*' OR s.name GLOB 'DrawFrames [0-9]*')
            )
            SELECT sum(min(f.te, r.ts + r.dur) - max(f.ts, r.ts)) / 1e6 AS ms
            FROM frame f
            JOIN thread_state r ON r.utid = f.utid AND r.state = 'Running' AND r.ts < f.te AND r.ts + r.dur > f.ts
            GROUP BY f.id
            """.trimIndent(),
        ).map { it.double("ms") }.toList()
        if (work.isEmpty()) return emptyList()
        val missed = traceSession.query(
            """
            SELECT count(*) AS n FROM actual_frame_timeline_slice a JOIN process p USING (upid)
            WHERE p.name = '$app' AND (a.jank_type LIKE '%App Deadline Missed%' OR a.jank_type LIKE '%Dropped%')
            """.trimIndent(),
        ).single().long("n")
        return listOf(
            Metric.Measurement("frameWorkTotalMs", work.sum()),
            Metric.Measurement("frameWorkLongestMs", work.max()),
            Metric.Measurement("framesMissed", missed.toDouble()),
        )
    }
}
