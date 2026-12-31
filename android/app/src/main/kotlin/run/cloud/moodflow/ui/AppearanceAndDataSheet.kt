package run.cloud.moodflow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import run.cloud.moodflow.data.CloudAuthAccount
import run.cloud.moodflow.data.CloudSyncState
import run.cloud.moodflow.domain.ExportFormat
import run.cloud.moodflow.domain.PondTheme
import run.cloud.moodflow.domain.ThemePreference
import run.cloud.moodflow.ui.theme.LocalPondTokens

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppearanceAndDataSheet(
  themePreference: ThemePreference,
  resolvedTheme: PondTheme,
  entryCount: Int,
  cloudAccount: CloudAuthAccount?,
  cloudSyncState: CloudSyncState,
  authBusy: Boolean,
  importing: Boolean,
  importStatus: String?,
  onDismissImportStatus: () -> Unit,
  onDismissSyncMessage: () -> Unit,
  onSignIn: () -> Unit,
  onSignOutKeepLocal: () -> Unit,
  onSignOutClearLocal: () -> Unit,
  onSelectTheme: (ThemePreference) -> Unit,
  onExport: (ExportFormat) -> Unit,
  onImport: () -> Unit,
  onDeleteAll: () -> Unit,
  onDismiss: () -> Unit,
) {
  val tokens = LocalPondTokens.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var confirmDelete by remember { mutableStateOf(false) }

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
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp)
        .padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Appearance & Data",
          style = MaterialTheme.typography.headlineSmall,
          color = tokens.ink,
        )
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
            text = "Close",
            color = tokens.inkStrong,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
          )
        }
      }

      HorizontalDivider(color = tokens.tint.copy(alpha = 0.12f))

      val syncBannerMessage = cloudSyncState.errorMessage ?: cloudSyncState.statusMessage
      if (syncBannerMessage != null) {
        val isError = cloudSyncState.errorMessage != null
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isError) tokens.dangerWell.copy(alpha = 0.22f) else tokens.tint.copy(alpha = 0.12f))
            .border(
              width = 1.dp,
              color = if (isError) tokens.dangerLine.copy(alpha = 0.35f) else tokens.link.copy(alpha = 0.28f),
              shape = RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
          Text(
            text = syncBannerMessage,
            color = if (isError) tokens.dangerInk else tokens.inkStrong,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
          )
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minHeight = 32.dp)
              .clip(CircleShape)
              .clickable(role = Role.Button, onClick = onDismissSyncMessage)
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

      if (importStatus != null) {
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

      // Appearance 4-option picker
      Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(20.dp))
          .background(tokens.tint.copy(alpha = 0.05f))
          .border(1.dp, tokens.tint.copy(alpha = 0.15f), RoundedCornerShape(20.dp))
          .padding(14.dp),
      ) {
        Text(
          text = "Appearance",
          color = tokens.ink,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
        )
        ThemePreference.entries.forEach { option ->
          val selected = themePreference == option
          val hintText = if (option == ThemePreference.AUTO && selected) {
            "${option.hint}. Now: ${resolvedTheme.displayName}"
          } else {
            option.hint
          }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
              .fillMaxWidth()
              .defaultMinSize(minHeight = 48.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(if (selected) tokens.tint.copy(alpha = 0.18f) else Color.Transparent)
              .border(
                width = 1.dp,
                color = if (selected) tokens.tint.copy(alpha = 0.44f) else tokens.tint.copy(alpha = 0.14f),
                shape = RoundedCornerShape(14.dp),
              )
              .clickable(role = Role.RadioButton) { onSelectTheme(option) }
              .padding(horizontal = 12.dp, vertical = 10.dp),
          ) {
            ThemeGlyph(preference = option, color = tokens.ink)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = option.displayName,
                color = tokens.inkStrong,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = hintText,
                color = tokens.inkSoft.copy(alpha = 0.78f),
                fontSize = 12.sp,
              )
            }
          }
        }
      }

      // Local-first storage & optional Cloud Sync card
      Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(20.dp))
          .background(tokens.tint.copy(alpha = 0.05f))
          .border(1.dp, tokens.tint.copy(alpha = 0.15f), RoundedCornerShape(20.dp))
          .padding(14.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Box(
            modifier = Modifier
              .size(8.dp)
              .clip(CircleShape)
              .background(if (cloudAccount != null) tokens.synced else tokens.link.copy(alpha = 0.85f)),
          )
          Text(
            text = if (cloudAccount != null) "Cloud Sync is active" else "Saved on this device",
            color = tokens.ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }

        Text(
          text = if (cloudAccount != null) {
            val identity = cloudAccount.email?.takeIf { it.isNotBlank() } ?: "your Google account"
            "Signed in as $identity. New entries sync across your devices (including moodflow.cloud.run) and keep a local copy on this phone."
          } else {
            when (entryCount) {
              0 -> "Pond Weather works privately without an account. Entries stay on this phone unless you turn on Cloud Sync with Google to sync with moodflow.cloud.run."
              1 -> "Pond Weather works privately without an account. Your 1 entry stays on this phone unless you turn on Cloud Sync with Google to sync across devices."
              else -> "Pond Weather works privately without an account. Your $entryCount entries stay on this phone unless you turn on Cloud Sync with Google to sync across devices."
            }
          },
          color = tokens.inkSoft.copy(alpha = 0.78f),
          fontSize = 12.sp,
        )

        if (cloudAccount == null) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minHeight = 42.dp)
              .clip(CircleShape)
              .background(tokens.tint)
              .clickable(enabled = !authBusy, role = Role.Button, onClick = onSignIn)
              .padding(horizontal = 18.dp, vertical = 10.dp),
          ) {
            Text(
              text = if (authBusy) "Connecting…" else "Sign in with Google to sync",
              color = tokens.well,
              fontSize = 12.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }
        } else {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clip(CircleShape)
                .background(tokens.tint.copy(alpha = 0.14f))
                .border(1.dp, tokens.tint.copy(alpha = 0.24f), CircleShape)
                .clickable(enabled = !authBusy, role = Role.Button, onClick = onSignOutKeepLocal)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
              Text(
                text = "Sign out (keep phone copy)",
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
                .background(tokens.well.copy(alpha = 0.45f))
                .border(1.dp, tokens.tint.copy(alpha = 0.16f), CircleShape)
                .clickable(enabled = !authBusy, role = Role.Button, onClick = onSignOutClearLocal)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
              Text(
                text = "Sign out & clear this phone",
                color = tokens.inkSoft,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
              )
            }
          }
        }
      }

      // Portable Export & Import (always visible so a fresh phone can restore a backup)
      Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(20.dp))
          .background(tokens.tint.copy(alpha = 0.05f))
          .border(1.dp, tokens.tint.copy(alpha = 0.15f), RoundedCornerShape(20.dp))
          .padding(14.dp),
      ) {
        Text(
          text = if (entryCount > 0) "Export & import ($entryCount)" else "Export & import",
          color = tokens.ink,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "Share a backup of your entries or import a JSON or CSV file. Duplicates are skipped automatically.",
          color = tokens.inkSoft.copy(alpha = 0.78f),
          fontSize = 12.sp,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (entryCount > 0) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clip(CircleShape)
                .background(tokens.tint.copy(alpha = 0.14f))
                .border(1.dp, tokens.tint.copy(alpha = 0.24f), CircleShape)
                .clickable(role = Role.Button) { onExport(ExportFormat.JSON) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
              Text(text = "Share JSON", color = tokens.inkStrong, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clip(CircleShape)
                .background(tokens.tint.copy(alpha = 0.14f))
                .border(1.dp, tokens.tint.copy(alpha = 0.24f), CircleShape)
                .clickable(role = Role.Button) { onExport(ExportFormat.CSV) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
              Text(text = "Share CSV", color = tokens.inkStrong, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
          }
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .defaultMinSize(minHeight = 40.dp)
              .clip(CircleShape)
              .background(tokens.tint.copy(alpha = 0.14f))
              .border(1.dp, tokens.tint.copy(alpha = 0.24f), CircleShape)
              .clickable(enabled = !importing, role = Role.Button, onClick = onImport)
              .padding(horizontal = 16.dp, vertical = 8.dp),
          ) {
            Text(
              text = if (importing) "Importing…" else "Import JSON / CSV",
              color = tokens.inkStrong,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
            )
          }
        }
      }

      // Quiet clear history
      if (entryCount > 0) {
        Column(
          verticalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(tokens.dangerWell.copy(alpha = 0.18f))
            .border(1.dp, tokens.dangerLine.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
            .padding(14.dp),
        ) {
          if (!confirmDelete) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = if (cloudAccount != null) "Delete all entries" else "Clear device history",
                  color = tokens.dangerInk,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Medium,
                )
                Text(
                  text = if (cloudAccount != null) {
                    "Permanently remove all entries from your synced account and this phone."
                  } else {
                    "Permanently remove all local entries."
                  },
                  color = tokens.inkSoft.copy(alpha = 0.74f),
                  fontSize = 12.sp,
                )
              }
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .defaultMinSize(minHeight = 38.dp)
                  .clip(CircleShape)
                  .border(1.dp, tokens.dangerLine.copy(alpha = 0.45f), CircleShape)
                  .clickable(role = Role.Button) { confirmDelete = true }
                  .padding(horizontal = 14.dp, vertical = 8.dp),
              ) {
                Text(text = "Delete all", color = tokens.dangerInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
              }
            }
          } else {
            Text(
              text = if (cloudAccount != null) {
                "Delete all $entryCount entries from your synced account and this phone? This cannot be undone."
              } else {
                "Delete all $entryCount local entries? This cannot be undone."
              },
              color = tokens.dangerInk,
              fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .defaultMinSize(minHeight = 38.dp)
                  .clip(CircleShape)
                  .background(tokens.dangerLine.copy(alpha = 0.22f))
                  .border(1.dp, tokens.dangerLine.copy(alpha = 0.50f), CircleShape)
                  .clickable(role = Role.Button) {
                    confirmDelete = false
                    onDeleteAll()
                  }
                  .padding(horizontal = 14.dp, vertical = 8.dp),
              ) {
                Text(text = "Confirm delete", color = tokens.dangerInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
              }
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .defaultMinSize(minHeight = 38.dp)
                  .clip(CircleShape)
                  .clickable(role = Role.Button) { confirmDelete = false }
                  .padding(horizontal = 14.dp, vertical = 8.dp),
              ) {
                Text(text = "Cancel", color = tokens.inkSoft, fontSize = 12.sp)
              }
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(4.dp))
    }
  }
}
