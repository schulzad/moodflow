package run.cloud.moodflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ObservationDao {
  @Query("SELECT * FROM observations ORDER BY timestamp_epoch_ms ASC")
  fun observeAll(): Flow<List<ObservationEntity>>

  @Query("SELECT * FROM observations ORDER BY timestamp_epoch_ms ASC")
  suspend fun getAllOnce(): List<ObservationEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: ObservationEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAll(entities: List<ObservationEntity>)

  @Query("UPDATE observations SET whisper = :whisper WHERE id = :id")
  suspend fun updateWhisper(id: String, whisper: String?)

  @Query("DELETE FROM observations WHERE id = :id")
  suspend fun deleteById(id: String): Int

  @Query("DELETE FROM observations")
  suspend fun deleteAll()

  @Transaction
  suspend fun replaceAll(entities: List<ObservationEntity>) {
    deleteAll()
    if (entities.isNotEmpty()) {
      insertAll(entities)
    }
  }

  @Transaction
  suspend fun migrateLocalIds(replacements: List<Pair<String, ObservationEntity>>) {
    for ((oldId, updatedEntity) in replacements) {
      if (oldId != updatedEntity.id) {
        deleteById(oldId)
      }
      insert(updatedEntity)
    }
  }
}
