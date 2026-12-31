package run.cloud.moodflow.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherEngineTest {

  @Test
  fun `base scores map sad fine happy to 0 5 10`() {
    assertEquals(0, WeatherEngine.calculateBaseScore(BaseMood.SAD))
    assertEquals(5, WeatherEngine.calculateBaseScore(BaseMood.FINE))
    assertEquals(10, WeatherEngine.calculateBaseScore(BaseMood.HAPPY))
  }

  @Test
  fun `applyWeatherOffset clamps offsets and valence score`() {
    val low = WeatherEngine.applyWeatherOffset(BaseMood.SAD, -9, -9)
    assertEquals(-3, low.valenceOffset)
    assertEquals(-3, low.valenceScore)
    assertEquals(-3, low.energyOffset)

    val high = WeatherEngine.applyWeatherOffset(BaseMood.HAPPY, 9, 9)
    assertEquals(3, high.valenceOffset)
    assertEquals(13, high.valenceScore)
    assertEquals(3, high.energyOffset)
  }

  @Test
  fun `untouched zero-offset taps keep base mood names while refined offsets use weather names`() {
    assertEquals("Heavy", WeatherEngine.nameTheWeather(BaseMood.SAD, 0, 0).descriptor)
    assertEquals("Fine", WeatherEngine.nameTheWeather(BaseMood.FINE, 0, 0).descriptor)
    assertEquals("Bright", WeatherEngine.nameTheWeather(BaseMood.HAPPY, 0, 0).descriptor)

    assertEquals("Heavy", WeatherEngine.nameTheWeather(BaseMood.SAD, 0, 1).descriptor)
    assertEquals("Bright", WeatherEngine.nameTheWeather(BaseMood.HAPPY, 0, 1).descriptor)
    assertEquals("Stormy", WeatherEngine.nameTheWeather(BaseMood.SAD, -1, 0).descriptor)
    assertEquals("Radiant", WeatherEngine.nameTheWeather(BaseMood.HAPPY, 1, 0).descriptor)
  }

  @Test
  fun `nameTheWeather preserves provenance nuance across overlapping valence totals`() {
    // sad +3 and fine -2 both land at valence_score = 3, but carry distinct nuances
    val sadLifting = WeatherEngine.nameTheWeather(BaseMood.SAD, 3, 0)
    val fineLeaningLow = WeatherEngine.nameTheWeather(BaseMood.FINE, -2, 0)
    assertEquals("Clouded", sadLifting.descriptor)
    assertEquals("Clouded", fineLeaningLow.descriptor)
    assertTrue(sadLifting.nuance.contains("lifting"))
    assertTrue(fineLeaningLow.nuance.contains("leaning low"))
  }

  @Test
  fun `chooseSettleResponse checks bright valence before energy`() {
    val peaceful = WeatherEngine.chooseSettleResponse(valenceScore = 10, energyOffset = -3, refined = true)
    assertEquals(SettleTier.SAVOR, peaceful.tier)
    assertFalse(peaceful.offerBreath)

    val drained = WeatherEngine.chooseSettleResponse(valenceScore = 1, energyOffset = -2, refined = true)
    assertEquals(SettleTier.REST, drained.tier)
    assertEquals("Noted. Nothing else needed right now.", drained.message)
    assertNull(drained.notePrompt)

    val squall = WeatherEngine.chooseSettleResponse(valenceScore = 1, energyOffset = 3, refined = true)
    assertEquals(SettleTier.BREATHE, squall.tier)
    assertTrue(squall.offerBreath)

    val refinedFine = WeatherEngine.chooseSettleResponse(valenceScore = 5, energyOffset = 0, refined = true)
    assertEquals(SettleTier.STEADY, refinedFine.tier)

    val tappedFine = WeatherEngine.chooseSettleResponse(valenceScore = 5, energyOffset = 0, refined = false)
    assertEquals(SettleTier.PLAIN, tappedFine.tier)
  }

  @Test
  fun `derivePondSurface keeps wave physics invariant across themes while adapting colors`() {
    val twilight = WeatherEngine.derivePondSurface(5, 2, PondTheme.TWILIGHT)
    val mist = WeatherEngine.derivePondSurface(5, 2, PondTheme.MIST)
    val tarn = WeatherEngine.derivePondSurface(5, 2, PondTheme.TARN)

    assertEquals(twilight.rippleFrequency, mist.rippleFrequency, 0.0001f)
    assertEquals(twilight.rippleAmplitude, tarn.rippleAmplitude, 0.0001f)
    assertNotEquals(twilight.skyTone, mist.skyTone)
    assertTrue(mist.strokeGain > twilight.strokeGain)
  }

  @Test
  fun `auto theme chooses mist only in daytime light mode`() {
    assertEquals(PondTheme.MIST, PondThemeResolver.resolve(ThemePreference.AUTO, prefersDark = false, localHour = 10))
    assertEquals(PondTheme.TWILIGHT, PondThemeResolver.resolve(ThemePreference.AUTO, prefersDark = true, localHour = 10))
    assertEquals(PondTheme.TWILIGHT, PondThemeResolver.resolve(ThemePreference.AUTO, prefersDark = false, localHour = 21))
    assertEquals(PondTheme.TARN, PondThemeResolver.resolve(ThemePreference.TARN, prefersDark = false, localHour = 10))
  }

  @Test
  fun `valence and energy step labels use plain words with no digits`() {
    val valenceLabels = mutableSetOf<String>()
    val energyStepLabels = mutableSetOf<String>()
    for (step in -3..3) {
      val moodLabel = WeatherEngine.getValenceOffsetLabel(step)
      val energyLabel = WeatherEngine.getEnergyLabel(step)
      val energyStepLabel = WeatherEngine.getEnergyOffsetLabel(step)
      assertTrue(moodLabel.isNotBlank())
      assertTrue(energyLabel.isNotBlank())
      assertTrue(energyStepLabel.isNotBlank())
      assertFalse(moodLabel.any { it.isDigit() || it == '+' || it == '-' })
      assertFalse(energyLabel.any { it.isDigit() || it == '+' || it == '-' })
      assertFalse(energyStepLabel.any { it.isDigit() || it == '+' || it == '-' })
      valenceLabels += moodLabel
      energyStepLabels += energyStepLabel
    }
    assertEquals(7, valenceLabels.size)
    assertEquals(7, energyStepLabels.size)
    assertEquals("Centered", WeatherEngine.getValenceOffsetLabel(0))
    assertEquals("Brighter", WeatherEngine.getValenceOffsetLabel(2))
    assertEquals("Lower", WeatherEngine.getValenceOffsetLabel(-2))
    assertEquals("Very low", WeatherEngine.getEnergyOffsetLabel(-3))
    assertEquals("Even", WeatherEngine.getEnergyOffsetLabel(0))
    assertEquals("Very energized", WeatherEngine.getEnergyOffsetLabel(3))
  }

  @Test
  fun `keyboard refinement announcements distinguish every step without numeric grades`() {
    val stepTwo = WeatherEngine.formatKeyboardRefinementAnnouncement(
      headerTitle = "Buzzing",
      headerSubtitle = "Energy: Energized — Enter to save, Esc to cancel",
      valenceOffset = 2,
      energyOffset = 2,
      beyondRim = false,
    )
    val stepThree = WeatherEngine.formatKeyboardRefinementAnnouncement(
      headerTitle = "Buzzing",
      headerSubtitle = "Energy: Energized — Enter to save, Esc to cancel",
      valenceOffset = 2,
      energyOffset = 3,
      beyondRim = false,
    )
    assertNotEquals(stepTwo, stepThree)
    assertFalse(stepTwo.any { it.isDigit() || it == '+' || it == '-' })
    assertFalse(stepThree.any { it.isDigit() || it == '+' || it == '-' })
    assertTrue(stepTwo.contains("Mood: Brighter"))
    assertTrue(stepThree.contains("Energy: Very energized"))

    val canceled = WeatherEngine.formatKeyboardRefinementAnnouncement(
      headerTitle = "Let go to cancel",
      headerSubtitle = "Nothing will be saved",
      valenceOffset = 3,
      energyOffset = 3,
      beyondRim = true,
    )
    assertEquals("Let go to cancel. Nothing will be saved", canceled)
  }
}
