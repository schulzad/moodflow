package run.cloud.moodflow.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import run.cloud.moodflow.domain.ObservationEntry

class CloudSyncCodecTest {

  private val isoRuleRegex = Regex(
    "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,9})?(Z|[+-][0-9]{2}:[0-9]{2})$",
  )

  private val allowedRuleKeys = setOf(
    "ownerId",
    "schema_version",
    "timestamp",
    "base_mood",
    "valence_offset",
    "valence_score",
    "energy_offset",
    "descriptor",
    "nuance",
    "whisper",
  )

  @Test
  fun `cloudDocIdForLocalEntry matches web deterministic format and is idempotent`() {
    val ownerId = "uid1234567890abcdef"
    val first = CloudSyncCodec.cloudDocIdForLocalEntry(ownerId, "abc-123_XYZ")
    assertEquals("uid123456789_abc-123_XYZ", first)
    assertEquals(first, CloudSyncCodec.cloudDocIdForLocalEntry(ownerId, first))
  }

  @Test
  fun `buildValidatedFirestoreRecord satisfies firestore rules keys, bounds, and base score invariant`() {
    val entry = ObservationEntry(
      id = "local-1",
      schemaVersion = 2,
      timestamp = "2026-12-28T15:00:00+02:00",
      baseMood = "sad",
      valenceOffset = 9,
      valenceScore = 99,
      energyOffset = -5,
      descriptor = "A".repeat(80),
      nuance = "B".repeat(150),
      whisper = "   ${"C".repeat(200)}   ",
    )

    val record = CloudSyncCodec.buildValidatedFirestoreRecord("owner-uid-12345", entry)
    assertTrue(allowedRuleKeys.containsAll(record.keys))
    assertFalse("id" in record)
    assertEquals("owner-uid-12345", record["ownerId"])
    assertEquals(2, record["schema_version"])
    assertEquals("sad", record["base_mood"])
    assertEquals(3, record["valence_offset"])
    assertEquals(3, record["valence_score"]) // sad (0) + clamped offset (+3)
    assertEquals(-3, record["energy_offset"])
    assertEquals(40, (record["descriptor"] as String).length)
    assertEquals(100, (record["nuance"] as String).length)
    assertEquals(140, (record["whisper"] as String).length)
    val ts = record["timestamp"] as String
    assertTrue(ts.matches(isoRuleRegex))
    assertEquals("2026-12-28T13:00:00Z", ts)
  }

  @Test
  fun `buildValidatedFirestoreRecord omits blank nuance and blank whisper`() {
    val entry = ObservationEntry(
      id = "local-2",
      schemaVersion = 2,
      timestamp = "2026-12-28T14:00:00Z",
      baseMood = "fine",
      valenceOffset = 0,
      valenceScore = 5,
      energyOffset = 0,
      descriptor = "Fine",
      nuance = "   ",
      whisper = "   ",
    )

    val record = CloudSyncCodec.buildValidatedFirestoreRecord("owner-1", entry)
    assertFalse("nuance" in record)
    assertFalse("whisper" in record)
    assertEquals("Fine", record["descriptor"])
  }

  @Test
  fun `parseFirestoreDocument handles Firestore Long values and normalizes safely`() {
    val parsed = CloudSyncCodec.parseFirestoreDocument(
      docId = "doc-from-web",
      data = mapOf(
        "ownerId" to "uid-1",
        "schema_version" to 2L,
        "timestamp" to "2026-12-28T12:30:00.000Z",
        "base_mood" to "happy",
        "valence_offset" to 2L,
        "valence_score" to 12L,
        "energy_offset" to -2L,
        "descriptor" to "Peaceful",
        "whisper" to "  Quiet morning coffee  ",
      ),
    )

    assertNotNull(parsed)
    assertEquals("doc-from-web", parsed!!.id)
    assertEquals("happy", parsed.baseMood)
    assertEquals(2, parsed.valenceOffset)
    assertEquals(12, parsed.valenceScore)
    assertEquals(-2, parsed.energyOffset)
    assertEquals("Peaceful", parsed.descriptor)
    assertEquals("Quiet morning coffee", parsed.whisper)
    assertNull(CloudSyncCodec.parseFirestoreDocument("bad-doc", mapOf("descriptor" to "Fine")))
  }

  @Test
  fun `planLocalUploads skips ledger entries, existing cloud IDs, and duplicate signatures`() {
    val ownerId = "owner123456789"
    val alreadyInLedger = ObservationEntry(
      id = "loc-1",
      timestamp = "2026-12-27T10:00:00Z",
      baseMood = "fine",
      valenceOffset = 0,
      valenceScore = 5,
      energyOffset = 0,
      descriptor = "Fine",
    )
    val alreadyBySig = ObservationEntry(
      id = "loc-2",
      timestamp = "2026-12-27T11:00:00Z",
      baseMood = "sad",
      valenceOffset = 0,
      valenceScore = 0,
      energyOffset = 0,
      descriptor = "Sad",
    )
    val brandNew = ObservationEntry(
      id = "loc-3",
      timestamp = "2026-12-28T09:00:00Z",
      baseMood = "happy",
      valenceOffset = 1,
      valenceScore = 11,
      energyOffset = 0,
      descriptor = "Radiant",
    )

    val uploads = CloudSyncCodec.planLocalUploads(
      ownerId = ownerId,
      localEntries = listOf(alreadyInLedger, alreadyBySig, brandNew),
      syncedLedgerIds = setOf("loc-1"),
      existingCloudIds = emptySet(),
      existingSignatures = setOf(CloudSyncCodec.entrySignature(alreadyBySig)),
    )

    assertEquals(1, uploads.size)
    assertEquals("loc-3", uploads[0].localId)
    assertEquals("owner1234567_loc-3", uploads[0].cloudDocId)
    assertEquals("owner1234567_loc-3", uploads[0].entry.id)
  }

  @Test
  fun `mergeCloudSnapshot preserves pending upserts, excludes pending deletes, and sorts chronologically`() {
    val cloudOlder = ObservationEntry(
      id = "cloud-1",
      timestamp = "2026-12-27T08:00:00Z",
      baseMood = "fine",
      valenceOffset = 0,
      valenceScore = 5,
      energyOffset = 0,
      descriptor = "Fine",
    )
    val cloudUndone = ObservationEntry(
      id = "cloud-undone",
      timestamp = "2026-12-27T12:00:00Z",
      baseMood = "sad",
      valenceOffset = 0,
      valenceScore = 0,
      energyOffset = 0,
      descriptor = "Sad",
    )
    val localOfflineNewer = ObservationEntry(
      id = "owner1234567_offline",
      timestamp = "2026-12-28T10:00:00Z",
      baseMood = "happy",
      valenceOffset = 0,
      valenceScore = 10,
      energyOffset = 0,
      descriptor = "Happy",
    )
    val localStaleRemoved = ObservationEntry(
      id = "deleted-on-web",
      timestamp = "2026-12-27T09:00:00Z",
      baseMood = "fine",
      valenceOffset = 0,
      valenceScore = 5,
      energyOffset = 0,
      descriptor = "Fine",
    )

    val merged = CloudSyncCodec.mergeCloudSnapshot(
      cloudEntries = listOf(cloudUndone, cloudOlder),
      localEntries = listOf(localStaleRemoved, localOfflineNewer),
      pendingUpsertIds = setOf("owner1234567_offline"),
      pendingDeleteIds = setOf("cloud-undone"),
    )

    assertEquals(listOf("cloud-1", "owner1234567_offline"), merged.map { it.id })
  }
}
