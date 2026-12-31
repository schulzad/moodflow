package run.cloud.moodflow.tile

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import run.cloud.moodflow.MainActivity
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.PondThemeResolver
import run.cloud.moodflow.domain.ThemePreference
import run.cloud.moodflow.domain.WeatherEngine
import run.cloud.moodflow.ui.AdjustMoodSheet
import run.cloud.moodflow.ui.COMPASS_CANCEL_RIM_DP
import run.cloud.moodflow.ui.LiveRefinementState
import run.cloud.moodflow.ui.MoodFlowViewModel
import run.cloud.moodflow.ui.PondCompassOverlay
import run.cloud.moodflow.ui.RefinementInput
import run.cloud.moodflow.ui.SettleStrip
import run.cloud.moodflow.ui.WeatherAnchorsRow
import run.cloud.moodflow.ui.computeCompassCenterY
import run.cloud.moodflow.ui.theme.LocalPondTokens
import run.cloud.moodflow.ui.theme.MoodFlowTheme
import java.time.LocalTime

/**
 * Translucent capture overlay launched from the Quick Settings tile over any app, or from the widget's pond.
 * Reuses the full 1-tap, 2D glide compass, keyboard, and accessibility grammar and writes directly to Room.
 */
class QuickCaptureActivity : ComponentActivity() {
  private val viewModel: MoodFlowViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
    )

    setContent {
      val themePreference by viewModel.themePreference.collectAsState()
      val systemDark = isSystemInDarkTheme()
      var localHour by remember { mutableIntStateOf(LocalTime.now().hour) }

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

      // Status bar sits over the dark backdrop scrim; navigation bar sits over the bottom sheet.
      LaunchedEffect(resolvedTheme.isLight) {
        val navBarStyle = if (resolvedTheme.isLight) {
          SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        } else {
          SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(
          statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
          navigationBarStyle = navBarStyle,
        )
      }

      MoodFlowTheme(pondTheme = resolvedTheme) {
        QuickCaptureOverlay(
          viewModel = viewModel,
          onOpenApp = {
            startActivity(
              Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
              }
            )
            finish()
          },
          onDismiss = { finish() },
        )
      }
    }
  }

  companion object {
    fun launchIntent(context: Context): Intent =
      Intent(context, QuickCaptureActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
      }
  }
}

