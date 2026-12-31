package run.cloud.moodflow.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class TideTimelineTest {

  private fun entry(
    id: String,
    iso: String,
    baseMood: String = "fine",
    valenceScore: Int = 5,
    energyOffset: Int = 0,
    descriptor: String = "Fine",
  ): ObservationEntry = ObservationEntry(
    id = id,
    schemaVersion = 2,
    timestamp = iso,
    baseMood = baseMood,
    valenceOffset = 0,
    valenceScore = valenceScore,
    energyOffset = energyOffset,
    descriptor = descriptor,
    nuance = "steady",
    whisper = null,
  )

  @Test
  fun `empty and single-entry timelines emit no gaps and center single point`() {
    val empty = TideTimelinePlanner.build(emptyList())
    assertTrue(empty.points.isEmpty())
    assertTrue(empty.segments.isEmpty())
    assertTrue(empty.gaps.isEmpty())
    assertNull(TideTimelinePlanner.sampleAt(empty, 0.5f))
    assertTrue(TideTimelinePlanner.buildReplayStops(empty).isEmpty())

    val solo = TideTimelinePlanner.build(listOf(entry("e1", "2026-12-20T09:00:00Z")))
    assertEquals(1, solo.points.size)
    assertEquals(0.5f, solo.points.first().normX, 0.0001f)
    assertEquals(1, solo.segments.size)
    assertEquals(1, solo.segments.first().size)
    assertTrue(solo.gaps.isEmpty())
  }

  @Test
  fun `observations within 18 hours stay in one continuous segment with zero gaps`() {
    val entries = listOf(
      entry("e1", "2026-12-20T08:00:00Z", "sad", 0, -2, "Heavy"),
      entry("e2", "2026-12-20T14:00:00Z", "fine", 5, 0, "Fine"),
      // Exactly 18h after e2 — still contiguous (threshold is strictly > 18h)
      entry("e3", "2026-12-21T08:00:00Z", "happy", 10, 2, "Bright"),
    )

    val timeline = TideTimelinePlanner.build(entries)
    assertEquals(3, timeline.points.size)
    assertEquals(1, timeline.segments.size)
    assertEquals(3, timeline.segments.first().size)
    assertTrue(timeline.gaps.isEmpty())

    val stops = TideTimelinePlanner.buildReplayStops(timeline)
    assertEquals(3, stops.size)
    assertTrue(stops.all { it is ReplayStop.Observed })
  }

  @Test
  fun `gaps over 18 hours break ribbon into discrete segments including isolated single points`() {
    val entries = listOf(
      // Segment 0: two entries on Dec 20
      entry("e1", "2026-12-20T08:00:00Z"),
      entry("e2", "2026-12-20T16:00:00Z"),
      // Gap 0: 36 hours -> Segment 1: single isolated entry on Dec 22
      entry("e3", "2026-12-22T04:00:00Z"),
      // Gap 1: 48 hours -> Segment 2: two entries on Dec 24
      entry("e4", "2026-12-24T04:00:00Z"),
      entry("e5", "2026-12-24T12:00:00Z"),
    )

    val timeline = TideTimelinePlanner.build(entries)
    assertEquals(3, timeline.segments.size)
    assertEquals(listOf("e1", "e2"), timeline.segments[0].map { it.entry.id })
    assertEquals(listOf("e3"), timeline.segments[1].map { it.entry.id })
    assertEquals(listOf("e4", "e5"), timeline.segments[2].map { it.entry.id })

    assertEquals(2, timeline.gaps.size)
    assertEquals("2026-12-20T16:00:00Z", timeline.gaps[0].startIso)
    assertEquals("2026-12-22T04:00:00Z", timeline.gaps[0].endIso)
    assertEquals(36L * 60L * 60L * 1000L, timeline.gaps[0].durationMs)

    assertEquals("2026-12-22T04:00:00Z", timeline.gaps[1].startIso)
    assertEquals("2026-12-24T04:00:00Z", timeline.gaps[1].endIso)
    assertEquals(48L * 60L * 60L * 1000L, timeline.gaps[1].durationMs)
  }

  @Test
  fun `sampleAt returns Unobserved inside gap interior and snaps cleanly to endpoints near edges`() {
    val entries = listOf(
      entry("e1", "2026-12-20T09:00:00Z"),
      // 3-day unobserved gap
      entry("e2", "2026-12-23T09:00:00Z"),
    )

    val timeline = TideTimelinePlanner.build(entries)
    assertEquals(1, timeline.gaps.size)
    val gap = timeline.gaps.first()

    // Midpoint of gap is explicitly Unobserved
    val midSample = TideTimelinePlanner.sampleAt(timeline, (gap.startNormX + gap.endNormX) / 2f)
    assertTrue(midSample is TimelineSample.Unobserved)
    assertEquals(gap, (midSample as TimelineSample.Unobserved).gap)

    // Near left endpoint snaps to e1
    val nearStart = TideTimelinePlanner.sampleAt(timeline, gap.startNormX + 0.01f)
    assertTrue(nearStart is TimelineSample.Observed)
    assertEquals("e1", (nearStart as TimelineSample.Observed).point.entry.id)

    // Near right endpoint snaps to e2
    val nearEnd = TideTimelinePlanner.sampleAt(timeline, gap.endNormX - 0.01f)
    assertTrue(nearEnd is TimelineSample.Observed)
    assertEquals("e2", (nearEnd as TimelineSample.Observed).point.entry.id)
  }

  @Test
  fun `buildReplayStops interleaves observed entries and unobserved gaps in chronological order`() {
    val entries = listOf(
      entry("e1", "2026-12-20T09:00:00Z"),
      entry("e2", "2026-12-20T18:00:00Z"),
      // 2-day gap
      entry("e3", "2026-12-22T18:00:00Z"),
    )

    val timeline = TideTimelinePlanner.build(entries)
    val stops = TideTimelinePlanner.buildReplayStops(timeline)

    assertEquals(4, stops.size)
    assertEquals("e1", (stops[0] as ReplayStop.Observed).point.entry.id)
    assertEquals("e2", (stops[1] as ReplayStop.Observed).point.entry.id)
    assertTrue(stops[2] is ReplayStop.Unobserved)
    assertEquals("e3", (stops[3] as ReplayStop.Observed).point.entry.id)

    // Stops progress monotonically across the scrubber
    for (i in 1 until stops.size) {
      assertTrue(stops[i].normX > stops[i - 1].normX)
    }
  }

  @Test
  fun `formatGapRange formats same-day, cross-day, and cross-year stretches clearly`() {
    val utc = ZoneId.of("UTC")
    assertEquals(
      "Dec 20",
      TideTimelinePlanner.formatGapRange("2026-12-20T08:00:00Z", "2026-12-20T22:00:00Z", utc),
    )
    assertEquals(
      "Dec 20 – Dec 23",
      TideTimelinePlanner.formatGapRange("2026-12-20T08:00:00Z", "2026-12-23T08:00:00Z", utc),
    )
    assertEquals(
      "Dec 30, 2026 – Jan 2, 2027",
      TideTimelinePlanner.formatGapRange("2026-12-30T08:00:00Z", "2027-01-02T08:00:00Z", utc),
    )
  }
}
