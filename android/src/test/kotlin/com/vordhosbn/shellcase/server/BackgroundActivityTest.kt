package com.vordhosbn.shellcase.server

import com.vordhosbn.shellcase.workspace.Workspace
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundActivityTest {
    @get:Rule val folder = TemporaryFolder()
    private val workspace by lazy { Workspace(folder.root) }
    private val file by lazy { workspace.toolHome("t3").resolve("userdata/settings.json") }
    private fun preview() = BackgroundActivity(workspace)
    private fun settings() = JSONObject(file.readText())
    private fun write(raw: String) {
        file.parentFile!!.mkdirs()
        file.writeText(raw)
    }

    @Test fun freshInstallationDefaultsToPhoneAndCanSwitchBackToBalanced() {
        // The guest launcher creates T3CODE_HOME before checking the installed binary.
        workspace.toolHome("t3").mkdirs()
        BackgroundActivity.initialize(workspace)
        val initial = preview()
        assertTrue(initial.selected)
        assertEquals("Balanced", initial.restoreLabel)
        BackgroundActivity.initialize(workspace)
        initial.apply()
        assertEquals("Balanced", preview().label)
        BackgroundActivity.initialize(workspace)
        assertFalse(settings().has("backgroundActivity"))
        preview().apply()
        assertTrue(preview().selected)
    }

    @Test fun existingT3HomeKeepsItsImplicitOrExplicitSettings() {
        file.parentFile!!.mkdirs()
        file.resolveSibling("environment-id").writeText("existing")
        BackgroundActivity.initialize(workspace)
        assertFalse(file.exists())
        for (text in listOf("{}", """{"backgroundActivityProfile":"performance"}""",
            """{"backgroundActivity":{"profile":"battery-saver"},"other":true}""", "{")) {
            write(text)
            BackgroundActivity.initialize(workspace)
            assertEquals(text, file.readText())
        }
        assertFalse(workspace.storage.resolve("previous-background.json").exists())
    }

    @Test fun initializingDoesNotReplaceAnExistingRestorePoint() {
        workspace.storage.mkdirs()
        val backup = workspace.storage.resolve("previous-background.json")
        val saved = """{"backgroundActivity":{"profile":"performance"}}"""
        backup.writeText(saved)
        BackgroundActivity.initialize(workspace)
        assertFalse(file.exists())
        assertEquals(saved, backup.readText())
    }

    @Test fun previewLeavesDefaultsAloneAndRestoreRemovesTheOverride() {
        val first = preview()
        assertEquals("Balanced", first.label)
        assertFalse(file.exists())
        first.apply()
        val profile = settings().getJSONObject("backgroundActivity")
        assertEquals("custom", profile.getString("profile"))
        assertEquals("balanced", profile.getString("baseProfile"))
        with(profile.getJSONObject("overrides")) {
            assertEquals(2, length())
            assertEquals(0, getInt("automaticGitFetchInterval"))
            assertEquals(900_000, getInt("providerHealthRefreshInterval"))
        }
        val restore = preview()
        assertTrue(restore.selected && restore.canRestore)
        restore.apply()
        assertFalse(settings().has("backgroundActivity"))
        assertFalse(preview().canRestore)
    }

    @Test fun restoreKeepsLaterEditsAndDoesNotSaveOtherSettingsInTheBackup() {
        write("""{"backgroundActivity":{"schemaVersion":1,"profile":"custom",
              "baseProfile":"performance","overrides":{"pauseWhenOnBattery":true}},
              "providerHealthRefreshInterval":123000,"other":"private"}""")
        val initial = settings()
        preview().apply()
        assertEquals("Custom", preview().restoreLabel)
        assertFalse(workspace.storage.resolve("previous-background.json").readText().contains("private"))
        write(settings().put("other", "edited").toString())
        preview().apply()
        assertTrue(initial.put("other", "edited").similar(settings()))
    }

    @Test fun editsMadeInT3TakePrecedence() {
        preview().apply()
        val stale = preview()
        val edited = settings()
        edited.getJSONObject("backgroundActivity").getJSONObject("overrides").put("pauseWhenOnBattery", true)
        write(edited.toString())
        assertThrows(IllegalStateException::class.java) { stale.apply() }
        assertFalse(preview().canRestore)
        assertFalse(preview().selected)
        assertTrue(edited.similar(settings()))
        preview().apply()
        preview().apply()
        assertTrue(edited.similar(settings()))
    }

    @Test fun aMatchingExternalProfileHasNoImplicitRestoreTarget() {
        preview().apply()
        assertTrue(workspace.storage.resolve("previous-background.json").delete())
        assertTrue(preview().selected)
        assertFalse(preview().canRestore)
        assertThrows(IllegalStateException::class.java) { preview().apply() }
    }

    @Test fun refusesInvalidSettingsAndSymlinks() {
        for (text in listOf("{", "{}{}", """{"backgroundActivity":42}""",
            """{"backgroundActivity":{"overrides":0}}""", """{/* keep */"value":1}""",
            """{"backgroundActivity":{"schemaVersion":2}}""")) {
            write(text)
            assertThrows(Exception::class.java) { preview().apply() }
            assertEquals(text, file.readText())
        }
        val other = folder.newFile()
        other.writeText("{}")
        assertTrue(file.delete())
        Files.createSymbolicLink(file.toPath(), other.toPath())
        assertThrows(IllegalStateException::class.java) { preview().apply() }
        assertEquals("{}", other.readText())
    }

    @Test fun legacyPreferencesAndQuotedUrlsSurvive() {
        write("""{"backgroundActivityProfile":"battery-saver","url":"https://example.invalid/#\"test\""}""")
        val initial = settings()
        assertEquals("Battery Saver", preview().label)
        preview().apply()
        assertEquals("Battery Saver", preview().restoreLabel)
        preview().apply()
        assertTrue(initial.similar(settings()))
    }
}
