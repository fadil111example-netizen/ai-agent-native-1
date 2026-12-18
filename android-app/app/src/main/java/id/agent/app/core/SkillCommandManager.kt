package id.agent.app.core

import id.agent.app.data.CustomCommand
import id.agent.app.data.PrefsStore
import id.agent.app.data.Skill

/**
 * Pengelola Skill (skill.md) dan Perintah Kustom (/perintah).
 * Skill yang aktif disuntikkan ke system prompt; perintah kustom diubah menjadi prompt
 * ketika pengguna mengetik "/" di kolom chat.
 */
class SkillCommandManager(private val prefs: PrefsStore) {

    // -----------------------------------------------------------------------
    // Skill
    // -----------------------------------------------------------------------

    fun skills(): List<Skill> = prefs.skills()

    fun saveSkill(skill: Skill): Skill {
        val saved = if (skill.id.isBlank()) skill.copy(id = "sk_" + prefs.nextId()) else skill
        val list = prefs.skills().toMutableList()
        val idx = list.indexOfFirst { it.id == saved.id }
        if (idx >= 0) list[idx] = saved else list += saved
        prefs.saveSkills(list)
        return saved
    }

    fun deleteSkill(id: String) {
        prefs.saveSkills(prefs.skills().filterNot { it.id == id })
    }

    fun toggleSkill(id: String, enabled: Boolean) {
        prefs.saveSkills(prefs.skills().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    /** Mengimpor konten file .md sebagai skill baru (judul diambil dari heading pertama). */
    fun importSkill(fileName: String, content: String): Skill {
        val clean = content.trim()
        val heading = clean.lineSequence().firstOrNull { it.trimStart().startsWith("# ") }
            ?.trimStart()?.removePrefix("# ")?.trim()?.takeIf { it.isNotBlank() }
        val fallback = fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
            .split(' ').filter { it.isNotBlank() }.joinToString(" ") { w -> w.replaceFirstChar { c -> c.uppercaseChar() } }
            .ifBlank { "Skill Baru" }
        val name = heading ?: fallback
        val skipLine = if (heading != null) "# $heading" else null
        val description = clean.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotBlank() && it != skipLine && !it.startsWith("#") && !it.startsWith("```") && !it.startsWith("---") }
            ?.trimStart('-', '*', '>', ' ')?.take(160)?.ifBlank { null } ?: "Skill dari $fileName"
        return saveSkill(Skill(id = "", name = name, description = description, content = clean, enabled = true))
    }

    /** Mengubah semua skill aktif menjadi satu bagian prompt. */
    fun skillsPrompt(): String {
        val active = prefs.skills().filter { it.enabled && it.content.isNotBlank() }
        if (active.isEmpty()) return ""
        return active.joinToString("\n\n") { s ->
            "### Skill: ${s.name}\n" + (if (s.description.isNotBlank()) "_${s.description}_\n\n" else "") + s.content.trim()
        }
    }

    fun skillsSummary(): String = prefs.skills().joinToString("\n") { s ->
        "- ${s.name} ${if (s.enabled) "(aktif)" else "(nonaktif)"}: ${s.description}"
    }

    // -----------------------------------------------------------------------
    // Perintah kustom
    // -----------------------------------------------------------------------

    fun commands(): List<CustomCommand> = prefs.commands()

    fun sanitizeTrigger(raw: String): String = raw.trim().trimStart('/').trim().lowercase()
        .replace(Regex("\\s+"), "-").replace(Regex("[^a-z0-9\\-_]"), "").take(32)

    fun saveCommand(cmd: CustomCommand): CustomCommand {
        val trigger = sanitizeTrigger(cmd.trigger).ifBlank { "perintah" }
        val saved = cmd.copy(
            id = cmd.id.ifBlank { "cmd_" + prefs.nextId() },
            trigger = trigger,
            title = cmd.title.trim().ifBlank { trigger.replace('-', ' ').replaceFirstChar { it.uppercaseChar() } }
        )
        val list = prefs.commands().toMutableList()
        val idx = list.indexOfFirst { it.id == saved.id }
        if (idx >= 0) list[idx] = saved else list += saved
        prefs.saveCommands(list)
        return saved
    }

    fun deleteCommand(id: String) {
        prefs.saveCommands(prefs.commands().filterNot { it.id == id })
    }

    fun toggleCommand(id: String, enabled: Boolean) {
        prefs.saveCommands(prefs.commands().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    /** Saran perintah saat pengguna mengetik "/" di kolom chat. */
    fun suggestions(prefix: String): List<CustomCommand> {
        val p = prefix.trim().lowercase()
        if (!p.startsWith("/")) return emptyList()
        if (p.contains(' ') || p.contains('\n')) return emptyList()
        return prefs.commands().filter { it.enabled && it.slash.lowercase().startsWith(p) }
    }

    /**
     * Mengubah teks perintah menjadi prompt lengkap.
     * Contoh: "/fix-bug tombol simpan tidak bekerja" → template prompt "fix-bug" dengan $ARGUMEN diganti.
     * Jika tidak ada perintah yang cocok, teks dikembalikan apa adanya.
     */
    fun expand(text: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith("/")) return trimmed
        val firstToken = trimmed.takeWhile { !it.isWhitespace() }
        val trigger = sanitizeTrigger(firstToken)
        if (trigger.isEmpty()) return trimmed
        val cmd = prefs.commands().firstOrNull { it.enabled && it.trigger.equals(trigger, ignoreCase = true) } ?: return trimmed
        val rest = trimmed.removePrefix(firstToken).trim()
        val template = cmd.prompt.ifBlank { rest.ifBlank { cmd.title } }
        val hasPlaceholder = template.contains("\$ARGUMENTS") || template.contains("\$ARGUMEN") || template.contains("\$ARG")
        var expanded = template
            .replace("\$ARGUMENTS", rest)
            .replace("\$ARGUMEN", rest)
            .replace("\$ARG", rest)
        if (!hasPlaceholder && rest.isNotBlank()) expanded = expanded.trimEnd() + "\n\n" + rest
        return expanded.trim()
    }

    /** Mengembalikan perintah yang dipakai pada teks (atau null) — untuk jejak di UI. */
    fun commandOf(text: String): CustomCommand? {
        val trimmed = text.trim()
        if (!trimmed.startsWith("/")) return null
        val token = sanitizeTrigger(trimmed.takeWhile { !it.isWhitespace() })
        return prefs.commands().firstOrNull { it.trigger.equals(token, ignoreCase = true) }
    }
}
