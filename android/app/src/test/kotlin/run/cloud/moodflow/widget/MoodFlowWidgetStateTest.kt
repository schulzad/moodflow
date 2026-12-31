package run.cloud.moodflow.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import run.cloud.moodflow.domain.PondTheme
import run.cloud.moodflow.domain.ThemePreference

class MoodFlowWidgetStateTest {

  @Test
  fun `WidgetBannerState only offers undo when both entryId and descriptor are non-blank`() {
    assertFalse(WidgetBannerState(null, null).hasUndoableEntry)
    assertFalse(WidgetBannerState("id-1", null).hasUndoableEntry)
    assertFalse(WidgetBannerState(null, "Fine").hasUndoableEntry)
    assertFalse(WidgetBannerState("  ", "Fine").hasUndoableEntry)
    assertTrue(WidgetBannerState("id-1", "Cloudy").hasUndoableEntry)
  }

  @Test
  fun `resolveWidgetTheme prefers stored Glance preference over fallback for live session updates`() {
    assertEquals(
      PondTheme.MIST,
      resolveWidgetTheme(
        storedWireValue = ThemePreference.MIST.wireValue,
        fallbackPreference = ThemePreference.TWILIGHT,
        prefersDark = true,
        localHour = 22,
      ),
    )
    assertEquals(
      PondTheme.TARN,
      resolveWidgetTheme(
        storedWireValue = ThemePreference.TARN.wireValue,
        fallbackPreference = ThemePreference.MIST,
        prefersDark = false,
        localHour = 10,
      ),
    )
  }

  @Test
  fun `resolveWidgetTheme falls back to ThemePreferences when Glance state is unset or blank`() {
    assertEquals(
      PondTheme.MIST,
      resolveWidgetTheme(
        storedWireValue = null,
        fallbackPreference = ThemePreference.AUTO,
        prefersDark = false,
        localHour = 10,
      ),
    )
    assertEquals(
      PondTheme.TWILIGHT,
      resolveWidgetTheme(
        storedWireValue = "  ",
        fallbackPreference = ThemePreference.AUTO,
        prefersDark = false,
        localHour = 21,
      ),
    )
  }
}
