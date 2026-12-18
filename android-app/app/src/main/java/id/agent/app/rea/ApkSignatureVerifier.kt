package id.agent.app.rea

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.ZipFile
import javax.security.auth.x500.X500Principal

/** Ringkasan sertifikat penandatangan APK. */
data class CertInfo(
    val fileName: String,
    val subject: String,
    val issuer: String,
    val serial: String,
    val algorithm: String,
    val notBefore: String,
    val notAfter: String,
    val sha256: String,
    val md5: String,
    val keyBits: Int = 0,
    val isDebug: Boolean = false,
    val scheme: String = ""
)

/**
 * Verifikasi tanda tangan APK v1 (JAR signing) native Java.
 * Membaca folder META-INF (file RSA, DSA, atau EC), memeriksa apakah digest SHA1/SHA-256 cocok,
 * lalu mengekstrak detail sertifikat X.509.
 */
object ApkSignatureVerifier {

    private val SIG_EXT = listOf(".RSA", ".DSA", ".EC")

    fun verify(apk: File): List<CertInfo> {
        val out = mutableListOf<CertInfo>()
        ZipFile(apk).use { zip ->
            val entries = zip.entries()
            val certFiles = mutableListOf<String>()
            while (entries.hasMoreElements()) {
                val n = entries.nextElement().name
                if (n.startsWith("META-INF/") && n.count { it == '/' } == 1 && SIG_EXT.any { n.endsWith(it, ignoreCase = true) }) certFiles += n
            }
            for (cf in certFiles) {
                val bytes = zip.getInputStream(zip.getEntry(cf)).use { it.readBytes() }
                val certs = parsePkcs7(bytes)
                for (cert in certs) out += toInfo(cf, cert, scheme = "v1 (JAR)")
                // Verifikasi digest isi APK terhadap file SF pasangannya (bila ada).
                val sfName = cf.substringBeforeLast('.') + ".SF"
                val sf = zip.getEntry(sfName)?.let { zip.getInputStream(it).use { s -> s.readBytes() } }
                if (sf != null && certs.isNotEmpty()) {
                    val ok = verifyDigests(zip, sf, certs.first(), out.lastOrNull()?.scheme ?: "v1")
                    if (out.isNotEmpty()) out[out.lastIndex] = out.last().copy(scheme = "v1 (JAR) • digest ${if (ok) "VALID" else "TIDAK VALID"}")
                }
            }
        }
        // APK v2/v3 ditandai lewat blok "APK Sig Block 42" di akhir file.
        val schemes = detectSigningSchemes(apk)
        if (out.isEmpty() && schemes.isNotEmpty()) {
            out += CertInfo("-", "(sertifikat v2/v3 perlu parser ASN.1)", "-", "-", "-", "-", "-", "-", "-", scheme = schemes.joinToString("/"))
        } else if (out.isNotEmpty() && schemes.isNotEmpty()) {
            out[0] = out[0].copy(scheme = out[0].scheme + " • " + schemes.joinToString("/"))
        }
        return out
    }

    /** Mendeteksi apakah APK memiliki skema tanda tangan v2 (0x7109871a) / v3 (0xf05368c0). */
    fun detectSigningSchemes(apk: File): List<String> {
        val found = mutableListOf<String>()
        runCatching {
            val len = apk.length()
            if (len < 64) return emptyList()
            java.io.RandomAccessFile(apk, "r").use { raf ->
                val tailLen = minOf(len, 128 * 1024L).toInt()
                val tail = ByteArray(tailLen)
                raf.seek(len - tailLen)
                raf.readFully(tail)
                val magic = "APK Sig Block 42".toByteArray()
                val idx = lastIndexOf(tail, magic)
                if (idx >= 0) {
                    found += "v2/v3 signing block"
                    val buf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
                    // Cari ID blok v2 0x7109871a di sekitar magic.
                    val scanFrom = (idx - 4000).coerceAtLeast(0)
                    for (i in scanFrom until idx - 4) {
                        val v = buf.getInt(i)
                        if (v == 0x7109871a) { found += "v2"; break }
                        if (v == 0xf05368c0.toInt()) { found += "v3"; break }
                    }
                }
            }
        }
        return found.distinct()
    }

    private fun lastIndexOf(data: ByteArray, pattern: ByteArray): Int {
        outer@ for (i in data.size - pattern.size downTo 0) {
            for (j in pattern.indices) if (data[i + j] != pattern[j]) continue@outer
            return i
        }
        return -1
    }

    private fun verifyDigests(zip: ZipFile, sf: ByteArray, cert: X509Certificate, scheme: String): Boolean {
        val sfText = String(sf, Charsets.UTF_8)
        val name = cert.subjectX500Principal.name
        // SF menunjuk file manifest: "SHA-256-Digest-Manifest: xxx"
        val m = Regex("SHA-256-Digest-Manifest:\\s*([A-Za-z0-9+/=]+)").find(sfText)
                ?: Regex("SHA1-Digest-Manifest:\\s*([A-Za-z0-9+/=]+)").find(sfText) ?: return false
        val algo = if (m.value.startsWith("SHA-256")) "SHA-256" else "SHA-1"
        val manifest = zip.getEntry("META-INF/MANIFEST.MF")?.let { zip.getInputStream(it).use { s -> s.readBytes() } } ?: return false
        val digest = MessageDigest.getInstance(algo).digest(manifest)
        val expected = m.groupValues[1].trim()
        val actual = android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
        return expected == actual
    }

    private fun parsePkcs7(bytes: ByteArray): List<X509Certificate> = runCatching {
        val cf = CertificateFactory.getInstance("X.509")
        cf.generateCertificates(java.io.ByteArrayInputStream(bytes)).mapNotNull { it as? X509Certificate }
    }.getOrDefault(emptyList())

    private fun toInfo(file: String, c: X509Certificate, scheme: String): CertInfo {
        val pub = c.publicKey
        val bits = runCatching { (pub as? java.security.interfaces.RSAPublicKey)?.modulus?.bitLength() ?: 0 }.getOrDefault(0)
        val subject = simpleName(c.subjectX500Principal)
        return CertInfo(
            fileName = file,
            subject = subject,
            issuer = simpleName(c.issuerX500Principal),
            serial = c.serialNumber.toString(16),
            algorithm = c.sigAlgName,
            notBefore = c.notBefore.toString(),
            notAfter = c.notAfter.toString(),
            sha256 = fingerprint(c, "SHA-256"),
            md5 = fingerprint(c, "MD5"),
            keyBits = bits,
            isDebug = subject.contains("Android Debug", true) || subject.contains("CN=Android Debug"),
            scheme = scheme
        )
    }

    private fun simpleName(p: X500Principal): String = runCatching { p.getName(X500Principal.RFC2253).replace(",", ", ") }.getOrDefault(p.name)

    fun fingerprint(c: X509Certificate, algo: String): String {
        val d = MessageDigest.getInstance(algo).digest(c.encoded)
        return d.joinToString(":") { "%02X".format(it) }
    }
}
