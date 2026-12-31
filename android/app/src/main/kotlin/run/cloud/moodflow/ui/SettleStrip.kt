package run.cloud.moodflow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import run.cloud.moodflow.domain.WHISPER_MAX_CHARS
import run.cloud.moodflow.ui.theme.LocalPondTokens

@Composable
fun SettleStrip(
  settled: SettledBannerState,
  breathPhase: BreathPhase,
  whisperOpen: Boolean,
  whisperDraft: String,
  onWhisperDraftChange: (String) -> Unit,
  onOpenWhisper: () -> Unit,
  onSaveWhisper: () -> Unit,
  onTakeBreath: () -> Unit,
  onUndo: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val tokens = LocalPondTokens.current
  val shape = RoundedCornerShape(18.dp)

  val breathText = when (breathPhase) {
    BreathPhase.INHALE -> "Breathe in"
    BreathPhase.EXHALE -> "Breathe out"
    BreathPhase.IDLE, BreathPhase.DONE -> null
  }
  val stripMessage = breathText ?: settled.response.message

  Box(
    modifier = modifier
      .fillMaxWidth()
      .clip(shape)
      .background(Brush.verticalGradient(listOf(tokens.glassTop, tokens.glassBottom)))
      .border(1.dp, tokens.glassEdge, shape)
      .padding(horizontal = 12.dp, vertical = 8.dp),
  ) {
    if (!whisperOpen) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        if (stripMessage != null) {
          Text(
            text = stripMessage,
            color = tokens.ink.copy(alpha = 0.92f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
              .weight(1f)
              .defaultMinSize(minHeight = 38.dp)
              .padding(horizontal = 4.dp, vertical = 10.dp)
              .semantics {
                if (breathText != null) liveRegion = LiveRegionMode.Polite
              },
          )
        } else {
          Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
              .weight(1f)
              .defaultMinSize(minHeight = 38.dp)
              .clip(RoundedCornerShape(10.dp))
              .clickable(role = Role.Button, onClick = onOpenWhisper)
              .padding(horizontal = 4.dp, vertical = 6.dp),
          ) {
            Text(
              text = settled.response.notePrompt ?: "Add a short note…",
              color = tokens.ink.copy(alpha = 0.92f),
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        if (settled.response.offerBreath && breathPhase == BreathPhase.IDLE) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minHeight = 38.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(tokens.tint.copy(alpha = 0.16f))
              .clickable(role = Role.Button, onClick = onTakeBreath)
              .padding(horizontal = 10.dp, vertical = 8.dp),
          ) {
            Text(
              text = "One breath",
              color = tokens.inkStrong,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
            )
          }
        }

        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .defaultMinSize(minWidth = 42.dp, minHeight = 38.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onUndo)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
          Text(
            text = "Undo",
            color = tokens.inkSoft.copy(alpha = 0.88f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
          )
        }

        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .defaultMinSize(minWidth = 36.dp, minHeight = 38.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClose)
            .semantics { contentDescription = "Close settle strip" },
        ) {
          Text(
            text = "✕",
            color = tokens.inkSoft.copy(alpha = 0.85f),
            fontSize = 13.sp,
          )
        }
      }
    } else {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Box(
          contentAlignment = Alignment.CenterStart,
          modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 38.dp)
            .padding(horizontal = 4.dp),
        ) {
          if (whisperDraft.isEmpty()) {
            Text(
              text = "Add a short note about this moment…",
              color = tokens.inkSoft.copy(alpha = 0.55f),
              fontSize = 12.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          BasicTextField(
            value = whisperDraft,
            onValueChange = { if (it.length <= WHISPER_MAX_CHARS) onWhisperDraftChange(it) },
            singleLine = true,
            textStyle = TextStyle(color = tokens.ink, fontSize = 13.sp),
            cursorBrush = SolidColor(tokens.link),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSaveWhisper() }),
            modifier = Modifier.fillMaxWidth(),
          )
        }

        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .defaultMinSize(minHeight = 38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(tokens.tint.copy(alpha = 0.16f))
            .clickable(role = Role.Button, onClick = onSaveWhisper)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
          Text(
            text = "Save",
            color = tokens.inkStrong,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
          )
        }

        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .defaultMinSize(minWidth = 36.dp, minHeight = 38.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClose)
            .semantics { contentDescription = "Close note input" },
        ) {
          Text(
            text = "✕",
            color = tokens.inkSoft.copy(alpha = 0.85f),
            fontSize = 13.sp,
          )
        }
      }
    }
  }
}
