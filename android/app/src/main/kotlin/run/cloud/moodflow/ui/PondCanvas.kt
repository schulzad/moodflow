package run.cloud.moodflow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import run.cloud.moodflow.domain.PondSurface
import run.cloud.moodflow.domain.WeatherEngine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

enum class RippleStrength {
  WHISPER,
  WAKE,
  SETTLE,
}

data class PondBreathRequest(
  val x: Float,
  val y: Float,
  val inhaleMs: Long,
  val exhaleMs: Long,
  val still: Boolean,
)

internal data class ActiveRipple(
  val x: Float,
  val y: Float,
  var radius: Float,
  val maxRadius: Float,
  val speed: Float,
  val alpha: Float,
  val lineWidth: Float,
  val color: Color,
)

internal data class ActiveBreath(
  val request: PondBreathRequest,
  val startedNanos: Long,
)

@Stable
class PondCanvasController {
  internal val ripples = mutableListOf<ActiveRipple>()
  internal var breath: ActiveBreath? = null
  internal var viewportWidth: Float = 1080f
  internal var viewportHeight: Float = 2400f
  internal var lastShimmerHex: String = "#9bc0d4"

  fun spawnRipple(
    x: Float,
    y: Float,
    strength: RippleStrength = RippleStrength.SETTLE,
    colorHex: String? = null,
    pace: Float = 1f,
  ) {
    val color = Color(WeatherEngine.parseHexToArgb(colorHex ?: lastShimmerHex))
    when (strength) {
      RippleStrength.WAKE -> {
        ripples.add(
          ActiveRipple(
            x = x,
            y = y,
            radius = 18f,
            maxRadius = 240f,
            speed = 150f,
            alpha = 0.24f,
            lineWidth = 2.6f,
            color = color,
          )
        )
      }
      RippleStrength.WHISPER -> {
        ripples.add(
          ActiveRipple(
            x = x,
            y = y,
            radius = 14f,
            maxRadius = 320f,
            speed = 115f,
            alpha = 0.22f,
            lineWidth = 2.8f,
            color = color,
          )
        )
      }
      RippleStrength.SETTLE -> {
        val span = max(viewportWidth, viewportHeight)
        ripples.add(
          ActiveRipple(
            x = x,
            y = y,
            radius = 22f,
            maxRadius = span * 0.62f,
            speed = 290f * pace,
            alpha = 0.42f,
            lineWidth = 4.2f,
            color = color,
          )
        )
        ripples.add(
          ActiveRipple(
            x = x,
            y = y,
            radius = 4f,
            maxRadius = span * 0.48f,
            speed = 210f * pace,
            alpha = 0.28f,
            lineWidth = 3.0f,
            color = color,
          )
        )
        ripples.add(
          ActiveRipple(
            x = x,
            y = y,
            radius = 0f,
            maxRadius = span * 0.32f,
            speed = 145f * pace,
            alpha = 0.18f,
            lineWidth = 2.2f,
            color = color,
          )
        )
      }
    }
  }

  fun startBreath(request: PondBreathRequest) {
    breath = ActiveBreath(request = request, startedNanos = System.nanoTime())
  }

  fun stopBreath() {
    breath = null
  }
}

@Composable
fun rememberPondCanvasController(): PondCanvasController = remember { PondCanvasController() }

private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun lerpColor(a: Color, b: Color, t: Float): Color = Color(
  red = lerpFloat(a.red, b.red, t),
  green = lerpFloat(a.green, b.green, t),
  blue = lerpFloat(a.blue, b.blue, t),
  alpha = lerpFloat(a.alpha, b.alpha, t),
)

/**
 * Full-bleed atmospheric pond surface rendered on Jetpack Compose Canvas.
 * Smoothly interpolates 5-stop sky reflections, silk wave bands, wind shimmer glints,
 * expanding perspective-squashed concentric ripples, and the single 8-second breath ring.
 */
