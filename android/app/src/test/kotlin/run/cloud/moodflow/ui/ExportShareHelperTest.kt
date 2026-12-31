package run.cloud.moodflow.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ExportShareHelperTest {

  @Test
  fun `clearExportsDirectory removes cached export files`() {
    val root = createTempDirectory("moodflow-export-test").toFile()
    try {
      val exportsDir = File(root, "exports").apply { mkdirs() }
      val jsonFile = File(exportsDir, "moodflow-entries-2026-12-24.json").apply {
        writeText("""{"entries":[]}""")
      }
      val csvFile = File(exportsDir, "moodflow-entries-2026-12-24.csv").apply {
        writeText("id,timestamp\n")
      }
      assertTrue(jsonFile.exists())
      assertTrue(csvFile.exists())

      ExportShareHelper.clearExportsDirectory(exportsDir)

      assertFalse(jsonFile.exists())
      assertFalse(csvFile.exists())
      assertFalse(exportsDir.exists())
    } finally {
      root.deleteRecursively()
    }
  }
}
