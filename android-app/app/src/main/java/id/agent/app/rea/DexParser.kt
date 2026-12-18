package id.agent.app.rea

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.Adler32

/** Satu kelas yang didefinisikan di sebuah file DEX. */
data class DexClass(
    val descriptor: String,
    val superClass: String?,
    val sourceFile: String?,
    val accessFlags: Int,
    val methods: List<String>,
    val fields: List<String>
) {
    val javaName: String get() = DexParser.descriptorToJava(descriptor)
    val packageName: String get() = javaName.substringBeforeLast('.', "")
}

/** Hasil parsing file DEX. */
data class DexParseResult(
    val version: String,
    val stringCount: Int,
    val classCount: Int,
    val methodCount: Int,
    val fieldCount: Int,
    val classes: List<DexClass>,
    val strings: List<String>
)

/** Parser file classes*.dex native Kotlin (format Dalvik Executable). */
object DexParser {

    private const val NO_INDEX = 0xFFFFFFFF.toInt()

    private const val ACC_ENUM = 0x4000
    private const val ACC_INTERFACE = 0x0200
    private const val ACC_ABSTRACT = 0x0400
    private const val ACC_PUBLIC = 0x0001
    private const val ACC_PRIVATE = 0x0002
    private const val ACC_PROTECTED = 0x0004
    private const val ACC_STATIC = 0x0008
    private const val ACC_FINAL = 0x0010
    private const val ACC_NATIVE = 0x0100
    private const val ACC_SYNTHETIC = 0x1000

    fun isDex(bytes: ByteArray): Boolean = bytes.size >= 112 && bytes[0].toInt() == 'd'.code && bytes[1].toInt() == 'e'.code && bytes[2].toInt() == 'x'.code

    fun parse(bytes: ByteArray, maxClasses: Int = 6000): DexParseResult {
        require(isDex(bytes)) { "Bukan file DEX." }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val version = String(bytes, 4, 3, StandardCharsets.US_ASCII)
        val stringIdsSize = buf.getInt(56); val stringIdsOff = buf.getInt(60)
        val typeIdsSize = buf.getInt(64); val typeIdsOff = buf.getInt(68)
        val protoIdsSize = buf.getInt(72); val protoIdsOff = buf.getInt(76)
        val fieldIdsSize = buf.getInt(80); val fieldIdsOff = buf.getInt(84)
        val methodIdsSize = buf.getInt(88); val methodIdsOff = buf.getInt(92)
        val classDefsSize = buf.getInt(96); val classDefsOff = buf.getInt(100)

        fun u4(off: Int) = buf.getInt(off)
        fun u2(off: Int) = buf.getShort(off).toInt() and 0xFFFF

        // String table (MUTF-8).
        val strings = ArrayList<String>(minOf(stringIdsSize, 400_000))
        for (i in 0 until stringIdsSize) {
            val dataOff = u4(stringIdsOff + i * 4)
            strings += readMutf8(buf, dataOff)
        }
        val types = Array(typeIdsSize) { i ->
            val descIdx = u4(typeIdsOff + i * 4)
            strings.getOrElse(descIdx) { "?" }
        }

        var totalMethods = 0
        // Total method ids sudah tersedia langsung dari header; tidak perlu dihitung ulang.
        totalMethods = methodIdsSize

        val classes = ArrayList<DexClass>()
        val count = minOf(classDefsSize, maxClasses)
        for (i in 0 until count) {
            val off = classDefsOff + i * 32
            if (off + 32 > bytes.size) break
            val classIdx = u4(off)
            val access = u4(off + 4)
            val superIdx = u4(off + 8)
            val sourceIdx = u4(off + 12)
            val classDataOff = u4(off + 24)
            val descriptor = types.getOrElse(classIdx) { "L?;" }
            val superDesc = if (superIdx == NO_INDEX) null else types.getOrNull(superIdx)
            val source = if (sourceIdx == NO_INDEX) null else strings.getOrNull(sourceIdx)

            val methods = mutableListOf<String>()
            val fields = mutableListOf<String>()
            if (classDataOff != 0 && classDataOff < bytes.size) {
                var p = classDataOff
                fun uleb(): Int {
                    var result = 0; var shift = 0
                    while (true) {
                        val b = bytes.getOrElse(p++) { 0 }.toInt() and 0xFF
                        result = result or ((b and 0x7F) shl shift)
                        if (b and 0x80 == 0) break
                        shift += 7
                        if (shift > 35) break
                    }
                    return result
                }
                val staticFields = uleb(); val instanceFields = uleb(); val directMethods = uleb(); val virtualMethods = uleb()
                var idx = 0
                repeat(staticFields + instanceFields) {
                    idx += uleb() // field_idx_diff
                    val acc = uleb()
                    val nameIdx = strings.getOrNull(u4(fieldIdsOff + idx * 8 + 4)) ?: "?"
                    val typeIdx = u4(fieldIdsOff + idx * 8)
                    if (fields.size < 120) fields += "${accessLabel(acc)}${types.getOrElse(typeIdx) { "?" }} $nameIdx"
                }
                idx = 0
                repeat(directMethods + virtualMethods) { mi ->
                    idx += uleb() // method_idx_diff
                    val acc = uleb()
                    val codeOff = uleb()
                    val nameIdx = strings.getOrNull(u4(methodIdsOff + idx * 8 + 4)) ?: "?"
                    if (methods.size < 160) {
                        val flags = if (codeOff == 0) " [abstract/native]" else ""
                        methods += "${accessLabel(acc)}$nameIdx()$flags"
                    }
                }
            }
            classes += DexClass(descriptor, superDesc, source, access, methods, fields)
        }
        return DexParseResult(version, stringIdsSize, classDefsSize, totalMethods, fieldIdsSize, classes, strings)
    }

