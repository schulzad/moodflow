package run.cloud.moodflow.domain

enum class ThemePreference(
  val wireValue: String,
  val displayName: String,
  val hint: String,
) {
  TWILIGHT("twilight", "Twilight Pond", "Deep slate-blue water"),
  MIST("mist", "Morning Mist", "Pale daylight water"),
  TARN("tarn", "Forest Tarn", "Dark moss and cedar"),
  AUTO("auto", "Auto", "Mist by day in light mode, Twilight otherwise");

  companion object {
    fun fromWire(value: String?): ThemePreference =
      entries.firstOrNull { it.wireValue == value } ?: TWILIGHT
  }
}

/**
 * Resolves a stored theme preference into a concrete pond palette.
 * Mirrors app/src/lib/theme.ts: Auto chooses Morning Mist only during daytime (07:00..18:59)
 * when the device is not in dark mode; otherwise Twilight Pond.
 */
object PondThemeResolver {
  private const val DAY_START_HOUR = 7
  private const val DAY_END_HOUR = 19

  fun resolve(
    preference: ThemePreference,
    prefersDark: Boolean,
    localHour: Int,
  ): PondTheme = when (preference) {
    ThemePreference.TWILIGHT -> PondTheme.TWILIGHT
    ThemePreference.MIST -> PondTheme.MIST
    ThemePreference.TARN -> PondTheme.TARN
    ThemePreference.AUTO -> {
      val daytime = localHour in DAY_START_HOUR until DAY_END_HOUR
      if (daytime && !prefersDark) PondTheme.MIST else PondTheme.TWILIGHT
    }
  }

  fun nextInCycle(current: ThemePreference): ThemePreference {
    val all = ThemePreference.entries
    return all[(current.ordinal + 1) % all.size]
  }
}
