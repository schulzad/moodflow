package run.cloud.moodflow.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import run.cloud.moodflow.domain.ThemePreference

/**
 * Device-local theme preference store (mood_theme), never requiring an account.
 */
class ThemePreferences(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  private val _preference = MutableStateFlow(readPreference())
  val preference: StateFlow<ThemePreference> = _preference.asStateFlow()

  private fun readPreference(): ThemePreference =
    ThemePreference.fromWire(prefs.getString(KEY_MOOD_THEME, null))

  fun select(preference: ThemePreference) {
    prefs.edit().putString(KEY_MOOD_THEME, preference.wireValue).apply()
    _preference.value = preference
  }

  companion object {
    private const val PREFS_NAME = "moodflow_prefs"
    private const val KEY_MOOD_THEME = "mood_theme"
  }
}