    /** Filter kelas berdasarkan paket atau kata kunci (tidak peka huruf besar/kecil). */
    fun filterClasses(result: DexParseResult, query: String, limit: Int = 120): List<DexClass> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return result.classes.take(limit)
        val parts = q.split(' ', '.').filter { it.isNotEmpty() }
        return result.classes.asSequence().filter { c ->
            val hay = (c.javaName + " " + (c.superClass ?: "") + " " + c.methods.joinToString(" ")).lowercase()
            parts.all { hay.contains(it) }
        }.take(limit).toList()
    }

    private fun accessLabel(acc: Int): String {
        val sb = StringBuilder()
        if (acc and ACC_PUBLIC != 0) sb.append("public ")
        else if (acc and ACC_PRIVATE != 0) sb.append("private ")
        else if (acc and ACC_PROTECTED != 0) sb.append("protected ")
        if (acc and ACC_STATIC != 0) sb.append("static ")
        if (acc and ACC_FINAL != 0) sb.append("final ")
        if (acc and ACC_ABSTRACT != 0) sb.append("abstract ")
        if (acc and ACC_NATIVE != 0) sb.append("native ")
        if (acc and ACC_SYNTHETIC != 0) sb.append("synthetic ")
        if (acc and ACC_ENUM != 0) sb.append("enum ")
        if (acc and ACC_INTERFACE != 0) sb.append("interface ")
        return sb.toString()
    }

    private fun readMutf8(buf: ByteBuffer, dataOff: Int): String {
        var p = dataOff
        fun uleb(): Int {
            var result = 0; var shift = 0
            while (true) {
                val b = buf.get(p++).toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 28) return result
            }
        }
        val utf16Len = uleb()
        val out = StringBuilder(utf16Len.coerceAtMost(1024))
        var remaining = utf16Len
        while (remaining > 0 && p < buf.capacity()) {
            val a = buf.get(p++).toInt() and 0xFF
            when {
                a < 0x80 -> { out.append(a.toChar()); remaining-- }
                a and 0xE0 == 0xC0 -> {
                    val b = buf.get(p++).toInt() and 0xFF
                    out.append((((a and 0x1F) shl 6) or (b and 0x3F)).toChar()); remaining--
                }
                a and 0xF0 == 0xE0 -> {
                    val b = buf.get(p++).toInt() and 0xFF
                    val c = buf.get(p++).toInt() and 0xFF
                    out.append((((a and 0x0F) shl 12) or ((b and 0x3F) shl 6) or (c and 0x3F)).toChar()); remaining--
                }
                else -> { out.append('?'); remaining-- }
            }
        }
        return out.toString()
    }

    fun descriptorToJava(desc: String): String {
        val noArray = desc.trimStart('[')
        val base = when {
            noArray.startsWith("L") && noArray.endsWith(";") -> noArray.substring(1, noArray.length - 1)
            else -> return when (noArray) {
                "V" -> "void"; "Z" -> "boolean"; "B" -> "byte"; "S" -> "short"; "C" -> "char"; "I" -> "int"; "J" -> "long"; "F" -> "float"; "D" -> "double"
                else -> noArray
            } + if (desc.startsWith("[")) "[]" else ""
        }
        return base.replace('/', '.')
    }

    /** Memeriksa checksum Adler32 di header DEX (offset 8) — sekadar info integritas. */
    fun checksumValid(bytes: ByteArray): Boolean = runCatching {
        if (bytes.size < 12) return false
        val expected = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
        val adler = Adler32()
        adler.update(bytes, 12, bytes.size - 12)
        adler.value.toInt() == expected
    }.getOrDefault(false)
}
