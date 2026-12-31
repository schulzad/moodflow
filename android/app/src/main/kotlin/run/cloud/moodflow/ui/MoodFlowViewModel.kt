package run.cloud.moodflow.ui

import android.app.Activity
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import run.cloud.moodflow.data.CloudAuthAccount
import run.cloud.moodflow.data.CloudSyncState
import run.cloud.moodflow.data.MoodFlowContainer
import run.cloud.moodflow.data.SignInOutcome
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.IMPORT_MAX_BYTES
import run.cloud.moodflow.domain.ObservationEntry
import run.cloud.moodflow.domain.SettleResponse
import run.cloud.moodflow.domain.ThemePreference
import run.cloud.moodflow.domain.TideMemory
import run.cloud.moodflow.domain.WeatherEngine
import run.cloud.moodflow.widget.MoodFlowWidget

enum class BreathPhase {
  IDLE,
  INHALE,
  EXHALE,
  DONE,
}

data class SettledBannerState(
  val entry: ObservationEntry,
  val refined: Boolean,
  val response: SettleResponse,
)

class MoodFlowViewModel(application: Application) : AndroidViewModel(application) {

  private val container = MoodFlowContainer.getInstance(application)
  private val repository = container.repository
  private val authManager = container.authManager
  private val cloudSyncEngine = container.cloudSyncEngine

