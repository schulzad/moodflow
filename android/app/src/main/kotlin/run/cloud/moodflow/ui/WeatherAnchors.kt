package run.cloud.moodflow.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.ui.theme.LocalPondTokens
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val HOLD_THRESHOLD_MS = 200L
private val TAP_SLOP_DP = 14.dp
private val STEP_DP = 28.dp
private val CANCEL_RIM_DP = 152.dp

enum class RefinementInput {
  POINTER,
  KEYBOARD,
}

data class LiveRefinementState(
  val input: RefinementInput = RefinementInput.POINTER,
  val baseMood: BaseMood,
  val valenceOffset: Int,
  val energyOffset: Int,
  val beyondRim: Boolean,
  val originRoot: Offset,
  val dx: Float,
  val dy: Float,
)

private fun View.hapticWake() {
  performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}

private fun View.hapticDetent() {
  val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
    HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
  } else {
    HapticFeedbackConstants.CLOCK_TICK
  }
  performHapticFeedback(code)
}

private fun View.hapticReject() {
  val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    HapticFeedbackConstants.REJECT
  } else {
    HapticFeedbackConstants.LONG_PRESS
  }
  performHapticFeedback(code)
}

private fun View.hapticConfirm() {
  val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    HapticFeedbackConstants.CONFIRM
  } else {
    HapticFeedbackConstants.CONTEXT_CLICK
  }
  performHapticFeedback(code)
}

