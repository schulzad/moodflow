package run.cloud.moodflow.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.PondTheme
import run.cloud.moodflow.domain.SettleTier
import run.cloud.moodflow.domain.TideMemory
import run.cloud.moodflow.domain.TimelineSample
import run.cloud.moodflow.domain.WeatherEngine
import run.cloud.moodflow.ui.theme.LocalPondTokens

private const val BREATH_INHALE_MS = 4_000L
private const val BREATH_EXHALE_MS = 4_000L
private const val REST_RIPPLE_PACE = 0.55f

private tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}

@Composable
fun MoodFlowScreen(
  viewModel: MoodFlowViewModel,
  resolvedTheme: PondTheme,
  modifier: Modifier = Modifier,
) {
  val tokens = LocalPondTokens.current
  val context = LocalContext.current
  val pondController = rememberPondCanvasController()

  val allEntries by viewModel.allEntries.collectAsState()
  val themePreference by viewModel.themePreference.collectAsState()
  val cloudAccount by viewModel.cloudAccount.collectAsState()
  val cloudSyncState by viewModel.cloudSyncState.collectAsState()
  val authBusy by viewModel.authBusy.collectAsState()
  val settled by viewModel.settled.collectAsState()
  val whisperOpen by viewModel.whisperOpen.collectAsState()
  val whisperDraft by viewModel.whisperDraft.collectAsState()
  val breathPhase by viewModel.breathPhase.collectAsState()
  val windowDays by viewModel.windowDays.collectAsState()
  val seeding by viewModel.seeding.collectAsState()
  val importing by viewModel.importing.collectAsState()
  val importStatus by viewModel.importStatus.collectAsState()

  val importDocumentLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      viewModel.importFromUri(uri)
    }
  }

  var liveRefine by remember { mutableStateOf<LiveRefinementState?>(null) }
  var anchorKeyFocused by remember { mutableStateOf(false) }
  var adjustSheetMood by remember { mutableStateOf<BaseMood?>(null) }
  var reflectionOpen by remember { mutableStateOf(false) }
  var appearanceOpen by remember { mutableStateOf(false) }
  var replayOpen by remember { mutableStateOf(false) }
  var replayInitialEntryId by remember { mutableStateOf<String?>(null) }
  var replaySample by remember { mutableStateOf<TimelineSample?>(null) }
  var viewportSize by remember { mutableStateOf(IntSize.Zero) }
  val anchorCenters = remember { mutableStateMapOf<BaseMood, Offset>() }

  val reducedMotion = remember(context) {
    runCatching {
      Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
  }

  val windowedEntries = remember(allEntries, windowDays) {
    TideMemory.filterWindow(allEntries, windowDays)
  }

  val replayWindowLabel = remember(windowDays) {
    when (windowDays) {
      null -> "All history"
      else -> "Last $windowDays days"
    }
  }

  LaunchedEffect(replayOpen, windowedEntries.isEmpty()) {
    if (replayOpen && windowedEntries.isEmpty()) {
      replayOpen = false
      replaySample = null
    }
  }

  val modalsOpen = reflectionOpen || appearanceOpen || adjustSheetMood != null || replayOpen
  val pondDimmed = liveRefine?.beyondRim == true ||
    reflectionOpen ||
    appearanceOpen ||
    adjustSheetMood != null ||
    (replayOpen && replaySample is TimelineSample.Unobserved)

  val activeSurface = remember(liveRefine, settled, replayOpen, replaySample, resolvedTheme) {
    val live = liveRefine
    val banner = settled
    val sample = replaySample
    when {
      replayOpen && sample != null -> when (sample) {
        is TimelineSample.Observed -> WeatherEngine.derivePondSurface(
          sample.point.entry.valenceScore,
          sample.point.entry.energyOffset,
          resolvedTheme,
        )
        is TimelineSample.Unobserved -> WeatherEngine.derivePondSurface(5, 0, resolvedTheme)
      }
      live != null -> if (live.beyondRim) {
        WeatherEngine.derivePondSurface(5, 0, resolvedTheme)
      } else {
        val coord = WeatherEngine.applyWeatherOffset(live.baseMood, live.valenceOffset, live.energyOffset)
        WeatherEngine.derivePondSurface(coord.valenceScore, coord.energyOffset, resolvedTheme)
      }
      banner != null -> WeatherEngine.derivePondSurface(
        banner.entry.valenceScore,
        banner.entry.energyOffset,
        resolvedTheme,
      )
      else -> WeatherEngine.derivePondSurface(5, 0, resolvedTheme)
    }
  }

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
    headerTitle = "How are you feeling right now?"
    headerSubtitle = if (anchorKeyFocused) {
      "Press Enter to log, or use arrow keys to adjust mood and energy."
    } else {
      "Tap a mood to log instantly, or hold and drag to adjust mood and energy."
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

  val firstVisit = allEntries.isEmpty() && settled == null && liveRefine == null

  Box(
    modifier = modifier
      .fillMaxSize()
      .onSizeChanged { viewportSize = it },
  ) {
    PondCanvas(
      surface = activeSurface,
      controller = pondController,
      dimmed = pondDimmed,
      reducedMotion = reducedMotion,
    )

    if (!replayOpen) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .statusBarsPadding()
          .navigationBarsPadding()
          .imePadding()
          .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
      // Top Bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 12.dp)
          .defaultMinSize(minHeight = 40.dp)
          .alpha(if (liveRefine != null) 0f else 1f),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "POND WEATHER",
          color = tokens.ink.copy(alpha = 0.90f),
          fontSize = 12.sp,
          fontWeight = FontWeight.SemiBold,
          letterSpacing = 2.4.sp,
        )

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ThemeCycleButton(
            preference = themePreference,
            onSelect = viewModel::selectTheme,
          )
          val syncPillText = when {
            authBusy || cloudSyncState.isSyncing -> "Syncing…"
            cloudAccount != null -> cloudAccount?.firstName?.let { "Synced · $it" } ?: "Synced"
            else -> "Turn on sync"
          }
          val syncPillDesc = if (cloudAccount != null) {
            "Cloud Sync active — manage appearance, sync, and data"
          } else {
            "Turn on sync — entries are saved only on this phone"
          }
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier
              .defaultMinSize(minHeight = 38.dp)
              .widthIn(max = 172.dp)
              .clip(CircleShape)
              .background(Brush.verticalGradient(listOf(tokens.glassTop, tokens.glassBottom)))
              .border(1.dp, tokens.glassEdge, CircleShape)
              .semantics { contentDescription = syncPillDesc }
              .clickable(enabled = liveRefine == null, role = Role.Button) {
                appearanceOpen = true
              }
              .padding(horizontal = 13.dp, vertical = 8.dp),
          ) {
            Box(
              modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (cloudAccount != null) tokens.synced else tokens.link.copy(alpha = 0.85f)),
            )
            Text(
              text = syncPillText,
              color = tokens.inkStrong,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      // Contemplative Centerpiece
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .fillMaxWidth()
            .height(116.dp)
            .padding(horizontal = 8.dp)
            .alpha(if (liveRefine != null) 0f else 1f),
        ) {
          AnimatedContent(
            targetState = Triple(headerTitle, headerSubtitle, isCancelTitle),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "headerTransition",
          ) { (title, subtitle, italicCancel) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Text(
                text = title,
                style = if (settled != null) {
                  MaterialTheme.typography.displaySmall
                } else {
                  MaterialTheme.typography.headlineMedium
                },
                fontStyle = if (italicCancel) FontStyle.Italic else FontStyle.Normal,
                color = if (italicCancel) tokens.inkSoft.copy(alpha = 0.76f) else tokens.inkStrong,
                textAlign = TextAlign.Center,
              )
              Spacer(modifier = Modifier.height(8.dp))
              Text(
                text = subtitle,
                color = tokens.inkStrong.copy(alpha = 0.90f),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(32.dp))

        WeatherAnchorsRow(
          liveRefine = liveRefine,
          disabled = modalsOpen,
          onAnchorCenterMeasured = { mood, center -> anchorCenters[mood] = center },
          onRefineChange = { next ->
            if (next != null && settled != null) {
              pondController.stopBreath()
              viewModel.dismissSettled()
            }
            liveRefine = next
          },
          onCommit = { mood, vo, eo, point, refined ->
            pondController.stopBreath()
            viewModel.commitObservation(mood, vo, eo, refined) { entry, response ->
              val surf = WeatherEngine.derivePondSurface(entry.valenceScore, entry.energyOffset, resolvedTheme)
              pondController.spawnRipple(
                x = point.x,
                y = point.y,
                strength = RippleStrength.SETTLE,
                colorHex = surf.shimmerTone,
                pace = if (response.tier == SettleTier.REST) REST_RIPPLE_PACE else 1f,
              )
            }
          },
          onWakeRipple = { point ->
            pondController.spawnRipple(
              x = point.x,
              y = point.y,
              strength = RippleStrength.WAKE,
            )
          },
          onRequestAdjustSheet = { mood ->
            pondController.stopBreath()
            adjustSheetMood = mood
          },
          onKeyboardFocusChange = { focused -> anchorKeyFocused = focused },
        )

        Spacer(modifier = Modifier.height(20.dp))

        Box(
          contentAlignment = Alignment.TopCenter,
          modifier = Modifier.defaultMinSize(minHeight = 34.dp),
        ) {
          val mainSyncError = cloudSyncState.errorMessage
          if (mainSyncError != null && !modalsOpen && liveRefine == null) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.verticalGradient(listOf(tokens.glassTop, tokens.glassBottom)))
                .border(1.dp, tokens.glassEdge, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
              Text(
                text = mainSyncError,
                color = tokens.inkStrong,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.weight(1f),
              )
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .defaultMinSize(minHeight = 32.dp)
                  .clip(CircleShape)
                  .clickable(role = Role.Button, onClick = viewModel::clearCloudMessages)
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              ) {
                Text(
                  text = "Dismiss",
                  color = tokens.inkSoft,
                  fontSize = 12.sp,
                )
              }
            }
          } else if (firstVisit) {
            Text(
              text = "A private mood log. No account, no streaks.",
              color = tokens.inkStrong.copy(alpha = 0.86f),
              fontSize = 12.sp,
              textAlign = TextAlign.Center,
            )
          }
        }
      }

      // Bottom Zone: Settle Strip OR Beneath the Surface pill
      Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 18.dp)
          .defaultMinSize(minHeight = 64.dp),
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
            onSaveWhisper = {
              viewModel.saveSettledWhisper {
                pondController.spawnRipple(
                  x = viewportSize.width / 2f,
                  y = viewportSize.height * 0.6f,
                  strength = RippleStrength.WHISPER,
                )
              }
            },
            onTakeBreath = {
              val origin = anchorCenters[currentSettled.entry.baseMoodEnum()]
                ?: Offset(viewportSize.width / 2f, viewportSize.height / 2f)
              pondController.startBreath(
                PondBreathRequest(
                  x = origin.x,
                  y = origin.y,
                  inhaleMs = BREATH_INHALE_MS,
                  exhaleMs = BREATH_EXHALE_MS,
                  still = reducedMotion,
                )
              )
              viewModel.startGuidedBreath(BREATH_INHALE_MS, BREATH_EXHALE_MS) {
                pondController.stopBreath()
              }
            },
            onUndo = {
              pondController.stopBreath()
              viewModel.undoSettled()
            },
            onClose = {
              pondController.stopBreath()
              viewModel.dismissSettled()
            },
          )
        } else {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .alpha(if (liveRefine != null) 0f else 1f)
              .defaultMinSize(minHeight = 42.dp)
              .clip(CircleShape)
              .background(Brush.verticalGradient(listOf(tokens.glassTop, tokens.glassBottom)))
              .border(1.dp, tokens.glassEdge, CircleShape)
              .clickable(enabled = liveRefine == null, role = Role.Button) {
                reflectionOpen = true
              }
              .padding(horizontal = 20.dp, vertical = 10.dp),
          ) {
            Text(
              text = if (allEntries.isEmpty()) "Mood history" else "Mood history · ${allEntries.size}",
              color = tokens.inkStrong,
              fontSize = 13.sp,
              fontWeight = FontWeight.Medium,
            )
          }
        }
      }
      }
    }

    // 2D Refinement Compass Overlay + Live Heading positioned cleanly above the ring
    val activeRefine = liveRefine
    if (activeRefine != null && viewportSize.width > 0 && viewportSize.height > 0) {
      val density = LocalDensity.current
      val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
      val rimPx = with(density) { COMPASS_CANCEL_RIM_DP.toPx() }
      val bottomPadPx = with(density) { 24.dp.toPx() }
      val topSafePx = statusBarTopPx + with(density) { 112.dp.toPx() }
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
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

    // Accessible non-drag mood & energy stepper sheet
    val currentAdjustMood = adjustSheetMood
    if (currentAdjustMood != null) {
      AdjustMoodSheet(
        baseMood = currentAdjustMood,
        onSave = { vo, eo ->
          adjustSheetMood = null
          val origin = anchorCenters[currentAdjustMood]
            ?: Offset(viewportSize.width / 2f, viewportSize.height / 2f)
          viewModel.commitObservation(currentAdjustMood, vo, eo, refined = true) { entry, response ->
            val surf = WeatherEngine.derivePondSurface(entry.valenceScore, entry.energyOffset, resolvedTheme)
            pondController.spawnRipple(
              x = origin.x,
              y = origin.y,
              strength = RippleStrength.SETTLE,
              colorHex = surf.shimmerTone,
              pace = if (response.tier == SettleTier.REST) REST_RIPPLE_PACE else 1f,
            )
          }
        },
        onDismiss = { adjustSheetMood = null },
      )
    }

    // Beneath the surface reflection sheet
    if (reflectionOpen) {
      BeneathTheSurfaceSheet(
        theme = resolvedTheme,
        entries = windowedEntries,
        windowDays = windowDays,
        seeding = seeding,
        importing = importing,
        importStatus = importStatus,
        onDismissImportStatus = viewModel::clearImportStatus,
        onWindowChange = viewModel::setWindowDays,
        onStartReplay = { initialEntryId ->
          pondController.stopBreath()
          viewModel.dismissSettled()
          viewModel.clearImportStatus()
          reflectionOpen = false
          replayInitialEntryId = initialEntryId
          replaySample = null
          replayOpen = true
        },
        onAttachWhisper = viewModel::attachWhisperInHistory,
        onDeleteEntry = viewModel::deleteEntryInHistory,
        onSeedSample = viewModel::seedSampleWeek,
        onImport = {
          importDocumentLauncher.launch(arrayOf("*/*"))
        },
        onOpenAppearanceAndData = {
          reflectionOpen = false
          viewModel.clearImportStatus()
          appearanceOpen = true
        },
        onExport = { format ->
          val artifact = TideMemory.exportMemory(windowedEntries, format)
          ExportShareHelper.shareArtifact(context, artifact)
        },
        onDismiss = {
          viewModel.clearImportStatus()
          reflectionOpen = false
        },
      )
    }

    // Full-screen Pond Weather Replay overlay (invoked from Mood history)
    if (replayOpen && windowedEntries.isNotEmpty()) {
      WeatherReplayOverlay(
        theme = resolvedTheme,
        entries = windowedEntries,
        windowLabel = replayWindowLabel,
        initialEntryId = replayInitialEntryId,
        reducedMotion = reducedMotion,
        onSampleChange = { replaySample = it },
        onBackToHistory = {
          replayOpen = false
          replaySample = null
          reflectionOpen = true
        },
        onClose = {
          replayOpen = false
          replaySample = null
        },
      )
    }

    // Appearance & Data sheet
    if (appearanceOpen) {
      AppearanceAndDataSheet(
        themePreference = themePreference,
        resolvedTheme = resolvedTheme,
        entryCount = allEntries.size,
        cloudAccount = cloudAccount,
        cloudSyncState = cloudSyncState,
        authBusy = authBusy,
        importing = importing,
        importStatus = importStatus,
        onDismissImportStatus = viewModel::clearImportStatus,
        onDismissSyncMessage = viewModel::clearCloudMessages,
        onSignIn = {
          context.findActivity()?.let { activity ->
            viewModel.signInWithGoogle(activity)
          }
        },
        onSignOutKeepLocal = viewModel::signOutKeepLocal,
        onSignOutClearLocal = viewModel::signOutAndClearLocal,
        onSelectTheme = viewModel::selectTheme,
        onExport = { format ->
          val artifact = TideMemory.exportMemory(allEntries, format)
          ExportShareHelper.shareArtifact(context, artifact)
        },
        onImport = {
          importDocumentLauncher.launch(arrayOf("*/*"))
        },
        onDeleteAll = viewModel::deleteAllEntries,
        onDismiss = {
          viewModel.clearImportStatus()
          appearanceOpen = false
        },
      )
    }
  }
}
