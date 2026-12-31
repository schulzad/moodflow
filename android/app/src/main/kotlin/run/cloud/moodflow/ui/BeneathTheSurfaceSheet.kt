package run.cloud.moodflow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.ExportFormat
import run.cloud.moodflow.domain.ObservationEntry
import run.cloud.moodflow.domain.PondTheme
import run.cloud.moodflow.domain.TideMemory
import run.cloud.moodflow.domain.WHISPER_MAX_CHARS
import run.cloud.moodflow.domain.WeatherEngine
import run.cloud.moodflow.ui.theme.LocalPondTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.hypot

private val WINDOW_OPTIONS: List<Pair<String, Int?>> = listOf(
  "7 days" to 7,
  "14 days" to 14,
  "30 days" to 30,
  "All" to null,
)

private fun formatMoment(iso: String): String {
  val zdt = runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()) }
    .getOrElse { Instant.now().atZone(ZoneId.systemDefault()) }
  val fmt = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a", Locale.getDefault())
  return fmt.format(zdt)
}

private fun formatDayRange(firstIso: String, lastIso: String): List<String> {
  val zone = ZoneId.systemDefault()
  val first = runCatching { Instant.parse(firstIso).atZone(zone) }.getOrNull() ?: return emptyList()
  val last = runCatching { Instant.parse(lastIso).atZone(zone) }.getOrNull() ?: return emptyList()
  val pattern = if (first.year != last.year) "MMM d, yyyy" else "MMM d"
  val fmt = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
  return if (first.toLocalDate() == last.toLocalDate()) {
    listOf(fmt.format(first))
  } else {
    listOf(fmt.format(first), fmt.format(last))
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BeneathTheSurfaceSheet(
  theme: PondTheme,
  entries: List<ObservationEntry>,
  windowDays: Int?,
  seeding: Boolean,
  importing: Boolean,
  importStatus: String?,
  onDismissImportStatus: () -> Unit,
  onWindowChange: (Int?) -> Unit,
  onAttachWhisper: (String, String) -> Unit,
  onDeleteEntry: (String) -> Unit,
  onSeedSample: () -> Unit,
  onImport: () -> Unit,
  onOpenAppearanceAndData: () -> Unit,
  onExport: (ExportFormat) -> Unit,
  onDismiss: () -> Unit,
) {
  val tokens = LocalPondTokens.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val summary = remember(entries) { TideMemory.summarizeTide(entries) }

  var selectedId by remember { mutableStateOf<String?>(null) }
  val effectiveSelectedId = remember(entries, selectedId) {
    when {
      entries.isEmpty() -> null
      selectedId != null && entries.any { it.id == selectedId } -> selectedId
      else -> entries.last().id
    }
  }
  val selectedEntry = remember(entries, effectiveSelectedId) {
    entries.firstOrNull { it.id == effectiveSelectedId }
  }

  var whisperDraft by remember(effectiveSelectedId, selectedEntry?.whisper) {
    mutableStateOf(selectedEntry?.whisper.orEmpty())
  }
  var savedNotice by remember(effectiveSelectedId) { mutableStateOf(false) }

  LaunchedEffect(savedNotice) {
    if (savedNotice) {
      kotlinx.coroutines.delay(1600L)
      savedNotice = false
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = tokens.sheetTop,
    contentColor = tokens.ink,
    scrimColor = tokens.scrim.copy(alpha = 0.55f),
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding(),
    ) {
      // Header
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Mood history",
              style = MaterialTheme.typography.headlineSmall,
              color = tokens.ink,
            )
            Text(
              text = buildString {
                if (entries.isEmpty()) append("No entries logged yet")
                else append("${entries.size} ${if (entries.size == 1) "entry" else "entries"} logged")
                append(" · Saved on this device")
              },
              color = tokens.inkSoft.copy(alpha = 0.76f),
              fontSize = 12.sp,
            )
          }

          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minHeight = 38.dp)
              .clip(CircleShape)
              .background(tokens.tint.copy(alpha = 0.12f))
              .border(1.dp, tokens.tint.copy(alpha = 0.20f), CircleShape)
              .clickable(role = Role.Button, onClick = onDismiss)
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

        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          WINDOW_OPTIONS.forEach { (label, days) ->
            val active = windowDays == days
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .defaultMinSize(minHeight = 36.dp)
                .clip(CircleShape)
                .background(if (active) tokens.tint.copy(alpha = 0.20f) else Color.Transparent)
                .border(
                  width = 1.dp,
                  color = if (active) tokens.tint.copy(alpha = 0.34f) else Color.Transparent,
                  shape = CircleShape,
                )
                .clickable(role = Role.Button) { onWindowChange(days) }
                .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
              Text(
                text = label,
                color = if (active) tokens.inkStrong else tokens.inkSoft.copy(alpha = 0.76f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
              )
            }
          }
        }
      }

      HorizontalDivider(color = tokens.tint.copy(alpha = 0.12f))

      // Scrollable body
      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f, fill = false)
          .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        item {
          Spacer(modifier = Modifier.height(6.dp))
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = summary.headline,
              style = MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp, lineHeight = 26.sp),
              color = tokens.ink,
            )
            if (entries.isNotEmpty()) {
              Text(
                text = "Most common mood: ${summary.dominantWeather}",
                color = tokens.inkSoft.copy(alpha = 0.78f),
                fontSize = 12.sp,
              )
            }
          }
        }

        if (importStatus != null) {
          item {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(tokens.tint.copy(alpha = 0.12f))
                .border(1.dp, tokens.link.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
              Text(
                text = importStatus,
                color = tokens.inkStrong,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
              )
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .defaultMinSize(minHeight = 32.dp)
                  .clip(CircleShape)
                  .clickable(role = Role.Button, onClick = onDismissImportStatus)
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              ) {
                Text(
                  text = "Dismiss",
                  color = tokens.inkSoft.copy(alpha = 0.85f),
                  fontSize = 12.sp,
                )
              }
            }
          }
        }

        if (entries.isEmpty()) {
          item {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(14.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(tokens.tint.copy(alpha = 0.05f))
                .border(1.dp, tokens.tint.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                .padding(horizontal = 20.dp, vertical = 26.dp),
            ) {
              Text(
                text = "Tap ${BaseMood.SAD.label}, ${BaseMood.FINE.label}, or ${BaseMood.HAPPY.label} on the main screen to log a moment—no account needed, and no streaks or grades.",
                color = tokens.inkSoft.copy(alpha = 0.84f),
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
              )
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Box(
                  contentAlignment = Alignment.Center,
                  modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(CircleShape)
                    .background(tokens.tint.copy(alpha = 0.14f))
                    .border(1.dp, tokens.tint.copy(alpha = 0.24f), CircleShape)
                    .clickable(enabled = !seeding && !importing, role = Role.Button, onClick = onSeedSample)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                  Text(
                    text = if (seeding) "Adding sample week…" else "Preview with a sample week",
                    color = tokens.inkStrong,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                  )
                }
                Box(
                  contentAlignment = Alignment.Center,
                  modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(CircleShape)
                    .background(tokens.tint.copy(alpha = 0.08f))
                    .border(1.dp, tokens.tint.copy(alpha = 0.20f), CircleShape)
                    .clickable(enabled = !seeding && !importing, role = Role.Button, onClick = onImport)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                  Text(
                    text = if (importing) "Importing…" else "Import a backup",
                    color = tokens.ink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                  )
                }
              }
            }
          }
        } else {
          // Tide Ribbon visualization
          item {
            val dayLabels = remember(entries) {
              formatDayRange(entries.first().timestamp, entries.last().timestamp)
            }
            Column(
              verticalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(tokens.well.copy(alpha = 0.42f))
                .border(1.dp, tokens.tint.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 14.dp),
            ) {
              if (dayLabels.isNotEmpty()) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                  horizontalArrangement = if (dayLabels.size == 1) Arrangement.Center else Arrangement.SpaceBetween,
                ) {
                  dayLabels.forEach { label ->
                    Text(
                      text = label,
                      color = tokens.inkSoft.copy(alpha = 0.72f),
                      fontSize = 12.sp,
                    )
                  }
                }
              }

              TideRibbonCanvas(
                entries = entries,
                theme = theme,
                selectedId = effectiveSelectedId,
                onSelect = { selectedId = it },
                modifier = Modifier
                  .fillMaxWidth()
                  .height(128.dp),
              )

              Text(
                text = "Color shows mood · height shows energy",
                color = tokens.inkSoft.copy(alpha = 0.72f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }

          // Selected entry detail + inline whisper editor
          if (selectedEntry != null) {
            item(key = "selected_${selectedEntry.id}") {
              val dotColor = Color(
                WeatherEngine.parseHexToArgb(
                  WeatherEngine.derivePondSurface(
                    selectedEntry.valenceScore,
                    selectedEntry.energyOffset,
                    theme,
                  ).shimmerTone
                )
              )
              Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(20.dp))
                  .background(tokens.tint.copy(alpha = 0.06f))
                  .border(1.dp, tokens.tint.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
                  .padding(14.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.Top,
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                  ) {
                    Box(
                      modifier = Modifier
                        .size(13.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                        .border(1.dp, tokens.inkStrong.copy(alpha = 0.30f), CircleShape),
                    )
                    Column {
                      Text(
                        text = selectedEntry.descriptor,
                        style = MaterialTheme.typography.headlineSmall.copy(fontSize = 19.sp),
                        color = tokens.ink,
                      )
                      Text(
                        text = "${formatMoment(selectedEntry.timestamp)} · Energy: ${WeatherEngine.getEnergyLabel(selectedEntry.energyOffset)}",
                        color = tokens.inkSoft.copy(alpha = 0.74f),
                        fontSize = 12.sp,
                      )
                    }
                  }

                  Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                      .defaultMinSize(minHeight = 36.dp)
                      .clip(CircleShape)
                      .clickable(role = Role.Button) { onDeleteEntry(selectedEntry.id) }
                      .padding(horizontal = 12.dp, vertical = 6.dp),
                  ) {
                    Text(
                      text = "Delete",
                      color = tokens.inkSoft.copy(alpha = 0.78f),
                      fontSize = 12.sp,
                    )
                  }
                }

                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                      .weight(1f)
                      .defaultMinSize(minHeight = 40.dp)
                      .clip(RoundedCornerShape(12.dp))
                      .background(tokens.well.copy(alpha = 0.52f))
                      .border(1.dp, tokens.tint.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                      .padding(horizontal = 12.dp, vertical = 8.dp),
                  ) {
                    if (whisperDraft.isEmpty()) {
                      Text(
                        text = "Add a short note about this moment…",
                        color = tokens.inkSoft.copy(alpha = 0.52f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                    BasicTextField(
                      value = whisperDraft,
                      onValueChange = { if (it.length <= WHISPER_MAX_CHARS) whisperDraft = it },
                      singleLine = true,
                      textStyle = TextStyle(color = tokens.ink, fontSize = 13.sp),
                      cursorBrush = SolidColor(tokens.link),
                      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                      keyboardActions = KeyboardActions(
                        onDone = {
                          onAttachWhisper(selectedEntry.id, whisperDraft)
                          savedNotice = true
                        }
                      ),
                      modifier = Modifier.fillMaxWidth(),
                    )
                  }

                  Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                      .defaultMinSize(minHeight = 40.dp)
                      .clip(RoundedCornerShape(12.dp))
                      .background(tokens.tint.copy(alpha = 0.16f))
                      .border(1.dp, tokens.tint.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                      .clickable(role = Role.Button) {
                        onAttachWhisper(selectedEntry.id, whisperDraft)
                        savedNotice = true
                      }
                      .padding(horizontal = 14.dp, vertical = 8.dp),
                  ) {
                    Text(
                      text = if (savedNotice) "Saved" else "Save note",
                      color = tokens.inkStrong,
                      fontSize = 12.sp,
                      fontWeight = FontWeight.Medium,
                    )
                  }
                }
              }
            }
          }

          item {
            Text(
              text = "ENTRIES",
              color = tokens.inkSoft.copy(alpha = 0.70f),
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
              letterSpacing = 1.4.sp,
            )
          }

          items(
            items = entries.asReversed(),
            key = { it.id },
          ) { entry ->
            val surf = WeatherEngine.derivePondSurface(entry.valenceScore, entry.energyOffset, theme)
            val dotColor = Color(WeatherEngine.parseHexToArgb(surf.shimmerTone))
            val active = entry.id == effectiveSelectedId
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (active) tokens.tint.copy(alpha = 0.11f) else Color.Transparent)
                .clickable(role = Role.Button) { selectedId = entry.id }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
              ) {
                Box(
                  modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dotColor),
                )
                Column(modifier = Modifier.weight(1f)) {
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                      text = entry.descriptor,
                      color = tokens.ink,
                      fontSize = 14.sp,
                      fontWeight = FontWeight.Medium,
                    )
                    Text(
                      text = "Energy: ${WeatherEngine.getEnergyLabel(entry.energyOffset)}",
                      color = tokens.inkSoft.copy(alpha = 0.72f),
                      fontSize = 12.sp,
                    )
                  }
                  if (!entry.whisper.isNullOrBlank()) {
                    Text(
                      text = "“${entry.whisper}”",
                      color = tokens.inkSoft.copy(alpha = 0.82f),
                      fontSize = 12.sp,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
              }

              Text(
                text = formatMoment(entry.timestamp),
                color = tokens.inkSoft.copy(alpha = 0.70f),
                fontSize = 12.sp,
              )
            }
          }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
      }

      HorizontalDivider(color = tokens.tint.copy(alpha = 0.12f))

      // Footer
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .defaultMinSize(minHeight = 38.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onOpenAppearanceAndData)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
          Text(
            text = "Appearance & Data",
            color = tokens.inkSoft.copy(alpha = 0.82f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
          )
        }

        if (entries.isNotEmpty()) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .defaultMinSize(minHeight = 38.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) { onExport(ExportFormat.JSON) }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
              Text(
                text = "Export JSON",
                color = tokens.link,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
              )
            }
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .defaultMinSize(minHeight = 38.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) { onExport(ExportFormat.CSV) }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
              Text(
                text = "Export CSV",
                color = tokens.link,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
              )
            }
          }
        }
      }
    }
  }
}

