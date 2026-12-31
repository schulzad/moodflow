package run.cloud.moodflow.data

import org.junit.Assert.assertEquals
import org.junit.Test
import run.cloud.moodflow.domain.ObservationEntry

class ObservationEntityTest {

  private fun reload(baseMood: String, valenceOffset: Int, savedAs: String): ObservationEntry =
    ObservationEntity.fromDomain(
      ObservationEntry(
        id = "id-1",
        timestamp = "2026-12-29T15:00:00Z",
        baseMood = baseMood,
        valenceOffset = valenceOffset,
        valenceScore = 0,
        energyOffset = 0,
        descriptor = savedAs,
      ),
    ).toDomain()

  @Test
  fun `plain taps saved under old names read back with the current ones`() {
    assertEquals("Cloudy", reload("sad", 0, savedAs = "Sad").descriptor)
    assertEquals("Cloudy", reload("sad", 0, savedAs = "Heavy").descriptor)
    assertEquals("Fine", reload("fine", 0, savedAs = "Fine").descriptor)
    assertEquals("Bright", reload("happy", 0, savedAs = "Happy").descriptor)
  }

  @Test
  fun `adjusted entries keep their saved name and stored moods never change`() {
    val stormy = reload("sad", -1, savedAs = "Stormy")
    assertEquals("Stormy", stormy.descriptor)
    assertEquals("sad", stormy.baseMood)
    assertEquals("happy", reload("happy", 0, savedAs = "Happy").baseMood)
  }
}
