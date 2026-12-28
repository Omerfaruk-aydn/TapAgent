package app.tapagent.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VoskModelStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun validZipBody(marker: String = "model"): Map<String, String> {
        val body = linkedMapOf<String, String>()
        VoskModelStore.REQUIRED_FILES.forEach { rel -> body[rel] = "$marker:$rel" }
        body["README"] = "vosk-model-small-tr-0.3"
        return body
    }

    private fun zip(entries: Map<String, String>, topDir: String? = "vosk-model-small-tr-0.3/"): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            if (topDir != null) {
                zip.putNextEntry(ZipEntry(topDir))
                zip.closeEntry()
            }
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry((topDir ?: "") + name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun install(target: File, bytes: ByteArray) {
        VoskModelStore.installFromZip(ByteArrayInputStream(bytes), target)
    }

    private fun assertInstallFails(target: File, bytes: ByteArray) {
        try {
            install(target, bytes)
            fail("IOException bekleniyordu")
        } catch (expected: IOException) {
        }
    }

    @Test
    fun `install extracts required files and strips the top folder`() {
        val target = File(tmp.root, "vosk-model-tr")
        install(target, zip(validZipBody()))
        assertTrue(VoskModelStore.isInstalled(target))
        assertEquals("model:final.mdl", File(target, "final.mdl").readText())
        assertEquals("model:ivector/final.mat", File(target, "ivector/final.mat").readText())
        assertFalse(File(target, "vosk-model-small-tr-0.3").exists())
    }

    @Test
    fun `missing required file fails and leaves no target or temp folder`() {
        val target = File(tmp.root, "vosk-model-tr")
        val partial = mapOf("final.mdl" to "x", "Gr.fst" to "y")
        assertInstallFails(target, zip(partial))
        assertFalse(target.exists())
        val leftovers = tmp.root.listFiles()?.filter { it.name.contains(".tmp-") || it.name.contains(".old-") }
        assertTrue(leftovers.isNullOrEmpty())
    }

    @Test
    fun `zip slip entries are rejected and nothing is written outside`() {
        val target = File(tmp.root, "vosk-model-tr")
        val entries = validZipBody().toMutableMap()
        entries["../../evil.txt"] = "pwned"
        assertInstallFails(target, zip(entries))
        assertFalse(File(tmp.root.parentFile, "evil.txt").exists())
        assertFalse(File(tmp.root, "evil.txt").exists())
        assertFalse(target.exists())
    }

    @Test
    fun `absolute and drive paths are rejected`() {
        val target = File(tmp.root, "vosk-model-tr")
        val entries = validZipBody().toMutableMap()
        entries["/abs.txt"] = "pwned"
        assertInstallFails(target, zip(entries))
        val entries2 = validZipBody().toMutableMap()
        entries2["c:/evil.txt"] = "pwned"
        assertInstallFails(target, zip(entries2))
        assertInstallFails(target, zipRaw(mapOf("/abs.txt" to "pwned")))
        assertInstallFails(target, zipRaw(mapOf("c:/evil.txt" to "pwned")))
        assertFalse(target.exists())
    }

    private fun zipRaw(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `failed reinstall keeps the previous working model`() {
        val target = File(tmp.root, "vosk-model-tr")
        install(target, zip(validZipBody("v1")))
        assertTrue(VoskModelStore.isInstalled(target))

        assertInstallFails(target, zip(mapOf("final.mdl" to "broken")))

        assertTrue(VoskModelStore.isInstalled(target))
        assertEquals("v1:final.mdl", File(target, "final.mdl").readText())
        val leftovers = tmp.root.listFiles()?.filter { it.name.contains(".tmp-") || it.name.contains(".old-") }
        assertTrue(leftovers.isNullOrEmpty())
    }

    @Test
    fun `successful reinstall replaces the model and cleans backups`() {
        val target = File(tmp.root, "vosk-model-tr")
        install(target, zip(validZipBody("v1")))
        install(target, zip(validZipBody("v2")))

        assertTrue(VoskModelStore.isInstalled(target))
        assertEquals("v2:final.mdl", File(target, "final.mdl").readText())
        val leftovers = tmp.root.listFiles()?.filter { it.name.contains(".tmp-") || it.name.contains(".old-") }
        assertTrue(leftovers.isNullOrEmpty())
    }

    @Test
    fun `isInstalled is false for missing directory or empty files`() {
        val target = File(tmp.root, "vosk-model-tr")
        assertFalse(VoskModelStore.isInstalled(target))
        install(target, zip(validZipBody()))
        assertTrue(VoskModelStore.isInstalled(target))
        File(target, "final.mdl").writeText("")
        assertFalse(VoskModelStore.isInstalled(target))
    }

    @Test
    fun `delete removes the installed model`() {
        val target = File(tmp.root, "vosk-model-tr")
        install(target, zip(validZipBody()))
        assertTrue(VoskModelStore.delete(target))
        assertFalse(target.exists())
        assertFalse(VoskModelStore.isInstalled(target))
        assertTrue(VoskModelStore.delete(target))
    }
}
