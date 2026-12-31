package run.cloud.moodflow.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class BaseMood(val wireValue: String, val label: String) {
  SAD("sad", "Cloudy"),
  FINE("fine", "Fine"),
  HAPPY("happy", "Bright");

  companion object {
    fun fromWire(value: String?): BaseMood = when (value) {
      "sad" -> SAD
      "happy" -> HAPPY
      else -> FINE
    }
  }
}

enum class PondTheme(val wireValue: String, val displayName: String, val isLight: Boolean) {
  TWILIGHT("twilight", "Twilight Pond", isLight = false),
  MIST("mist", "Morning Mist", isLight = true),
  TARN("tarn", "Forest Tarn", isLight = false);
}

data class WeatherCoordinate(
  val baseMood: BaseMood,
  val valenceOffset: Int,
  val valenceScore: Int,
  val energyOffset: Int,
)

data class WeatherNaming(
  val descriptor: String,
  val nuance: String,
)

data class PondSurface(
  val skyTone: String,
  val midTone: String,
  val deepTone: String,
  val shimmerTone: String,
  val luminance: Float,
  val rippleFrequency: Float,
  val rippleAmplitude: Float,
  val glowTone: String,
  val vignetteTone: String,
  val vignetteAlpha: Float,
  val strokeGain: Float,
)

@Serializable
data class ObservationEntry(
  val id: String,
  @SerialName("schema_version") val schemaVersion: Int = 2,
  val timestamp: String,
  @SerialName("base_mood") val baseMood: String,
  @SerialName("valence_offset") val valenceOffset: Int,
  @SerialName("valence_score") val valenceScore: Int,
  @SerialName("energy_offset") val energyOffset: Int,
  val descriptor: String,
  val nuance: String? = null,
  val whisper: String? = null,
) {
  fun baseMoodEnum(): BaseMood = BaseMood.fromWire(baseMood)
}

enum class SettleTier {
  SAVOR,
  REST,
  BREATHE,
  STEADY,
  PLAIN,
}

data class SettleResponse(
  val tier: SettleTier,
  val message: String? = null,
  val notePrompt: String? = null,
  val offerBreath: Boolean = false,
)

/**
 * Pure SMDL 2.3 Pond Weather engine — parity port of app/src/lib/weather.ts.
 * Numeric coordinates remain internal machinery for color interpolation and tide layout,
 * never surfaced as visible grades.
 */
object WeatherEngine {

  private data class Rgb(val r: Float, val g: Float, val b: Float)

  private data class PaletteStop(
    val v: Int,
    val deep: String,
    val mid: String,
    val sky: String,
    val shimmer: String,
    val lum: Float,
  )

  private data class PondPalette(
    val stops: List<PaletteStop>,
    val stirredShimmer: String,
    val glow: String? = null,
    val vignette: String,
    val vignetteAlpha: Float,
    val strokeGain: Float,
  )

