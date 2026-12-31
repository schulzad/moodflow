package run.cloud.moodflow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import run.cloud.moodflow.domain.BaseMood
import run.cloud.moodflow.domain.WeatherEngine
import run.cloud.moodflow.ui.theme.LocalPondTokens

/**
 * Accessible non-drag refinement sheet reachable from Switch Access / TalkBack custom actions
 * (or keyboard) so users can step mood (-3..+3) and energy (-3..+3) without dragging.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdjustMoodSheet(
  baseMood: BaseMood,
  onSave: (valenceOffset: Int, energyOffset: Int) -> Unit,
  onDismiss: () -> Unit,
) {
  val tokens = LocalPondTokens.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var valenceOffset by remember(baseMood) { mutableIntStateOf(0) }
  var energyOffset by remember(baseMood) { mutableIntStateOf(0) }

  val naming = WeatherEngine.nameTheWeather(baseMood, valenceOffset, energyOffset)
  val energyLabel = WeatherEngine.getEnergyLabel(energyOffset)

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
        .navigationBarsPadding()
        .padding(horizontal = 20.dp)
        .padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
      ) {
        Text(
          text = naming.descriptor,
          style = MaterialTheme.typography.headlineMedium,
          color = tokens.inkStrong,
        )
        Text(
          text = "Starting from ${baseMood.label} · Energy: $energyLabel",
          color = tokens.inkSoft.copy(alpha = 0.80f),
          fontSize = 13.sp,
        )
      }

      HorizontalDivider(color = tokens.tint.copy(alpha = 0.12f))

      StepperRow(
        title = "Mood",
        decrementLabel = "Lower",
        incrementLabel = "Brighter",
        valueText = WeatherEngine.getValenceOffsetLabel(valenceOffset),
        canDecrement = valenceOffset > -3,
        canIncrement = valenceOffset < 3,
        onDecrement = { valenceOffset = (valenceOffset - 1).coerceIn(-3, 3) },
        onIncrement = { valenceOffset = (valenceOffset + 1).coerceIn(-3, 3) },
      )

      StepperRow(
        title = "Energy",
        decrementLabel = "Lower energy",
        incrementLabel = "More energized",
        valueText = energyLabel,
        canDecrement = energyOffset > -3,
        canIncrement = energyOffset < 3,
        onDecrement = { energyOffset = (energyOffset - 1).coerceIn(-3, 3) },
        onIncrement = { energyOffset = (energyOffset + 1).coerceIn(-3, 3) },
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 44.dp)
            .clip(CircleShape)
            .border(1.dp, tokens.tint.copy(alpha = 0.24f), CircleShape)
            .clickable(role = Role.Button, onClick = onDismiss)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
          Text(
            text = "Cancel",
            color = tokens.inkSoft,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
          )
        }
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 44.dp)
            .clip(CircleShape)
            .background(tokens.tint.copy(alpha = 0.20f))
            .border(1.dp, tokens.tint.copy(alpha = 0.38f), CircleShape)
            .clickable(role = Role.Button) { onSave(valenceOffset, energyOffset) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
          Text(
            text = "Save",
            color = tokens.inkStrong,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

@Composable
private fun StepperRow(
  title: String,
  decrementLabel: String,
  incrementLabel: String,
  valueText: String,
  canDecrement: Boolean,
  canIncrement: Boolean,
  onDecrement: () -> Unit,
  onIncrement: () -> Unit,
) {
  val tokens = LocalPondTokens.current
  Column(
    verticalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(18.dp))
      .background(tokens.tint.copy(alpha = 0.05f))
      .border(1.dp, tokens.tint.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
      .padding(14.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = title,
        color = tokens.ink,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = valueText,
        color = tokens.inkSoft.copy(alpha = 0.85f),
        fontSize = 13.sp,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .weight(1f)
          .defaultMinSize(minHeight = 42.dp)
          .alpha(if (canDecrement) 1f else 0.4f)
          .clip(RoundedCornerShape(12.dp))
          .background(tokens.tint.copy(alpha = 0.10f))
          .border(1.dp, tokens.tint.copy(alpha = 0.20f), RoundedCornerShape(12.dp))
          .clickable(enabled = canDecrement, role = Role.Button, onClick = onDecrement)
          .semantics { contentDescription = "$title: $decrementLabel" }
          .padding(horizontal = 12.dp, vertical = 8.dp),
      ) {
        Text(
          text = "− $decrementLabel",
          color = tokens.inkStrong,
          fontSize = 12.sp,
          fontWeight = FontWeight.Medium,
        )
      }
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .weight(1f)
          .defaultMinSize(minHeight = 42.dp)
          .alpha(if (canIncrement) 1f else 0.4f)
          .clip(RoundedCornerShape(12.dp))
          .background(tokens.tint.copy(alpha = 0.10f))
          .border(1.dp, tokens.tint.copy(alpha = 0.20f), RoundedCornerShape(12.dp))
          .clickable(enabled = canIncrement, role = Role.Button, onClick = onIncrement)
          .semantics { contentDescription = "$title: $incrementLabel" }
          .padding(horizontal = 12.dp, vertical = 8.dp),
      ) {
        Text(
          text = "+ $incrementLabel",
          color = tokens.inkStrong,
          fontSize = 12.sp,
          fontWeight = FontWeight.Medium,
        )
      }
    }
  }
}
