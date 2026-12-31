package run.cloud.moodflow.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

const val WHISPER_MAX_CHARS = 140
const val NUANCE_MAX_CHARS = 100
const val DESCRIPTOR_MAX_CHARS = 40
const val IMPORT_MAX_BYTES = 10L * 1024L * 1024L

data class ParsedImport(
  val ok: Boolean,
  val entries: List<ObservationEntry>,
  val invalidCount: Int = 0,
  val error: String? = null,
)

data class ImportResult(
  val added: Int,
  val skippedDuplicates: Int,
  val skippedInvalid: Int = 0,
  val error: String? = null,
)

data class MergePlan(
  val toAdd: List<ObservationEntry>,
  val skippedDuplicates: Int,
)

data class TideSummary(
  val headline: String,
  val dominantWeather: String,
  val count: Int,
)

enum class ExportFormat {
  JSON,
  CSV,
}

data class ExportArtifact(
  val filename: String,
  val mimeType: String,
  val payload: String,
)

@Serializable
private data class JsonExportBundle(
  val app: String = "Pond Weather",
  @SerialName("schema_version") val schemaVersion: Int = 2,
  @SerialName("exported_at") val exportedAt: String,
  val entries: List<ObservationEntry>,
)

/**
 * Pure reflection, non-evaluative summary, portable export, and sample week utilities.
 * Parity port of app/src/lib/memory.ts.
 */
object TideMemory {

  private val prettyJson = Json {
    prettyPrint = true
    encodeDefaults = true
    explicitNulls = false
  }

  fun filterWindow(
    allEntries: List<ObservationEntry>,
    windowDays: Int?,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): List<ObservationEntry> {
    if (windowDays == null || windowDays <= 0) return allEntries
    val cutoff = nowEpochMs - windowDays.toLong() * 24L * 60L * 60L * 1000L
    return allEntries.filter { parseEpochMs(it.timestamp) >= cutoff }
  }

  fun parseEpochMs(isoTimestamp: String): Long =
    runCatching { Instant.parse(isoTimestamp).toEpochMilli() }.getOrDefault(0L)

  fun summarizeTide(
    entries: List<ObservationEntry>,
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): TideSummary {
    if (entries.isEmpty()) {
      return TideSummary(
        headline = "No entries in this window yet.",
        dominantWeather = "Unlogged",
        count = 0,
      )
    }

    if (entries.size == 1) {
      val only = entries.first()
      return TideSummary(
        headline = "One moment logged—${only.descriptor.lowercase(Locale.getDefault())} on ${dayPart(only.timestamp, zoneId)}.",
        dominantWeather = only.descriptor,
        count = 1,
      )
    }

    var lowValence = 0
    var fineValence = 0
    var brightValence = 0
    var lowEnergy = 0
    var calmEnergy = 0
    var stirredEnergy = 0
    val descriptorCounts = linkedMapOf<String, Int>()

    for (entry in entries) {
      when {
        entry.valenceScore <= 3 -> lowValence++
        entry.valenceScore <= 7 -> fineValence++
        else -> brightValence++
      }
      when {
        entry.energyOffset <= -2 -> lowEnergy++
        entry.energyOffset >= 2 -> stirredEnergy++
        else -> calmEnergy++
      }
      descriptorCounts[entry.descriptor] = (descriptorCounts[entry.descriptor] ?: 0) + 1
    }

    var dominantWeather = entries.last().descriptor
    var maxCount = 0
    for ((desc, count) in descriptorCounts) {
      if (count > maxCount) {
        maxCount = count
        dominantWeather = desc
      }
    }

    val total = entries.size.toDouble()
    val basePhrase = when {
      fineValence >= total * 0.5 -> when {
        calmEnergy >= total * 0.5 -> "Mostly calm and fine"
        stirredEnergy > lowEnergy -> "Mostly steady, with higher-energy stretches"
        else -> "Mostly steady and low-key"
      }
      brightValence >= total * 0.5 ->
        if (stirredEnergy >= total * 0.4) "Mostly bright and energized" else "Mostly clear and warm"
      lowValence >= total * 0.5 ->
        if (lowEnergy >= total * 0.4) "Mostly heavy and low-energy" else "Mostly heavier moods"
      else -> "Varied moods across this stretch"
    }

    val reversed = entries.asReversed()
    val squall = reversed.firstOrNull { it.valenceScore <= 2 && it.energyOffset >= 2 }
    val brightSpell = reversed.firstOrNull { it.valenceScore >= 9 }
    val heavySpell = reversed.firstOrNull { it.valenceScore <= 2 }
    val latest = entries.last()

    val detail = when {
      squall != null && lowValence < total * 0.5 ->
        ", with a tense stretch ${dayPart(squall.timestamp, zoneId)}"
      heavySpell != null &&
        latest.valenceScore >= 5 &&
        heavySpell.id != latest.id &&
        lowValence < total * 0.5 ->
        ", returning to ${latest.descriptor.lowercase(Locale.getDefault())} after a heavier ${dayPart(heavySpell.timestamp, zoneId)}"
      brightSpell != null && brightValence < total * 0.5 ->
        ", with a bright lift ${dayPart(brightSpell.timestamp, zoneId)}"
      stirredEnergy > 0 && lowEnergy > 0 ->
        ", moving between high-energy moments and quiet stillness"
      else -> ""
    }

    return TideSummary(
      headline = "$basePhrase$detail.",
      dominantWeather = dominantWeather,
      count = entries.size,
    )
  }

