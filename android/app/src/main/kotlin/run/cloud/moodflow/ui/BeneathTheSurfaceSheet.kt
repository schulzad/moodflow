package run.cloud.moodflow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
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
import run.cloud.moodflow.domain.TideGap
import run.cloud.moodflow.domain.TideMemory
import run.cloud.moodflow.domain.TideTimeline
import run.cloud.moodflow.domain.TideTimelinePlanner
import run.cloud.moodflow.domain.TimelineSample
import run.cloud.moodflow.domain.WHISPER_MAX_CHARS
import run.cloud.moodflow.domain.WeatherEngine
import run.cloud.moodflow.ui.theme.LocalPondTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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
  onStartReplay: (String?) -> Unit,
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
  val timeline = remember(entries) { TideTimelinePlanner.build(entries) }

  var selectedId by remember { mutableStateOf<String?>(null) }
  var selectedGap by remember { mutableStateOf<TideGap?>(null) }
  val effectiveSelectedId = remember(entries, selectedId) {
    when {
      entries.isEmpty() -> null
      selectedId != null && entries.any { it.id == selectedId } -> selectedId
      else -> entries.last().id
    }
  }
  val activeGap = remember(selectedGap, timeline.gaps) {
    val g = selectedGap ?: return@remember null
    timeline.gaps.firstOrNull { it.startIso == g.startIso && it.endIso == g.endIso }
  }
  val selectedEntry = remember(entries, effectiveSelectedId, activeGap) {
    if (activeGap != null) null else entries.firstOrNull { it.id == effectiveSelectedId }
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
                .clickable(role = Role.Button) {
                  selectedGap = null
                  onWindowChange(days)
                }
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
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                text = summary.headline,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp, lineHeight = 26.sp),
                color = tokens.ink,
              )
              if (entries.size > 1 && summary.commonWords.isNotEmpty()) {
                Text(
                  text = "Most common weather: ${summary.dominantWeather}",
                  color = tokens.inkSoft.copy(alpha = 0.78f),
                  fontSize = 12.sp,
                )
              }
            }

            val quoteText = summary.brighterNote
            val quoteEntryId = summary.brighterNoteEntryId
            if (!quoteText.isNullOrBlank() && !quoteEntryId.isNullOrBlank()) {
              Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(16.dp))
                  .background(tokens.tint.copy(alpha = 0.045f))
                  .border(1.dp, tokens.tint.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                  .clickable(role = Role.Button) {
                    selectedGap = null
                    selectedId = quoteEntryId
                  }
                  .padding(horizontal = 14.dp, vertical = 11.dp),
              ) {
                Text(
                  text = summary.brighterNoteLabel ?: "A bright moment, in your words",
                  color = tokens.inkSoft.copy(alpha = 0.72f),
                  fontSize = 11.sp,
                )
                Text(
                  text = "“$quoteText”",
                  color = tokens.ink.copy(alpha = 0.90f),
                  fontSize = 13.sp,
                  lineHeight = 19.sp,
                  fontStyle = FontStyle.Italic,
                )
              }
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
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                if (dayLabels.isNotEmpty()) {
                  Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = if (dayLabels.size == 1) Arrangement.Start else Arrangement.SpaceBetween,
                  ) {
                    dayLabels.forEach { label ->
                      Text(
                        text = label,
                        color = tokens.inkSoft.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                      )
                    }
                  }
                } else {
                  Spacer(modifier = Modifier.weight(1f))
                }

                if (entries.size >= 2) {
                  Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                      .defaultMinSize(minHeight = 36.dp)
                      .clip(CircleShape)
                      .background(tokens.tint.copy(alpha = 0.15f))
                      .border(1.dp, tokens.tint.copy(alpha = 0.26f), CircleShape)
                      .clickable(role = Role.Button) {
                        onStartReplay(effectiveSelectedId)
                      }
                      .padding(horizontal = 12.dp, vertical = 6.dp),
                  ) {
                    Text(
                      text = "Replay on pond",
                      color = tokens.inkStrong,
                      fontSize = 12.sp,
                      fontWeight = FontWeight.Medium,
                    )
                  }
                }
              }

              TideRibbonCanvas(
                timeline = timeline,
                theme = theme,
                selectedId = if (activeGap == null) effectiveSelectedId else null,
                selectedGap = activeGap,
                onSample = { sample ->
                  when (sample) {
                    is TimelineSample.Observed -> {
                      selectedGap = null
                      selectedId = sample.point.entry.id
                    }
                    is TimelineSample.Unobserved -> {
                      selectedGap = sample.gap
                    }
                  }
                },
                modifier = Modifier
                  .fillMaxWidth()
                  .height(128.dp),
              )

              Text(
                text = if (timeline.gaps.isNotEmpty()) {
                  "Color shows mood · height shows energy · breaks mark unobserved time"
                } else {
                  "Color shows mood · height shows energy"
                },
                color = tokens.inkSoft.copy(alpha = 0.72f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }

          // Selected Unobserved Gap OR Selected Entry detail + inline whisper editor
          if (activeGap != null) {
            item(key = "gap_${activeGap.index}_${activeGap.startIso}") {
              val gapRange = TideTimelinePlanner.formatGapRange(activeGap.startIso, activeGap.endIso)
              Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(20.dp))
                  .background(tokens.tint.copy(alpha = 0.045f))
                  .border(1.dp, tokens.tint.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                  .padding(14.dp)
                  .semantics { liveRegion = LiveRegionMode.Polite },
              ) {
                Text(
                  text = "Unobserved · Unknown weather",
                  style = MaterialTheme.typography.headlineSmall.copy(fontSize = 18.sp),
                  fontStyle = FontStyle.Italic,
                  color = tokens.inkSoft.copy(alpha = 0.90f),
                )
                Text(
                  text = buildString {
                    if (gapRange.isNotEmpty()) append("$gapRange — ")
                    append("no entries recorded during this stretch. MoodFlow leaves unobserved time open rather than assuming or averaging across it.")
                  },
                  color = tokens.inkSoft.copy(alpha = 0.76f),
                  fontSize = 12.sp,
                  lineHeight = 18.sp,
                )
              }
            }
          } else if (selectedEntry != null) {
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
            val active = activeGap == null && entry.id == effectiveSelectedId
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (active) tokens.tint.copy(alpha = 0.11f) else Color.Transparent)
                .clickable(role = Role.Button) {
                  selectedGap = null
                  selectedId = entry.id
                }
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