  private val palettes: Map<PondTheme, PondPalette> = mapOf(
    PondTheme.TWILIGHT to PondPalette(
      stops = listOf(
        PaletteStop(-3, "#070e19", "#0f1c2e", "#22334a", "#6b84a3", 0.22f),
        PaletteStop(0, "#091322", "#132338", "#2c445e", "#7c9cb8", 0.34f),
        PaletteStop(5, "#0b1b2b", "#143047", "#2d5773", "#9bc0d4", 0.50f),
        PaletteStop(10, "#0d2336", "#19435c", "#4d8294", "#e2cc9c", 0.72f),
        PaletteStop(13, "#112a3d", "#21546b", "#7aa5a8", "#f3dfb0", 0.88f),
      ),
      stirredShimmer = "#f6f2e8",
      vignette = "#040b14",
      vignetteAlpha = 0.34f,
      strokeGain = 1.0f,
    ),
    PondTheme.MIST to PondPalette(
      stops = listOf(
        PaletteStop(-3, "#b8c8d1", "#c3d1d9", "#cfdbe2", "#3b5163", 0.22f),
        PaletteStop(0, "#c6d4da", "#d0dce1", "#dae4e8", "#3d5a6d", 0.34f),
        PaletteStop(5, "#d7e3e6", "#dfe9eb", "#e7eff0", "#396577", 0.50f),
        PaletteStop(10, "#dfe5e0", "#e7eae1", "#eeede1", "#7d6438", 0.72f),
        PaletteStop(13, "#e3e5dd", "#ebe8db", "#f2ebd9", "#8a6224", 0.88f),
      ),
      stirredShimmer = "#1c3442",
      glow = "#fbf9f1",
      vignette = "#5f7f90",
      vignetteAlpha = 0.12f,
      strokeGain = 1.7f,
    ),
    PondTheme.TARN to PondPalette(
      stops = listOf(
        PaletteStop(-3, "#081310", "#11211c", "#1e332c", "#78917f", 0.22f),
        PaletteStop(0, "#0a1814", "#142a23", "#253f36", "#8ca792", 0.34f),
        PaletteStop(5, "#0c1d18", "#1a382e", "#2b4c41", "#abc7a8", 0.50f),
        PaletteStop(10, "#10251d", "#234a39", "#507a66", "#dccb8c", 0.72f),
        PaletteStop(13, "#132820", "#2c5a45", "#6e9681", "#ecdb9c", 0.88f),
      ),
      stirredShimmer = "#f6f2e0",
      vignette = "#04100c",
      vignetteAlpha = 0.34f,
      strokeGain = 1.0f,
    ),
  )

  fun calculateBaseScore(baseMood: BaseMood): Int = when (baseMood) {
    BaseMood.SAD -> 0
    BaseMood.FINE -> 5
    BaseMood.HAPPY -> 10
  }

  fun applyWeatherOffset(
    baseMood: BaseMood,
    valenceOffset: Int,
    energyOffset: Int,
  ): WeatherCoordinate {
    val base = calculateBaseScore(baseMood)
    val clampedV = valenceOffset.coerceIn(-3, 3)
    val clampedE = energyOffset.coerceIn(-3, 3)
    val valenceScore = (base + clampedV).coerceIn(-3, 13)
    return WeatherCoordinate(
      baseMood = baseMood,
      valenceOffset = clampedV,
      valenceScore = valenceScore,
      energyOffset = clampedE,
    )
  }

  fun nameTheWeather(
    baseMood: BaseMood,
    valenceOffset: Int,
    energyOffset: Int,
  ): WeatherNaming {
    val coord = applyWeatherOffset(baseMood, valenceOffset, energyOffset)
    val v = coord.valenceScore
    val vo = coord.valenceOffset
    val e = coord.energyOffset

    val descriptor = when {
      vo == 0 && e == 0 -> baseMood.label
      e >= 2 -> when {
        v <= 1 -> if (e == 3) "Squall" else "On edge"
        v <= 3 -> "Restless"
        v <= 6 -> if (e == 3) "Stirred" else "Alert"
        v <= 9 -> "Lively"
        else -> if (e == 3) "Electric" else "Buzzing"
      }
      e <= -2 -> when {
        v <= 1 -> if (e == -3) "Sunk" else "Drained"
        v <= 3 -> "Weary"
        v <= 6 -> if (e == -3) "Deep still" else "Quiet"
        v <= 9 -> "Soft warmth"
        else -> "Peaceful"
      }
      else -> when {
        v < 0 -> "Stormy"
        v <= 2 -> "Cloudy"
        v <= 4 -> "Hazy"
        v == 5 -> "Fine"
        v <= 7 -> "Clear"
        v <= 9 -> "Warm"
        v == 10 -> "Bright"
        else -> "Radiant"
      }
    }

    val parts = mutableListOf<String>()
    when {
      baseMood == BaseMood.SAD && vo > 0 ->
        parts.add(if (vo >= 2) "cloudy, lifting a little" else "a touch lighter")
      baseMood == BaseMood.SAD && vo < 0 -> parts.add("deep weather")
      baseMood == BaseMood.FINE && vo < 0 -> parts.add("steady, leaning low")
      baseMood == BaseMood.FINE && vo > 0 -> parts.add("steady, leaning bright")
      baseMood == BaseMood.HAPPY && vo < 0 -> parts.add("quietly bright")
      baseMood == BaseMood.HAPPY && vo > 0 -> parts.add("open sky")
    }

    when {
      e == 1 -> parts.add("a light breeze")
      e == -1 -> parts.add("unhurried")
      e >= 2 && parts.isEmpty() ->
        parts.add(if (e == 3) "wind across the water" else "surface moving")
      e <= -2 && parts.isEmpty() ->
        parts.add(if (e == -3) "low tide" else "barely a ripple")
      e == 0 && vo == 0 -> when (baseMood) {
        BaseMood.FINE -> parts.add("glassy calm")
        BaseMood.SAD -> parts.add("overcast water")
        BaseMood.HAPPY -> parts.add("clear light")
      }
    }

    return WeatherNaming(descriptor = descriptor, nuance = parts.joinToString(" · "))
  }