private data class TidePoint(
  val entry: ObservationEntry,
  val x: Float,
  val y: Float,
  val shimmer: Color,
  val sky: Color,
)

@Composable
private fun TideRibbonCanvas(
  entries: List<ObservationEntry>,
  theme: PondTheme,
  selectedId: String?,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val tokens = LocalPondTokens.current
  var computedPoints by remember { mutableStateOf<List<TidePoint>>(emptyList()) }

  Canvas(
    modifier = modifier.pointerInput(entries, theme) {
      detectTapGestures { tap ->
        val nearest = computedPoints.minByOrNull { pt -> hypot(pt.x - tap.x, pt.y - tap.y) }
        if (nearest != null && hypot(nearest.x - tap.x, nearest.y - tap.y) <= 36.dp.toPx()) {
          onSelect(nearest.entry.id)
        }
      }
    }
  ) {
    if (entries.isEmpty()) return@Canvas
    val w = size.width
    val h = size.height
    val padX = 18.dp.toPx()
    val midY = h * 0.52f
    val spanX = (w - padX * 2f).coerceAtLeast(1f)
    val energyStepY = (h * 0.11f).coerceAtMost(14.dp.toPx())

    val times = entries.map { TideMemory.parseEpochMs(it.timestamp) }
    val minT = times.first()
    val maxT = times.last()
    val rangeT = maxT - minT

    val pts = entries.mapIndexed { idx, entry ->
      val x = when {
        entries.size == 1 -> w / 2f
        rangeT < 60_000L -> padX + (idx.toFloat() / (entries.size - 1)) * spanX
        else -> {
          val timeRatio = (times[idx] - minT).toFloat() / rangeT.toFloat()
          val idxRatio = idx.toFloat() / (entries.size - 1)
          padX + (timeRatio * 0.72f + idxRatio * 0.28f) * spanX
        }
      }
      val y = midY - entry.energyOffset * energyStepY
      val surface = WeatherEngine.derivePondSurface(entry.valenceScore, entry.energyOffset, theme)
      TidePoint(
        entry = entry,
        x = x,
        y = y,
        shimmer = Color(WeatherEngine.parseHexToArgb(surface.shimmerTone)),
        sky = Color(WeatherEngine.parseHexToArgb(surface.skyTone)),
      )
    }
    computedPoints = pts

    // Calm center horizon reference line
    drawLine(
      color = tokens.tint.copy(alpha = 0.18f),
      start = Offset(padX * 0.5f, midY),
      end = Offset(w - padX * 0.5f, midY),
      strokeWidth = 1.dp.toPx(),
      pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 12f)),
    )

    // Smooth cubic Bezier tide path + tinted fill
    val strokePath = Path()
    val areaPath = Path()
    val bottomY = h - 6.dp.toPx()

    if (pts.size == 1) {
      val p = pts.first()
      strokePath.moveTo(padX * 0.6f, p.y)
      strokePath.lineTo(w - padX * 0.6f, p.y)
      areaPath.addPath(strokePath)
      areaPath.lineTo(w - padX * 0.6f, bottomY)
      areaPath.lineTo(padX * 0.6f, bottomY)
      areaPath.close()
    } else {
      strokePath.moveTo(pts.first().x, pts.first().y)
      for (i in 0 until pts.size - 1) {
        val p0 = pts[i]
        val p1 = pts[i + 1]
        val cx = (p0.x + p1.x) / 2f
        strokePath.cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
      }
      areaPath.addPath(strokePath)
      areaPath.lineTo(pts.last().x, bottomY)
      areaPath.lineTo(pts.first().x, bottomY)
      areaPath.close()
    }

    drawPath(
      path = areaPath,
      brush = Brush.verticalGradient(
        0f to tokens.tideFill.copy(alpha = 0.24f),
        1f to tokens.tideFill.copy(alpha = 0f),
        startY = 0f,
        endY = bottomY,
      ),
    )

    val strokeBrush = if (pts.size >= 2) {
      Brush.horizontalGradient(colors = pts.map { it.shimmer })
    } else {
      SolidColor(pts.first().shimmer)
    }
    drawPath(
      path = strokePath,
      brush = strokeBrush,
      style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
    )

    // Observation dots
    pts.forEach { pt ->
      val isSelected = pt.entry.id == selectedId
      val hasWhisper = !pt.entry.whisper.isNullOrBlank()
      val center = Offset(pt.x, pt.y)

      if (isSelected) {
        drawCircle(
          color = pt.shimmer.copy(alpha = 0.55f),
          radius = 12.dp.toPx(),
          center = center,
          style = Stroke(width = 1.4.dp.toPx()),
        )
      }
      if (hasWhisper) {
        drawCircle(
          color = pt.sky.copy(alpha = 0.34f),
          radius = 8.5.dp.toPx(),
          center = center,
        )
      }
      drawCircle(
        color = pt.shimmer,
        radius = if (isSelected) 5.5.dp.toPx() else 4.4.dp.toPx(),
        center = center,
      )
      drawCircle(
        color = tokens.page,
        radius = if (isSelected) 5.5.dp.toPx() else 4.4.dp.toPx(),
        center = center,
        style = Stroke(width = 1.5.dp.toPx()),
      )
    }
  }
}
