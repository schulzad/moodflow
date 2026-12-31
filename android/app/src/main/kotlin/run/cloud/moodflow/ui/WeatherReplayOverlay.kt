package run.cloud.moodflow.ui

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import run.cloud.moodflow.domain.ObservationEntry
import run.cloud.moodflow.domain.PondTheme
import run.cloud.moodflow.domain.ReplayStop
import run.cloud.moodflow.domain.TideTimeline
import run.cloud.moodflow.domain.TideTimelinePlanner
import run.cloud.moodflow.domain.TimelineSample
import run.cloud.moodflow.domain.WeatherEngine
import run.cloud.moodflow.ui.theme.LocalPondTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val OBSERVED_REPLAY_DELAY_MS = 2_100L
private const val UNOBSERVED_REPLAY_DELAY_MS = 1_450L

private fun formatReplayMoment(iso: String): String {
  val instant = runCatching { Instant.parse(iso) }.getOrNull() ?: return iso
  val zdt = instant.atZone(ZoneId.systemDefault())
  return DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", Locale.getDefault()).format(zdt)
}

private fun ReplayStop.toSample(): TimelineSample = when (this) {
  is ReplayStop.Observed -> TimelineSample.Observed(point = point, scrubNormX = normX)
  is ReplayStop.Unobserved -> TimelineSample.Unobserved(gap = gap, scrubNormX = normX)
}

/**
 * Full-screen Pond Weather Replay scrubber.
 * Lives strictly inside Mood history so primary observation stays a single continuous beat.
 */
