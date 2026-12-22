package com.vordhosbn.shellcase.server

import com.vordhosbn.shellcase.workspace.Workspace
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** A preview of one offline settings edit. Only the backgroundActivity field belongs to it. */
internal class BackgroundActivity(private val workspace: Workspace) {
    companion object {
        /** Only seed a new T3 home. An existing home can use Balanced without a settings file. */
        fun initialize(workspace: Workspace) {
            val data = workspace.toolHome("t3").resolve("userdata")
            if (!Files.notExists(data.toPath(), NOFOLLOW_LINKS)) return
            val profile = BackgroundActivity(workspace)
            if (profile.before == null && profile.saved == null) profile.apply()
        }
    }

    private val home = workspace.toolHome("t3")
    private val data = home.resolve("userdata")
    private val settings = data.resolve("settings.json")
    private val backup = workspace.storage.resolve("previous-background.json")
    private val key = "backgroundActivity"
    private val phone = JSONObject("""
        {"schemaVersion":1,"profile":"custom","baseProfile":"balanced",
         "overrides":{"automaticGitFetchInterval":0,"providerHealthRefreshInterval":900000}}
    """)
    private val before = read(settings)
    private val document = parse(before)
    private val current = document.optJSONObject(key)
    val selected = current != null && matches(current, phone)
    private val saved = read(backup)
    private val previous = if (selected && saved != null) parse(saved) else null
    val canRestore = previous != null
    val restoreLabel = previous?.let { labelOf(it.optJSONObject(key)) }

    val label = if (selected) "Phone" else labelOf(current)

    private fun labelOf(activity: JSONObject?) = when {
        activity == null && (document.has("providerHealthRefreshInterval") ||
            document.has("automaticGitFetchInterval")) -> "Custom"
        else -> when (activity?.optString("profile", "balanced") ?: document.optString("backgroundActivityProfile", "balanced")) {
            "balanced" -> "Balanced"
            "performance" -> "Performance"
            "battery-saver" -> "Battery Saver"
            else -> "Custom"
        }
    }

    private fun read(file: File): String? {
        check(listOf(workspace.storage, home, data, file).none { Files.isSymbolicLink(it.toPath()) })
        if (Files.notExists(file.toPath())) return null
        check(file.isFile && file.length() <= 1024 * 1024)
        return file.readBytes().decodeToString(throwOnInvalidSequence = true)
    }

    private fun parse(text: String?): JSONObject {
        if (text == null) return JSONObject()
        // Android's JSONTokener silently discards comments. Leave hand-edited
        // settings with comments to T3, including comments after the root.
        var quoted = false
        var escaped = false
        for (c in text) {
            when {
                escaped -> escaped = false
                quoted && c == '\\' -> escaped = true
                c == '"' -> quoted = !quoted
                !quoted -> check(c != '/' && c != '#' && c != '\'')
            }
        }
        val tokens = JSONTokener(text)
        val root = tokens.nextValue() as JSONObject
        check(tokens.nextClean() == '\u0000')
        if (root.has(key)) {
            val value = root.getJSONObject(key)
            check(!value.has("schemaVersion") || value.get("schemaVersion") == 1)
            check(!value.has("overrides") || value.optJSONObject("overrides") != null)
        }
        return root
    }

    // T3 may reorder keys. An extra override means the user has since changed the profile.
    private fun matches(actual: JSONObject, expected: JSONObject): Boolean =
        actual.length() == expected.length() && expected.keys().asSequence().all { name ->
            val value = expected.get(name)
            val item = actual.opt(name)
            if (value is JSONObject) item is JSONObject && matches(item, value) else item == value
        }

    fun apply() {
        check(read(settings) == before)
        val updated = parse(before)
        if (selected) {
            check(previous != null && read(backup) == saved)
            if (previous.has(key)) updated.put(key, previous.getJSONObject(key)) else updated.remove(key)
        } else {
            // Save only the previous field (or its absence), never a copy of account settings.
            val previous = JSONObject()
            if (current != null) previous.put(key, current)
            replace(backup, previous) { check(read(backup) == saved) }
            updated.put(key, phone)
        }
        replace(settings, updated) { check(read(settings) == before) }
        if (selected) backup.delete()
    }

    private fun replace(file: File, value: JSONObject, verify: () -> Unit) {
        val dir = file.parentFile!!
        check(dir.isDirectory || dir.mkdirs())
        val temp = File.createTempFile(".background-", ".tmp", dir)
        try {
            temp.writeText(value.toString(2) + "\n")
            verify()
            Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}
