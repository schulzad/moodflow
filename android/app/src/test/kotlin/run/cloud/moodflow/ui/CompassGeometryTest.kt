package run.cloud.moodflow.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassGeometryTest {
  private fun centerX(input: RefinementInput, originX: Float, width: Float) =
    computeCompassCenterX(input, originX, width, rimPx = 152f, edgePadPx = 14f)

  @Test
  fun `drag ring centers on the pressed anchor`() {
    assertEquals(60f, centerX(RefinementInput.POINTER, 60f, 320f), 0f)
  }

  @Test
  fun `keyboard droplet stays on screen at every step`() {
    for (width in listOf(320f, 360f, 411f, 800f)) {
      for (originX in listOf(60f, width / 2f, width - 60f)) {
        val center = centerX(RefinementInput.KEYBOARD, originX, width)
        val reach = 3 * 28f + 22f
        assertTrue(center - reach >= 0f && center + reach <= width)
      }
    }
  }

  @Test
  fun `axis label fades out as the droplet reaches it`() {
    val label = Rect(0f, 0f, 40f, 16f)
    assertEquals(0f, axisLabelAlpha(label, Offset(20f, 8f), 22f, 10f), 0f)
    assertEquals(0f, axisLabelAlpha(label, Offset(62f, 8f), 22f, 10f), 0f)
    assertEquals(0.5f, axisLabelAlpha(label, Offset(67f, 8f), 22f, 10f), 0.001f)
    assertEquals(1f, axisLabelAlpha(label, Offset(90f, 8f), 22f, 10f), 0f)
  }
}