  fun exportMemory(
    entries: List<ObservationEntry>,
    format: ExportFormat,
    exportedAt: Instant = Instant.now(),
  ): ExportArtifact {
    val isoNow = exportedAt.toString()
    val dateStamp = DateTimeFormatter.ISO_LOCAL_DATE
      .withZone(ZoneId.of("UTC"))
      .format(exportedAt)

    return when (format) {
      ExportFormat.JSON -> {
        val payload = prettyJson.encodeToString(
          JsonExportBundle(exportedAt = isoNow, entries = entries)
        )
        ExportArtifact(
          filename = "pond-weather-entries-$dateStamp.json",
          mimeType = "application/json",
          payload = payload,
        )
      }
      ExportFormat.CSV -> {
        val header = listOf(
          "id",
          "timestamp",
          "base_mood",
          "valence_offset",
          "valence_score",
          "energy_offset",
          "descriptor",
          "note",
        ).joinToString(",")
        val rows = entries.map { e ->
          listOf(
            e.id,
            e.timestamp,
            e.baseMood,
            e.valenceOffset.toString(),
            e.valenceScore.toString(),
            e.energyOffset.toString(),
            e.descriptor,
            e.whisper.orEmpty(),
          ).joinToString(",") { csvEscape(it) }
        }
        ExportArtifact(
          filename = "pond-weather-entries-$dateStamp.csv",
          mimeType = "text/csv",
          payload = (listOf(header) + rows).joinToString("\n"),
        )
      }
    }
  }

  fun buildSampleWeek(nowEpochMs: Long = System.currentTimeMillis()): List<ObservationEntry> {
    val hour = 3_600_000L
    val day = 24L * hour

    data class Seed(
      val agoMs: Long,
      val base: BaseMood,
      val vo: Int,
      val eo: Int,
      val whisper: String? = null,
    )

    val seeds = listOf(
      Seed(6 * day + 4 * hour, BaseMood.FINE, 0, 0, "Quiet coffee before anyone woke up"),
      Seed(5 * day + 8 * hour, BaseMood.HAPPY, -1, -2, "Long walk by the trees"),
      Seed(4 * day + 2 * hour, BaseMood.FINE, -2, 2, "Back-to-back afternoon calls"),
      Seed(3 * day + 9 * hour, BaseMood.SAD, 1, -2, "Rain all afternoon, low battery"),
      Seed(3 * day + 1 * hour, BaseMood.SAD, 3, 0, "Cooked soup and felt things soften"),
      Seed(2 * day + 6 * hour, BaseMood.FINE, 1, 0),
      Seed(1 * day + 11 * hour, BaseMood.HAPPY, 1, 2, "Good rhythm on a new sketch"),
      Seed(1 * day + 2 * hour, BaseMood.FINE, 0, -1, "Settled evening"),
      Seed(7 * hour, BaseMood.FINE, 2, 0),
    )

    return seeds.map { s ->
      val coord = WeatherEngine.applyWeatherOffset(s.base, s.vo, s.eo)
      val naming = WeatherEngine.nameTheWeather(coord.baseMood, coord.valenceOffset, coord.energyOffset)
      ObservationEntry(
        id = UUID.randomUUID().toString(),
        schemaVersion = 2,
        timestamp = Instant.ofEpochMilli(nowEpochMs - s.agoMs).toString(),
        baseMood = coord.baseMood.wireValue,
        valenceOffset = coord.valenceOffset,
        valenceScore = coord.valenceScore,
        energyOffset = coord.energyOffset,
        descriptor = naming.descriptor.take(DESCRIPTOR_MAX_CHARS),
        nuance = naming.nuance.take(NUANCE_MAX_CHARS).ifEmpty { null },
        whisper = s.whisper?.trim()?.take(WHISPER_MAX_CHARS)?.ifEmpty { null },
      )
    }
  }

