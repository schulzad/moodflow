package run.cloud.moodflow.data

import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.DESCRIPTOR_MAX_CHARS
import run.cloud.moodflow.domain.NUANCE_MAX_CHARS
import run.cloud.moodflow.domain.ObservationEntry
import run.cloud.moodflow.domain.TideMemory
import run.cloud.moodflow.domain.WHISPER_MAX_CHARS
import run.cloud.moodflow.domain.WeatherEngine
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

data class PendingCloudUpload(
  val localId: String,
  val cloudDocId: String,
  val entry: ObservationEntry,
)

/**
 * Pure Kotlin codec & merge planner matching web's app/src/lib/memory.ts and app/firestore.rules
 * so Android and https://moodflow.cloud.run share one private /observations/{id} pond cleanly.
 */
object CloudSyncCodec {
  const val FIRESTORE_DATABASE_ID = "moodflow-db"
  const val OBSERVATIONS_COLLECTION = "observations"
  const val FIRESTORE_BATCH_LIMIT = 400

  private val SAFE_ID_CHARS = Regex("[^a-zA-Z0-9_-]")
  private val ISO_RULE_REGEX = Regex(
    "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,9})?(Z|[+-][0-9]{2}:[0-9]{2})$",
  )

  fun cloudDocIdForLocalEntry(ownerId: String, localId: String): String {
    val prefix = "${ownerId.take(12)}_"
    val cleaned = localId.replace(SAFE_ID_CHARS, "")
    if (cleaned.startsWith(prefix) && cleaned.length > prefix.length) {
      return cleaned.take(64)
    }
    val suffix = cleaned.take(48).ifEmpty { UUID.randomUUID().toString().replace("-", "") }
    return "$prefix$suffix"
  }

  fun entrySignature(entry: ObservationEntry): String =
    "${canonicalIsoTimestamp(entry.timestamp)}|${entry.baseMood}|${entry.valenceOffset}|${entry.energyOffset}"