@Composable
fun WeatherGlyph(
  mood: BaseMood,
  color: Color,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier.size(34.dp)) {
    val s = size.minDimension / 36f
    val stroke = Stroke(width = 1.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (mood) {
      BaseMood.SAD -> {
        val cloud = Path().apply {
          moveTo(10.5f * s, 20.5f * s)
          lineTo(25.5f * s, 20.5f * s)
          cubicTo(28.5f * s, 20.5f * s, 29.8f * s, 16.5f * s, 27.6f * s, 14.2f * s)
          cubicTo(26.6f * s, 12.8f * s, 25.0f * s, 12.2f * s, 23.8f * s, 12.2f * s)
          cubicTo(22.7f * s, 8.8f * s, 18.2f * s, 7.6f * s, 15.0f * s, 9.8f * s)
          cubicTo(13.6f * s, 10.7f * s, 12.9f * s, 12.0f * s, 12.6f * s, 13.0f * s)
          cubicTo(9.0f * s, 13.0f * s, 7.4f * s, 17.8f * s, 10.5f * s, 20.5f * s)
          close()
        }
        drawPath(cloud, color = color, style = stroke)
        drawLine(color.copy(alpha = 0.78f), Offset(13f * s, 24.5f * s), Offset(12f * s, 27.5f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.90f), Offset(18f * s, 25f * s), Offset(17f * s, 28.5f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.78f), Offset(23f * s, 24.5f * s), Offset(22f * s, 27.5f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
      }

      BaseMood.FINE -> {
        drawLine(color, Offset(7f * s, 18f * s), Offset(29f * s, 18f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.70f), Offset(11f * s, 22.5f * s), Offset(25f * s, 22.5f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.45f), Offset(14.5f * s, 27f * s), Offset(21.5f * s, 27f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawCircle(color.copy(alpha = 0.85f), radius = 2.3f * s, center = Offset(18f * s, 12f * s), style = stroke)
      }

      BaseMood.HAPPY -> {
        drawCircle(color, radius = 5.2f * s, center = Offset(18f * s, 17f * s), style = stroke)
        drawLine(color.copy(alpha = 0.85f), Offset(18f * s, 7.5f * s), Offset(18f * s, 9.7f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.75f), Offset(11.3f * s, 10.3f * s), Offset(12.9f * s, 11.9f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.75f), Offset(24.7f * s, 10.3f * s), Offset(23.1f * s, 11.9f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.70f), Offset(8.5f * s, 17f * s), Offset(10.7f * s, 17f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.70f), Offset(25.3f * s, 17f * s), Offset(27.5f * s, 17f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(color.copy(alpha = 0.55f), Offset(10.5f * s, 25.5f * s), Offset(25.5f * s, 25.5f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
      }
    }
  }
}

/**
 * Three resting weather anchors implementing the MoodFlow 1-beat tactile gesture grammar
 * plus full keyboard and Switch Access / TalkBack parity:
 * - Quick tap (<200ms, <14dp) commits immediately at (0, 0).
 * - Hold (>=200ms) or deliberate drag (>=14dp) opens the 2D pond refinement compass with detent haptics.
 * - Release inside the rim commits; release beyond the rim (or interrupted touch) passes unsaved.
 * - Keyboard: Tab focuses an anchor; Enter/Space logs (0, 0) or commits active refinement;
 *   Arrow keys open the same 2D compass and step one detent; Escape or focus loss cancels.
 * - Accessibility tools: semantic onClick logs immediately; custom action opens a stepper sheet.
 */
@Composable
fun WeatherAnchorsRow(
  liveRefine: LiveRefinementState?,
  disabled: Boolean,
  onAnchorCenterMeasured: (BaseMood, Offset) -> Unit,
  onRefineChange: (LiveRefinementState?) -> Unit,
  onCommit: (BaseMood, Int, Int, Offset, Boolean) -> Unit,
  onWakeRipple: (Offset) -> Unit,
  onRequestAdjustSheet: (BaseMood) -> Unit,
  onKeyboardFocusChange: (Boolean) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val tokens = LocalPondTokens.current
  val view = LocalView.current
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()

  val tapSlopPx = with(density) { TAP_SLOP_DP.toPx() }
  val stepPx = with(density) { STEP_DP.toPx() }
  val cancelRimPx = with(density) { CANCEL_RIM_DP.toPx() }

  val latestDisabled by rememberUpdatedState(disabled)
  val latestLiveRefine by rememberUpdatedState(liveRefine)
  val latestOnRefine by rememberUpdatedState(onRefineChange)
  val latestOnCommit by rememberUpdatedState(onCommit)
  val latestOnWake by rememberUpdatedState(onWakeRipple)
  val latestOnRequestAdjust by rememberUpdatedState(onRequestAdjustSheet)
  val latestOnKeyboardFocus by rememberUpdatedState(onKeyboardFocusChange)

  var armedMood by remember { mutableStateOf<BaseMood?>(null) }
  var focusedMood by remember { mutableStateOf<BaseMood?>(null) }
  val anchorCenters = remember { mutableStateMapOf<BaseMood, Offset>() }

  Row(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(22.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    BaseMood.entries.forEach { mood ->
      val isFine = mood == BaseMood.FINE
      val circleSize = if (isFine) 94.dp else 80.dp
      val isThisActive = liveRefine?.baseMood == mood
      val isOtherDimmed = liveRefine != null && !isThisActive
      val isFocused = focusedMood == mood
      val targetAlpha = when {
        isThisActive -> 0f
        isOtherDimmed -> 0f
        else -> 1f
      }
      val animatedAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = 220),
        label = "anchorAlpha_${mood.wireValue}",
      )
      val animatedScale by animateFloatAsState(
        targetValue = if (armedMood == mood) 0.94f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "anchorScale_${mood.wireValue}",
      )

      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.alpha(animatedAlpha),
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier.height(98.dp),
        ) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .size(circleSize)
              .scale(animatedScale)
              .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                val center = Offset(
                  x = pos.x + coords.size.width / 2f,
                  y = pos.y + coords.size.height / 2f,
                )
                anchorCenters[mood] = center
                onAnchorCenterMeasured(mood, center)
              }
              .clip(CircleShape)
              .background(
                brush = Brush.radialGradient(
                  0.0f to tokens.anchorCore,
                  0.56f to tokens.anchorMid,
                  1.0f to tokens.anchorEdge,
                )
              )
              .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = when {
                  isFocused -> tokens.link.copy(alpha = 0.90f)
                  armedMood == mood -> tokens.tint.copy(alpha = 0.45f)
                  else -> tokens.tint.copy(alpha = 0.22f)
                },
                shape = CircleShape,
              )
              .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                  focusedMood = mood
                  latestOnKeyboardFocus(true)
                } else if (focusedMood == mood) {
                  focusedMood = null
                  latestOnKeyboardFocus(false)
                  val current = latestLiveRefine
                  if (current?.input == RefinementInput.KEYBOARD && current.baseMood == mood) {
                    latestOnRefine(null)
                  }
                }
              }
              .focusable(enabled = !disabled)
              .onKeyEvent { keyEvent ->
                if (latestDisabled || keyEvent.type != KeyEventType.KeyDown) {
                  return@onKeyEvent false
                }
                val originRoot = anchorCenters[mood] ?: Offset.Zero
                val current = latestLiveRefine?.takeIf {
                  it.input == RefinementInput.KEYBOARD && it.baseMood == mood
                }

                when (keyEvent.key) {
                  Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter -> {
                    if (keyEvent.nativeKeyEvent.repeatCount > 0) return@onKeyEvent true
                    latestOnRefine(null)
                    view.hapticConfirm()
                    latestOnCommit(
                      mood,
                      current?.valenceOffset ?: 0,
                      current?.energyOffset ?: 0,
                      originRoot,
                      current != null,
                    )
                    true
                  }

                  Key.Escape -> {
                    if (current != null) {
                      latestOnRefine(null)
                      true
                    } else {
                      false
                    }
                  }

                  Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown -> {
                    val dv = when (keyEvent.key) {
                      Key.DirectionLeft -> -1
                      Key.DirectionRight -> 1
                      else -> 0
                    }
                    val de = when (keyEvent.key) {
                      Key.DirectionUp -> 1
                      Key.DirectionDown -> -1
                      else -> 0
                    }
                    val nextV = ((current?.valenceOffset ?: 0) + dv).coerceIn(-3, 3)
                    val nextE = ((current?.energyOffset ?: 0) + de).coerceIn(-3, 3)
                    if (current == null) {
                      view.hapticWake()
                      latestOnWake(originRoot)
                    } else if (nextV != current.valenceOffset || nextE != current.energyOffset) {
                      view.hapticDetent()
                    }
                    latestOnRefine(
                      LiveRefinementState(
                        input = RefinementInput.KEYBOARD,
                        baseMood = mood,
                        valenceOffset = nextV,
                        energyOffset = nextE,
                        beyondRim = false,
                        originRoot = originRoot,
                        dx = nextV * stepPx,
                        dy = -nextE * stepPx,
                      )
                    )
                    true
                  }

                  else -> false
                }
              }
              .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription =
                  "${mood.label} mood — tap or press Enter to log, or drag, use arrow keys, or choose Adjust to tune mood and energy"
                onClick(label = "Log ${mood.label}") {
                  if (latestDisabled) return@onClick false
                  val originRoot = anchorCenters[mood] ?: Offset.Zero
                  val current = latestLiveRefine?.takeIf {
                    it.input == RefinementInput.KEYBOARD && it.baseMood == mood
                  }
                  latestOnRefine(null)
                  view.hapticConfirm()
                  latestOnCommit(
                    mood,
                    current?.valenceOffset ?: 0,
                    current?.energyOffset ?: 0,
                    originRoot,
                    current != null,
                  )
                  true
                }
                customActions = listOf(
                  CustomAccessibilityAction(label = "Adjust mood and energy") {
                    if (latestDisabled) return@CustomAccessibilityAction false
                    latestOnRefine(null)
                    latestOnRequestAdjust(mood)
                    true
                  }
                )
              }
              .pointerInput(mood) {
                awaitEachGesture {
                  val down = awaitFirstDown(requireUnconsumed = false)
                  if (latestDisabled) return@awaitEachGesture
                  if (latestLiveRefine != null && latestLiveRefine?.baseMood != mood) {
                    return@awaitEachGesture
                  }
                  down.consume()

                  if (latestLiveRefine?.input == RefinementInput.KEYBOARD) {
                    latestOnRefine(null)
                  }

                  val originRoot = anchorCenters[mood] ?: Offset.Zero
                  val downPos = down.position
                  armedMood = mood

                  var isRefining = false
                  var valenceOffset = 0
                  var energyOffset = 0
                  var beyondRim = false
                  var lastWakeAt = System.currentTimeMillis()
                  var lastDx = 0f
                  var lastDy = 0f

                  val holdJob: Job = scope.launch {
                    delay(HOLD_THRESHOLD_MS)
                    if (!isRefining) {
                      isRefining = true
                      view.hapticWake()
                      latestOnWake(originRoot)
                      latestOnRefine(
                        LiveRefinementState(
                          input = RefinementInput.POINTER,
                          baseMood = mood,
                          valenceOffset = 0,
                          energyOffset = 0,
                          beyondRim = false,
                          originRoot = originRoot,
                          dx = 0f,
                          dy = 0f,
                        )
                      )
                    }
                  }

                  var cancelled = false
                  while (true) {
                    val event = awaitPointerEvent(pass = PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed) {
                      // Android pointer cancellation marks the synthetic up change as already consumed
                      if (change == null || change.isConsumed) cancelled = true
                      break
                    }
                    change.consume()

                    val dx = change.position.x - downPos.x
                    val dy = change.position.y - downPos.y
                    lastDx = dx
                    lastDy = dy
                    val dist = hypot(dx, dy)

                    if (!isRefining && dist >= tapSlopPx) {
                      holdJob.cancel()
                      isRefining = true
                      view.hapticWake()
                      latestOnWake(originRoot)
                    }

                    if (isRefining) {
                      val nextBeyond = dist > cancelRimPx
                      val nextV = (dx / stepPx).roundToInt().coerceIn(-3, 3)
                      val nextE = (-dy / stepPx).roundToInt().coerceIn(-3, 3)

                      if (nextBeyond != beyondRim) {
                        if (nextBeyond) view.hapticReject() else view.hapticDetent()
                      } else if (!nextBeyond && (nextV != valenceOffset || nextE != energyOffset)) {
                        view.hapticDetent()
                      }

                      valenceOffset = nextV
                      energyOffset = nextE
                      beyondRim = nextBeyond

                      val nowMs = System.currentTimeMillis()
                      if (!beyondRim && nowMs - lastWakeAt > 180L) {
                        lastWakeAt = nowMs
                        latestOnWake(Offset(originRoot.x + dx, originRoot.y + dy))
                      }

                      latestOnRefine(
                        LiveRefinementState(
                          input = RefinementInput.POINTER,
                          baseMood = mood,
                          valenceOffset = valenceOffset,
                          energyOffset = energyOffset,
                          beyondRim = beyondRim,
                          originRoot = originRoot,
                          dx = dx,
                          dy = dy,
                        )
                      )
                    }
                  }

                  holdJob.cancel()
                  armedMood = null
                  latestOnRefine(null)

                  if (!cancelled) {
                    when {
                      !isRefining -> {
                        view.hapticConfirm()
                        latestOnCommit(mood, 0, 0, originRoot, false)
                      }
                      beyondRim -> {
                        // Let it pass unsaved
                      }
                      else -> {
                        view.hapticConfirm()
                        latestOnCommit(
                          mood,
                          valenceOffset,
                          energyOffset,
                          Offset(originRoot.x + lastDx, originRoot.y + lastDy),
                          true,
                        )
                      }
                    }
                  }
                }
              },
          ) {
            WeatherGlyph(
              mood = mood,
              color = when (mood) {
                BaseMood.SAD -> tokens.inkSoft.copy(alpha = 0.88f)
                BaseMood.FINE -> tokens.ink.copy(alpha = 0.94f)
                BaseMood.HAPPY -> tokens.sunlight.copy(alpha = 0.92f)
              },
            )
          }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = mood.label.uppercase(),
          color = if (isFine) tokens.ink else tokens.ink.copy(alpha = 0.86f),
          fontSize = 12.sp,
          fontWeight = if (isFine) FontWeight.SemiBold else FontWeight.Medium,
          letterSpacing = 1.6.sp,
        )
      }
    }
  }
}