  val allEntries: StateFlow<List<ObservationEntry>> = repository.observations.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000L),
    initialValue = emptyList(),
  )

  val themePreference: StateFlow<ThemePreference> = repository.themePreference
  val cloudAccount: StateFlow<CloudAuthAccount?> = authManager.account
  val cloudSyncState: StateFlow<CloudSyncState> = cloudSyncEngine.syncState

  private val _authBusy = MutableStateFlow(false)
  val authBusy: StateFlow<Boolean> = _authBusy.asStateFlow()

  private val _settled = MutableStateFlow<SettledBannerState?>(null)
  val settled: StateFlow<SettledBannerState?> = _settled.asStateFlow()

  private val _whisperOpen = MutableStateFlow(false)
  val whisperOpen: StateFlow<Boolean> = _whisperOpen.asStateFlow()

  private val _whisperDraft = MutableStateFlow("")
  val whisperDraft: StateFlow<String> = _whisperDraft.asStateFlow()

  private val _breathPhase = MutableStateFlow(BreathPhase.IDLE)
  val breathPhase: StateFlow<BreathPhase> = _breathPhase.asStateFlow()

  private val _windowDays = MutableStateFlow<Int?>(14)
  val windowDays: StateFlow<Int?> = _windowDays.asStateFlow()

  private val _seeding = MutableStateFlow(false)
  val seeding: StateFlow<Boolean> = _seeding.asStateFlow()

  private val _importing = MutableStateFlow(false)
  val importing: StateFlow<Boolean> = _importing.asStateFlow()

  private val _importStatus = MutableStateFlow<String?>(null)
  val importStatus: StateFlow<String?> = _importStatus.asStateFlow()

  private var breathJob: Job? = null
  private var importJob: Job? = null

  fun selectTheme(preference: ThemePreference) {
    repository.selectTheme(preference)
    viewModelScope.launch {
      withContext(NonCancellable) {
        MoodFlowWidget.refreshAll(getApplication(), themePreference = preference)
      }
    }
  }

  fun clearCloudMessages() {
    cloudSyncEngine.clearMessages()
  }

  fun signInWithGoogle(activity: Activity) {
    if (_authBusy.value) return
    _authBusy.value = true
    cloudSyncEngine.clearMessages()
    viewModelScope.launch {
      try {
        when (val outcome = authManager.signInWithGoogle(activity)) {
          is SignInOutcome.Success -> {
            // CloudSyncEngine observes authManager.account and starts syncing automatically.
          }
          SignInOutcome.Cancelled -> Unit
          is SignInOutcome.Error -> {
            cloudSyncEngine.reportAuthMessage(outcome.message, isError = true)
          }
        }
      } finally {
        _authBusy.value = false
      }
    }
  }

  fun signOutKeepLocal() {
    if (_authBusy.value) return
    _authBusy.value = true
    viewModelScope.launch {
      try {
        withContext(NonCancellable) {
          cloudSyncEngine.signOut(clearLocal = false)
        }
      } finally {
        _authBusy.value = false
      }
    }
  }

  fun signOutAndClearLocal() {
    if (_authBusy.value) return
    _authBusy.value = true
    dismissSettled()
    val pendingImport = importJob
    importJob = null
    _importStatus.value = null
    viewModelScope.launch {
      try {
        pendingImport?.cancelAndJoin()
        withContext(NonCancellable) {
          cloudSyncEngine.signOut(clearLocal = true)
          withContext(Dispatchers.IO) {
            ExportShareHelper.clearCachedExports(getApplication())
          }
          MoodFlowWidget.refreshAll(getApplication(), clearBanner = true)
        }
      } finally {
        _authBusy.value = false
      }
    }
  }

  fun setWindowDays(days: Int?) {
    _windowDays.value = days
  }

  fun commitObservation(
    baseMood: BaseMood,
    valenceOffset: Int,
    energyOffset: Int,
    refined: Boolean,
    onCommitted: (ObservationEntry, SettleResponse) -> Unit = { _, _ -> },
  ) {
    stopBreath()
    viewModelScope.launch {
      val entry = withContext(NonCancellable) {
        repository.persistEntry(
          baseMood = baseMood,
          valenceOffset = valenceOffset,
          energyOffset = energyOffset,
        )
      }
      val response = WeatherEngine.chooseSettleResponse(
        valenceScore = entry.valenceScore,
        energyOffset = entry.energyOffset,
        refined = refined,
      )
      _whisperOpen.value = false
      _whisperDraft.value = ""
      _breathPhase.value = BreathPhase.IDLE
      _settled.value = SettledBannerState(
        entry = entry,
        refined = refined,
        response = response,
      )
      onCommitted(entry, response)
    }
  }

  fun dismissSettled() {
    stopBreath()
    _settled.value = null
    _whisperOpen.value = false
    _whisperDraft.value = ""
  }

  fun openWhisper() {
    _whisperOpen.value = true
  }

  fun updateWhisperDraft(text: String) {
    _whisperDraft.value = text
  }

  fun saveSettledWhisper(onSaved: () -> Unit = {}) {
    val current = _settled.value ?: return
    val text = _whisperDraft.value.trim()
    _whisperOpen.value = false
    _whisperDraft.value = ""
    _settled.value = null
    if (text.isNotEmpty()) {
      viewModelScope.launch {
        withContext(NonCancellable) {
          repository.attachWhisper(current.entry.id, text)
        }
        onSaved()
      }
    }
  }

  fun undoSettled() {
    val current = _settled.value ?: return
    dismissSettled()
    viewModelScope.launch {
      withContext(NonCancellable) {
        repository.undoEntry(current.entry.id)
      }
    }
  }

  fun startGuidedBreath(
    inhaleMs: Long = 4_000L,
    exhaleMs: Long = 4_000L,
    onComplete: () -> Unit = {},
  ) {
    breathJob?.cancel()
    _breathPhase.value = BreathPhase.INHALE
    breathJob = viewModelScope.launch {
      delay(inhaleMs)
      _breathPhase.value = BreathPhase.EXHALE
      delay(exhaleMs)
      _breathPhase.value = BreathPhase.DONE
      onComplete()
    }
  }

  fun stopBreath() {
    breathJob?.cancel()
    breathJob = null
    _breathPhase.value = BreathPhase.IDLE
  }

  fun attachWhisperInHistory(entryId: String, whisper: String) {
    viewModelScope.launch {
      repository.attachWhisper(entryId, whisper)
    }
  }

  fun deleteEntryInHistory(entryId: String) {
    if (_settled.value?.entry?.id == entryId) {
      dismissSettled()
    }
    viewModelScope.launch {
      repository.undoEntry(entryId)
    }
  }

  fun seedSampleWeek() {
    if (_seeding.value) return
    viewModelScope.launch {
      _seeding.value = true
      try {
        repository.seedSampleWeek()
      } finally {
        _seeding.value = false
      }
    }
  }

  fun clearImportStatus() {
    _importStatus.value = null
  }

  fun importFromUri(uri: Uri) {
    if (_importing.value) return
    importJob = viewModelScope.launch {
      _importing.value = true
      try {
        val textResult = withContext(Dispatchers.IO) {
          val resolver = getApplication<Application>().contentResolver
          resolver.openInputStream(uri)?.use { stream ->
            val buffer = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0L
            while (true) {
              val read = stream.read(buffer)
              if (read <= 0) break
              for (i in 0 until read) {
                if (buffer[i].toInt() == 0) {
                  return@withContext Result.failure<String>(IllegalArgumentException("binary"))
                }
              }
              total += read
              if (total > IMPORT_MAX_BYTES) {
                return@withContext Result.failure<String>(IllegalArgumentException("too_large"))
              }
              out.write(buffer, 0, read)
            }
            Result.success(out.toString(Charsets.UTF_8.name()))
          } ?: Result.failure(IllegalStateException("unreadable"))
        }

        val payload = textResult.getOrElse { err ->
          _importStatus.value = when {
            err is IllegalArgumentException && err.message == "too_large" ->
              "That file is too large to be a Pond Weather export."
            err is IllegalArgumentException && err.message == "binary" ->
              "That file doesn't look like a Pond Weather export."
            else ->
              "Could not read that file. Please try again."
          }
          return@launch
        }

        val result = repository.importEntries(payload)
        _importStatus.value = TideMemory.formatImportSummary(result)
        val activeWindow = _windowDays.value
        if (result.added > 0 && activeWindow != null) {
          val all = repository.getAllEntriesOnce()
          if (TideMemory.filterWindow(all, activeWindow).isEmpty()) {
            _windowDays.value = null
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        _importStatus.value = "Could not import that file. Please try again."
      } finally {
        _importing.value = false
      }
    }
  }

  fun deleteAllEntries() {
    dismissSettled()
    val pendingImport = importJob
    importJob = null
    _importStatus.value = null
    viewModelScope.launch {
      pendingImport?.cancelAndJoin()
      withContext(NonCancellable) {
        repository.deleteAllEntries()
        withContext(Dispatchers.IO) {
          ExportShareHelper.clearCachedExports(getApplication())
        }
        MoodFlowWidget.refreshAll(getApplication(), clearBanner = true)
      }
    }
  }
}
