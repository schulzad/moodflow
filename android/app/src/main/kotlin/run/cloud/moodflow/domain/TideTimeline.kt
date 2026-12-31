package run.cloud.moodflow.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Observations separated by more than 18 hours do not form a continuous tide line.
 * "An unobserved pond has unknown weather."
 */
const val UNOBSERVED_GAP_THRESHOLD_MS: Long = 18L * 60L * 60L * 1000L

data class TideTimelinePoint(
  val entry: ObservationEntry,
  val index: Int,
  val epochMs: Long,
  val normX: Float,
  val segmentIndex: Int,
)

data class TideGap(
  val index: Int,
  val startNormX: Float,
  val endNormX: Float,
  val startIso: String,
  val endIso: String,
  val durationMs: Long,
)

data class TideTimeline(
  val points: List<TideTimelinePoint>,
  val segments: List<List<TideTimelinePoint>>,
  val gaps: List<TideGap>,
)

sealed interface TimelineSample {
  val scrubNormX: Float

  data class Observed(
    val point: TideTimelinePoint,
    override val scrubNormX: Float,
  ) : TimelineSample

  data class Unobserved(
    val gap: TideGap,
    override val scrubNormX: Float,
  ) : TimelineSample
}

sealed interface ReplayStop {
  val normX: Float

  data class Observed(
    val point: TideTimelinePoint,
    override val normX: Float,
  ) : ReplayStop

  data class Unobserved(
    val gap: TideGap,
    override val normX: Float,
  ) : ReplayStop
}

/**
 * Pure Kotlin timeline segmenter & replay scrubber matching web's app/src/lib/tide-timeline.ts.
 * Breaks the tide into discrete observed segments across unobserved gaps (> 18h) so missing
 * periods stay explicitly unknown rather than visually fabricated.
 */
object TideTimelinePlanner {

  fun build(
    entries: List<ObservationEntry>,
    gapThresholdMs: Long = UNOBSERVED_GAP_THRESHOLD_MS,
  ): TideTimeline {
    if (entries.isEmpty()) {
      return TideTimeline(emptyList(), emptyList(), emptyList())
    }

    val times = entries.map { TideMemory.parseEpochMs(it.timestamp) }
    val minT = times.first()
    val maxT = times.last()
    val rangeT = maxT - minT

    val normXs = entries.indices.map { idx ->
      when {
        entries.size == 1 -> 0.5f
        rangeT < 60_000L -> idx.toFloat() / (entries.size - 1).toFloat()
        else -> {
          val timeRatio = (times[idx] - minT).toFloat() / rangeT.toFloat()
          val idxRatio = idx.toFloat() / (entries.size - 1).toFloat()
          timeRatio * 0.72f + idxRatio * 0.28f
        }
      }
    }

    val points = mutableListOf<TideTimelinePoint>()
    val segments = mutableListOf<List<TideTimelinePoint>>()
    val gaps = mutableListOf<TideGap>()
    var currentSegment = mutableListOf<TideTimelinePoint>()

    for (i in entries.indices) {
      if (i > 0) {
        val deltaMs = times[i] - times[i - 1]
        if (deltaMs > gapThresholdMs) {
          if (currentSegment.isNotEmpty()) {
            segments += currentSegment.toList()
            currentSegment = mutableListOf()
          }
          gaps += TideGap(
            index = gaps.size,
            startNormX = normXs[i - 1],
            endNormX = normXs[i],
            startIso = entries[i - 1].timestamp,
            endIso = entries[i].timestamp,
            durationMs = deltaMs,
          )
        }
      }

      val pt = TideTimelinePoint(
        entry = entries[i],
        index = i,
        epochMs = times[i],
        normX = normXs[i],
        segmentIndex = segments.size,
      )
      points += pt
      currentSegment += pt
    }

    if (currentSegment.isNotEmpty()) {
      segments += currentSegment.toList()
    }

    return TideTimeline(points = points, segments = segments, gaps = gaps)
  }

  fun sampleAt(
    timeline: TideTimeline,
    rawNormX: Float,
  ): TimelineSample? {
    if (timeline.points.isEmpty()) return null
    val normX = rawNormX.coerceIn(0f, 1f)

    for (gap in timeline.gaps) {
      val width = gap.endNormX - gap.startNormX
      if (width <= 0f) continue
      val edgeSnap = minOf(0.032f, width * 0.24f)
      if (normX > gap.startNormX + edgeSnap && normX < gap.endNormX - edgeSnap) {
        return TimelineSample.Unobserved(gap = gap, scrubNormX = normX)
      }
    }

    var nearest = timeline.points.first()
    var bestDist = abs(nearest.normX - normX)
    for (i in 1 until timeline.points.size) {
      val pt = timeline.points[i]
      val dist = abs(pt.normX - normX)
      if (dist < bestDist) {
        bestDist = dist
        nearest = pt
      }
    }
    return TimelineSample.Observed(point = nearest, scrubNormX = normX)
  }

  fun buildReplayStops(timeline: TideTimeline): List<ReplayStop> {
    if (timeline.points.isEmpty()) return emptyList()
    val stops = mutableListOf<ReplayStop>()
    var gapCursor = 0

    for (s in timeline.segments.indices) {
      if (s > 0 && gapCursor < timeline.gaps.size) {
        val gap = timeline.gaps[gapCursor++]
        stops += ReplayStop.Unobserved(
          gap = gap,
          normX = (gap.startNormX + gap.endNormX) / 2f,
        )
      }
      for (pt in timeline.segments[s]) {
        stops += ReplayStop.Observed(point = pt, normX = pt.normX)
      }
    }
    return stops
  }

  fun formatGapRange(
    startIso: String,
    endIso: String,
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): String {
    val start = runCatching { Instant.parse(startIso).atZone(zoneId) }.getOrNull() ?: return ""
    val end = runCatching { Instant.parse(endIso).atZone(zoneId) }.getOrNull() ?: return ""
    val pattern = if (start.year != end.year) "MMM d, yyyy" else "MMM d"
    val fmt = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
    val a = fmt.format(start)
    val b = fmt.format(end)
    return if (a == b) a else "$a – $b"
  }
}
