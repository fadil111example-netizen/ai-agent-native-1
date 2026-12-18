package id.agent.app.rea

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/** Satu elemen hasil decode AndroidManifest.xml biner (AXML). */
data class AxmlNode(
    val name: String,
    val attrs: LinkedHashMap<String, String> = LinkedHashMap(),
    val children: MutableList<AxmlNode> = mutableListOf(),
    var text: String = ""
) {
    fun child(tag: String): AxmlNode? = children.firstOrNull { it.name == tag }
    fun childrenOf(tag: String): List<AxmlNode> = children.filter { it.name == tag }
    fun attr(key: String): String? = attrs[key] ?: attrs.entries.firstOrNull { it.key.endsWith(":$key") }?.value

    /** Menghasilkan XML yang rapi dan terbaca (dipakai untuk tampilan & konteks AI). */
    fun toXml(indent: Int = 0): String {
        val pad = "  ".repeat(indent)
        val sb = StringBuilder()
        sb.append(pad).append('<').append(name)
        if (attrs.isNotEmpty()) {
            if (attrs.size <= 2) {
                attrs.forEach { (k, v) -> sb.append(' ').append(k).append("=\"").append(escape(v)).append('"') }
            } else {
                attrs.forEach { (k, v) -> sb.append("\n").append(pad).append("    ").append(k).append("=\"").append(escape(v)).append('"') }
                sb.append("\n").append(pad)
            }
        }
        val hasBody = children.isNotEmpty() || text.isNotBlank()
        if (!hasBody) { sb.append(" />\n"); return sb.toString() }
        sb.append(">\n")
        if (text.isNotBlank()) sb.append(pad).append("  ").append(escape(text.trim())).append("\n")
        children.forEach { sb.append(it.toXml(indent + 1)) }
        sb.append(pad).append("</").append(name).append(">\n")
        return sb.toString()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

/**
 * Decoder Android Binary XML (AXML) native Kotlin — tanpa apktool/aapt.
 * Cukup untuk membaca AndroidManifest.xml dari APK apa pun.
 */
object AxmlDecoder {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_NAMESPACE = 0x0100
    private const val RES_XML_END_NAMESPACE = 0x0101
    private const val RES_XML_START_ELEMENT = 0x0102
    private const val RES_XML_END_ELEMENT = 0x0103
    private const val RES_XML_CDATA = 0x0104
    private const val RES_XML_RESOURCE_MAP = 0x0180

    private const val UTF8_FLAG = 0x100

    val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    /** Nama atribut android:* yang umum, dipetakan dari resource id. */
    private val ATTR_NAMES = mapOf(
        0x01010001 to "label", 0x01010002 to "icon", 0x01010003 to "name", 0x01010006 to "permission",
        0x01010009 to "protectionLevel", 0x0101000e to "enabled", 0x0101000f to "debuggable",
        0x01010010 to "exported", 0x01010011 to "process", 0x01010012 to "taskAffinity", 0x01010018 to "authorities",
        0x0101001b to "grantUriPermissions", 0x0101001c to "priority", 0x0101001d to "launchMode", 0x0101001e to "screenOrientation",
        0x0101001f to "configChanges", 0x01010024 to "value", 0x01010025 to "resource", 0x01010026 to "mimeType",
        0x01010027 to "scheme", 0x01010028 to "host", 0x01010029 to "port", 0x0101002a to "path",
        0x0101002b to "pathPrefix", 0x0101002c to "pathPattern", 0x01010202 to "targetActivity",
        0x0101020c to "minSdkVersion", 0x0101021b to "versionCode", 0x0101021c to "versionName",
        0x01010270 to "targetSdkVersion", 0x01010271 to "maxSdkVersion", 0x01010280 to "allowBackup",
        0x0101028e to "required", 0x010104ec to "usesCleartextTraffic", 0x01010527 to "networkSecurityConfig",
        0x0101022b to "windowSoftInputMode", 0x01010000 to "theme", 0x01010004 to "sharedUserId",
        0x0101026f to "extractNativeLibs", 0x01010281 to "hardwareAccelerated", 0x010102ac to "supportsRtl",
        0x0101057a to "requestLegacyExternalStorage", 0x01010572 to "directBootAware", 0x0101000b to "permissionGroup"
    )

    fun isBinaryXml(data: ByteArray): Boolean =
        data.size >= 8 && data[0].toInt() == 0x03 && data[1].toInt() == 0x00 && data[2].toInt() == 0x08 && data[3].toInt() == 0x00

    /** Decode AXML menjadi pohon elemen. Melempar IllegalArgumentException bila format rusak. */
    fun decode(data: ByteArray): AxmlNode {
        if (data.size < 8) throw IllegalArgumentException("Data terlalu pendek untuk AXML.")
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val fileType = buf.getShort(0).toInt() and 0xFFFF
        if (fileType != RES_XML_TYPE) throw IllegalArgumentException("Bukan file AXML (tipe chunk 0x${Integer.toHexString(fileType)}).")

        var strings: Array<String>? = null
        var resMap: IntArray = IntArray(0)
        val stack = ArrayDeque<AxmlNode>()
        var root: AxmlNode? = null
        val doc = AxmlNode("document")

        var pos = buf.getShort(2).toInt() and 0xFFFF // headerSize (biasanya 8)
        val total = minOf(buf.getInt(4), data.size)
        while (pos + 8 <= total) {
            val type = buf.getShort(pos).toInt() and 0xFFFF
            val headerSize = buf.getShort(pos + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > data.size) break
            when (type) {
                RES_STRING_POOL_TYPE -> strings = parseStringPool(buf, pos, headerSize)
                RES_XML_RESOURCE_MAP -> {
                    val count = (chunkSize - headerSize) / 4
                    resMap = IntArray(count) { buf.getInt(pos + headerSize + it * 4) }
                }
                RES_XML_START_ELEMENT -> {
                    val pool = strings ?: throw IllegalArgumentException("String pool belum muncul.")
                    val node = parseStartElement(buf, pos, headerSize, pool, resMap)
                    if (stack.isEmpty()) { if (root == null) root = node else doc.children += node }
                    else stack.last().children += node
                    stack.addLast(node)
                }
                RES_XML_END_ELEMENT -> if (stack.isNotEmpty()) stack.removeLast()
                RES_XML_CDATA -> {
                    val pool = strings ?: arrayOf()
                    val idx = buf.getInt(pos + headerSize)
                    if (stack.isNotEmpty() && idx in pool.indices) stack.last().text += pool[idx]
                }
                RES_XML_START_NAMESPACE, RES_XML_END_NAMESPACE -> { /* namespace diabaikan; prefix android dipakai langsung */ }
            }
            pos += chunkSize
        }
        return root ?: throw IllegalArgumentException("Tidak ada elemen root di dalam AXML.")
    }

    private fun parseStringPool(buf: ByteBuffer, chunkStart: Int, headerSize: Int): Array<String> {
        val count = buf.getInt(chunkStart + 8)
        val flags = buf.getInt(chunkStart + 16)
        val stringsStart = buf.getInt(chunkStart + 20)
        val utf8 = (flags and UTF8_FLAG) != 0
        val offsetsBase = chunkStart + headerSize
        val dataBase = chunkStart + stringsStart
        val out = arrayOfNulls<String>(count)
        for (i in 0 until count) {
            val rel = buf.getInt(offsetsBase + i * 4)
            var p = dataBase + rel
            if (p < 0 || p >= buf.capacity()) { out[i] = ""; continue }
            out[i] = try {
                if (utf8) {
                    // Panjang UTF-16 (1-2 byte) lalu panjang byte UTF-8 (1-2 byte).
                    var b = buf.get(p).toInt() and 0xFF
                    p += if (b and 0x80 != 0) 2 else 1
                    b = buf.get(p).toInt() and 0xFF
                    p += if (b and 0x80 != 0) { p += 1; 2 } else 1
                    val len = b
                    val bytes = ByteArray(len)
                    for (k in 0 until len) bytes[k] = buf.get(p + k)
                    String(bytes, Charsets.UTF_8)
                } else {
                    var len = buf.getShort(p).toInt() and 0xFFFF
                    p += 2
                    if (len and 0x8000 != 0) { len = ((len and 0x7FFF) shl 16) or (buf.getShort(p).toInt() and 0xFFFF); p += 2 }
                    val bytes = ByteArray(len * 2)
                    for (k in 0 until len * 2) bytes[k] = buf.get(p + k)
                    String(bytes, Charset.forName("UTF-16LE"))
                }
            } catch (e: Exception) { "" }
        }
        @Suppress("UNCHECKED_CAST")
        return out as Array<String>
    }

    private fun parseStartElement(buf: ByteBuffer, chunkStart: Int, headerSize: Int, pool: Array<String>, resMap: IntArray): AxmlNode {
        val ext = chunkStart + headerSize // ResXMLTree_attrExt
        val nameIdx = buf.getInt(ext + 4)
        val attrStart = buf.getShort(ext + 8).toInt() and 0xFFFF
        val attrSize = buf.getShort(ext + 10).toInt() and 0xFFFF
        val attrCount = buf.getShort(ext + 12).toInt() and 0xFFFF
        val tagName = stripPrefix(pool.getOrElse(nameIdx) { "node" })
        val attrs = LinkedHashMap<String, String>()
        val base = ext + attrStart
        for (i in 0 until attrCount) {
            val a = base + i * attrSize
            if (a + 20 > buf.capacity()) break
            val nsIdx = buf.getInt(a)
            val name = buf.getInt(a + 4)
            val rawValue = buf.getInt(a + 8)
            val dataType = buf.get(a + 15).toInt() and 0xFF
            val data = buf.getInt(a + 16)

            val ns = if (nsIdx in pool.indices) pool[nsIdx] else ""
            var attrName = pool.getOrElse(name) { "attr_$name" }.substringAfterLast('/')
            val resId = if (name in resMap.indices) resMap[name] else 0
            if (ns == ANDROID_NS || resId in 0x01010000..0x0101FFFF) {
                val mapped = ATTR_NAMES[resId]
                if (mapped != null) attrName = mapped else if (ns == ANDROID_NS) attrName = attrName
                if (ns == ANDROID_NS) attrName = "android:$attrName" else attrName = "android:$attrName"
            } else if (ns.isNotBlank()) {
                attrName = nsPrefix(ns) + ":" + attrName
            }
            if (attrName.startsWith("android:android:")) attrName = attrName.removePrefix("android:")
            val value = formatValue(dataType, data, rawValue, pool)
            attrs[attrName] = value
        }
        return AxmlNode(tagName, attrs)
    }

    private fun nsPrefix(ns: String): String = when {
        ns.contains("android") -> "android"
        ns.contains("tools") -> "tools"
        ns.contains("app") -> "app"
        else -> "ns"
    }

    private fun stripPrefix(s: String): String = s.substringAfterLast('/')

    private fun formatValue(type: Int, data: Int, rawValue: Int, pool: Array<String>): String = when (type) {
        0x01 -> "@ref/0x%08x".format(data)
        0x02 -> "@attr/0x%08x".format(data)
        0x03 -> pool.getOrElse(data) { "" }
        0x04 -> java.lang.Float.intBitsToFloat(data).toString()
        0x05 -> "@dimen/0x%08x".format(data)
        0x06 -> "@frac/0x%08x".format(data)
        0x10 -> data.toString()
        0x11 -> "0x%x".format(data)
        0x12 -> if (data != 0) "true" else "false"
        0x1c, 0x1d, 0x1e, 0x1f -> "#%08x".format(data)
        else -> if (rawValue >= 0 && rawValue in pool.indices) pool[rawValue] else "0x%08x".format(data)
    }
}
