package run.cloud.moodflow.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.ObservationEntry
import run.cloud.moodflow.domain.TideMemory

@Entity(tableName = "observations")
data class ObservationEntity(
  @PrimaryKey val id: String,
  @ColumnInfo(name = "schema_version") val schemaVersion: Int = 2,
  val timestamp: String,
  @ColumnInfo(name = "timestamp_epoch_ms") val timestampEpochMs: Long,
  @ColumnInfo(name = "base_mood") val baseMood: String,
  @ColumnInfo(name = "valence_offset") val valenceOffset: Int,
  @ColumnInfo(name = "valence_score") val valenceScore: Int,
  @ColumnInfo(name = "energy_offset") val energyOffset: Int,
  val descriptor: String,
  val nuance: String? = null,
  val whisper: String? = null,
) {
  fun toDomain(): ObservationEntry = ObservationEntry(
    id = id,
    schemaVersion = schemaVersion,
    timestamp = timestamp,
    baseMood = baseMood,
    valenceOffset = valenceOffset,
    valenceScore = valenceScore,
    energyOffset = energyOffset,
    descriptor = if (valenceOffset == 0 && energyOffset == 0) BaseMood.fromWire(baseMood).label else descriptor,
    nuance = nuance,
    whisper = whisper,
  )

  companion object {
    fun fromDomain(entry: ObservationEntry): ObservationEntity = ObservationEntity(
      id = entry.id,
      schemaVersion = entry.schemaVersion,
      timestamp = entry.timestamp,
      timestampEpochMs = TideMemory.parseEpochMs(entry.timestamp),
      baseMood = entry.baseMood,
      valenceOffset = entry.valenceOffset,
      valenceScore = entry.valenceScore,
      energyOffset = entry.energyOffset,
      descriptor = entry.descriptor,
      nuance = entry.nuance,
      whisper = entry.whisper,
    )
  }
}
