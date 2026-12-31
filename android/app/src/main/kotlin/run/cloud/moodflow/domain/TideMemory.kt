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
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sign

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
  val commonWords: List<String> = emptyList(),
  val brighterNote: String? = null,
  val brighterNoteEntryId: String? = null,
  val brighterNoteLabel: String? = null,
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
  val app: String = "MoodFlow",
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

  private fun parseInstantOrNull(iso: String): Instant? =
    runCatching { Instant.parse(iso) }
      .recoverCatching { OffsetDateTime.parse(iso).toInstant() }
      .getOrNull()

  private fun formatWordList(words: List<String>): String = when (words.size) {
    0 -> "Varied"
    1 -> words[0]
    2 -> "${words[0]} and ${words[1]}"
    else -> words.dropLast(1).joinToString(", ") + ", and " + words.last()
  }

  private fun pickBrighterNote(
    entries: List<Pair<ObservationEntry, Instant>>,
    allBrighter: Boolean,
  ): Triple<String?, String?, String?> {
    var bestEntry: ObservationEntry? = null
    var bestInstant: Instant? = null
    for ((entry, instant) in entries) {
      val note = entry.whisper?.trim().orEmpty()
      if (note.isEmpty() || entry.valenceScore <= 5) continue
      val prev = bestEntry
      val prevInst = bestInstant
      if (
        prev == null ||
        entry.valenceScore > prev.valenceScore ||
        (entry.valenceScore == prev.valenceScore && (prevInst == null || !instant.isBefore(prevInst)))
      ) {
        bestEntry = entry
        bestInstant = instant
      }
    }
    val chosen = bestEntry ?: return Triple(null, null, null)
    val note = chosen.whisper?.trim()?.takeIf { it.isNotEmpty() } ?: return Triple(null, null, null)
    val label = if (allBrighter) "From your notes" else "A bright moment, in your words"
    return Triple(note, chosen.id, label)
  }

  fun summarizeTide(
    entries: List<ObservationEntry>,
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): TideSummary {
    val valid = entries
      .mapNotNull { entry -> parseInstantOrNull(entry.timestamp)?.let { entry to it } }
      .sortedBy { it.second }

    if (valid.isEmpty()) {
      return TideSummary(
        headline = "No entries in this window yet.",
        dominantWeather = "Unlogged",
        commonWords = emptyList(),
        count = 0,
      )
    }

    if (valid.size == 1) {
      val (only, _) = valid.first()
      val (note, noteId, noteLabel) = pickBrighterNote(valid, only.valenceScore > 5)
      return TideSummary(
        headline = "One moment logged—${only.descriptor.lowercase(Locale.getDefault())} on ${dayPart(only.timestamp, zoneId)}.",
        dominantWeather = only.descriptor,
        commonWords = listOf(only.descriptor),
        brighterNote = note,
        brighterNoteEntryId = noteId,
        brighterNoteLabel = noteLabel,
        count = 1,
      )
    }

    var lower = 0
    var middle = 0
    var brighter = 0
    val descriptorCounts = linkedMapOf<String, Int>()

    for ((entry, _) in valid) {
      when {
        entry.valenceScore < 5 -> lower++
        entry.valenceScore == 5 -> middle++
        else -> brighter++
      }
      descriptorCounts[entry.descriptor] = (descriptorCounts[entry.descriptor] ?: 0) + 1
    }

    val n = valid.size
    val maxCount = descriptorCounts.values.maxOrNull() ?: 0
    val topWords = descriptorCounts.entries
      .filter { it.value == maxCount }
      .map { it.key }

    val commonWords = if (maxCount >= 2 && topWords.size <= 3) topWords else emptyList()
    val dominantWeather = if (commonWords.isNotEmpty()) formatWordList(commonWords) else "Varied"

    val opening = when {
      lower > n / 2.0 -> when {
        lower == n -> "Every moment in this stretch leaned toward cloudier weather."
        brighter > 0 -> "Mostly cloudier weather, with some brighter moments."
        else -> "Mostly cloudier weather."
      }
      brighter > n / 2.0 -> when {
        brighter == n -> "Every moment in this stretch leaned toward brighter weather."
        lower > 0 -> "Mostly brighter weather, with some cloudier moments."
        else -> "Mostly brighter weather."
      }
      middle > n / 2.0 -> when {
        lower > 0 && brighter > 0 -> "Mostly in the middle, with some moments on either side."
        lower > 0 -> "Mostly in the middle, with some cloudier moments."
        brighter > 0 -> "Mostly in the middle, with some brighter moments."
        else -> "Every moment in this stretch was in the middle."
      }
      lower > 0 && brighter > 0 -> if (middle > 0) {
        "A mix of cloudier and brighter moments, along with some in the middle."
      } else {
        "A mix of cloudier and brighter moments."
      }
      else -> "A mix of ${if (lower > 0) "cloudier" else "brighter"} moments and moments in the middle."
    }

    // Conservative daytime (06:00..16:59) vs evening (17:00..23:59) rhythm check
    val daytime = mutableListOf<Pair<ObservationEntry, LocalDate>>()
    val evening = mutableListOf<Pair<ObservationEntry, LocalDate>>()

    for ((entry, instant) in valid) {
      val zdt = instant.atZone(zoneId)
      val hour = zdt.hour
      val day = zdt.toLocalDate()
      when {
        hour in 6..16 -> daytime += entry to day
        hour >= 17 -> evening += entry to day
      }
    }

    val daytimeDays = daytime.map { it.second }.toSet()
    val eveningDays = evening.map { it.second }.toSet()
    var timing = ""

    if (daytime.size >= 4 && evening.size >= 4 && daytimeDays.size >= 3 && eveningDays.size >= 3) {
      val dayAvg = daytime.map { it.first.valenceScore }.average()
      val eveAvg = evening.map { it.first.valenceScore }.average()
      val diff = eveAvg - dayAvg
      if (abs(diff) >= 2.0) {
        val dir = sign(diff)
        var comparable = 0
        var consistent = 0
        for (day in daytimeDays) {
          if (day !in eveningDays) continue
          val dayVals = daytime.filter { it.second == day }.map { it.first.valenceScore }
          val eveVals = evening.filter { it.second == day }.map { it.first.valenceScore }
          if (dayVals.isNotEmpty() && eveVals.isNotEmpty()) {
            comparable++
            if ((eveVals.average() - dayVals.average()) * dir > 0.0) {
              consistent++
            }
          }
        }
        if (comparable >= 3 && consistent.toDouble() / comparable.toDouble() >= 0.7) {
          timing = if (diff < 0.0) {
            " Evening moments tended to be lower than earlier ones."
          } else {
            " Evening moments tended to be brighter than earlier ones."
          }
        }
      }
    }

    val (note, noteId, noteLabel) = pickBrighterNote(valid, brighter == n)
    return TideSummary(
      headline = opening + timing,
      dominantWeather = dominantWeather,
      commonWords = commonWords,
      brighterNote = note,
      brighterNoteEntryId = noteId,
      brighterNoteLabel = noteLabel,
      count = n,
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
          filename = "moodflow-entries-$dateStamp.json",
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
          filename = "moodflow-entries-$dateStamp.csv",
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
    val unrecognizedError = "That file doesn't look like a MoodFlow export."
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