  private fun dayPart(iso: String, zoneId: ZoneId): String {
    val zdt = runCatching { Instant.parse(iso).atZone(zoneId) }
      .getOrElse { Instant.now().atZone(zoneId) }
    val weekday = zdt.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
    val part = when {
      zdt.hour < 12 -> "morning"
      zdt.hour < 17 -> "afternoon"
      zdt.hour < 21 -> "evening"
      else -> "night"
    }
    return "$weekday $part"
  }

  private fun csvEscape(value: String): String {
    return if (value.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) {
      "\"${value.replace("\"", "\"\"")}\""
    } else {
      value
    }
  }

  private fun parseStrictIsoTimestamp(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val instant = runCatching { Instant.parse(trimmed) }
      .recoverCatching { OffsetDateTime.parse(trimmed).toInstant() }
      .getOrNull()
      ?: return null
    return instant.toString()
  }

  private fun parseDoubleOrNull(element: JsonElement?): Double? {
    val prim = element as? JsonPrimitive ?: return null
    val content = prim.contentOrNull?.trim() ?: return null
    return content.toDoubleOrNull()?.takeIf { it.isFinite() }
  }

  private fun stringOrNull(element: JsonElement?): String? {
    val prim = element as? JsonPrimitive ?: return null
    return if (prim.isString) prim.contentOrNull else null
  }

  private fun entrySignature(entry: ObservationEntry): String {
    val epochMs = parseEpochMs(entry.timestamp)
    return "$epochMs|${entry.baseMood}|${entry.valenceOffset}|${entry.energyOffset}"
  }

  private fun normalizeImportedFields(
    rawId: String?,
    rawTimestamp: String?,
    rawMood: String?,
    valenceOffset: Double?,
    energyOffset: Double?,
    rawScore: Double?,
    rawDescriptor: String?,
    rawNuance: String?,
    rawWhisper: String?,
  ): ObservationEntry? {
    val timestamp = parseStrictIsoTimestamp(rawTimestamp) ?: return null
    val baseMood = when (rawMood?.trim()?.lowercase(Locale.ROOT)) {
      "sad" -> BaseMood.SAD
      "fine", "neutral" -> BaseMood.FINE
      "happy" -> BaseMood.HAPPY
      else -> return null
    }

    val vOffsetInt: Int
    val eOffsetInt: Int
    if (valenceOffset != null || energyOffset != null) {
      vOffsetInt = (valenceOffset ?: 0.0).toInt()
      eOffsetInt = (energyOffset ?: 0.0).toInt()
    } else if (rawScore != null) {
      vOffsetInt = kotlin.math.round(rawScore - WeatherEngine.calculateBaseScore(baseMood)).toInt()
      eOffsetInt = 0
    } else {
      vOffsetInt = 0
      eOffsetInt = 0
    }

    val coord = WeatherEngine.applyWeatherOffset(baseMood, vOffsetInt, eOffsetInt)
    val naming = WeatherEngine.nameTheWeather(coord.baseMood, coord.valenceOffset, coord.energyOffset)

    val cleanId = rawId?.trim()?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString()
    val cleanDescriptor = (rawDescriptor?.trim()?.takeIf { it.isNotEmpty() } ?: naming.descriptor)
      .take(DESCRIPTOR_MAX_CHARS)
    val cleanNuance = (rawNuance?.trim()?.takeIf { it.isNotEmpty() } ?: naming.nuance)
      .take(NUANCE_MAX_CHARS)
      .ifEmpty { null }
    val cleanWhisper = rawWhisper?.trim()?.take(WHISPER_MAX_CHARS)?.ifEmpty { null }

    return ObservationEntry(
      id = cleanId,
      schemaVersion = 2,
      timestamp = timestamp,
      baseMood = coord.baseMood.wireValue,
      valenceOffset = coord.valenceOffset,
      valenceScore = coord.valenceScore,
      energyOffset = coord.energyOffset,
      descriptor = cleanDescriptor,
      nuance = cleanNuance,
      whisper = cleanWhisper,
    )
  }

  private fun parseCsvRows(input: String): List<List<String>>? {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val field = StringBuilder()
    var inQuotes = false
    var i = 0

    while (i < input.length) {
      val ch = input[i]
      if (inQuotes) {
        if (ch == '"') {
          if (i + 1 < input.length && input[i + 1] == '"') {
            field.append('"')
            i++
          } else {
            inQuotes = false
          }
        } else {
          field.append(ch)
        }
      } else {
        when (ch) {
          '"' -> inQuotes = true
          ',' -> {
            row.add(field.toString())
            field.setLength(0)
          }
          '\r', '\n' -> {
            if (ch == '\r' && i + 1 < input.length && input[i + 1] == '\n') i++
            row.add(field.toString())
            rows.add(row)
            row = mutableListOf()
            field.setLength(0)
          }
          else -> field.append(ch)
        }
      }
      i++
    }

    if (inQuotes) return null

    if (field.isNotEmpty() || row.isNotEmpty()) {
      row.add(field.toString())
      rows.add(row)
    }
    return rows
  }

  fun parseImport(payload: String): ParsedImport {
    val unrecognizedError = "That file doesn't look like a Pond Weather export."
    if (payload.contains('\u0000')) {
      return ParsedImport(ok = false, entries = emptyList(), error = unrecognizedError)
    }
    val cleaned = payload.removePrefix("\uFEFF").trim()
    if (cleaned.isEmpty()) {
      return ParsedImport(ok = false, entries = emptyList(), error = "That file is empty.")
    }

    if (cleaned.startsWith("{") || cleaned.startsWith("[")) {
      val root = runCatching { prettyJson.parseToJsonElement(cleaned) }.getOrNull()
        ?: return ParsedImport(ok = false, entries = emptyList(), error = unrecognizedError)

      val rawItems: JsonArray = when (root) {
        is JsonArray -> root
        is JsonObject -> root["entries"] as? JsonArray
          ?: return ParsedImport(ok = false, entries = emptyList(), error = unrecognizedError)
        else -> return ParsedImport(ok = false, entries = emptyList(), error = unrecognizedError)
      }

      val entries = mutableListOf<ObservationEntry>()
      var invalidCount = 0
      for (item in rawItems) {
        val obj = item as? JsonObject
        if (obj == null) {
          invalidCount++
          continue
        }
        val hasV = obj.containsKey("valence_offset") && obj["valence_offset"] !is kotlinx.serialization.json.JsonNull
        val hasE = obj.containsKey("energy_offset") && obj["energy_offset"] !is kotlinx.serialization.json.JsonNull
        val vVal = if (hasV) parseDoubleOrNull(obj["valence_offset"]) else null
        val eVal = if (hasE) parseDoubleOrNull(obj["energy_offset"]) else null
        if ((hasV && vVal == null) || (hasE && eVal == null)) {
          invalidCount++
          continue
        }
        val hasScore = obj.containsKey("score") && obj["score"] !is kotlinx.serialization.json.JsonNull
        val scoreVal = if (hasScore) parseDoubleOrNull(obj["score"]) else null
        if (hasScore && scoreVal == null) {
          invalidCount++
          continue
        }

        val normalized = normalizeImportedFields(
          rawId = stringOrNull(obj["id"]),
          rawTimestamp = stringOrNull(obj["timestamp"]),
          rawMood = stringOrNull(obj["base_mood"]) ?: stringOrNull(obj["mood"]),
          valenceOffset = if (hasV || hasE) (vVal ?: 0.0) else null,
          energyOffset = if (hasV || hasE) (eVal ?: 0.0) else null,
          rawScore = scoreVal,
          rawDescriptor = stringOrNull(obj["descriptor"]),
          rawNuance = stringOrNull(obj["nuance"]),
          rawWhisper = stringOrNull(obj["whisper"]) ?: stringOrNull(obj["note"]),
        )
        if (normalized != null) entries.add(normalized) else invalidCount++
      }

      if (entries.isEmpty() && invalidCount > 0) {
        return ParsedImport(ok = false, entries = emptyList(), invalidCount = invalidCount, error = unrecognizedError)
      }
      return ParsedImport(ok = true, entries = entries, invalidCount = invalidCount)
    }

    val headerPrefix = cleaned.take(4096).lowercase(Locale.ROOT)
    if (!headerPrefix.contains("timestamp") || !headerPrefix.contains("base_mood")) {
      return ParsedImport(ok = false, entries = emptyList(), error = unrecognizedError)
    }

    val rawRows = parseCsvRows(cleaned)
      ?: return ParsedImport(ok = false, entries = emptyList(), error = unrecognizedError)
    val rows = rawRows.filter { r -> r.any { it.isNotBlank() } }
    if (rows.isEmpty()) {
      return ParsedImport(ok = false, entries = emptyList(), error = "That file is empty.")
    }

    val header = rows.first().map { it.trim().lowercase(Locale.ROOT) }
    val tsIdx = header.indexOf("timestamp")
    val moodIdx = header.indexOf("base_mood")
    if (tsIdx == -1 || moodIdx == -1) {
      return ParsedImport(ok = false, entries = emptyList(), error = unrecognizedError)
    }

    val idIdx = header.indexOf("id")
    val voIdx = header.indexOf("valence_offset")
    val eoIdx = header.indexOf("energy_offset")
    val descIdx = header.indexOf("descriptor")
    val nuanceIdx = header.indexOf("nuance")
    val noteIdx = header.indexOf("note").takeIf { it != -1 } ?: header.indexOf("whisper")

    val entries = mutableListOf<ObservationEntry>()
    var invalidCount = 0
    for (i in 1 until rows.size) {
      val r = rows[i]
      fun cell(col: Int): String? = if (col in r.indices) r[col] else null
      val rawVo = cell(voIdx)?.trim()
      val rawEo = cell(eoIdx)?.trim()
      val vo = if (rawVo.isNullOrEmpty()) 0.0 else rawVo.toDoubleOrNull()?.takeIf { it.isFinite() }
      val eo = if (rawEo.isNullOrEmpty()) 0.0 else rawEo.toDoubleOrNull()?.takeIf { it.isFinite() }
      if (vo == null || eo == null) {
        invalidCount++
        continue
      }
      val normalized = normalizeImportedFields(
        rawId = cell(idIdx),
        rawTimestamp = cell(tsIdx),
        rawMood = cell(moodIdx),
        valenceOffset = vo,
        energyOffset = eo,
        rawScore = null,
        rawDescriptor = cell(descIdx),
        rawNuance = cell(nuanceIdx),
        rawWhisper = cell(noteIdx),
      )
      if (normalized != null) entries.add(normalized) else invalidCount++
    }

    if (entries.isEmpty() && invalidCount > 0) {
      return ParsedImport(ok = false, entries = emptyList(), invalidCount = invalidCount, error = unrecognizedError)
    }
    return ParsedImport(ok = true, entries = entries, invalidCount = invalidCount)
  }

  fun planMerge(
    existing: List<ObservationEntry>,
    incoming: List<ObservationEntry>,
  ): MergePlan {
    val seenIds = existing.mapTo(mutableSetOf()) { it.id }
    val seenSigs = existing.mapTo(mutableSetOf()) { entrySignature(it) }
    val toAdd = mutableListOf<ObservationEntry>()
    var skippedDuplicates = 0

    for (entry in incoming) {
      val sig = entrySignature(entry)
      if (seenIds.contains(entry.id) || seenSigs.contains(sig)) {
        skippedDuplicates++
        continue
      }
      seenIds.add(entry.id)
      seenSigs.add(sig)
      toAdd.add(entry)
    }
    return MergePlan(toAdd = toAdd, skippedDuplicates = skippedDuplicates)
  }

  fun formatImportSummary(result: ImportResult): String {
    if (result.error != null) return result.error
    if (result.added == 0) {
      return when {
        result.skippedDuplicates == 1 -> "That entry was already saved."
        result.skippedDuplicates > 1 -> "All ${result.skippedDuplicates} entries were already saved."
        else -> "No entries found in that file."
      }
    }
    val base = "Imported ${result.added} ${if (result.added == 1) "entry" else "entries"}"
    val notes = mutableListOf<String>()
    if (result.skippedDuplicates > 0) notes.add("${result.skippedDuplicates} already saved")
    if (result.skippedInvalid > 0) notes.add("${result.skippedInvalid} skipped")
    return if (notes.isNotEmpty()) "$base (${notes.joinToString(", ")})." else "$base."
  }
}
