# AI Agent All-in-One — 100% Native Android

Asisten coding agentik bergaya **Claude Code** yang berjalan **sepenuhnya di dalam satu APK Android**.
Tidak ada server cloud, Docker, Firebase, Gist, terowongan, atau backend Node.js. Anda cukup memasukkan
API key provider AI milik sendiri (OpenRouter, DeepSeek, Z.AI GLM, MiniMax, Anthropic, OpenAI-compatible,
Ollama, LM Studio) lalu mulai bekerja: AI dapat membaca/menulis file, menjalankan shell, menelusuri web,
menganalisis APK/DEX/SQLite/HAR, memanggil server MCP, dan memakai Skill/Perintah kustom.

> **Semua teks, pesan, panduan, dan system prompt berbahasa Indonesia.**

```
┌──────────────────────────── SATU APK (Kotlin + Jetpack Compose + Material 3) ───────────────────────────┐
│  UI (state-based, tanpa Navigation Compose)                                                            │
│    Chat · Provider · MCP · Skill/Perintah · REA Lab · Pengaturan                                      │
│         │                                                                                              │
│  AppViewModel ──► AgentEngine (loop tool-calling, approval, riwayat Room/SQLite)                       │
│                     ├─► LlmStreamClient (OkHttp SSE: OpenAI Chat Completions / Anthropic Messages)      │
│                     ├─► AgentToolExecutor (Read/Write/Edit/Grep/Glob/ListDir/Audit/Archive/Shell/      │
│                     │      WebSearch/WebFetch/Rea/Mcp)                                                 │
│                     ├─► NativeReaEngine (AXML, DEX, sertifikat, string/URL, SQLite, HAR, arsip)         │
│                     ├─► TermuxReaBridge (opsional: bridge HTTP MCP lokal 127.0.0.1:7860)               │
│                     ├─► McpClientManager (HTTP/SSE MCP, mis. Context7)                                  │
│                     └─► SkillCommandManager (skill.md + /perintah)                                      │
│  Room (riwayat sesi & pesan) · SharedPreferences (provider, izin, skill, pengaturan)                    │
│  AgentService (foreground dataSync) agar agent tetap berjalan saat layar dikunci                        │
└─────────────────────────────────────────────────────────────────────────────────────────────────────────┘
```

## Fitur Utama

| | Fitur | Ringkasan |
|---|---|---|
| **A** | Multi-Provider Manager | Preset OpenRouter, DeepSeek, Z.AI GLM, MiniMax, Anthropic, Ollama, LM Studio, Custom. Atur Base URL, API Key, protokol (OpenAI / Anthropic), header tambahan, **Tes Koneksi**, **Ambil Model** + pencarian/penyaring, pilih **Model Utama** & **Model Cepat**. |
| **B** | Izin & Sesi | Izin granular per tool (Tanya / Izinkan / Tolak) + sakelar **Auto-Izinkan Semua (Mode Otonom)**. Banyak sesi (Room/SQLite), buat sesi baru, hapus pesan. Folder kerja via SAF, path langsung, atau opsi **Akses Semua Berkas** (Android 11+). |
| **C** | Tool Native | `Read`, `Write`, `Edit` (diff hijau/merah di bubble), `Audit`, `Grep`, `Glob`, `ListDir`, `Archive` (zip/apk/jar/aar), `Shell` (ProcessBuilder, output live), `WebSearch`, `WebFetch` (HTML→Markdown), `Rea`, `Mcp`. Tanpa Node.js. |
| **D** | REA Lab Dual-Engine | **Native**: struktur APK/ZIP, decode AXML `AndroidManifest.xml`, kelas & method `classes.dex`, sertifikat, string/URL/endpoint, SQLite, `.har`, ekstrak arsip. **Termux (opsional)**: bridge penuh `morluto/rea` lewat `http://127.0.0.1:7860`. |
| **E** | MCP Server Manager | Tambah server (Nama, URL HTTP/SSE, header `Authorization: Bearer …` / `CONTEXT7_API_KEY`), **Tes & Ambil Tools**, lalu AI dapat memanggil tool tersebut saat chat. |
| **F** | Skill & Perintah | Skill `skill.md` (impor/tulis, aktif/nonaktif) disuntikkan ke system prompt. Perintah kustom dengan `$ARGUMEN`, bawaan: `/audit-apk`, `/fix-bug`, `/ringkas`, `/review`, `/jelaskan`. |
| **G** | UI/UX Mewah | Material 3 Compose, tema Ikuti Sistem/Gelap/Terang, glassmorphism, animasi berpikir elegan, Markdown + tabel + highlight kode + tombol Copy, lampiran gambar/berkas/ZIP-APK/folder, notifikasi foreground. |

