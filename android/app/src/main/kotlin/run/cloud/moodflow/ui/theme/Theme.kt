package run.cloud.moodflow.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import run.cloud.moodflow.domain.PondTheme

val LocalPondTokens = staticCompositionLocalOf { pondUiTokensFor(PondTheme.TWILIGHT) }

@Composable
fun MoodFlowTheme(
  pondTheme: PondTheme = PondTheme.TWILIGHT,
  content: @Composable () -> Unit,
) {
  val tokens = pondUiTokensFor(pondTheme)
  val colorScheme = if (tokens.isLight) {
    lightColorScheme(
      primary = tokens.tint,
      onPrimary = tokens.well,
      secondary = tokens.link,
      background = tokens.page,
      onBackground = tokens.ink,
      surface = tokens.sheetTop,
      onSurface = tokens.ink,
      surfaceVariant = tokens.well,
      onSurfaceVariant = tokens.inkSoft,
      outline = tokens.glassEdge,
      error = tokens.dangerLine,
      onError = tokens.well,
    )
  } else {
    darkColorScheme(
      primary = tokens.tint,
      onPrimary = tokens.well,
      secondary = tokens.link,
      background = tokens.page,
      onBackground = tokens.ink,
      surface = tokens.sheetTop,
      onSurface = tokens.ink,
      surfaceVariant = tokens.well,
      onSurfaceVariant = tokens.inkSoft,
      outline = tokens.glassEdge,
      error = tokens.dangerLine,
      onError = tokens.dangerWell,
    )
  }

  CompositionLocalProvider(LocalPondTokens provides tokens) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = PondTypography,
      content = content,
    )
  }
}
