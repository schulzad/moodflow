package run.cloud.moodflow.data

import android.content.Context

/**
 * Process-scoped dependency container shared across MainActivity, QuickCaptureActivity,
 * and MoodFlowWidget so every entry point uses the same Room repository and Cloud Sync engine.
 */
class MoodFlowContainer private constructor(appContext: Context) {
  val database: MoodFlowDatabase = MoodFlowDatabase.getInstance(appContext)
  val themePreferences: ThemePreferences = ThemePreferences(appContext)
  val syncPreferences: SyncPreferences = SyncPreferences(appContext)
  val authManager: GoogleAuthManager = GoogleAuthManager(appContext)
  val cloudSyncEngine: CloudSyncEngine = CloudSyncEngine(
    dao = database.observationDao(),
    syncPreferences = syncPreferences,
    authManager = authManager,
  )
  val repository: MoodFlowRepository = MoodFlowRepository(
    dao = database.observationDao(),
    themePreferences = themePreferences,
    cloudSyncEngine = cloudSyncEngine,
  )

  companion object {
    @Volatile
    private var instance: MoodFlowContainer? = null

    fun getInstance(context: Context): MoodFlowContainer {
      return instance ?: synchronized(this) {
        instance ?: MoodFlowContainer(context.applicationContext).also { instance = it }
      }
    }
  }
}