  fun derivePondSurface(
    valenceScore: Int,
    energyOffset: Int,
    theme: PondTheme = PondTheme.TWILIGHT,
  ): PondSurface {
    val palette = palettes.getValue(theme)
    val stops = palette.stops
    val v = valenceScore.coerceIn(-3, 13)
    val e = energyOffset.coerceIn(-3, 3)

    var lower = stops.first()
    var upper = stops.last()
    for (i in 0 until stops.size - 1) {
      if (v >= stops[i].v && v <= stops[i + 1].v) {
        lower = stops[i]
        upper = stops[i + 1]
        break
      }
    }

    val span = (upper.v - lower.v).takeIf { it != 0 } ?: 1
    val t = (v - lower.v).toFloat() / span.toFloat()

    val deepTone = mixColor(lower.deep, upper.deep, t)
    val midTone = mixColor(lower.mid, upper.mid, t)
    var skyTone = mixColor(lower.sky, upper.sky, t)
    var shimmerTone = mixColor(lower.shimmer, upper.shimmer, t)
    var luminance = lower.lum + (upper.lum - lower.lum) * t

    if (e < 0) {
      val dim = (abs(e) / 3f) * 0.2f
      skyTone = mixColor(skyTone, deepTone, dim)
      luminance = (luminance - dim * 0.35f).coerceIn(0.14f, 0.95f)
    } else if (e > 0) {
      val lift = (e / 3f) * 0.18f
      shimmerTone = mixColor(shimmerTone, palette.stirredShimmer, lift)
      luminance = (luminance + lift * 0.3f).coerceIn(0.14f, 0.98f)
    }

    val rippleFrequency = when {
      e == 0 -> 0.55f
      e > 0 -> 0.65f + e * 0.48f
      else -> max(0.22f, 0.52f + e * 0.1f)
    }

    val rippleAmplitude = when {
      e == 0 -> 0.16f
      e > 0 -> 0.24f + e * 0.24f
      else -> 0.22f + abs(e) * 0.16f
    }

    return PondSurface(
      skyTone = skyTone,
      midTone = midTone,
      deepTone = deepTone,
      shimmerTone = shimmerTone,
      luminance = luminance,
      rippleFrequency = rippleFrequency,
      rippleAmplitude = rippleAmplitude,
      glowTone = palette.glow ?: shimmerTone,
      vignetteTone = palette.vignette,
      vignetteAlpha = palette.vignetteAlpha,
      strokeGain = palette.strokeGain,
    )
  }

