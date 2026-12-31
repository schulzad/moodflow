package run.cloud.moodflow.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TideMemoryTest {

  @Test
  fun `summarizeTide handles empty and sample week non-judgmentally`() {
    val empty = TideMemory.summarizeTide(emptyList())
    assertEquals(0, empty.count)
    assertEquals("Unlogged", empty.dominantWeather)

    val week = TideMemory.buildSampleWeek(nowEpochMs = 1_766_600_000_000L)
    assertEquals(9, week.size)
    val summary = TideMemory.summarizeTide(week, ZoneId.of("UTC"))
    assertEquals(9, summary.count)
    assertTrue(summary.headline.endsWith("."))
    assertTrue(!summary.headline.contains("streak", ignoreCase = true))
  }

  @Test
  fun `exportMemory produces valid JSON and RFC-4180 escaped CSV`() {
    val entry = ObservationEntry(
      id = "id-1",
      schemaVersion = 2,
      timestamp = "2026-12-24T12:00:00Z",
      baseMood = "fine",
      valenceOffset = 1,
      valenceScore = 6,
      energyOffset = 0,
      descriptor = "Clear",
      nuance = "steady, leaning bright",
      whisper = "Quiet, \"warm\" tea",
    )
    val fixedInstant = Instant.parse("2026-12-24T15:00:00Z")

    val json = TideMemory.exportMemory(listOf(entry), ExportFormat.JSON, fixedInstant)
    assertEquals("pond-weather-entries-2026-12-24.json", json.filename)
    assertTrue(json.payload.contains("\"schema_version\": 2"))
    assertTrue(json.payload.contains("\"descriptor\": \"Clear\""))

    val csv = TideMemory.exportMemory(listOf(entry), ExportFormat.CSV, fixedInstant)
    assertEquals("pond-weather-entries-2026-12-24.csv", csv.filename)
    assertTrue(csv.payload.startsWith("id,timestamp,base_mood,valence_offset,valence_score,energy_offset,descriptor,note\n"))
    assertTrue(csv.payload.contains("\"Quiet, \"\"warm\"\" tea\""))
  }

  @Test
  fun `parseImport round-trips JSON and CSV exports including quoted commas and newlines`() {
    val entries = listOf(
      ObservationEntry(
        id = "id-1",
        schemaVersion = 2,
        timestamp = "2026-12-24T12:00:00Z",
        baseMood = "fine",
        valenceOffset = 1,
        valenceScore = 6,
        energyOffset = 0,
        descriptor = "Clear",
        nuance = "steady, leaning bright",
        whisper = "Quiet, \"warm\"\ntea",
      ),
      ObservationEntry(
        id = "id-2",
        schemaVersion = 2,
        timestamp = "2026-12-25T08:30:00Z",
        baseMood = "sad",
        valenceOffset = -1,
        valenceScore = -1,
        energyOffset = 3,
        descriptor = "Squall",
        nuance = "deep weather",
        whisper = null,
      ),
    )

    val jsonArtifact = TideMemory.exportMemory(entries, ExportFormat.JSON)
    val parsedJson = TideMemory.parseImport(jsonArtifact.payload)
    assertTrue(parsedJson.ok)
    assertEquals(2, parsedJson.entries.size)
    assertEquals(0, parsedJson.invalidCount)
    assertEquals("Quiet, \"warm\"\ntea", parsedJson.entries[0].whisper)
    assertEquals("Squall", parsedJson.entries[1].descriptor)

    val csvArtifact = TideMemory.exportMemory(entries, ExportFormat.CSV)
    val parsedCsv = TideMemory.parseImport(csvArtifact.payload)
    assertTrue(parsedCsv.ok)
    assertEquals(2, parsedCsv.entries.size)
    assertEquals(0, parsedCsv.invalidCount)
    assertEquals("Quiet, \"warm\"\ntea", parsedCsv.entries[0].whisper)
    assertEquals(-1, parsedCsv.entries[1].valenceOffset)
    assertEquals(3, parsedCsv.entries[1].energyOffset)
  }

  @Test
  fun `parseImport rejects invalid files and planMerge deduplicates across ISO millisecond formats`() {
    val badJson = TideMemory.parseImport("""{"name":"not-moodflow"}""")
    assertFalse(badJson.ok)
    assertNotNull(badJson.error)

    val badCsv = TideMemory.parseImport("foo,bar\n1,2\n")
    assertFalse(badCsv.ok)

    val unclosedCsv = TideMemory.parseImport(
      "id,timestamp,base_mood,valence_offset,valence_score,energy_offset,descriptor,note\n" +
        "1,2026-12-24T12:00:00Z,fine,0,5,0,Fine,\"unclosed note\n" +
        "2,2026-12-25T12:00:00Z,happy,0,10,0,Bright,second row\n",
    )
    assertFalse(unclosedCsv.ok)
    assertNotNull(unclosedCsv.error)

    val empty = TideMemory.parseImport("   ")
    assertFalse(empty.ok)

    val binary = TideMemory.parseImport("PNG\u0000\u0001\u0002not text")
    assertFalse(binary.ok)
    assertNotNull(binary.error)

    val existing = listOf(
      ObservationEntry(
        id = "web-id-1",
        schemaVersion = 2,
        timestamp = "2026-12-24T12:00:00.000Z",
        baseMood = "fine",
        valenceOffset = 0,
        valenceScore = 5,
        energyOffset = 0,
        descriptor = "Fine",
      ),
    )
    val incoming = listOf(
      // Same instant without .000 and different id -> duplicate by signature
      ObservationEntry(
        id = "android-id-99",
        schemaVersion = 2,
        timestamp = "2026-12-24T12:00:00Z",
        baseMood = "fine",
        valenceOffset = 0,
        valenceScore = 5,
        energyOffset = 0,
        descriptor = "Fine",
      ),
      // Genuinely new entry
      ObservationEntry(
        id = "new-id-2",
        schemaVersion = 2,
        timestamp = "2026-12-25T09:00:00Z",
        baseMood = "happy",
        valenceOffset = 0,
        valenceScore = 10,
        energyOffset = 1,
        descriptor = "Bright",
      ),
    )
    val plan = TideMemory.planMerge(existing, incoming)
    assertEquals(1, plan.toAdd.size)
    assertEquals("new-id-2", plan.toAdd.first().id)
    assertEquals(1, plan.skippedDuplicates)
    assertEquals(
      "Imported 1 entry (1 already saved).",
      TideMemory.formatImportSummary(ImportResult(added = 1, skippedDuplicates = 1)),
    )
  }
}
