package run.cloud.moodflow.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.DESCRIPTOR_MAX_CHARS
import run.cloud.moodflow.domain.ImportResult
import run.cloud.moodflow.domain.NUANCE_MAX_CHARS
import run.cloud.moodflow.domain.ObservationEntry
import run.cloud.moodflow.domain.ThemePreference
import run.cloud.moodflow.domain.TideMemory
import run.cloud.moodflow.domain.WHISPER_MAX_CHARS
import run.cloud.moodflow.domain.WeatherEngine
import java.time.Instant
import java.util.UUID

/**
 * Local-first MemoryKernel implementation backed by Room SQLite + device-local ThemePreferences,
 * with optional CloudSyncEngine mirroring to Firestore Enterprise ("moodflow-db") when signed in.
 */
class MoodFlowRepository(
  private val dao: ObservationDao,
  private val themePreferences: ThemePreferences,
  private val cloudSyncEngine: CloudSyncEngine? = null,
) {
  val observations: Flow<List<ObservationEntry>> =
    dao.observeAll().map { list -> list.map { it.toDomain() } }

  val themePreference: StateFlow<ThemePreference> = themePreferences.preference

  fun selectTheme(preference: ThemePreference) {
    themePreferences.select(preference)
  }

  suspend fun persistEntry(
    baseMood: BaseMood,
    valenceOffset: Int,
    energyOffset: Int,
    timestamp: Instant = Instant.now(),
    whisper: String? = null,
  ): ObservationEntry {
    val coord = WeatherEngine.applyWeatherOffset(baseMood, valenceOffset, energyOffset)
    val naming = WeatherEngine.nameTheWeather(coord.baseMood, coord.valenceOffset, coord.energyOffset)
    val cleanWhisper = whisper?.trim()?.take(WHISPER_MAX_CHARS)?.ifEmpty { null }
    val ownerId = cloudSyncEngine?.currentOwnerId()
    val rawId = UUID.randomUUID().toString()
    val entryId = if (ownerId != null) {
      CloudSyncCodec.cloudDocIdForLocalEntry(ownerId, rawId)
    } else {
      rawId
    }
    val entry = ObservationEntry(
      id = entryId,
      schemaVersion = 2,
      timestamp = timestamp.toString(),
      baseMood = coord.baseMood.wireValue,
      valenceOffset = coord.valenceOffset,
      valenceScore = coord.valenceScore,
      energyOffset = coord.energyOffset,
      descriptor = naming.descriptor.take(DESCRIPTOR_MAX_CHARS),
      nuance = naming.nuance.take(NUANCE_MAX_CHARS).ifEmpty { null },
      whisper = cleanWhisper,
    )
    dao.insert(ObservationEntity.fromDomain(entry))
    if (ownerId != null) {
      cloudSyncEngine.enqueueUpsert(ownerId, entry)
    }
    return entry
  }

  suspend fun undoEntry(entryId: String): Boolean {
    val ownerId = cloudSyncEngine?.currentOwnerId()
    var targetId = entryId
    var deleted = dao.deleteById(entryId) > 0
    if (!deleted && ownerId != null) {
      val migratedId = CloudSyncCodec.cloudDocIdForLocalEntry(ownerId, entryId)
      if (migratedId != entryId) {
        deleted = dao.deleteById(migratedId) > 0
        if (deleted) targetId = migratedId
      }
    }
    if (ownerId != null) {
      cloudSyncEngine.enqueueDelete(ownerId, targetId)
    }
    return deleted
  }

  suspend fun attachWhisper(entryId: String, whisper: String) {
    val clean = whisper.trim().take(WHISPER_MAX_CHARS).ifEmpty { null }
    val ownerId = cloudSyncEngine?.currentOwnerId()
    val targetId = resolveStoredId(entryId, ownerId)
    dao.updateWhisper(targetId, clean)
    if (ownerId != null) {
      cloudSyncEngine.enqueueWhisperUpdate(ownerId, targetId, clean)
    }
  }

  suspend fun seedSampleWeek() {
    val ownerId = cloudSyncEngine?.currentOwnerId()
    val samples = TideMemory.buildSampleWeek().map { entry ->
      if (ownerId != null) {
        entry.copy(id = CloudSyncCodec.cloudDocIdForLocalEntry(ownerId, entry.id))
      } else {
        entry
      }
    }
    dao.insertAll(samples.map { ObservationEntity.fromDomain(it) })
    if (ownerId != null) {
      cloudSyncEngine.enqueueBatchUpsert(ownerId, samples)
    }
  }

  suspend fun importEntries(payload: String): ImportResult {
    val parsed = TideMemory.parseImport(payload)
    if (!parsed.ok) {
      return ImportResult(
        added = 0,
        skippedDuplicates = 0,
        skippedInvalid = parsed.invalidCount,
        error = parsed.error,
      )
    }
    if (parsed.entries.isEmpty()) {
      return ImportResult(
        added = 0,
        skippedDuplicates = 0,
        skippedInvalid = parsed.invalidCount,
      )
    }
    val existing = dao.getAllOnce().map { it.toDomain() }
    val plan = TideMemory.planMerge(existing, parsed.entries)
    if (plan.toAdd.isNotEmpty()) {
      val ownerId = cloudSyncEngine?.currentOwnerId()
      val entriesToSave = plan.toAdd.map { entry ->
        if (ownerId != null) {
          entry.copy(
            id = CloudSyncCodec.cloudDocIdForLocalEntry(ownerId, entry.id),
            timestamp = CloudSyncCodec.canonicalIsoTimestamp(entry.timestamp),
          )
        } else {
          entry
        }
      }
      dao.insertAll(entriesToSave.map { ObservationEntity.fromDomain(it) })
      if (ownerId != null) {
        cloudSyncEngine.enqueueBatchUpsert(ownerId, entriesToSave)
      }
    }
    return ImportResult(
      added = plan.toAdd.size,
      skippedDuplicates = plan.skippedDuplicates,
      skippedInvalid = parsed.invalidCount,
    )
  }

  suspend fun getAllEntriesOnce(): List<ObservationEntry> =
    dao.getAllOnce().map { it.toDomain() }

  suspend fun deleteAllEntries() {
    val ownerId = cloudSyncEngine?.currentOwnerId()
    dao.deleteAll()
    if (ownerId != null) {
      cloudSyncEngine.deleteAllCloudEntries(ownerId)
    }
  }

  private suspend fun resolveStoredId(entryId: String, ownerId: String?): String {
    if (ownerId == null) return entryId
    val existingIds = dao.getAllOnce().map { it.id }.toSet()
    if (entryId in existingIds) return entryId
    val migrated = CloudSyncCodec.cloudDocIdForLocalEntry(ownerId, entryId)
    return if (migrated in existingIds) migrated else entryId
  }
}
