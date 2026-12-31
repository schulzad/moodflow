package run.cloud.moodflow.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import run.cloud.moodflow.domain.ExportArtifact
import java.io.File

/**
 * Writes an ExportArtifact into the app's FileProvider cache directory and opens
 * Android's native Share Sheet so the observer can save or send their data anywhere.
 */
object ExportShareHelper {
  private const val EXPORTS_DIR = "exports"

  fun shareArtifact(context: Context, artifact: ExportArtifact): Boolean = runCatching {
    val exportDir = File(context.cacheDir, EXPORTS_DIR).apply { mkdirs() }
    val outFile = File(exportDir, artifact.filename)
    outFile.writeText(artifact.payload, Charsets.UTF_8)

    val uri = FileProvider.getUriForFile(
      context,
      "${context.packageName}.fileprovider",
      outFile,
    )
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
      type = artifact.mimeType
      putExtra(Intent.EXTRA_STREAM, uri)
      putExtra(Intent.EXTRA_SUBJECT, artifact.filename)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(
      Intent.createChooser(shareIntent, "Export ${artifact.filename}")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    true
  }.getOrDefault(false)

  fun clearCachedExports(context: Context) {
    clearExportsDirectory(File(context.cacheDir, EXPORTS_DIR))
  }

  internal fun clearExportsDirectory(exportDir: File) {
    if (!exportDir.exists()) return
    exportDir.deleteRecursively()
  }
}
