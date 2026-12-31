package run.cloud.moodflow.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import run.cloud.moodflow.MainActivity
import run.cloud.moodflow.data.MoodFlowContainer
import run.cloud.moodflow.data.ThemePreferences
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.PondTheme
import run.cloud.moodflow.domain.PondThemeResolver
import run.cloud.moodflow.domain.ThemePreference
import run.cloud.moodflow.domain.WeatherEngine
import run.cloud.moodflow.tile.QuickCaptureActivity
import run.cloud.moodflow.ui.theme.PondUiTokens
import run.cloud.moodflow.ui.theme.pondUiTokensFor
import java.time.LocalTime

internal val KEY_LAST_ENTRY_ID = stringPreferencesKey("last_entry_id")
internal val KEY_LAST_DESCRIPTOR = stringPreferencesKey("last_mood_label_v2")
internal val KEY_THEME_PREFERENCE = stringPreferencesKey("theme_preference")
internal val PARAM_MOOD = ActionParameters.Key<String>("base_mood")
internal val PARAM_UNDO_ENTRY_ID = ActionParameters.Key<String>("undo_entry_id")

private val COMPACT_SIZE = DpSize(220.dp, 110.dp)
private val POND_SIZE = DpSize(220.dp, 168.dp)

internal fun hasRoomForPond(widgetHeight: Dp): Boolean = widgetHeight >= POND_SIZE.height

internal data class WidgetBannerState(
  val entryId: String?,
  val descriptor: String?,
) {
  val hasUndoableEntry: Boolean get() = !entryId.isNullOrBlank() && !descriptor.isNullOrBlank()
}

internal fun resolveWidgetTheme(
  storedWireValue: String?,
  fallbackPreference: ThemePreference,
  prefersDark: Boolean,
  localHour: Int,
): PondTheme {
  val preference = storedWireValue?.takeIf { it.isNotBlank() }?.let(ThemePreference::fromWire)
    ?: fallbackPreference
  return PondThemeResolver.resolve(
    preference = preference,
    prefersDark = prefersDark,
    localHour = localHour,
  )
}

/**
 * Calm 4x2 Jetpack Glance home-screen widget: 1-tap Cloudy / Fine / Bright + quiet Undo.
 * Writes directly to local Room storage with zero streaks, counts, or grades.
 * Widgets can't receive drags, so the pond opens QuickCaptureActivity to set mood and energy.
 */
class MoodFlowWidget : GlanceAppWidget() {

  override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition
  override val sizeMode = SizeMode.Responsive(setOf(COMPACT_SIZE, POND_SIZE))

  override suspend fun provideGlance(context: Context, id: GlanceId) {
    provideContent {
      val composeContext = LocalContext.current
      val prefs = currentState<Preferences>()
      val prefersDark =
        (composeContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
          Configuration.UI_MODE_NIGHT_YES
      val resolvedTheme = resolveWidgetTheme(
        storedWireValue = prefs[KEY_THEME_PREFERENCE],
        fallbackPreference = ThemePreferences(composeContext).preference.value,
        prefersDark = prefersDark,
        localHour = LocalTime.now().hour,
      )
      val banner = WidgetBannerState(
        entryId = prefs[KEY_LAST_ENTRY_ID],
        descriptor = prefs[KEY_LAST_DESCRIPTOR],
      )
      MoodFlowWidgetContent(
        theme = resolvedTheme,
        banner = banner,
      )
    }
  }

  companion object {
    suspend fun refreshAll(
      context: Context,
      clearBanner: Boolean = false,
      themePreference: ThemePreference? = null,
    ) {
      runCatching {
        val activeTheme = themePreference ?: ThemePreferences(context).preference.value
        val manager = GlanceAppWidgetManager(context)
        val ids = manager.getGlanceIds(MoodFlowWidget::class.java)
        ids.forEach { glanceId ->
          updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
            prefs.toMutablePreferences().apply {
              this[KEY_THEME_PREFERENCE] = activeTheme.wireValue
              if (clearBanner) {
                remove(KEY_LAST_ENTRY_ID)
                remove(KEY_LAST_DESCRIPTOR)
              }
            }
          }
        }
        MoodFlowWidget().updateAll(context)
      }
    }
  }
}