internal val COMPASS_CANCEL_RIM_DP = CANCEL_RIM_DP

internal fun computeCompassCenterY(
  originY: Float,
  viewportHeightPx: Float,
  rimPx: Float,
  topPadPx: Float,
  bottomPadPx: Float,
): Float {
  val minY = rimPx + topPadPx
  val maxY = (viewportHeightPx - rimPx - bottomPadPx).coerceAtLeast(minY)
  return originY.coerceIn(minY, maxY)
}

/**
 * A dragged droplet starts under the thumb, so the ring centers on the anchor even when that
 * clips it at a screen edge. Keyboard steps have no thumb to match, so the ring stays on screen.
 */
internal fun computeCompassCenterX(
  input: RefinementInput,
  originX: Float,
  viewportWidthPx: Float,
  rimPx: Float,
  edgePadPx: Float,
): Float {
  if (input == RefinementInput.POINTER) return originX
  val edge = rimPx + edgePadPx
  return if (viewportWidthPx < edge * 2) viewportWidthPx / 2f else originX.coerceIn(edge, viewportWidthPx - edge)
}

/** Fades a label to zero as the droplet reaches it so the two never collide. */
internal fun axisLabelAlpha(label: Rect, puckCenter: Offset, puckRadius: Float, fadePx: Float): Float {
  val gapX = maxOf(label.left - puckCenter.x, puckCenter.x - label.right, 0f)
  val gapY = maxOf(label.top - puckCenter.y, puckCenter.y - label.bottom, 0f)
  return ((hypot(gapX, gapY) - puckRadius) / fadePx).coerceIn(0f, 1f)
}

