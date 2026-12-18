package id.agent.app.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class Decision { ALLOW, ASK, DENY }
data class Rule(val tool: String, val pattern: String, val action: Decision)

/** Aturan izin: aturan terakhir yang cocok menang. DENY tetap berlaku walau Auto-Setujui aktif. */
class PermissionPolicy(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("perm", Context.MODE_PRIVATE)

    var autoApprove: Boolean
        get() = prefs.getBoolean("auto", false)
        set(v) { prefs.edit().putBoolean("auto", v).apply() }

    fun defaults(): List<Rule> = listOf(
        Rule("read", "*", Decision.ALLOW), Rule("webfetch", "*", Decision.ALLOW),
        Rule("websearch", "*", Decision.ALLOW), Rule("mcp", "*", Decision.ALLOW),
        Rule("edit", "*", Decision.ASK), Rule("shell", "*", Decision.ASK),
        Rule("external_directory", "*", Decision.ASK),
        Rule("shell", "rm *", Decision.DENY), Rule("shell", "*rm -rf*", Decision.DENY),
    )

    fun rules(): List<Rule> = runCatching {
        val a = JSONArray(prefs.getString("rules", null) ?: return defaults())
        List(a.length()) { val o = a.getJSONObject(it); Rule(o.getString("t"), o.getString("p"), Decision.valueOf(o.getString("a"))) }
    }.getOrDefault(defaults())

    fun save(l: List<Rule>) {
        val a = JSONArray(l.map { JSONObject().put("t", it.tool).put("p", it.pattern).put("a", it.action.name) })
        prefs.edit().putString("rules", a.toString()).apply()
    }

    fun decide(tool: String, arg: String): Decision {
        var d = Decision.ASK
        for (r in rules()) if (r.tool == tool && matches(r.pattern, arg)) d = r.action
        return if (d == Decision.ASK && autoApprove) Decision.ALLOW else d
    }

    private fun matches(pattern: String, s: String) =
        Regex(pattern.split("*").joinToString(".*") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL).matches(s)
}
