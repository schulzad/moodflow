package run.cloud.moodflow.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [ObservationEntity::class],
  version = 1,
  exportSchema = false,
)
abstract class MoodFlowDatabase : RoomDatabase() {
  abstract fun observationDao(): ObservationDao

  companion object {
    @Volatile
    private var instance: MoodFlowDatabase? = null

    fun getInstance(context: Context): MoodFlowDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          MoodFlowDatabase::class.java,
          "moodflow_pond.db",
        ).build().also { instance = it }
      }
    }
  }
}
