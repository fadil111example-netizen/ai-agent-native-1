package id.agent.app.rea

import java.util.regex.Pattern

/** Satu temuan menarik (URL, endpoint, kunci, token) hasil ekstraksi string. */
data class StringFinding(val category: String, val value: String, val count: Int = 1)

/**
 * Ekstraktor string & URL/endpoint/secret dari daftar string DEX atau konten file.
 * Murni Kotlin, cepat (regex precompiled), dan tidak butuh tools eksternal.
 */
object StringExtractor {

    private val URL = Pattern.compile("https?://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]{6,}")
    private val WS = Pattern.compile("wss?://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]{6,}")
    private val API_PATH = Pattern.compile("(?:^|[\\s\"'])(/(?:api|v\\d+|oauth|auth|graphql|rest|ws|socket|login|register|upload|download|admin)[A-Za-z0-9_\\-./{}\\\\:]{1,80})")
    private val IP = Pattern.compile("\\b(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\b(?::\\d{2,5})?")
    private val AWS_AK = Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b")
    private val GOOGLE_API = Pattern.compile("\\bAIza[0-9A-Za-z_\\-]{35}\\b")
    private val JWT = Pattern.compile("\\beyJ[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}\\b")
    private val PRIVATE_KEY = Pattern.compile("-----BEGIN (?:RSA |EC |DSA |OPENSSH )?PRIVATE KEY-----")
    private val BEARER = Pattern.compile("(?i)bearer\\s+[A-Za-z0-9_\\-.]{16,}")
    private val ASSIGNED_SECRET = Pattern.compile("(?i)(?:api[_-]?key|apikey|secret[_-]?key|client[_-]?secret|access[_-]?token|auth[_-]?token|password|passwd|private[_-]?key)\\s*[=:]\\s*[\"']?([A-Za-z0-9_\\-./+]{12,})")
    private val FIREBASE = Pattern.compile("https://[a-z0-9\\-]+\\.firebaseio\\.com")
    private val FIREBASESTORAGE = Pattern.compile("https://firebasestorage\\.googleapis\\.com/[^\\s\"']+")
    private val BUCKET = Pattern.compile("[a-z0-9\\-]+\\.(?:appspot\\.com|s3\\.amazonaws\\.com|blob\\.core\\.windows\\.net)")
    private val EMAIL = Pattern.compile("\\b[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}\\b")
    private val CRYPTO_WALLET_BTC = Pattern.compile("\\b(?:bc1[a-z0-9]{25,39}|[13][a-km-zA-HJ-NP-Z1-9]{25,34})\\b")

    private val NOISE_HOSTS = listOf(
        "schemas.android.com", "www.w3.org", "apache.org/licenses", "xml.org", "json-schema.org",
        "github.com/google", "developer.android.com", "example.com", "localhost"
    )

    /** Mengekstrak temuan dari sekumpulan string (mis. string pool DEX). */
    fun fromStrings(strings: Collection<String>, onProgress: (Int) -> Unit = {}): List<StringFinding> {
        val urls = LinkedHashMap<String, Int>()
        val ws = LinkedHashMap<String, Int>()
        val paths = LinkedHashMap<String, Int>()
        val ips = LinkedHashMap<String, Int>()
        val secrets = LinkedHashMap<String, Int>()
        var i = 0
        for (raw in strings) {
            i++
            if (i % 20000 == 0) onProgress(i)
            val s = raw.length.coerceAtMost(4000).let { raw.substring(0, it) }
            if (s.length < 6) continue
            URL.matcher(s).let { m ->
                while (m.find()) {
                    val u = m.group().trimEnd('.', ',', ')', ';', '\'', '"')
                    if (NOISE_HOSTS.none { u.contains(it) } && u.length in 10..300) urls[u] = (urls[u] ?: 0) + 1
                }
            }
            if (s.contains("://")) {
                WS.matcher(s).let { m -> while (m.find()) ws[m.group().trimEnd('.', ',', ')')] = (ws[m.group()] ?: 0) + 1 }
            }
            if (s.startsWith("/") && s.length in 3..120) {
                API_PATH.matcher(s).let { m -> if (m.find()) paths[m.group(1)] = (paths[m.group(1)] ?: 0) + 1 }
            }
            if (s.contains("s://") || s.contains(".")) {
                IP.matcher(s).let { m -> while (m.find()) ips[m.group()] = (ips[m.group()] ?: 0) + 1 }
            }
            detectSecrets(s)?.let { (kind, val0) -> val key = "$kind: $val0"; secrets[key] = (secrets[key] ?: 0) + 1 }
        }
        val out = mutableListOf<StringFinding>()
        urls.entries.sortedByDescending { it.value }.take(400).forEach { out += StringFinding("URL", it.key, it.value) }
        ws.entries.sortedByDescending { it.value }.take(60).forEach { out += StringFinding("WebSocket", it.key, it.value) }
        paths.entries.sortedByDescending { it.value }.take(120).forEach { out += StringFinding("Endpoint", it.key, it.value) }
        ips.entries.filter { !it.key.startsWith("0.") && !it.key.startsWith("127.") }.take(60).forEach { out += StringFinding("IP", it.key, it.value) }
        secrets.entries.take(120).forEach { out += StringFinding(it.key.substringBefore(':'), it.key.substringAfter(": "), it.value) }
        return out
    }

    /** Mendeteksi secret pada satu teks; null bila tidak ada. */
    fun detectSecrets(s: String): Pair<String, String>? {
        AWS_AK.matcher(s).let { if (it.find()) return "AWS Access Key" to it.group() }
        GOOGLE_API.matcher(s).let { if (it.find()) return "Google API Key" to it.group() }
        PRIVATE_KEY.matcher(s).let { if (it.find()) return "Private Key" to "PEM private key tertanam" }
        if (s.length > 40) JWT.matcher(s).let { if (it.find()) return "JWT" to it.group().take(60) + "…" }
        FIREBASE.matcher(s).let { if (it.find()) return "Firebase URL" to it.group() }
        BUCKET.matcher(s).let { if (it.find()) return "Cloud Bucket" to it.group() }
        BEARER.matcher(s).let { if (it.find()) return "Bearer Token" to it.group().take(70) + "…" }
        ASSIGNED_SECRET.matcher(s).let { m ->
            if (m.find()) {
                val v = m.group(1) ?: return null
                if (v.length >= 12 && v.lowercase() !in setOf("your_api_key", "your-api-key", "xxxxxxxxxxxx", "placeholder") && !v.startsWith("http")) {
                    return "Hardcoded Secret" to "${m.group().substringBefore('=').substringBefore(':').trim()} = ${v.take(50)}"
                }
            }
        }
        return null
    }

    fun classify(f: StringFinding): String = f.category
}