/**
 * Full-screen non-interactive overlay rendering the 2D pond glide compass. Axis labels are
 * measured at the user's font size and kept inside the viewport.
 */
@Composable
fun PondCompassOverlay(
  liveRefine: LiveRefinementState,
  viewportWidthPx: Float,
  viewportHeightPx: Float,
  topSafePx: Float,
  modifier: Modifier = Modifier,
) {
  val tokens = LocalPondTokens.current
  val density = LocalDensity.current
  val rimPx = with(density) { CANCEL_RIM_DP.toPx() }
  val stepPx = with(density) { STEP_DP.toPx() }
  val bottomPadPx = with(density) { 24.dp.toPx() }

  val centerX = computeCompassCenterX(
    input = liveRefine.input,
    originX = liveRefine.originRoot.x,
    viewportWidthPx = viewportWidthPx,
    rimPx = rimPx,
    edgePadPx = with(density) { 14.dp.toPx() },
  )
  val centerY = computeCompassCenterY(
    originY = liveRefine.originRoot.y,
    viewportHeightPx = viewportHeightPx,
    rimPx = rimPx,
    topPadPx = topSafePx,
    bottomPadPx = bottomPadPx,
  )

  val dist = hypot(liveRefine.dx, liveRefine.dy)
  val maxVisual = rimPx + with(density) { 12.dp.toPx() }
  val puckDx = if (dist <= maxVisual || dist == 0f) liveRefine.dx else liveRefine.dx * (maxVisual / dist)
  val puckDy = if (dist <= maxVisual || dist == 0f) liveRefine.dy else liveRefine.dy * (maxVisual / dist)

  val textMeasurer = rememberTextMeasurer()
  val labelStyle = LocalTextStyle.current.merge(fontSize = 12.sp, fontWeight = FontWeight.Medium)
  val axisColor = tokens.ink.copy(alpha = if (liveRefine.beyondRim) 0.45f else 0.88f)

  Box(modifier = modifier.fillMaxSize()) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val center = Offset(centerX, centerY)
      val strokeWidth = 1.2.dp.toPx()

      // Outer cancel rim background + border
      drawCircle(
        color = if (liveRefine.beyondRim) tokens.scrim.copy(alpha = 0.34f) else tokens.well.copy(alpha = 0.24f),
        radius = rimPx,
        center = center,
      )
      drawCircle(
        color = if (liveRefine.beyondRim) tokens.faded.copy(alpha = 0.45f) else tokens.tint.copy(alpha = 0.30f),
        radius = rimPx,
        center = center,
        style = Stroke(
          width = strokeWidth,
          pathEffect = if (liveRefine.beyondRim) PathEffect.dashPathEffect(floatArrayOf(12f, 10f)) else null,
        ),
      )

      // Inner comfort ring (~3.1 steps)
      drawCircle(
        color = if (liveRefine.beyondRim) tokens.faded.copy(alpha = 0.14f) else tokens.tint.copy(alpha = 0.20f),
        radius = stepPx * 3.1f,
        center = center,
        style = Stroke(width = 1.dp.toPx()),
      )

      // Crosshair detent dots (-3..+3)
      for (step in -3..3) {
        val activeX = !liveRefine.beyondRim && step == liveRefine.valenceOffset
        drawCircle(
          color = if (activeX) tokens.inkStrong.copy(alpha = 0.95f) else tokens.tint.copy(alpha = 0.34f),
          radius = if (activeX) 3.6.dp.toPx() else 2.dp.toPx(),
          center = Offset(center.x + step * stepPx, center.y),
        )
        if (step != 0) {
          val activeY = !liveRefine.beyondRim && step == liveRefine.energyOffset
          drawCircle(
            color = if (activeY) tokens.inkStrong.copy(alpha = 0.95f) else tokens.tint.copy(alpha = 0.34f),
            radius = if (activeY) 3.6.dp.toPx() else 2.dp.toPx(),
            center = Offset(center.x, center.y - step * stepPx),
          )
        }
      }

      // Tether from anchor center to droplet puck
      val puckCenter = Offset(center.x + puckDx, center.y + puckDy)
      drawLine(
        color = if (liveRefine.beyondRim) tokens.faded.copy(alpha = 0.20f) else tokens.tint.copy(alpha = 0.32f),
        start = center,
        end = puckCenter,
        strokeWidth = 1.1.dp.toPx(),
        pathEffect = if (liveRefine.beyondRim) PathEffect.dashPathEffect(floatArrayOf(8f, 8f)) else null,
      )

      // Water droplet puck
      val puckRadius = 22.dp.toPx()
      drawCircle(
        color = if (liveRefine.beyondRim) tokens.faded.copy(alpha = 0.16f) else tokens.tint.copy(alpha = 0.22f),
        radius = puckRadius,
        center = puckCenter,
      )
      drawCircle(
        color = if (liveRefine.beyondRim) tokens.faded.copy(alpha = 0.38f) else tokens.inkStrong.copy(alpha = 0.72f),
        radius = puckRadius,
        center = puckCenter,
        style = Stroke(width = 1.3.dp.toPx()),
      )
      drawCircle(
        color = if (liveRefine.beyondRim) tokens.faded.copy(alpha = 0.45f) else tokens.inkStrong.copy(alpha = 0.92f),
        radius = if (liveRefine.beyondRim) 4.dp.toPx() else 5.dp.toPx(),
        center = puckCenter,
      )

      // Axis labels, clamped inside the viewport
      val edgeMargin = 12.dp.toPx()
      val labelInset = 12.dp.toPx()
      val labelFade = 10.dp.toPx()
      val droplet = puckRadius + labelFade

      fun drawAxisLabel(text: String, placeCenter: (Size) -> Offset, liftable: Boolean) {
        val layout = textMeasurer.measure(text, style = labelStyle, maxLines = 1, softWrap = false)
        val labelSize = layout.size.toSize()
        val wanted = placeCenter(labelSize)
        val minX = edgeMargin + labelSize.width / 2f
        val x = wanted.x.coerceIn(minX, (size.width - minX).coerceAtLeast(minX))
        // A screen edge can push Lower/Brighter against the resting droplet; lift them clear
        val crowded = liftable && abs(x - center.x) - labelSize.width / 2f < droplet
        val y = if (crowded) center.y - droplet - labelSize.height / 2f else wanted.y
        val bounds = Rect(Offset(x - labelSize.width / 2f, y - labelSize.height / 2f), labelSize)
        drawText(
          textLayoutResult = layout,
          color = axisColor.copy(
            alpha = axisColor.alpha * axisLabelAlpha(bounds, puckCenter, puckRadius, labelFade),
          ),
          topLeft = bounds.topLeft,
        )
      }

      drawAxisLabel("Energized", { Offset(center.x, center.y - rimPx + labelInset + it.height / 2f) }, liftable = false)
      drawAxisLabel("Low energy", { Offset(center.x, center.y + rimPx - labelInset - it.height / 2f) }, liftable = false)
      drawAxisLabel("Lower", { Offset(center.x - rimPx + labelInset + it.width / 2f, center.y) }, liftable = true)
      drawAxisLabel("Brighter", { Offset(center.x + rimPx - labelInset - it.width / 2f, center.y) }, liftable = true)
    }
  }
}