## Build APK (GitHub Actions — disarankan)

Workflow `.github/workflows/build-apk.yml` otomatis membangun APK setiap push ke `main` (folder `android-app/**`).

1. **Buat keystore sekali saja** (simpan `agent.jks` + sandi sebagai cadangan; keystore yang sama wajib dipakai agar APK baru bisa memperbarui APK lama):

   ```bash
   export SANDI='SANDI_KAMU'
   keytool -genkeypair -keystore agent.jks -storetype PKCS12 -alias agent \
     -keyalg RSA -keysize 4096 -validity 10000 \
     -storepass "$SANDI" -keypass "$SANDI" -dname "CN=agent"
   ```

2. **Isi tiga rahasia repositori** (Settings → Secrets and variables → Actions):

   ```bash
   base64 -w0 agent.jks | gh secret set KEYSTORE_BASE64
   printf '%s' "$SANDI" | gh secret set KEYSTORE_PASSWORD
   gh secret set KEY_ALIAS -b agent
   ```

   Di HP tanpa `gh`/`keytool`: buat keystore di PC, atau unggah base64 lewat menu rahasia GitHub.

3. **Push / jalankan workflow**: `git push origin main` atau Actions → **build-apk** → *Run workflow*.
4. **Unduh APK**: tab **Actions** → pilih run terbaru → artefak **`apk`**, atau tab **Releases** → `v<N>` → file `.apk`.
5. Pasang di Android 8.0+ (minSdk 26), izinkan "Instal dari sumber ini".

Build lokal (opsional, butuh JDK 17 + Android SDK): `gradle -p android-app assembleRelease` dengan env
`KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, atau file `android-app/keystore.properties`
(`storeFile`, `password`, `alias`).

## Mulai Cepat

1. **Provider** → pilih preset → tempel API Key → **Tes Koneksi** → **Ambil Model** → pilih Model Utama & Cepat → **Jadikan Provider Aktif**.
2. **Pengaturan** → pilih **Folder Proyek** (SAF disarankan) atau **Path Langsung**; aktifkan **Akses Semua Berkas** bila perlu.
3. (Opsional) **Pengaturan → Izin Tool** atau nyalakan **Mode Otonom**; **MCP** → tambah Context7 `https://mcp.context7.com/mcp`; **Skill** → impor `skill.md`.
4. **Chat** → tulis permintaan, ketik `/` untuk perintah kustom, lampirkan gambar/berkas/ZIP-APK/folder, atau buka **REA Lab** untuk analisis APK.

Panduan langkah demi langkah (termasuk MCP, Skill, REA Termux, dan pemecahan masalah) ada di **[PANDUAN.md](PANDUAN.md)**.

## Struktur Repositori

```
android-app/                         Modul aplikasi Android (Kotlin 2.0.21, AGP 8.7.3, Compose BOM 2024.12.01)
  app/src/main/java/id/agent/app/
    core/    AgentEngine, LlmStreamClient, AgentService, McpClientManager, SystemPrompt, …
    data/    Models, PrefsStore, SessionDatabase (Room)
    rea/     NativeReaEngine, AxmlDecoder, DexParser, ApkSignatureVerifier, StringExtractor, TermuxReaBridge
    tools/   AgentToolExecutor, WorkspaceRouter, ArchiveReader, WebTools, SqliteInspector, HarAnalyzer
    ui/      AppRoot, AppViewModel, theme/, components/, screens/
  app/src/main/AndroidManifest.xml, res/
.github/workflows/build-apk.yml      CI build + rilis otomatis
PANDUAN.md                           Panduan lengkap berbahasa Indonesia
```
