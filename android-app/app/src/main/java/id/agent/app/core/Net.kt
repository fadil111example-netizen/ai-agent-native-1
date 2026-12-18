package id.agent.app.core

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Klien HTTP tunggal untuk seluruh aplikasi (provider AI, MCP, web, REA bridge). */
object Net {
    val JSON = "application/json; charset=utf-8".toMediaType()

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** Klien khusus streaming (tanpa batas baca agar model reasoning lama tidak terputus). */
    val streamHttp: OkHttpClient by lazy {
        http.newBuilder()
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    val shortHttp: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .build()
    }

    fun jsonBody(json: String) = json.toRequestBody(JSON)

    /** Mengubah error jaringan menjadi pesan Bahasa Indonesia yang bisa ditindaklanjuti. */
    fun friendlyError(t: Throwable): String = when (t) {
        is UnknownHostException -> "Tidak bisa menemukan server. Periksa URL Base URL atau koneksi internet."
        is ConnectException -> "Koneksi ditolak. Pastikan server/endpoint berjalan dan URL benar."
        is SocketTimeoutException -> "Waktu koneksi habis (timeout). Coba lagi atau periksa jaringan."
        is javax.net.ssl.SSLException -> "Gagal handshake SSL/TLS. Periksa alamat https dan sertifikat server."
        is IOException -> "Gangguan jaringan: ${t.message ?: t.javaClass.simpleName}"
        else -> t.message ?: t.javaClass.simpleName
    }

    /** Membaca pesan error dari body respons API (format Anthropic/OpenAI) bila ada. */
    fun describeHttpError(code: Int, body: String): String {
        val detail = runCatching {
            val o = org.json.JSONObject(body)
            val err = o.opt("error")
            when (err) {
                is org.json.JSONObject -> err.optString("message").ifBlank { err.toString() }
                is String -> err
                else -> o.optString("message").ifBlank { o.optString("detail") }
            }
        }.getOrDefault("").take(300)
        val hint = when (code) {
            400 -> "Permintaan ditolak (format tidak didukung endpoint ini)."
            401 -> "API key / auth token tidak valid atau kedaluwarsa."
            402 -> "Kredit/kuota provider habis."
            403 -> "Akses ditolak. Periksa izin API key atau region."
            404 -> "Endpoint atau model tidak ditemukan. Periksa Base URL dan nama model."
            405 -> "Metode tidak diizinkan endpoint ini. Coba ganti format protokol."
            413 -> "Permintaan terlalu besar."
            429 -> "Terlalu banyak permintaan / kuota dibatasi (rate limit). Coba lagi sebentar."
            500, 502, 503, 504, 529 -> "Server provider sedang bermasalah atau sibuk. Coba lagi."
            else -> "Permintaan gagal."
        }
        return "HTTP $code — $hint" + if (detail.isNotBlank()) " Detail: $detail" else ""
    }

    fun cancelQuietly(call: Call?) = runCatching { call?.cancel() }
}

/** Menambahkan header Authorization: Bearer bila token tidak kosong. */
fun Request.Builder.bearer(token: String?): Request.Builder =
    if (!token.isNullOrBlank()) header("Authorization", "Bearer ${token.trim()}") else this

/** Membaca isi respons sebagai teks (aman terhadap body null). */
fun Response.bodyText(): String = body?.string() ?: ""