@Composable
private fun TideRibbonCanvas(
  timeline: TideTimeline,
  theme: PondTheme,
  selectedId: String?,
  selectedGap: TideGap?,
  onSample: (TimelineSample) -> Unit,
  modifier: Modifier = Modifier,
) {
  val tokens = LocalPondTokens.current
  val currentOnSample by rememberUpdatedState(onSample)

  Canvas(
    modifier = modifier
      .pointerInput(timeline) {
        detectTapGestures { tap ->
          val padX = 18.dp.toPx()
          val spanX = (size.width - padX * 2f).coerceAtLeast(1f)
          val normX = ((tap.x - padX) / spanX).coerceIn(0f, 1f)
          TideTimelinePlanner.sampleAt(timeline, normX)?.let(currentOnSample)
        }
      }
      .pointerInput(timeline) {
        detectHorizontalDragGestures { change, _ ->
          change.consume()
          val padX = 18.dp.toPx()
          val spanX = (size.width - padX * 2f).coerceAtLeast(1f)
          val normX = ((change.position.x - padX) / spanX).coerceIn(0f, 1f)
          TideTimelinePlanner.sampleAt(timeline, normX)?.let(currentOnSample)
        }
      },
  ) {
    if (timeline.points.isEmpty()) return@Canvas
    val w = size.width
    val h = size.height
    val padX = 18.dp.toPx()
    val midY = h * 0.52f
    val bottomY = h - 6.dp.toPx()
    val spanX = (w - padX * 2f).coerceAtLeast(1f)
    val energyStepY = (h * 0.11f).coerceAtMost(14.dp.toPx())

    fun toX(normX: Float): Float = padX + normX * spanX
    fun toY(energyOffset: Int): Float = midY - energyOffset * energyStepY

    // Calm center horizon reference line
    drawLine(
      color = tokens.tint.copy(alpha = 0.18f),
      start = Offset(padX * 0.5f, midY),
      end = Offset(w - padX * 0.5f, midY),
      strokeWidth = 1.dp.toPx(),
      pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 12f)),
    )

    // Quiet visual break across unobserved periods (> 18h)
    timeline.gaps.forEach { gap ->
      val x1 = toX(gap.startNormX)
      val x2 = toX(gap.endNormX)
      val isGapSelected = selectedGap != null &&
        selectedGap.startIso == gap.startIso &&
        selectedGap.endIso == gap.endIso
      drawRoundRect(
        color = tokens.tint.copy(alpha = if (isGapSelected) 0.12f else 0.04f),
        topLeft = Offset(x1, 10.dp.toPx()),
        size = Size((x2 - x1).coerceAtLeast(0f), (bottomY - 10.dp.toPx()).coerceAtLeast(0f)),
        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
      )
      if (x2 - x1 > 12.dp.toPx()) {
        drawLine(
          color = tokens.inkSoft.copy(alpha = if (isGapSelected) 0.52f else 0.24f),
          start = Offset(x1 + 5.dp.toPx(), midY),
          end = Offset(x2 - 5.dp.toPx(), midY),
          strokeWidth = 1.2.dp.toPx(),
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 10f)),
        )
      }
    }

    // Discrete observed segments (never bridging across unobserved gaps)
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
          0f to tokens.tideFill.copy(alpha = 0.24f),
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

    // Observation dots
    timeline.points.forEach { pt ->
      val surface = WeatherEngine.derivePondSurface(pt.entry.valenceScore, pt.entry.energyOffset, theme)
      val shimmer = Color(WeatherEngine.parseHexToArgb(surface.shimmerTone))
      val sky = Color(WeatherEngine.parseHexToArgb(surface.skyTone))
      val isSelected = selectedGap == null && pt.entry.id == selectedId
      val hasWhisper = !pt.entry.whisper.isNullOrBlank()
      val center = Offset(toX(pt.normX), toY(pt.entry.energyOffset))

      if (isSelected) {
        drawCircle(
          color = shimmer.copy(alpha = 0.55f),
          radius = 12.dp.toPx(),
          center = center,
          style = Stroke(width = 1.4.dp.toPx()),
        )
      }
      if (hasWhisper) {
        drawCircle(
          color = sky.copy(alpha = 0.34f),
          radius = 8.5.dp.toPx(),
          center = center,
        )
      }
      drawCircle(
        color = shimmer,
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