  fun chooseSettleResponse(
    valenceScore: Int,
    energyOffset: Int,
    refined: Boolean,
  ): SettleResponse = when {
    valenceScore >= 7 -> SettleResponse(
      tier = SettleTier.SAVOR,
      notePrompt = "Keep one small detail from right now…",
      offerBreath = false,
    )
    energyOffset <= -2 -> SettleResponse(
      tier = SettleTier.REST,
      message = "Noted. Nothing else needed right now.",
      offerBreath = false,
    )
    energyOffset >= 2 -> SettleResponse(
      tier = SettleTier.BREATHE,
      notePrompt = "What has your attention right now?…",
      offerBreath = true,
    )
    refined && valenceScore in 4..6 -> SettleResponse(
      tier = SettleTier.STEADY,
      notePrompt = "Anything helping things feel steady?…",
      offerBreath = false,
    )
    else -> SettleResponse(
      tier = SettleTier.PLAIN,
      notePrompt = "Add a short note…",
      offerBreath = false,
    )
  }

  fun getEnergyLabel(energyOffset: Int): String = when {
    energyOffset <= -2 -> "Low"
    energyOffset == -1 -> "Slightly low"
    energyOffset == 0 -> "Even"
    energyOffset == 1 -> "Slightly energized"
    else -> "Energized"
  }

  fun getValenceOffsetLabel(valenceOffset: Int): String = when {
    valenceOffset <= -3 -> "Much lower"
    valenceOffset == -2 -> "Lower"
    valenceOffset == -1 -> "Slightly lower"
    valenceOffset == 0 -> "Centered"
    valenceOffset == 1 -> "Slightly brighter"
    valenceOffset == 2 -> "Brighter"
    else -> "Much brighter"
  }

  fun getEnergyOffsetLabel(energyOffset: Int): String = when {
    energyOffset <= -3 -> "Very low"
    energyOffset == -2 -> "Low"
    energyOffset == -1 -> "Slightly low"
    energyOffset == 0 -> "Even"
    energyOffset == 1 -> "Slightly energized"
    energyOffset == 2 -> "Energized"
    else -> "Very energized"
  }

  fun formatKeyboardRefinementAnnouncement(
    headerTitle: String,
    headerSubtitle: String,
    valenceOffset: Int,
    energyOffset: Int,
    beyondRim: Boolean,
  ): String {
    if (beyondRim) {
      return "$headerTitle. $headerSubtitle"
    }
    return "$headerTitle. Mood: ${getValenceOffsetLabel(valenceOffset)}. Energy: ${getEnergyOffsetLabel(energyOffset)}. $headerSubtitle"
  }

  fun parseHexToArgb(hex: String, alpha: Float = 1f): Int {
    val clean = hex.removePrefix("#")
    val r = clean.substring(0, 2).toIntOrNull(16) ?: 20
    val g = clean.substring(2, 4).toIntOrNull(16) ?: 40
    val b = clean.substring(4, 6).toIntOrNull(16) ?: 60
    val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
    return (a shl 24) or (r shl 16) or (g shl 8) or b
  }

  private fun hexToRgb(hex: String): Rgb {
    val clean = hex.removePrefix("#")
    return Rgb(
      r = (clean.substring(0, 2).toIntOrNull(16) ?: 20).toFloat(),
      g = (clean.substring(2, 4).toIntOrNull(16) ?: 40).toFloat(),
      b = (clean.substring(4, 6).toIntOrNull(16) ?: 60).toFloat(),
    )
  }

  private fun rgbToHex(rgb: Rgb): String {
    fun ch(n: Float): String = n.roundToInt().coerceIn(0, 255).toString(16).padStart(2, '0')
    return "#${ch(rgb.r)}${ch(rgb.g)}${ch(rgb.b)}"
  }

  private fun mixColor(a: String, b: String, t: Float): String {
    val k = t.coerceIn(0f, 1f)
    val ca = hexToRgb(a)
    val cb = hexToRgb(b)
    return rgbToHex(
      Rgb(
        r = ca.r + (cb.r - ca.r) * k,
        g = ca.g + (cb.g - ca.g) * k,
        b = ca.b + (cb.b - ca.b) * k,
      )
    )
  }
}
