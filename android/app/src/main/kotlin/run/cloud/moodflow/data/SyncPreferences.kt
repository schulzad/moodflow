package run.cloud.moodflow.data

import android.content.Context

/**
 * Tracks entry IDs that have already been synchronized with a specific Firebase Auth account so
 * local entries are never uploaded twice across repeated sign-ins.
 */
class SyncPreferences(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun readLedger(ownerId: String): Set<String> =
    prefs.getStringSet(ledgerKey(ownerId), emptySet())?.toSet() ?: emptySet()

  fun addToLedger(ownerId: String, ids: Collection<String>) {
    if (ids.isEmpty()) return
    val merged = readLedger(ownerId).toMutableSet()
    merged.addAll(ids)
    prefs.edit().putStringSet(ledgerKey(ownerId), merged).apply()
  }

  fun clearOwnerLedger(ownerId: String) {
    prefs.edit().remove(ledgerKey(ownerId)).apply()
  }

  fun clearAllLedgers() {
    prefs.edit().clear().apply()
  }

  private fun ledgerKey(ownerId: String): String = "$KEY_PREFIX$ownerId"

  companion object {
    private const val PREFS_NAME = "moodflow_sync_ledger"
    private const val KEY_PREFIX = "synced_ids:"
  }
}