  fun canonicalIsoTimestamp(raw: String?, fallback: Instant = Instant.now()): String {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isNotEmpty()) {
      runCatching { Instant.parse(trimmed) }.getOrNull()?.let { return it.toString() }
      runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()?.let { return it.toString() }
      if (trimmed.length in 10..40 && ISO_RULE_REGEX.matches(trimmed)) {
        return trimmed
      }
    }
    return fallback.toString()
  }

  /**
   * Builds a strict schema_version 2 Firestore document satisfying every invariant in firestore.rules
   * (exact required fields, allowed keys only, clamped coordinates, and base_mood + offset match).
   */
  fun buildValidatedFirestoreRecord(
    ownerId: String,
    entry: ObservationEntry,
  ): Map<String, Any> {
    val baseMood = BaseMood.fromWire(entry.baseMood)
    val coord = WeatherEngine.applyWeatherOffset(baseMood, entry.valenceOffset, entry.energyOffset)
    val naming = WeatherEngine.nameTheWeather(coord.baseMood, coord.valenceOffset, coord.energyOffset)
    val cleanDescriptor = entry.descriptor.trim().ifEmpty { naming.descriptor }.take(DESCRIPTOR_MAX_CHARS)
    val cleanNuance = (entry.nuance ?: naming.nuance).trim().take(NUANCE_MAX_CHARS)
    val cleanWhisper = entry.whisper?.trim()?.take(WHISPER_MAX_CHARS)?.ifEmpty { null }

    val record = LinkedHashMap<String, Any>(10)
    record["ownerId"] = ownerId.take(128)
    record["schema_version"] = 2
    record["timestamp"] = canonicalIsoTimestamp(entry.timestamp)
    record["base_mood"] = coord.baseMood.wireValue
    record["valence_offset"] = coord.valenceOffset
    record["valence_score"] = coord.valenceScore
    record["energy_offset"] = coord.energyOffset
    record["descriptor"] = cleanDescriptor
    if (cleanNuance.isNotEmpty()) {
      record["nuance"] = cleanNuance
    }
    if (cleanWhisper != null) {
      record["whisper"] = cleanWhisper
    }
    return record
  }

  /**
   * Parses a Firestore document map into a normalized ObservationEntry.
   * Handles Firestore's Long integer representation safely.
   */
  fun parseFirestoreDocument(
    docId: String,
    data: Map<String, Any?>,
  ): ObservationEntry? {
    val baseMoodRaw = data["base_mood"] as? String ?: return null
    val baseMood = BaseMood.fromWire(baseMoodRaw)
    val valenceOffset = (data["valence_offset"] as? Number)?.toInt() ?: 0
    val energyOffset = (data["energy_offset"] as? Number)?.toInt() ?: 0
    val coord = WeatherEngine.applyWeatherOffset(baseMood, valenceOffset, energyOffset)
    val naming = WeatherEngine.nameTheWeather(coord.baseMood, coord.valenceOffset, coord.energyOffset)

    val timestamp = canonicalIsoTimestamp(data["timestamp"] as? String)
    val descriptor = (data["descriptor"] as? String)
      ?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?.take(DESCRIPTOR_MAX_CHARS)
      ?: naming.descriptor.take(DESCRIPTOR_MAX_CHARS)
    val nuance = (data["nuance"] as? String)
      ?.trim()
      ?.take(NUANCE_MAX_CHARS)
      ?.ifEmpty { null }
      ?: naming.nuance.take(NUANCE_MAX_CHARS).ifEmpty { null }
    val whisper = (data["whisper"] as? String)
      ?.trim()
      ?.take(WHISPER_MAX_CHARS)
      ?.ifEmpty { null }

    return ObservationEntry(
      id = docId,
      schemaVersion = 2,
      timestamp = timestamp,
      baseMood = coord.baseMood.wireValue,
      valenceOffset = coord.valenceOffset,
      valenceScore = coord.valenceScore,
      energyOffset = coord.energyOffset,
      descriptor = descriptor,
      nuance = nuance,
      whisper = whisper,
    )
  }

  /**
   * Computes which local entries need uploading on sign-in, skipping any entry already present
   * in the per-account sync ledger or already in Firestore by ID or content signature.
   */
  fun planLocalUploads(
    ownerId: String,
    localEntries: List<ObservationEntry>,
    syncedLedgerIds: Set<String>,
    existingCloudIds: Set<String>,
    existingSignatures: Set<String>,
  ): List<PendingCloudUpload> {
    val plannedSignatures = HashSet(existingSignatures)
    val plannedDocIds = HashSet(existingCloudIds)
    val uploads = mutableListOf<PendingCloudUpload>()

    for (entry in localEntries) {
      if (entry.id in syncedLedgerIds || entry.id in plannedDocIds) continue
      val cloudDocId = cloudDocIdForLocalEntry(ownerId, entry.id)
      if (cloudDocId in syncedLedgerIds || cloudDocId in plannedDocIds) continue
      val sig = entrySignature(entry)
      if (sig in plannedSignatures) continue

      plannedDocIds += cloudDocId
      plannedSignatures += sig
      uploads += PendingCloudUpload(
        localId = entry.id,
        cloudDocId = cloudDocId,
        entry = entry.copy(
          id = cloudDocId,
          timestamp = canonicalIsoTimestamp(entry.timestamp),
        ),
      )
    }
    return uploads
  }

  /**
   * Merges an authoritative cloud snapshot with any local entries that are still mid-flight,
   * while excluding entries explicitly undone locally before the server echoes the deletion.
   */
  fun mergeCloudSnapshot(
    cloudEntries: List<ObservationEntry>,
    localEntries: List<ObservationEntry>,
    pendingUpsertIds: Set<String>,
    pendingDeleteIds: Set<String>,
  ): List<ObservationEntry> {
    val byId = LinkedHashMap<String, ObservationEntry>()
    val signatures = HashSet<String>()

    for (entry in cloudEntries) {
      if (entry.id in pendingDeleteIds) continue
      byId[entry.id] = entry
      signatures += entrySignature(entry)
    }

    for (local in localEntries) {
      if (local.id !in pendingUpsertIds) continue
      if (local.id in pendingDeleteIds) continue
      if (local.id in byId) continue
      val sig = entrySignature(local)
      if (sig in signatures) continue
      byId[local.id] = local
      signatures += sig
    }

    return byId.values.sortedBy { TideMemory.parseEpochMs(it.timestamp) }
  }
}