@Composable
private fun MoodFlowWidgetContent(
  theme: PondTheme,
  banner: WidgetBannerState,
) {
  val tokens = pondUiTokensFor(theme)
  val cardBg = tokens.page
  val pillBg = if (tokens.isLight) Color(0xFFF3F7F6) else Color(0xFF173145).let {
    if (theme == PondTheme.TARN) Color(0xFF163228) else it
  }
  val finePillBg = if (tokens.isLight) Color(0xFFFFFFFF) else Color(0xFF1E3F57).let {
    if (theme == PondTheme.TARN) Color(0xFF1D4033) else it
  }
  val showPond = hasRoomForPond(LocalSize.current.height)

  Column(
    modifier = GlanceModifier
      .fillMaxSize()
      .cornerRadius(24.dp)
      .background(ColorProvider(cardBg))
      .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      modifier = GlanceModifier.fillMaxWidth().height(36.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (banner.hasUndoableEntry) {
        Text(
          text = "${banner.descriptor} · Saved",
          style = TextStyle(
            color = ColorProvider(tokens.inkStrong),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
          ),
          maxLines = 1,
          modifier = GlanceModifier
            .defaultWeight()
            .semantics { contentDescription = "${banner.descriptor} saved. Open Pond Weather" }
            .clickable(actionStartActivity<MainActivity>()),
        )
        Spacer(modifier = GlanceModifier.width(6.dp))
        Box(
          contentAlignment = Alignment.Center,
          modifier = GlanceModifier
            .height(36.dp)
            .cornerRadius(14.dp)
            .background(ColorProvider(pillBg))
            .semantics { contentDescription = "Undo ${banner.descriptor}" }
            .clickable(
              actionRunCallback<UndoMoodWidgetAction>(
                actionParametersOf(PARAM_UNDO_ENTRY_ID to banner.entryId.orEmpty())
              )
            )
            .padding(horizontal = 12.dp),
        ) {
          Text(
            text = "Undo",
            style = TextStyle(
              color = ColorProvider(tokens.inkStrong),
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
            ),
          )
        }
        Spacer(modifier = GlanceModifier.width(4.dp))
        Box(
          contentAlignment = Alignment.Center,
          modifier = GlanceModifier
            .size(36.dp)
            .cornerRadius(18.dp)
            .semantics { contentDescription = "Dismiss" }
            .clickable(actionRunCallback<DismissWidgetBannerAction>()),
        ) {
          Text(
            text = "✕",
            style = TextStyle(
              color = ColorProvider(tokens.inkSoft),
              fontSize = 13.sp,
            ),
          )
        }
      } else {
        Text(
          text = "POND WEATHER",
          style = TextStyle(
            color = ColorProvider(tokens.inkSoft),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
          ),
          modifier = GlanceModifier
            .defaultWeight()
            .semantics { contentDescription = "Open Pond Weather" }
            .clickable(actionStartActivity<MainActivity>()),
        )
        if (showPond) {
          Text(
            text = "How are you feeling?",
            style = TextStyle(
              color = ColorProvider(tokens.inkSoft),
              fontSize = 12.sp,
            ),
            maxLines = 1,
            modifier = GlanceModifier
              .semantics { contentDescription = "Open Pond Weather" }
              .clickable(actionStartActivity<MainActivity>()),
          )
        } else {
          Box(
            contentAlignment = Alignment.Center,
            modifier = GlanceModifier
              .height(36.dp)
              .cornerRadius(14.dp)
              .background(ColorProvider(pillBg))
              .opensPond()
              .padding(horizontal = 12.dp),
          ) {
            Text(
              text = "Open the pond",
              style = TextStyle(
                color = ColorProvider(tokens.inkStrong),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
              ),
              maxLines = 1,
            )
          }
        }
      }
    }

    Spacer(modifier = GlanceModifier.height(6.dp))

    if (showPond) {
      WidgetPond(theme = theme, tokens = tokens, modifier = GlanceModifier.defaultWeight())
      Spacer(modifier = GlanceModifier.height(8.dp))
    }

    Row(
      modifier = GlanceModifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      MoodWidgetButton(
        mood = BaseMood.SAD,
        backgroundColor = pillBg,
        textColor = tokens.inkStrong,
        modifier = GlanceModifier.defaultWeight(),
      )
      Spacer(modifier = GlanceModifier.width(8.dp))
      MoodWidgetButton(
        mood = BaseMood.FINE,
        backgroundColor = finePillBg,
        textColor = tokens.inkStrong,
        modifier = GlanceModifier.defaultWeight(),
      )
      Spacer(modifier = GlanceModifier.width(8.dp))
      MoodWidgetButton(
        mood = BaseMood.HAPPY,
        backgroundColor = pillBg,
        textColor = tokens.inkStrong,
        modifier = GlanceModifier.defaultWeight(),
      )
    }
  }
}

@Composable
private fun GlanceModifier.opensPond(): GlanceModifier =
  semantics { contentDescription = "Open the pond to set mood and energy" }
    .clickable(actionStartActivity(QuickCaptureActivity.launchIntent(LocalContext.current)))