@Composable
fun PondCanvas(
  surface: PondSurface,
  controller: PondCanvasController,
  dimmed: Boolean = false,
  reducedMotion: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val latestSurface by rememberUpdatedState(surface)
  val latestDimmed by rememberUpdatedState(dimmed)
  val latestReducedMotion by rememberUpdatedState(reducedMotion)

  val state = remember {
    object {
      var deep = Color(WeatherEngine.parseHexToArgb(surface.deepTone))
      var mid = Color(WeatherEngine.parseHexToArgb(surface.midTone))
      var sky = Color(WeatherEngine.parseHexToArgb(surface.skyTone))
      var shimmer = Color(WeatherEngine.parseHexToArgb(surface.shimmerTone))
      var glow = Color(WeatherEngine.parseHexToArgb(surface.glowTone))
      var vignette = Color(WeatherEngine.parseHexToArgb(surface.vignetteTone))
      var vignetteAlpha = surface.vignetteAlpha
      var gain = surface.strokeGain
      var lum = surface.luminance
      var freq = surface.rippleFrequency
      var amp = surface.rippleAmplitude
      var dimFactor = if (dimmed) 1f else 0f
      var phase = 0f
      var nextAmbientDrop = 4.2f
    }
  }

  var frameTick by remember { mutableLongStateOf(0L) }

  LaunchedEffect(Unit) {
    var lastNanos = withFrameNanos { it }
    while (true) {
      val now = withFrameNanos { it }
      val dt = min((now - lastNanos) / 1_000_000_000f, 0.05f).coerceAtLeast(0f)
      lastNanos = now

      val target = latestSurface
      controller.lastShimmerHex = target.shimmerTone
      val rate = 1f - exp(-dt * 3.4f)

      state.deep = lerpColor(state.deep, Color(WeatherEngine.parseHexToArgb(target.deepTone)), rate)
      state.mid = lerpColor(state.mid, Color(WeatherEngine.parseHexToArgb(target.midTone)), rate)
      state.sky = lerpColor(state.sky, Color(WeatherEngine.parseHexToArgb(target.skyTone)), rate)
      state.shimmer = lerpColor(state.shimmer, Color(WeatherEngine.parseHexToArgb(target.shimmerTone)), rate)
      state.glow = lerpColor(state.glow, Color(WeatherEngine.parseHexToArgb(target.glowTone)), rate)
      state.vignette = lerpColor(state.vignette, Color(WeatherEngine.parseHexToArgb(target.vignetteTone)), rate)
      state.vignetteAlpha = lerpFloat(state.vignetteAlpha, target.vignetteAlpha, rate)
      state.gain = lerpFloat(state.gain, target.strokeGain, rate)
      state.lum = lerpFloat(state.lum, target.luminance, rate)
      state.freq = lerpFloat(state.freq, target.rippleFrequency, rate)
      state.amp = lerpFloat(state.amp, target.rippleAmplitude, rate)
      state.dimFactor = lerpFloat(state.dimFactor, if (latestDimmed) 1f else 0f, rate)

      if (!latestReducedMotion) {
        state.phase += dt * (0.45f + state.freq * 0.9f)
        state.nextAmbientDrop -= dt
        if (state.nextAmbientDrop <= 0f && controller.ripples.size < 4 && state.dimFactor < 0.3f) {
          state.nextAmbientDrop = 6f + Random.nextFloat() * 7f
          controller.ripples.add(
            ActiveRipple(
              x = controller.viewportWidth * (0.2f + Random.nextFloat() * 0.6f),
              y = controller.viewportHeight * (0.24f + Random.nextFloat() * 0.44f),
              radius = 10f,
              maxRadius = 220f + Random.nextFloat() * 140f,
              speed = 52f + state.freq * 22f,
              alpha = 0.11f,
              lineWidth = 2.2f,
              color = state.shimmer,
            )
          )
        }
      }

      val iterator = controller.ripples.iterator()
      while (iterator.hasNext()) {
        val r = iterator.next()
        r.radius += r.speed * dt
        if (r.radius >= r.maxRadius) {
          iterator.remove()
        }
      }

      frameTick = now
    }
  }

  val wavePath = remember { Path() }

  Canvas(modifier = modifier.fillMaxSize()) {
    // Read frameTick so Compose invalidates the draw phase each frame
    @Suppress("UNUSED_VARIABLE")
    val tick = frameTick

    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return@Canvas
    controller.viewportWidth = w
    controller.viewportHeight = h

    // 1. Base vertical sky-to-deep pond gradient
    drawRect(
      brush = Brush.verticalGradient(
        0.0f to state.sky,
        0.46f to state.mid,
        1.0f to state.deep,
      )
    )

    // 2. Soft upper sky reflection bloom
    val glowX = w * 0.5f + sin(state.phase * 0.25f) * w * 0.05f
    val glowY = h * 0.22f
    val glowRadius = max(w, h) * 0.68f
    val glowAlpha = ((0.12f + state.lum * 0.24f) * (1f - state.dimFactor * 0.5f)).coerceIn(0f, 1f)
    drawRect(
      brush = Brush.radialGradient(
        0.0f to state.glow.copy(alpha = glowAlpha),
        0.42f to state.sky.copy(alpha = glowAlpha * 0.35f),
        1.0f to state.sky.copy(alpha = 0f),
        center = Offset(glowX, glowY),
        radius = glowRadius,
      )
    )

    // 3. Layered horizontal silk-water reflection bands
    val bandCount = 11
    val densityScale = density
    val waveScale = (4f + state.amp * 18f) * densityScale * 0.65f
    val freqScale = (0.0032f + state.freq * 0.0024f) / densityScale
    val bandAlphaBase = (0.025f + state.lum * 0.036f) * state.gain * (1f - state.dimFactor * 0.45f)
    val step = max(24f * densityScale, w / 30f)

    for (b in 0 until bandCount) {
      val norm = b.toFloat() / (bandCount - 1)
      val baseY = h * (0.18f + norm * 0.74f)
      val dir = if (b % 2 == 0) 1f else -1f
      val speed = state.phase * (0.7f + (b % 3) * 0.25f) * dir
      val localAmp = waveScale * (0.45f + norm * 0.65f)

      wavePath.reset()
      var x = -step
      var first = true
      while (x <= w + step) {
        val w1 = sin(x * freqScale + speed + b * 1.3f) * localAmp
        val w2 = cos(x * freqScale * 1.9f - speed * 0.8f + b) * (localAmp * 0.42f)
        val y = baseY + w1 + w2
        if (first) {
          wavePath.moveTo(x, y)
          first = false
        } else {
          wavePath.lineTo(x, y)
        }
        x += step
      }

      val highlight = sin(norm * PI.toFloat())
      val strokeAlpha = (bandAlphaBase * (0.5f + highlight)).coerceIn(0f, 1f)
      drawPath(
        path = wavePath,
        color = state.shimmer.copy(alpha = strokeAlpha),
        style = Stroke(width = (1f + (1f - norm) * 0.6f) * densityScale),
      )
    }

    // 4. Subtle wind shimmer glints when energy > 0
    if (state.freq > 0.85f) {
      val windIntensity = min(1f, (state.freq - 0.85f) / 1.1f)
      val glintCount = (14 * windIntensity).toInt()
      for (i in 0 until glintCount) {
        val seed = i * 97.31f
        val dir = if (i % 2 == 0) 1f else -0.6f
        val rawX = ((sin(seed) * 0.5f + 0.5f) * w + state.phase * 36f * dir) % w
        val safeX = if (rawX < 0f) rawX + w else rawX
        val gy = h * (0.16f + (cos(seed * 1.7f) * 0.5f + 0.5f) * 0.68f)
        val pulse = max(0f, sin(state.phase * 2.2f + seed))
        val len = (14f + pulse * 26f) * densityScale * 0.7f
        val alpha = (pulse * 0.14f * state.gain * windIntensity * (1f - state.dimFactor * 0.5f)).coerceIn(0f, 1f)
        if (alpha > 0.005f) {
          drawLine(
            color = state.shimmer.copy(alpha = alpha),
            start = Offset(safeX - len * 0.5f, gy),
            end = Offset(safeX + len * 0.5f, gy),
            strokeWidth = 1.1f * densityScale,
            cap = StrokeCap.Round,
          )
        }
      }
    }

    // 5. Expanding concentric water ripples
    for (r in controller.ripples) {
      val progress = (r.radius / r.maxRadius).coerceIn(0f, 1f)
      val fade = (1f - progress).pow(1.85f)
      val drawAlpha = (r.alpha * state.gain * fade * (1f - state.dimFactor * 0.4f)).coerceIn(0f, 1f)
      if (drawAlpha > 0.004f) {
        withTransform({
          translate(left = r.x, top = r.y)
          scale(scaleX = 1f, scaleY = 0.84f, pivot = Offset.Zero)
        }) {
          drawCircle(
            color = r.color.copy(alpha = drawAlpha),
            radius = r.radius,
            center = Offset.Zero,
            style = Stroke(width = max(1.2f, r.lineWidth * (1f - progress * 0.45f))),
          )
        }
      }
    }

    // 6. Single guided 8-second breath ring
    val activeBreath = controller.breath
    if (activeBreath != null) {
      val elapsedMs = max(0L, (System.nanoTime() - activeBreath.startedNanos) / 1_000_000L)
      val totalMs = activeBreath.request.inhaleMs + activeBreath.request.exhaleMs
      if (elapsedMs >= totalMs) {
        controller.breath = null
      } else {
        val linear = if (elapsedMs < activeBreath.request.inhaleMs) {
          elapsedMs.toFloat() / activeBreath.request.inhaleMs.toFloat()
        } else {
          1f - (elapsedMs - activeBreath.request.inhaleMs).toFloat() / activeBreath.request.exhaleMs.toFloat()
        }
        val fill = if (activeBreath.request.still || latestReducedMotion) {
          0.5f
        } else {
          0.5f - 0.5f * cos(linear * PI.toFloat())
        }
        val minR = 54f * densityScale
        val maxR = min(136f * densityScale, w * 0.42f)
        val radius = lerpFloat(minR, maxR, fill)
        val fadeWindow = 700f
        val alpha = (min(1f, min(elapsedMs / fadeWindow, (totalMs - elapsedMs) / fadeWindow)) *
          (1f - state.dimFactor * 0.6f)).coerceIn(0f, 1f)

        withTransform({
          translate(left = activeBreath.request.x, top = activeBreath.request.y)
          scale(scaleX = 1f, scaleY = 0.84f, pivot = Offset.Zero)
        }) {
          drawCircle(
            color = state.shimmer.copy(alpha = (alpha * 0.16f).coerceIn(0f, 1f)),
            radius = radius,
            center = Offset.Zero,
            style = Stroke(width = 12f * densityScale),
          )
          drawCircle(
            color = state.shimmer.copy(alpha = (alpha * 0.78f).coerceIn(0f, 1f)),
            radius = radius,
            center = Offset.Zero,
            style = Stroke(width = 2.2f * densityScale),
          )
        }
      }
    }

    // 7. Calm outer vignette
    val vigAlpha = (state.vignetteAlpha * (1f + state.dimFactor)).coerceIn(0f, 0.85f)
    drawRect(
      brush = Brush.radialGradient(
        0.0f to state.vignette.copy(alpha = 0f),
        0.45f to state.vignette.copy(alpha = 0f),
        1.0f to state.vignette.copy(alpha = vigAlpha),
        center = Offset(w * 0.5f, h * 0.48f),
        radius = max(w, h) * 0.78f,
      )
    )
  }
}