@Composable
private fun QuickCaptureOverlay(
  viewModel: MoodFlowViewModel,
  onOpenApp: () -> Unit,
  onDismiss: () -> Unit,
) {
  val tokens = LocalPondTokens.current
  val cloudAccount by viewModel.cloudAccount.collectAsState()
  val settled by viewModel.settled.collectAsState()
  val whisperOpen by viewModel.whisperOpen.collectAsState()
  val whisperDraft by viewModel.whisperDraft.collectAsState()
  val breathPhase by viewModel.breathPhase.collectAsState()

  var liveRefine by remember { mutableStateOf<LiveRefinementState?>(null) }
  var anchorKeyFocused by remember { mutableStateOf(false) }
  var adjustSheetMood by remember { mutableStateOf<BaseMood?>(null) }
  var viewportSize by remember { mutableStateOf(IntSize.Zero) }
  var settleSlotMinHeightPx by remember { mutableIntStateOf(0) }

  val headerTitle: String
  val headerSubtitle: String
  val isCancelTitle: Boolean
  val live = liveRefine
  val banner = settled
  if (live != null) {
    if (live.beyondRim) {
      headerTitle = "Let go to cancel"
      headerSubtitle = "Nothing will be saved"
      isCancelTitle = true
    } else {
      val naming = WeatherEngine.nameTheWeather(live.baseMood, live.valenceOffset, live.energyOffset)
      val tail = if (live.input == RefinementInput.KEYBOARD) {
        "Enter to save, Esc to cancel"
      } else {
        "release to save"
      }
      headerTitle = naming.descriptor
      headerSubtitle = "Energy: ${WeatherEngine.getEnergyLabel(live.energyOffset)} — $tail"
      isCancelTitle = false
    }
  } else if (banner != null) {
    val savedWhere = if (cloudAccount != null) "Synced across your devices" else "Saved on this device"
    headerTitle = banner.entry.descriptor
    headerSubtitle = if (banner.refined) {
      "$savedWhere · Energy: ${WeatherEngine.getEnergyLabel(banner.entry.energyOffset)}"
    } else {
      savedWhere
    }
    isCancelTitle = false
  } else {
    headerTitle = "How are you feeling?"
    headerSubtitle = if (anchorKeyFocused) {
      "Press Enter to log, or use arrow keys to adjust."
    } else {
      "Tap a mood, or hold and drag to tune."
    }
    isCancelTitle = false
  }

  val keyboardStatusAnnouncement = remember(liveRefine, headerTitle, headerSubtitle) {
    val active = liveRefine
    if (active?.input == RefinementInput.KEYBOARD) {
      WeatherEngine.formatKeyboardRefinementAnnouncement(
        headerTitle = headerTitle,
        headerSubtitle = headerSubtitle,
        valenceOffset = active.valenceOffset,
        energyOffset = active.energyOffset,
        beyondRim = active.beyondRim,
      )
    } else {
      ""
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .onSizeChanged { viewportSize = it }
      .background(tokens.scrim.copy(alpha = 0.56f))
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onDismiss,
      ),
  ) {
    // Bottom translucent capture sheet
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
        .background(Brush.verticalGradient(listOf(tokens.sheetTop, tokens.sheetBottom)))
        .border(
          width = 1.dp,
          color = tokens.glassEdge,
          shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        )
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = {},
        )
        .navigationBarsPadding()
        .imePadding()
        .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .alpha(if (liveRefine != null) 0f else 1f),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "POND WEATHER",
          color = tokens.inkSoft.copy(alpha = 0.85f),
          fontSize = 11.sp,
          fontWeight = FontWeight.SemiBold,
          letterSpacing = 2.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minHeight = 36.dp)
              .clip(CircleShape)
              .clickable(enabled = liveRefine == null, role = Role.Button, onClick = onOpenApp)
              .padding(horizontal = 12.dp, vertical = 6.dp),
          ) {
            Text(
              text = "Open app",
              color = tokens.inkSoft,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
            )
          }
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minHeight = 36.dp)
              .clip(CircleShape)
              .background(tokens.tint.copy(alpha = 0.14f))
              .border(1.dp, tokens.tint.copy(alpha = 0.22f), CircleShape)
              .clickable(enabled = liveRefine == null, role = Role.Button, onClick = onDismiss)
              .padding(horizontal = 14.dp, vertical = 6.dp),
          ) {
            Text(
              text = "Done",
              color = tokens.inkStrong,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
          .fillMaxWidth()
          .alpha(if (liveRefine != null) 0f else 1f),
      ) {
        Text(
          text = headerTitle,
          style = MaterialTheme.typography.headlineMedium,
          color = tokens.inkStrong,
          textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = headerSubtitle,
          color = tokens.inkSoft.copy(alpha = 0.85f),
          fontSize = 13.sp,
          textAlign = TextAlign.Center,
        )
      }

      Spacer(modifier = Modifier.height(18.dp))

      WeatherAnchorsRow(
        liveRefine = liveRefine,
        disabled = adjustSheetMood != null,
        onAnchorCenterMeasured = { _, _ -> },
        onRefineChange = { next ->
          if (next != null && settled != null) {
            viewModel.dismissSettled()
          }
          liveRefine = next
        },
        onCommit = { mood, vo, eo, _, refined ->
          viewModel.commitObservation(mood, vo, eo, refined)
        },
        onWakeRipple = {},
        onRequestAdjustSheet = { mood -> adjustSheetMood = mood },
        onKeyboardFocusChange = { focused -> anchorKeyFocused = focused },
      )

      Spacer(modifier = Modifier.height(16.dp))

      val densityForSlot = LocalDensity.current
      val slotMinHeightDp = maxOf(64.dp, with(densityForSlot) { settleSlotMinHeightPx.toDp() })
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = slotMinHeightDp)
          .onSizeChanged { size ->
            if (settled != null && size.height > settleSlotMinHeightPx) {
              settleSlotMinHeightPx = size.height
            }
          },
      ) {
        val currentSettled = settled
        if (currentSettled != null) {
          SettleStrip(
            settled = currentSettled,
            breathPhase = breathPhase,
            whisperOpen = whisperOpen,
            whisperDraft = whisperDraft,
            onWhisperDraftChange = viewModel::updateWhisperDraft,
            onOpenWhisper = viewModel::openWhisper,
            onSaveWhisper = { viewModel.saveSettledWhisper() },
            onTakeBreath = { viewModel.startGuidedBreath() },
            onUndo = { viewModel.undoSettled() },
            onClose = { viewModel.dismissSettled() },
          )
        }
      }
    }

    // 2D Refinement Compass Overlay floating cleanly over the overlay
    val activeRefine = liveRefine
    if (activeRefine != null && viewportSize.width > 0 && viewportSize.height > 0) {
      val density = LocalDensity.current
      val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
      val rimPx = with(density) { COMPASS_CANCEL_RIM_DP.toPx() }
      val bottomPadPx = with(density) { 24.dp.toPx() }
      val topSafePx = statusBarTopPx + with(density) { 128.dp.toPx() }
      val centerY = computeCompassCenterY(
        originY = activeRefine.originRoot.y,
        viewportHeightPx = viewportSize.height.toFloat(),
        rimPx = rimPx,
        topPadPx = topSafePx,
        bottomPadPx = bottomPadPx,
      )
      val ringTopDp = with(density) { (centerY - rimPx).toDp() }

      PondCompassOverlay(
        liveRefine = activeRefine,
        viewportWidthPx = viewportSize.width.toFloat(),
        viewportHeightPx = viewportSize.height.toFloat(),
        topSafePx = topSafePx,
      )

      Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = Modifier
          .fillMaxWidth()
          .height((ringTopDp - 14.dp).coerceAtLeast(0.dp))
          .statusBarsPadding()
          .padding(horizontal = 24.dp)
          .semantics {
            if (keyboardStatusAnnouncement.isNotEmpty()) {
              liveRegion = LiveRegionMode.Polite
              contentDescription = keyboardStatusAnnouncement
            }
          },
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(tokens.sheetTop.copy(alpha = 0.94f))
            .border(1.dp, tokens.glassEdge, RoundedCornerShape(22.dp))
            .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
          Text(
            text = headerTitle,
            style = MaterialTheme.typography.displaySmall,
            fontStyle = if (isCancelTitle) FontStyle.Italic else FontStyle.Normal,
            color = if (isCancelTitle) tokens.inkSoft.copy(alpha = 0.76f) else tokens.inkStrong,
            textAlign = TextAlign.Center,
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = headerSubtitle,
            color = tokens.inkStrong.copy(alpha = 0.90f),
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
          )
        }
      }
    }

    val currentAdjustMood = adjustSheetMood
    if (currentAdjustMood != null) {
      AdjustMoodSheet(
        baseMood = currentAdjustMood,
        onSave = { vo, eo ->
          adjustSheetMood = null
          viewModel.commitObservation(currentAdjustMood, vo, eo, refined = true)
        },
        onDismiss = { adjustSheetMood = null },
      )
    }
  }
}
