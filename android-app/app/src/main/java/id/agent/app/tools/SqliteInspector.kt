package id.agent.app.tools

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/** Hasil inspeksi database SQLite. */
data class SqliteInspection(
    val ok: Boolean,
    val message: String,
    val tables: List<SqliteTable> = emptyList()
)

data class SqliteTable(val name: String, val sql: String, val rowCount: Int, val rows: List<List<String>>, val columns: List<String>)

/** Inspeksi file SQLite native memakai android.database.sqlite (read-only). */
object SqliteInspector {

    fun isSqlite(file: File): Boolean = runCatching {
        file.inputStream().use { it.readNBytes(16).toString(Charsets.US_ASCII) }
    }.getOrDefault("").startsWith("SQLite format 3")

    fun inspect(file: File, maxRows: Int = 20, tmpDir: File? = null): SqliteInspection {
        if (!file.isFile) return SqliteInspection(false, "File database tidak ditemukan: ${file.absolutePath}")
        if (!isSqlite(file)) return SqliteInspection(false, "File ini bukan database SQLite (header tidak dikenali).")
        var db: SQLiteDatabase? = null
        try {
            // Buka read-only; sebagian file perlu disalin dulu bila berada di folder read-only.
            db = runCatching { SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY) }.getOrNull()
            if (db == null) {
                val dir = (tmpDir ?: file.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: ".")).apply { mkdirs() }
                val tmp = File(dir, "rea_sqlite_${System.currentTimeMillis()}.db")
                file.copyTo(tmp, overwrite = true)
                db = SQLiteDatabase.openDatabase(tmp.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            }
            val tables = mutableListOf<SqliteTable>()
            val names = mutableListOf<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_metadata' ORDER BY name", null).use { c ->
                while (c.moveToNext()) names += c.getString(0)
            }
            for (name in names.take(60)) {
                val sql = runCatching {
                    db.rawQuery("SELECT sql FROM sqlite_master WHERE name = ?", arrayOf(name)).use { c -> if (c.moveToFirst()) c.getString(0) ?: "" else "" }
                }.getOrDefault("")
                val count = runCatching {
                    db.rawQuery("SELECT COUNT(*) FROM \"${name.replace("\"", "\"\"")}\"", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                }.getOrDefault(0)
                val rows = mutableListOf<List<String>>()
                var columns: List<String> = emptyList()
                runCatching {
                    db.rawQuery("SELECT * FROM \"${name.replace("\"", "\"\"")}\" LIMIT $maxRows", null).use { c ->
                        columns = c.columnNames.toList()
                        while (c.moveToNext()) rows += columns.map { col -> cell(c, col) }
                    }
                }
                tables += SqliteTable(name, sql, count, rows, columns)
            }
            return SqliteInspection(true, "Ditemukan ${tables.size} tabel.", tables)
        } catch (e: Exception) {
            return SqliteInspection(false, "Gagal membaca SQLite: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { db?.close() }
        }
    }

    private fun cell(c: Cursor, col: String): String {
        val idx = c.getColumnIndex(col)
        return when (c.getType(idx)) {
            Cursor.FIELD_TYPE_NULL -> "NULL"
            Cursor.FIELD_TYPE_INTEGER -> c.getLong(idx).toString()
            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(idx).toString()
            Cursor.FIELD_TYPE_BLOB -> "[blob ${runCatching { c.getBlob(idx)?.size ?: 0 }.getOrDefault(0)} byte]"
            else -> (c.getString(idx) ?: "").let { if (it.length > 80) it.take(80) + "…" else it }
        }
    }

    fun render(insp: SqliteInspection, maxChar: Int = 7000): String {
        if (!insp.ok) return insp.message
        val sb = StringBuilder(insp.message).append("\n\n")
        for (t in insp.tables) {
            sb.append("### Tabel: ${t.name} (${t.rowCount} baris)\n")
            sb.append("Kolom: ${t.columns.joinToString(", ")}\n")
            if (t.rows.isNotEmpty()) {
                sb.append("| ").append(t.columns.joinToString(" | ")).append(" |\n")
                sb.append("|").append(t.columns.joinToString("|") { "---" }).append("|\n")
                for (r in t.rows) sb.append("| ").append(r.joinToString(" | ") { it.replace("|", "\\|") }).append(" |\n")
            }
            sb.append("\n")
            if (sb.length > maxChar) break
        }
        return if (sb.length > maxChar) sb.toString().take(maxChar) + "\n… terpotong" else sb.toString()
    }

    /** Mencari file SQLite di dalam arsip APK/ZIP dan mengembalikan daftar nama entri. */
    fun sqliteEntriesIn(archive: File): List<String> = runCatching {
        ZipFile(archive).use { zip ->
            val out = mutableListOf<String>()
            val e = zip.entries()
            while (e.hasMoreElements()) {
                val en = e.nextElement()
                if (en.isDirectory) continue
                val n = en.name
                val likely = n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3") || n.contains("/databases/")
                if (!likely) continue
                val ok = runCatching {
                    val input = zip.getInputStream(en)
                    val header = ByteArray(16)
                    val read = input.read(header)
                    input.close()
                    read == 16 && String(header, Charsets.US_ASCII).startsWith("SQLite format 3")
                }.getOrDefault(false)
                if (ok) out += n
            }
            out
        }
    }.getOrDefault(emptyList())

    /** Mengubah hasil inspeksi menjadi JSON tersimpan untuk UI. */
    fun toJson(insp: SqliteInspection): JSONObject {
        val root = JSONObject().put("ok", insp.ok).put("message", insp.message)
        val arr = JSONArray()
        insp.tables.forEach { t ->
            val rows = JSONArray()
            t.rows.forEach { r -> rows.put(JSONArray(r)) }
            arr.put(JSONObject().put("name", t.name).put("sql", t.sql).put("rowCount", t.rowCount).put("columns", JSONArray(t.columns)).put("rows", rows))
        }
        root.put("tables", arr)
        return root
    }
}
