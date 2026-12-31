package run.cloud.moodflow.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import run.cloud.moodflow.domain.ObservationEntry
import java.util.Collections

data class CloudSyncState(
  val isSyncing: Boolean = false,
  val statusMessage: String? = null,
  val errorMessage: String? = null,
)

/**
 * Offline-first Firestore coordinator targeting the named Enterprise database "moodflow-db"
 * (/observations/{id}) shared with https://moodflow.cloud.run.
 *
 * Room remains the immediate local source of truth; Firestore writes are enqueued without
 * blocking UI or widget taps, and real-time snapshots mirror cloud changes back into Room.
 */
class CloudSyncEngine(
  private val dao: ObservationDao,
  private val syncPreferences: SyncPreferences,
  private val authManager: GoogleAuthManager,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mirrorMutex = Mutex()

  private val firestore: FirebaseFirestore by lazy {
    Firebase.firestore(CloudSyncCodec.FIRESTORE_DATABASE_ID)
  }

  private val _syncState = MutableStateFlow(CloudSyncState())
  val syncState: StateFlow<CloudSyncState> = _syncState.asStateFlow()

  private val pendingUpsertIds: MutableSet<String> = Collections.synchronizedSet(HashSet())
  private val pendingDeleteIds: MutableSet<String> = Collections.synchronizedSet(HashSet())

  private var activeOwnerId: String? = null
  private var sessionJob: Job? = null
  private var snapshotRegistration: ListenerRegistration? = null

  init {
    scope.launch {
      authManager.account.collect { account ->
        handleAccountChange(account)
      }
    }
  }

  fun currentOwnerId(): String? = authManager.currentUid()

  fun clearMessages() {
    _syncState.update { it.copy(statusMessage = null, errorMessage = null) }
  }

  fun reportAuthMessage(message: String, isError: Boolean) {
    _syncState.update {
      if (isError) {
        it.copy(errorMessage = message, statusMessage = null)
      } else {
        it.copy(statusMessage = message, errorMessage = null)
      }
    }
  }

  private fun handleAccountChange(account: CloudAuthAccount?) {
    val nextUid = account?.uid
    if (nextUid == activeOwnerId && (nextUid == null || sessionJob?.isActive == true)) {
      return
    }
    detachListener()
    sessionJob?.cancel()
    activeOwnerId = nextUid
    pendingUpsertIds.clear()
    pendingDeleteIds.clear()

    if (nextUid == null) {
      _syncState.update { it.copy(isSyncing = false) }
      return
    }

    sessionJob = scope.launch {
      startCloudSession(nextUid)
    }
  }

  private suspend fun startCloudSession(ownerId: String) {
    _syncState.update { it.copy(isSyncing = true, errorMessage = null) }
    try {
      val uploaded = syncLocalEntriesToCloud(ownerId)
      if (uploaded > 0) {
        val word = if (uploaded == 1) "entry" else "entries"
        _syncState.update {
          it.copy(
            statusMessage = "Synced $uploaded local $word to your account.",
            errorMessage = null,
          )
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      logStructuredError("sync_local_to_cloud", CloudSyncCodec.OBSERVATIONS_COLLECTION, ownerId, e)
      _syncState.update {
        it.copy(
          errorMessage = friendlySyncError(e, "Could not finish uploading local entries right now. They stay safely on this phone."),
        )
      }
    } finally {
      if (activeOwnerId == ownerId) {
        attachSnapshotListener(ownerId)
        _syncState.update { it.copy(isSyncing = false) }
      }
    }
  }

  private suspend fun syncLocalEntriesToCloud(ownerId: String): Int {
    val localEntries = dao.getAllOnce().map { it.toDomain() }
    if (localEntries.isEmpty()) return 0

    val ledger = syncPreferences.readLedger(ownerId)
    val cloudSnap = firestore.collection(CloudSyncCodec.OBSERVATIONS_COLLECTION)
      .whereEqualTo("ownerId", ownerId)
      .get()
      .await()

    val existingCloudIds = HashSet<String>(cloudSnap.size())
    val existingSignatures = HashSet<String>(cloudSnap.size())
    for (doc in cloudSnap.documents) {
      existingCloudIds += doc.id
      CloudSyncCodec.parseFirestoreDocument(doc.id, doc.data.orEmpty())?.let { parsed ->
        existingSignatures += CloudSyncCodec.entrySignature(parsed)
      }
    }

    val uploads = CloudSyncCodec.planLocalUploads(
      ownerId = ownerId,
      localEntries = localEntries,
      syncedLedgerIds = ledger,
      existingCloudIds = existingCloudIds,
      existingSignatures = existingSignatures,
    )
    if (uploads.isEmpty()) return 0

    for (chunk in uploads.chunked(CloudSyncCodec.FIRESTORE_BATCH_LIMIT)) {
      val batch = firestore.batch()
      for (item in chunk) {
        val ref = firestore.collection(CloudSyncCodec.OBSERVATIONS_COLLECTION).document(item.cloudDocId)
        batch.set(ref, CloudSyncCodec.buildValidatedFirestoreRecord(ownerId, item.entry))
        pendingUpsertIds += item.cloudDocId
      }
      try {
        batch.commit().await()
      } finally {
        for (item in chunk) {
          pendingUpsertIds -= item.cloudDocId
        }
      }
      mirrorMutex.withLock {
        dao.migrateLocalIds(
          chunk.map { it.localId to ObservationEntity.fromDomain(it.entry) },
        )
      }
      val recordedIds = buildList(chunk.size * 2) {
        for (item in chunk) {
          add(item.localId)
          add(item.cloudDocId)
        }
      }
      syncPreferences.addToLedger(ownerId, recordedIds)
    }

    return uploads.size
  }

  private fun attachSnapshotListener(ownerId: String) {
    detachListener()
    var hasReceivedServerSnapshot = false
    snapshotRegistration = firestore.collection(CloudSyncCodec.OBSERVATIONS_COLLECTION)
      .whereEqualTo("ownerId", ownerId)
      .addSnapshotListener { snapshot, error ->
        if (error != null) {
          logStructuredError("list", CloudSyncCodec.OBSERVATIONS_COLLECTION, ownerId, error)
          _syncState.update {
            it.copy(
              errorMessage = friendlySyncError(
                error,
                "Cloud Sync paused due to a connection issue. Your entries remain safely saved on this phone.",
              ),
            )
          }
          return@addSnapshotListener
        }
        if (snapshot == null || activeOwnerId != ownerId) return@addSnapshotListener

        if (!snapshot.metadata.isFromCache) {
          hasReceivedServerSnapshot = true
        }
        // Avoid wiping existing Room history with a cold empty Firestore disk cache before server response.
        if (snapshot.metadata.isFromCache && snapshot.isEmpty && !hasReceivedServerSnapshot) {
          return@addSnapshotListener
        }

        val cloudEntries = snapshot.documents.mapNotNull { doc ->
          CloudSyncCodec.parseFirestoreDocument(doc.id, doc.data.orEmpty())
        }

        scope.launch {
          mirrorMutex.withLock {
            if (activeOwnerId != ownerId) return@withLock
            val currentLocal = dao.getAllOnce().map { it.toDomain() }
            val merged = CloudSyncCodec.mergeCloudSnapshot(
              cloudEntries = cloudEntries,
              localEntries = currentLocal,
              pendingUpsertIds = synchronized(pendingUpsertIds) { pendingUpsertIds.toSet() },
              pendingDeleteIds = synchronized(pendingDeleteIds) { pendingDeleteIds.toSet() },
            )
            dao.replaceAll(merged.map { ObservationEntity.fromDomain(it) })
            syncPreferences.addToLedger(ownerId, cloudEntries.map { it.id })
          }
        }
      }
  }

  private fun detachListener() {
    snapshotRegistration?.remove()
    snapshotRegistration = null
  }

  /**
   * Immediately queues a validated observation upsert in Firestore without blocking Room or UI.
   */
  fun enqueueUpsert(ownerId: String, entry: ObservationEntry) {
    val record = CloudSyncCodec.buildValidatedFirestoreRecord(ownerId, entry)
    pendingUpsertIds += entry.id
    pendingDeleteIds -= entry.id
    syncPreferences.addToLedger(ownerId, listOf(entry.id))
    val task = firestore.collection(CloudSyncCodec.OBSERVATIONS_COLLECTION)
      .document(entry.id)
      .set(record)
    scope.launch {
      try {
        task.await()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logStructuredError("create", "${CloudSyncCodec.OBSERVATIONS_COLLECTION}/${entry.id}", ownerId, e)
        _syncState.update {
          it.copy(
            errorMessage = friendlySyncError(
              e,
              "Could not sync that entry just now. It is still safely saved on this phone.",
            ),
          )
        }
      } finally {
        pendingUpsertIds -= entry.id
      }
    }
  }

  /**
   * Queues chunked Firestore batch writes for imported or sample entries without blocking UI.
   */
  fun enqueueBatchUpsert(ownerId: String, entries: List<ObservationEntry>) {
    if (entries.isEmpty()) return
    val ids = entries.map { it.id }
    pendingUpsertIds.addAll(ids)
    pendingDeleteIds.removeAll(ids.toSet())
    syncPreferences.addToLedger(ownerId, ids)

    val batches = entries.chunked(CloudSyncCodec.FIRESTORE_BATCH_LIMIT).map { chunk ->
      val batch = firestore.batch()
      for (entry in chunk) {
        val ref = firestore.collection(CloudSyncCodec.OBSERVATIONS_COLLECTION).document(entry.id)
        batch.set(ref, CloudSyncCodec.buildValidatedFirestoreRecord(ownerId, entry))
      }
      chunk to batch.commit()
    }

    scope.launch {
      try {
        for ((chunk, task) in batches) {
          try {
            task.await()
          } finally {
            pendingUpsertIds.removeAll(chunk.map { it.id }.toSet())
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logStructuredError("write", CloudSyncCodec.OBSERVATIONS_COLLECTION, ownerId, e)
        _syncState.update {
          it.copy(
            errorMessage = friendlySyncError(
              e,
              "Some imported entries couldn't sync to the cloud yet. They are safely saved on this phone.",
            ),
          )
        }
      }
    }
  }

  /**
   * Queues a whisper-only update matching firestore.rules (affectedKeys().hasOnly(['whisper'])).
   */
  fun enqueueWhisperUpdate(ownerId: String, entryId: String, whisper: String?) {
    val value: Any = if (whisper.isNullOrBlank()) FieldValue.delete() else whisper
    val task = firestore.collection(CloudSyncCodec.OBSERVATIONS_COLLECTION)
      .document(entryId)
      .update("whisper", value)
    scope.launch {
      try {
        task.await()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logStructuredError("update", "${CloudSyncCodec.OBSERVATIONS_COLLECTION}/$entryId", ownerId, e)
        _syncState.update {
          it.copy(
            errorMessage = friendlySyncError(
              e,
              "Could not sync that note just now. It is still saved on this phone.",
            ),
          )
        }
      }
    }
  }

  /**
   * Immediately queues a Firestore document deletion without blocking UI or widget Undo.
   */
  fun enqueueDelete(ownerId: String, entryId: String) {
    pendingDeleteIds += entryId
    pendingUpsertIds -= entryId
    val task = firestore.collection(CloudSyncCodec.OBSERVATIONS_COLLECTION)
      .document(entryId)
      .delete()
    scope.launch {
      try {
        task.await()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logStructuredError("delete", "${CloudSyncCodec.OBSERVATIONS_COLLECTION}/$entryId", ownerId, e)
        _syncState.update {
          it.copy(
            errorMessage = friendlySyncError(
              e,
              "Could not remove that entry from Cloud Sync right now.",
            ),
          )
        }
      } finally {
        pendingDeleteIds -= entryId
      }
    }
  }

  /**
   * Deletes all cloud entries owned by the signed-in user in batches of 400.
   */
  suspend fun deleteAllCloudEntries(ownerId: String): Boolean {
    return try {
      val snap = firestore.collection(CloudSyncCodec.OBSERVATIONS_COLLECTION)
        .whereEqualTo("ownerId", ownerId)
        .get()
        .await()
      val docs = snap.documents
      val ids = docs.map { it.id }
      pendingDeleteIds.addAll(ids)
      try {
        for (chunk in docs.chunked(CloudSyncCodec.FIRESTORE_BATCH_LIMIT)) {
          val batch = firestore.batch()
          for (doc in chunk) {
            batch.delete(doc.reference)
          }
          batch.commit().await()
        }
      } finally {
        pendingDeleteIds.removeAll(ids.toSet())
      }
      syncPreferences.clearOwnerLedger(ownerId)
      true
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      logStructuredError("delete", CloudSyncCodec.OBSERVATIONS_COLLECTION, ownerId, e)
      _syncState.update {
        it.copy(
          errorMessage = friendlySyncError(
            e,
            "Cleared entries on this phone, but couldn't reach Cloud Sync to clear your cloud copy.",
          ),
        )
      }
      false
    }
  }

  suspend fun signOut(clearLocal: Boolean) {
    detachListener()
    sessionJob?.cancel()
    activeOwnerId = null
    pendingUpsertIds.clear()
    pendingDeleteIds.clear()
    if (clearLocal) {
      mirrorMutex.withLock {
        dao.deleteAll()
      }
      syncPreferences.clearAllLedgers()
    }
    authManager.signOut()
    _syncState.value = CloudSyncState(
      statusMessage = if (clearLocal) {
        "Signed out and cleared entries from this phone. Your synced cloud copy remains in your account."
      } else {
        "Signed out. Your entries remain saved on this phone."
      },
    )
  }

  private fun friendlySyncError(error: Exception, fallback: String): String {
    if (error is FirebaseFirestoreException) {
      return when (error.code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED,
        FirebaseFirestoreException.Code.UNAUTHENTICATED,
        -> "Cloud Sync needs you to sign in again. Your entries remain safely saved on this phone."
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
          "Cloud Sync is busy right now. Your entries continue saving safely on this phone."
        else -> fallback
      }
    }
    return fallback
  }

  private fun logStructuredError(
    operationType: String,
    path: String,
    ownerId: String?,
    error: Exception,
  ) {
    val account = authManager.account.value
    val code = (error as? FirebaseFirestoreException)?.code?.name ?: error::class.java.simpleName
    Log.w(
      TAG,
      "FirestoreErrorInfo(operationType=$operationType, path=$path, code=$code, uid=${account?.uid ?: ownerId}, message=${error.message})",
      error,
    )
  }

  companion object {
    private const val TAG = "MoodFlowCloudSync"
  }
}
