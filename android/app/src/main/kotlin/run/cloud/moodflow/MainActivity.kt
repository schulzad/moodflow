package run.cloud.moodflow

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import run.cloud.moodflow.domain.PondThemeResolver
import run.cloud.moodflow.domain.ThemePreference
import run.cloud.moodflow.ui.MoodFlowScreen
import run.cloud.moodflow.ui.MoodFlowViewModel
import run.cloud.moodflow.ui.theme.MoodFlowTheme
import java.time.LocalTime

class MainActivity : ComponentActivity() {
  private val viewModel: MoodFlowViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )

    setContent {
      val themePreference by viewModel.themePreference.collectAsState()
      val systemDark = isSystemInDarkTheme()
      var localHour by remember { mutableIntStateOf(LocalTime.now().hour) }

      // Refresh local hour periodically when Auto mode is active
      LaunchedEffect(themePreference) {
        if (themePreference == ThemePreference.AUTO) {
          while (true) {
            localHour = LocalTime.now().hour
            delay(60_000L)
          }
        }
      }

      val resolvedTheme = PondThemeResolver.resolve(
        preference = themePreference,
        prefersDark = systemDark,
        localHour = localHour,
      )

      // Keep Android status & navigation bar icon contrast synced to light/dark pond polarity
      LaunchedEffect(resolvedTheme.isLight) {
        val barStyle = if (resolvedTheme.isLight) {
          SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        } else {
          SystemBarStyle.dark(Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
      }

      MoodFlowTheme(pondTheme = resolvedTheme) {
        MoodFlowScreen(
          viewModel = viewModel,
          resolvedTheme = resolvedTheme,
        )
      }
    }
  }
}