@Composable
fun WeatherReplayOverlay(
  theme: PondTheme,
  entries: List<ObservationEntry>,
  windowLabel: String,
  initialEntryId: String?,
  reducedMotion: Boolean,
  onSampleChange: (TimelineSample?) -> Unit,
  onBackToHistory: () -> Unit,
  onClose: () -> Unit,
) {
  val tokens = LocalPondTokens.current
  val view = LocalView.current

  val timeline = remember(entries) { TideTimelinePlanner.build(entries) }
  val stops = remember(timeline) { TideTimelinePlanner.buildReplayStops(timeline) }

  val initialStopIndex = remember(stops, initialEntryId) {
    if (stops.isEmpty()) 0
    else if (initialEntryId != null) {
      stops.indexOfFirst { it is ReplayStop.Observed && it.point.entry.id == initialEntryId }
        .takeIf { it >= 0 } ?: 0
    } else 0
  }

  var stopIndex by remember(initialStopIndex, stops.size) { mutableIntStateOf(initialStopIndex) }
  var scrubSample by remember(stops.size) { mutableStateOf<TimelineSample?>(null) }
  var playing by remember { mutableStateOf(false) }

  BackHandler(onBack = onClose)

  val activeSample: TimelineSample? = remember(stops, stopIndex, scrubSample) {
    if (stops.isEmpty()) null
    else scrubSample ?: stops[stopIndex.coerceIn(0, stops.lastIndex)].toSample()
  }

  LaunchedEffect(activeSample) {
    onSampleChange(activeSample)
  }

  // Gentle auto-playback through observed moments and explicit unobserved gaps
  LaunchedEffect(playing, stopIndex, stops) {
    if (!playing || stops.size < 2) return@LaunchedEffect
    if (stopIndex >= stops.lastIndex) {
      playing = false
      return@LaunchedEffect
    }
    val current = stops[stopIndex.coerceIn(0, stops.lastIndex)]
    val baseDelay = if (current is ReplayStop.Unobserved) UNOBSERVED_REPLAY_DELAY_MS else OBSERVED_REPLAY_DELAY_MS
    delay(if (reducedMotion) (baseDelay * 1.3f).toLong() else baseDelay)
    scrubSample = null
    stopIndex = (stopIndex + 1).coerceAtMost(stops.lastIndex)
  }

  val currentSample = activeSample ?: return

  val activeEntry = (currentSample as? TimelineSample.Observed)?.point?.entry

  val firstDate = TideTimelinePlanner.formatGapRange(entries.first().timestamp, entries.first().timestamp)
  val lastDate = TideTimelinePlanner.formatGapRange(entries.last().timestamp, entries.last().timestamp)

  Column(
    modifier = Modifier
      .fillMaxSize()
      .statusBarsPadding()
      .navigationBarsPadding()
      .padding(horizontal = 20.dp),
    verticalArrangement = Arrangement.SpaceBetween,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    // Top bar
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 12.dp)
        .defaultMinSize(minHeight = 40.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "WEATHER REPLAY",
          color = tokens.inkStrong.copy(alpha = 0.90f),
          fontSize = 11.sp,
          fontWeight = FontWeight.SemiBold,
          letterSpacing = 2.sp,
        )
        Text(
          text = windowLabel,
          color = tokens.inkSoft.copy(alpha = 0.78f),
          fontSize = 12.sp,
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .defaultMinSize(minHeight = 38.dp)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(tokens.glassTop, tokens.glassBottom)))
            .border(1.dp, tokens.glassEdge, CircleShape)
            .clickable(role = Role.Button, onClick = onBackToHistory)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
          Text(
            text = "History",
            color = tokens.ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
          )
        }
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .defaultMinSize(minHeight = 38.dp)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(tokens.glassTop, tokens.glassBottom)))
            .border(1.dp, tokens.glassEdge, CircleShape)
            .clickable(role = Role.Button, onClick = onClose)
            .padding(horizontal = 16.dp, vertical = 8.dp),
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

    // Center floating weather readout over the live unobstructed pond
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp)
        .clip(RoundedCornerShape(26.dp))
        .background(tokens.sheetTop.copy(alpha = 0.80f))
        .border(1.dp, tokens.glassEdge, RoundedCornerShape(26.dp))
        .padding(horizontal = 22.dp, vertical = 18.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
      if (currentSample is TimelineSample.Unobserved) {
        val gapText = TideTimelinePlanner.formatGapRange(
          currentSample.gap.startIso,
          currentSample.gap.endIso,
        )
        Text(
          text = "Unobserved",
          style = MaterialTheme.typography.displaySmall,
          fontStyle = FontStyle.Italic,
          color = tokens.inkSoft.copy(alpha = 0.90f),
          textAlign = TextAlign.Center,
        )
        Text(
          text = if (gapText.isNotEmpty()) "Unknown weather · $gapText" else "Unknown weather",
          color = tokens.inkStrong.copy(alpha = 0.86f),
          fontSize = 13.sp,
          textAlign = TextAlign.Center,
        )
        Text(
          text = "No entries recorded during this stretch — nothing assumed.",
          color = tokens.inkSoft.copy(alpha = 0.76f),
          fontSize = 12.sp,
          textAlign = TextAlign.Center,
        )
      } else if (activeEntry != null) {
        Text(
          text = activeEntry.descriptor,
          style = MaterialTheme.typography.displaySmall,
          color = tokens.inkStrong,
          textAlign = TextAlign.Center,
        )
        Text(
          text = "${formatReplayMoment(activeEntry.timestamp)} · Energy: ${WeatherEngine.getEnergyLabel(activeEntry.energyOffset)}",
          color = tokens.inkStrong.copy(alpha = 0.88f),
          fontSize = 13.sp,
          textAlign = TextAlign.Center,
        )
        if (!activeEntry.whisper.isNullOrBlank()) {
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = "“${activeEntry.whisper}”",
            color = tokens.ink.copy(alpha = 0.90f),
            fontSize = 13.sp,
            fontStyle = FontStyle.Italic,
            textAlign = TextAlign.Center,
          )
        }
      }
    }

    // Bottom translucent scrubber dock
    Column(
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = 16.dp)
        .clip(RoundedCornerShape(26.dp))
        .background(Brush.verticalGradient(listOf(tokens.sheetTop, tokens.sheetBottom)))
        .border(1.dp, tokens.glassEdge, RoundedCornerShape(26.dp))
        .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = firstDate,
          color = tokens.inkSoft.copy(alpha = 0.75f),
          fontSize = 11.sp,
        )
        if (lastDate != firstDate) {
          Text(
            text = lastDate,
            color = tokens.inkSoft.copy(alpha = 0.75f),
            fontSize = 11.sp,
          )
        }
      }

      ReplayTideScrubberCanvas(
        timeline = timeline,
        theme = theme,
        activeSample = currentSample,
        onScrub = { normX ->
          val sampled = TideTimelinePlanner.sampleAt(timeline, normX) ?: return@ReplayTideScrubberCanvas
          val prevKey = when (currentSample) {
            is TimelineSample.Observed -> "obs:${currentSample.point.entry.id}"
            is TimelineSample.Unobserved -> "gap:${currentSample.gap.index}"
          }
          val nextKey = when (sampled) {
            is TimelineSample.Observed -> "obs:${sampled.point.entry.id}"
            is TimelineSample.Unobserved -> "gap:${sampled.gap.index}"
          }
          if (prevKey != nextKey) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
          }
          playing = false
          scrubSample = sampled
          val matchedIdx = stops.indexOfFirst { stop ->
            when {
              sampled is TimelineSample.Observed && stop is ReplayStop.Observed ->
                stop.point.entry.id == sampled.point.entry.id
              sampled is TimelineSample.Unobserved && stop is ReplayStop.Unobserved ->
                stop.gap.index == sampled.gap.index
              else -> false
            }
          }
          if (matchedIdx >= 0) {
            stopIndex = matchedIdx
          }
        },
        modifier = Modifier
          .fillMaxWidth()
          .height(104.dp),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = if (timeline.gaps.isNotEmpty()) {
            "Drag across the tide · breaks stay unobserved"
          } else {
            "Drag across the tide to replay weather"
          },
          color = tokens.inkSoft.copy(alpha = 0.74f),
          fontSize = 11.sp,
          modifier = Modifier.weight(1f),
        )

        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val canPrev = stopIndex > 0 || scrubSample != null
          val canNext = stopIndex < stops.lastIndex || scrubSample != null
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minWidth = 38.dp, minHeight = 38.dp)
              .clip(CircleShape)
              .background(tokens.tint.copy(alpha = if (canPrev) 0.12f else 0.05f))
              .border(1.dp, tokens.tint.copy(alpha = if (canPrev) 0.22f else 0.10f), CircleShape)
              .semantics { contentDescription = "Previous moment" }
              .clickable(enabled = canPrev, role = Role.Button) {
                playing = false
                scrubSample = null
                stopIndex = (stopIndex - 1).coerceAtLeast(0)
              },
          ) {
            Text(
              text = "‹",
              color = tokens.inkStrong.copy(alpha = if (canPrev) 1f else 0.35f),
              fontSize = 16.sp,
            )
          }

          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minHeight = 38.dp)
              .clip(CircleShape)
              .background(tokens.tint.copy(alpha = 0.20f))
              .border(1.dp, tokens.tint.copy(alpha = 0.32f), CircleShape)
              .clickable(enabled = stops.size >= 2, role = Role.Button) {
                scrubSample = null
                if (!playing && stopIndex >= stops.lastIndex) {
                  stopIndex = 0
                }
                playing = !playing
              }
              .padding(horizontal = 16.dp, vertical = 8.dp),
          ) {
            Text(
              text = if (playing) "Pause" else "Play",
              color = tokens.inkStrong,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
            )
          }

          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minWidth = 38.dp, minHeight = 38.dp)
              .clip(CircleShape)
              .background(tokens.tint.copy(alpha = if (canNext) 0.12f else 0.05f))
              .border(1.dp, tokens.tint.copy(alpha = if (canNext) 0.22f else 0.10f), CircleShape)
              .semantics { contentDescription = "Next moment" }
              .clickable(enabled = canNext, role = Role.Button) {
                playing = false
                scrubSample = null
                stopIndex = (stopIndex + 1).coerceAtMost(stops.lastIndex)
              },
          ) {
            Text(
              text = "›",
              color = tokens.inkStrong.copy(alpha = if (canNext) 1f else 0.35f),
              fontSize = 16.sp,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ReplayTideScrubberCanvas(
  timeline: TideTimeline,
  theme: PondTheme,
  activeSample: TimelineSample,
  onScrub: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val tokens = LocalPondTokens.current
  val currentOnScrub by rememberUpdatedState(onScrub)

  Canvas(
    modifier = modifier
      .pointerInput(timeline) {
        detectTapGestures { tap ->
          val padX = 16.dp.toPx()
          val spanX = (size.width - padX * 2f).coerceAtLeast(1f)
          currentOnScrub(((tap.x - padX) / spanX).coerceIn(0f, 1f))
        }
      }
      .pointerInput(timeline) {
        detectHorizontalDragGestures { change, _ ->
          change.consume()
          val padX = 16.dp.toPx()
          val spanX = (size.width - padX * 2f).coerceAtLeast(1f)
          currentOnScrub(((change.position.x - padX) / spanX).coerceIn(0f, 1f))
        }
      },
  ) {
    if (timeline.points.isEmpty()) return@Canvas
    val w = size.width
    val h = size.height
    val padX = 16.dp.toPx()
    val midY = h * 0.50f
    val bottomY = h - 6.dp.toPx()
    val spanX = (w - padX * 2f).coerceAtLeast(1f)
    val energyStepY = (h * 0.11f).coerceAtMost(12.dp.toPx())

    fun toX(normX: Float): Float = padX + normX * spanX
    fun toY(energyOffset: Int): Float = midY - energyOffset * energyStepY

    // Calm center horizon reference line
    drawLine(
      color = tokens.tint.copy(alpha = 0.16f),
      start = Offset(padX * 0.5f, midY),
      end = Offset(w - padX * 0.5f, midY),
      strokeWidth = 1.dp.toPx(),
      pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 10f)),
    )

    // Unobserved gap mist bands (> 18h)
    timeline.gaps.forEach { gap ->
      val x1 = toX(gap.startNormX)
      val x2 = toX(gap.endNormX)
      val isActiveGap = activeSample is TimelineSample.Unobserved && activeSample.gap.index == gap.index
      drawRoundRect(
        color = tokens.tint.copy(alpha = if (isActiveGap) 0.12f else 0.04f),
        topLeft = Offset(x1, 8.dp.toPx()),
        size = Size((x2 - x1).coerceAtLeast(0f), (bottomY - 8.dp.toPx()).coerceAtLeast(0f)),
        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
      )
      if (x2 - x1 > 12.dp.toPx()) {
        drawLine(
          color = tokens.inkSoft.copy(alpha = if (isActiveGap) 0.52f else 0.24f),
          start = Offset(x1 + 5.dp.toPx(), midY),
          end = Offset(x2 - 5.dp.toPx(), midY),
          strokeWidth = 1.2.dp.toPx(),
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 10f)),
        )
      }
    }

    // Discrete observed segments (never bridging unobserved gaps)
    timeline.segments.forEach { segment ->
      if (segment.size < 2) return@forEach
      val strokePath = Path()
      val firstX = toX(segment.first().normX)
      val firstY = toY(segment.first().entry.energyOffset)
      strokePath.moveTo(firstX, firstY)
      for (i in 0 until segment.size - 1) {
        val x0 = toX(segment[i].normX)
        val y0 = toY(segment[i].entry.energyOffset)
        val x1 = toX(segment[i + 1].normX)
        val y1 = toY(segment[i + 1].entry.energyOffset)
        val cx = (x0 + x1) / 2f
        strokePath.cubicTo(cx, y0, cx, y1, x1, y1)
      }
      val areaPath = Path().apply {
        addPath(strokePath)
        lineTo(toX(segment.last().normX), bottomY)
        lineTo(firstX, bottomY)
        close()
      }
      drawPath(
        path = areaPath,
        brush = Brush.verticalGradient(
          0f to tokens.tideFill.copy(alpha = 0.26f),
          1f to tokens.tideFill.copy(alpha = 0f),
          startY = 0f,
          endY = bottomY,
        ),
      )
      val segColors = segment.map { pt ->
        val surf = WeatherEngine.derivePondSurface(pt.entry.valenceScore, pt.entry.energyOffset, theme)
        Color(WeatherEngine.parseHexToArgb(surf.shimmerTone))
      }
      drawPath(
        path = strokePath,
        brush = Brush.horizontalGradient(
          colors = segColors,
          startX = firstX,
          endX = toX(segment.last().normX),
        ),
        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
      )
    }

    // Playhead vertical line
    val playheadX = toX(activeSample.scrubNormX)
    val isUnobserved = activeSample is TimelineSample.Unobserved
    drawLine(
      color = (if (isUnobserved) tokens.inkSoft else tokens.inkStrong).copy(alpha = 0.56f),
      start = Offset(playheadX, 6.dp.toPx()),
      end = Offset(playheadX, bottomY),
      strokeWidth = 1.3.dp.toPx(),
      pathEffect = if (isUnobserved) PathEffect.dashPathEffect(floatArrayOf(6f, 6f)) else null,
    )

    // Observation dots
    val activeEntryId = (activeSample as? TimelineSample.Observed)?.point?.entry?.id
    timeline.points.forEach { pt ->
      val surf = WeatherEngine.derivePondSurface(pt.entry.valenceScore, pt.entry.energyOffset, theme)
      val shimmer = Color(WeatherEngine.parseHexToArgb(surf.shimmerTone))
      val center = Offset(toX(pt.normX), toY(pt.entry.energyOffset))
      val isSelected = pt.entry.id == activeEntryId
      if (isSelected) {
        drawCircle(
          color = shimmer.copy(alpha = 0.62f),
          radius = 11.5.dp.toPx(),
          center = center,
          style = Stroke(width = 1.4.dp.toPx()),
        )
      }
      drawCircle(
        color = shimmer,
        radius = if (isSelected) 5.5.dp.toPx() else 4.dp.toPx(),
        center = center,
      )
      drawCircle(
        color = tokens.page,
        radius = if (isSelected) 5.5.dp.toPx() else 4.dp.toPx(),
        center = center,
        style = Stroke(width = 1.4.dp.toPx()),
      )
    }

    // Unobserved hollow mist puck on the playhead
    if (isUnobserved) {
      val puckCenter = Offset(playheadX, midY)
      drawCircle(
        color = tokens.page.copy(alpha = 0.85f),
        radius = 7.dp.toPx(),
        center = puckCenter,
      )
      drawCircle(
        color = tokens.inkSoft.copy(alpha = 0.72f),
        radius = 7.dp.toPx(),
        center = puckCenter,
        style = Stroke(
          width = 1.5.dp.toPx(),
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)),
        ),
      )
    }
  }
}
