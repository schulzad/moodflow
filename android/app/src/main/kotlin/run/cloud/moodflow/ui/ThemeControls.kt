package run.cloud.moodflow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import run.cloud.moodflow.domain.PondThemeResolver
import run.cloud.moodflow.domain.ThemePreference
import run.cloud.moodflow.ui.theme.LocalPondTokens

@Composable
fun ThemeGlyph(
  preference: ThemePreference,
  color: Color,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier.size(18.dp)) {
    val s = size.minDimension / 20f
    val stroke = Stroke(width = 1.5f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (preference) {
      ThemePreference.TWILIGHT -> {
        val moon = Path().apply {
          moveTo(15.2f * s, 12.2f * s)
          cubicTo(11.4f * s, 13.0f * s, 7.6f * s, 9.6f * s, 8.2f * s, 4.6f * s)
          cubicTo(4.6f * s, 6.0f * s, 3.5f * s, 10.8f * s, 6.2f * s, 14.2f * s)
          cubicTo(8.8f * s, 17.2f * s, 13.8f * s, 16.0f * s, 15.2f * s, 12.2f * s)
          close()
        }
        drawPath(moon, color = color, style = stroke)
      }

      ThemePreference.MIST -> {
        drawArc(
          color = color,
          startAngle = 180f,
          sweepAngle = 180f,
          useCenter = false,
          topLeft = Offset(6f * s, 6.5f * s),
          size = Size(8f * s, 8f * s),
          style = stroke,
        )
        drawLine(color, Offset(10f * s, 3f * s), Offset(10f * s, 4.6f * s), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
        drawLine(color, Offset(4.4f * s, 5.4f * s), Offset(5.5f * s, 6.5f * s), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
        drawLine(color, Offset(15.6f * s, 5.4f * s), Offset(14.5f * s, 6.5f * s), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
        drawLine(color, Offset(3f * s, 13.2f * s), Offset(17f * s, 13.2f * s), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
        drawLine(color, Offset(5.5f * s, 16.2f * s), Offset(14.5f * s, 16.2f * s), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
      }

      ThemePreference.TARN -> {
        val tree = Path().apply {
          moveTo(10f * s, 3f * s)
          lineTo(5.5f * s, 9f * s)
          lineTo(8f * s, 9f * s)
          lineTo(4.5f * s, 14f * s)
          lineTo(15.5f * s, 14f * s)
          lineTo(12f * s, 9f * s)
          lineTo(14.5f * s, 9f * s)
          close()
        }
        drawPath(tree, color = color, style = stroke)
        drawLine(color, Offset(10f * s, 14f * s), Offset(10f * s, 17f * s), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
      }

      ThemePreference.AUTO -> {
        drawCircle(color = color, radius = 6.2f * s, center = Offset(10f * s, 10f * s), style = stroke)
        val half = Path().apply {
          arcTo(
            rect = Rect(3.8f * s, 3.8f * s, 16.2f * s, 16.2f * s),
            startAngleDegrees = -90f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false,
          )
          close()
        }
        drawPath(half, color = color)
      }
    }
  }
}

@Composable
fun ThemeCycleButton(
  preference: ThemePreference,
  onSelect: (ThemePreference) -> Unit,
  modifier: Modifier = Modifier,
) {
  val tokens = LocalPondTokens.current
  val next = PondThemeResolver.nextInCycle(preference)
  val description = "Theme: ${preference.displayName} — switch to ${next.displayName}"

  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .size(38.dp)
      .clip(CircleShape)
      .background(Brush.verticalGradient(listOf(tokens.glassTop, tokens.glassBottom)))
      .border(1.dp, tokens.glassEdge, CircleShape)
      .clickable(role = Role.Button) { onSelect(next) }
      .semantics { contentDescription = description },
  ) {
    ThemeGlyph(preference = preference, color = tokens.ink.copy(alpha = 0.92f))
  }
}