@Composable
private fun WidgetPond(
  theme: PondTheme,
  tokens: PondUiTokens,
  modifier: GlanceModifier = GlanceModifier,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalAlignment = Alignment.CenterVertically,
    modifier = modifier
      .fillMaxWidth()
      .cornerRadius(16.dp)
      .background(ImageProvider(stillWater(theme)), ContentScale.FillBounds)
      .opensPond(),
  ) {
    Text(
      text = "Open the pond",
      style = TextStyle(
        color = ColorProvider(tokens.inkStrong),
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
      ),
      maxLines = 1,
    )
    Text(
      text = "Drag to set mood and energy",
      style = TextStyle(
        color = ColorProvider(tokens.inkSoft),
        fontSize = 12.sp,
      ),
      maxLines = 1,
    )
  }
}

private fun stillWater(theme: PondTheme): Bitmap {
  val surface = WeatherEngine.derivePondSurface(valenceScore = 5, energyOffset = 0, theme = theme)
  val sky = WeatherEngine.parseHexToArgb(surface.skyTone)
  val mid = WeatherEngine.parseHexToArgb(surface.midTone)
  return Bitmap.createBitmap(1, 64, Bitmap.Config.ARGB_8888).also { bitmap ->
    val paint = Paint().apply {
      shader = LinearGradient(0f, 0f, 0f, 64f, sky, mid, Shader.TileMode.CLAMP)
    }
    Canvas(bitmap).drawPaint(paint)
  }
}

@Composable
private fun MoodWidgetButton(
  mood: BaseMood,
  backgroundColor: Color,
  textColor: Color,
  modifier: GlanceModifier = GlanceModifier,
) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .height(48.dp)
      .cornerRadius(16.dp)
      .background(ColorProvider(backgroundColor))
      .semantics { contentDescription = "Log ${mood.label}" }
      .clickable(
        actionRunCallback<LogMoodWidgetAction>(
          actionParametersOf(PARAM_MOOD to mood.wireValue)
        )
      )
      .padding(horizontal = 8.dp),
  ) {
    Text(
      text = mood.label,
      style = TextStyle(
        color = ColorProvider(textColor),
        fontSize = 14.sp,
        fontWeight = if (mood == BaseMood.FINE) FontWeight.Bold else FontWeight.Medium,
      ),
      maxLines = 1,
    )
  }
}

class LogMoodWidgetAction : ActionCallback {
  override suspend fun onAction(
    context: Context,
    glanceId: GlanceId,
    parameters: ActionParameters,
  ) {
    val mood = BaseMood.fromWire(parameters[PARAM_MOOD])
    val container = MoodFlowContainer.getInstance(context)
    val entry = container.repository.persistEntry(
      baseMood = mood,
      valenceOffset = 0,
      energyOffset = 0,
    )
    updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
      prefs.toMutablePreferences().apply {
        this[KEY_THEME_PREFERENCE] = container.themePreferences.preference.value.wireValue
        this[KEY_LAST_ENTRY_ID] = entry.id
        this[KEY_LAST_DESCRIPTOR] = entry.descriptor
      }
    }
    MoodFlowWidget().update(context, glanceId)
  }
}

class UndoMoodWidgetAction : ActionCallback {
  override suspend fun onAction(
    context: Context,
    glanceId: GlanceId,
    parameters: ActionParameters,
  ) {
    val targetId = parameters[PARAM_UNDO_ENTRY_ID]?.takeIf { it.isNotBlank() } ?: return
    val container = MoodFlowContainer.getInstance(context)
    container.repository.undoEntry(targetId)
    updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
      prefs.toMutablePreferences().apply {
        this[KEY_THEME_PREFERENCE] = container.themePreferences.preference.value.wireValue
        if (prefs[KEY_LAST_ENTRY_ID] == targetId) {
          remove(KEY_LAST_ENTRY_ID)
          remove(KEY_LAST_DESCRIPTOR)
        }
      }
    }
    MoodFlowWidget().update(context, glanceId)
  }
}

class DismissWidgetBannerAction : ActionCallback {
  override suspend fun onAction(
    context: Context,
    glanceId: GlanceId,
    parameters: ActionParameters,
  ) {
    val themeWire = ThemePreferences(context).preference.value.wireValue
    updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
      prefs.toMutablePreferences().apply {
        this[KEY_THEME_PREFERENCE] = themeWire
        remove(KEY_LAST_ENTRY_ID)
        remove(KEY_LAST_DESCRIPTOR)
      }
    }
    MoodFlowWidget().update(context, glanceId)
  }
}
