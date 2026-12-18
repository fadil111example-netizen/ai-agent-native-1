# Panduan Lengkap AI Agent All-in-One (Native Android)

Panduan ini menjelaskan cara membangun APK, memasangnya, menghubungkan provider AI, mengatur folder
proyek dan izin tool, memakai MCP, Skill, perintah kustom, serta REA Lab. **Semua berjalan di dalam
APK — tanpa cloud, Docker, Firebase, Gist, terowongan, dan tanpa wajib Termux.**

---

## 1. Ringkasan & Kebutuhan

- **Aplikasi**: satu APK Android (minSdk 26 / Android 8.0+, target Android 15). Kotlin + Jetpack Compose + Material 3.
- **Yang Anda butuhkan**: API key dari provider AI pilihan Anda (OpenRouter, DeepSeek, Z.AI GLM, MiniMax,
  Anthropic, atau endpoint OpenAI-compatible), atau server lokal Ollama / LM Studio.
- **Yang TIDAK dibutuhkan**: server cloud, database online, Node.js, Termux (Termux hanya opsional untuk REA Full).
- **Penyimpanan data**: seluruh riwayat sesi, provider, API key, izin, skill, dan pengaturan disimpan lokal
  di perangkat (Room/SQLite + SharedPreferences). Tidak ada data yang dikirim ke pihak ketiga selain
  provider AI dan server MCP yang Anda sendiri tambahkan.

---

## 2. Membangun APK (GitHub Actions)

> Kompilasi dilakukan di GitHub Actions (atau di komputer Anda). Perangkat Android hanya dipakai untuk
> mengunduh dan memasang APK.

### 2.1 Buat keystore (sekali saja)

Keystore dipakai untuk menandatangani APK. **Gunakan keystore yang sama setiap rilis** agar APK baru bisa
memperbarui APK lama tanpa uninstall. Simpan `agent.jks` dan sandinya sebagai cadangan.

```bash
export SANDI='SANDI_KAMU'
keytool -genkeypair -keystore agent.jks -storetype PKCS12 -alias agent \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$SANDI" -keypass "$SANDI" -dname "CN=agent"
keytool -list -keystore agent.jks -storepass "$SANDI"    # harus menampilkan alias "agent"
```

Jika memakai Termux di HP: `pkg install openjdk-17 gh git -y` (atau buat keystore di PC).

### 2.2 Unggah proyek & isi rahasia (secrets)

1. Buat repositori GitHub (boleh *private*), lalu push folder proyek ini ke branch `main`.
2. Isi tiga rahasia di **Settings → Secrets and variables → Actions**:

```bash
base64 -w0 agent.jks | gh secret set KEYSTORE_BASE64
printf '%s' "$SANDI" | gh secret set KEYSTORE_PASSWORD
gh secret set KEY_ALIAS -b agent
gh secret list      # harus ada KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS
```

Bisa juga lewat browser: salin hasil `base64 -w0 agent.jks` (satu baris panjang) ke rahasia `KEYSTORE_BASE64`.

### 2.3 Jalankan build

- Workflow `.github/workflows/build-apk.yml` berjalan otomatis setiap **push ke `main`** yang mengubah
  `android-app/**` atau file workflow.
- Manual: tab **Actions → build-apk → Run workflow**.
- Workflow akan: menyiapkan JDK 17, mengunduh keystore dari `KEYSTORE_BASE64`, menjalankan
  `gradle -p android-app assembleRelease`, mengunggah artefak **`apk`**, lalu membuat **Release** `v<N>`.

### 2.4 Unduh & pasang APK

- **Cara 1**: tab **Actions** → klik run terbaru → bagian *Artifacts* → unduh **`apk`** (berisi ZIP, ekstrak `app-release.apk`).
- **Cara 2**: tab **Releases** → pilih `v<N>` → unduh file `.apk` paling atas.
- Buka file APK di HP → izinkan **"Instal aplikasi tak dikenal / sumber ini"** → Instal.

### 2.5 Build lokal (opsional, di PC)

Butuh JDK 17 dan Android SDK (platform 35). Dari akar repositori:

```bash
# Linux/macOS
KEYSTORE_FILE=/path/agent.jks KEYSTORE_PASSWORD="$SANDI" KEY_ALIAS=agent \
  gradle -p android-app assembleRelease
```

atau buat `android-app/keystore.properties`:

```properties
storeFile=/path/agent.jks
password=SANDI_KAMU
alias=agent
```

Hasil: `android-app/app/build/outputs/apk/release/app-release.apk`. Tanpa keystore, build merilis APK
bertanda tangan debug (hanya untuk uji coba, tidak bisa memperbarui APK rilis).

---

## 3. Izin Awal Setelah Memasang

- **Notifikasi** (Android 13+): diminta saat pertama kali agent berjalan, agar notifikasi foreground
  "Agent sedang berjalan" tampil ketika layar dikunci.
- **Folder proyek**: pilih lewat tombol folder di layar Chat atau Pengaturan.
- **Akses Semua Berkas** (opsional, Android 11+): hanya perlu jika memakai **Path Langsung** ke luar
  folder yang dipilih via SAF.

---

## 4. Provider & Model (Fitur A)

Buka menu **Provider** (ikon steker di dock bawah).

1. Tekan **+** di kanan atas → pilih **Preset Cepat** (OpenRouter, DeepSeek, Z.AI GLM, MiniMax, Anthropic,
   Ollama, LM Studio) atau isi sendiri.
2. Isi:
   - **Nama Provider** — bebas, mis. `OpenRouter`.
   - **Base URL** — mis. `https://openrouter.ai/api/v1`, `https://api.deepseek.com`, `https://api.z.ai/api/paas/v4`,
     `https://api.anthropic.com`, `http://127.0.0.1:11434/v1` (Ollama).
   - **Protokol API** — **OpenAI Chat** (`/chat/completions`) atau **Anthropic Messages** (`/v1/messages`).
     Jika Base URL sudah berakhiran `/v1`, endpoint otomatis `{Base URL}/chat/completions`.
   - **API Key** — ditempel, bisa ditampilkan/disembunyikan dengan ikon mata.
   - **Header Tambahan** (opsional, satu per baris `Nama: Nilai`), mis. `HTTP-Referer: https://aplikasi-saya.id`.
3. Tekan **Test Koneksi** → status "Koneksi berhasil" + latensi + jumlah model.
4. Tekan **Fetch Models** → daftar model diambil dari provider. Buka **Pilih** pada **Model Utama**
   (untuk tugas agent & tool calling) dan **Model Cepat** (opsional, untuk tugas ringan). Ketik di
   kolom "Cari model…" untuk menyaring.
5. **Simpan Provider** → tekan **Jadikan Provider Aktif**.
6. Ulangi untuk menambah provider lain; provider aktif ditandai lencana **Aktif**.

**Contoh cepat**

| Provider | Base URL | Protokol | Model contoh |
|---|---|---|---|
| OpenRouter | `https://openrouter.ai/api/v1` | OpenAI Chat | `anthropic/claude-sonnet-4.5`, `deepseek/deepseek-chat` |
| DeepSeek | `https://api.deepseek.com` | OpenAI Chat | `deepseek-chat`, `deepseek-reasoner` |
| Z.AI GLM | `https://api.z.ai/api/paas/v4` | OpenAI Chat | `glm-4.6`, `glm-4.5-flash` |
| MiniMax | `https://api.minimax.io/v1` | OpenAI Chat | `MiniMax-M2` |
| Anthropic | `https://api.anthropic.com` | Anthropic Messages | `claude-sonnet-4-5`, `claude-haiku-4-5` |
| Ollama (lokal) | `http://127.0.0.1:11434/v1` | OpenAI Chat | model yang sudah di-`ollama pull` |
| LM Studio (lokal) | `http://127.0.0.1:1234/v1` | OpenAI Chat | model yang dimuat di LM Studio |

**Catatan**: Model Utama sebaiknya mendukung **tool calling** (function calling) agar agent dapat
memakai tool. Model Cepat dipakai untuk tugas ringan.

---

## 5. Folder Proyek & Akses Penyimpanan (Fitur B)

Agent hanya bekerja di dalam **folder proyek** yang Anda tunjuk (sandbox). Atur dari layar **Chat**
(tombol folder) atau **Pengaturan → Folder Proyek**:

- **Pilih Folder Proyek (SAF)** — *disarankan*. Memilih folder lewat pemilih folder Android; berlaku
  untuk semua folder yang bisa diakses pemilih (termasuk kartu SD). Tidak perlu izin khusus.
- **Path Langsung / SD Card** — mengetik path manual, mis. `/storage/emulated/0/Documents/proyek` atau
  `/storage/XXXX-XXXX/Proyek`. Untuk Android 11+ aktifkan dulu **Akses Semua Berkas** di Pengaturan
  (membuka halaman pengaturan Android untuk mengizinkan "Akses semua berkas").
- **Kosongkan Folder Proyek** — menghapus pilihan folder aktif.

Jika belum ada folder yang bisa diakses, agent memakai folder **sandbox** otomatis di penyimpanan
internal aplikasi. Daftar arsip (`.apk`, `.zip`, `.jar`, `.aar`) di folder proyek dapat ditemukan otomatis
oleh REA Lab.

---

## 6. Izin Tool & Mode Otonom (Fitur B)

Buka **Pengaturan → Izin Tool**. Setiap tool punya kebijakan sendiri:

- **Tanya** — agent berhenti dan menampilkan dialog persetujuan (isi perintah, diff hijau/merah, path)
  sebelum menjalankan tool.
- **Izinkan** — tool langsung dijalankan tanpa bertanya (berlaku untuk semua sesi).
- **Tolak** — agent tidak boleh memakai tool tersebut.

Sakelar **Auto-Izinkan Semua (Mode Otonom)** di **Pengaturan → Mode Agent** (juga bisa dinyalakan dari
banner di layar Chat) membuat semua tool berjalan otomatis tanpa dialog. Saat aktif, banner oranye
"Mode Otonom aktif" tampil di layar Chat — ketuk untuk mematikan.

Bawaan izin: `Read`, `Grep`, `Glob`, `ListDir`, `Audit`, `Archive`, `WebSearch`, `WebFetch` = **Izinkan**;
`Write`, `Edit`, `Shell`, `Rea`, `Mcp` = **Tanya**.

**Pengaturan Mode Agent lainnya**

- **Batas Langkah per Giliran** (4–80, bawaan 24): jumlah maksimum langkah tool dalam satu giliran.
  Jika habis, agent berhenti dan meminta Anda mengetik "lanjutkan".
- **Temperature** (0–1, bawaan 0.6): makin rendah makin fokus/ketat; makin tinggi makin kreatif.
- **Batas Output Tool** (1500–40000 karakter, bawaan 9000): output tool yang lebih panjang dipotong.
- **Instruksi Khusus untuk Agent**: ditambahkan ke system prompt setiap percakapan (jangan menaruh sandi/API key).

**Sesi & riwayat**: tombol riwayat di layar Chat membuka daftar sesi (tersimpan di Room/SQLite).
**Sesi Baru** membuat percakapan baru; pesan bisa dihapus dengan menekan lama/ikon hapus.

---

## 7. Chat & Lampiran (Fitur G)

- Tulis permintaan di kolom bawah, tekan **Kirim** (panah).
- Ketik **`/`** untuk memunculkan saran perintah kustom (mis. `/audit-apk`).
- Tombol **+** membuka lampiran: **Pilih Gambar**, **Pilih Berkas / ZIP / APK**, **Pilih Folder Proyek (SAF)**,
  **Path Langsung / SD Card…**, **Kosongkan Folder Proyek**.
- Selama agent bekerja: animasi berpikir, kartu tool (status, input, output, durasi), output **Shell**
  tampil live, perubahan **Edit** ditampilkan sebagai diff hijau (baris baru) / merah (baris dihapus).
- Jawaban dirender sebagai **Markdown** (judul, daftar, tabel, blok kode dengan highlight sintaks) dan
  tombol **Salin** pada kode/jawaban.
- Selama agent berjalan, tombol **Hentikan** (ikon stop) menghentikan proses; notifikasi foreground tetap tampil bila
  aplikasi diletakkan di latar belakang.
- Tema di **Pengaturan → Tampilan**: **Ikuti Sistem**, **Gelap**, atau **Terang** (Material 3 &
  Material You, efek kaca/glassmorphism).

---

## 8. Tool Native (Fitur C) — Tidak Ada Node.js

Semua tool berjalan native di dalam APK (Kotlin). AI memanggilnya otomatis sesuai kebutuhan.

| Tool | Fungsi | Izin bawaan |
|---|---|---|
| `Read` | Membaca file teks/kode dengan nomor baris | Izinkan |
| `Write` | Membuat file baru atau menimpa isi file | Tanya |
| `Edit` | Mengganti bagian spesifik file (diff hijau/merah) | Tanya |
| `Grep` | Pencarian teks/regex di folder proyek | Izinkan |
| `Glob` | Menemukan file dengan pola nama, mis. `**/*.kt` | Izinkan |
| `ListDir` | Menampilkan isi folder | Izinkan |
| `Audit` | Memindai proyek: API key hardcoded, kode berisiko | Izinkan |
| `Archive` | Melihat isi dan mengekstrak `.zip`, `.apk`, `.jar`, `.aar` | Izinkan |
| `Shell` | Perintah shell Android lewat `ProcessBuilder` (output live, batas waktu) | Tanya |
| `WebSearch` | Mencari informasi terbaru di internet | Izinkan |
| `WebFetch` | Mengambil halaman web lalu mengubahnya menjadi Markdown | Izinkan |
| `Rea` | REA Lab: analisis APK/DEX/Manifest/Sertifikat/SQLite/HAR/arsip | Tanya |
| `Mcp` | Memanggil tool dari server MCP aktif (mis. Context7) | Tanya |

**Catatan `Shell`**: dijalankan dengan `sh -c` di folder proyek, `HOME` diarahkan ke sandbox aplikasi,
`TMPDIR` ke folder kerja; waktu maksimum 3–120 detik. Perintah yang butuh root tidak tersedia.

---

## 9. REA Lab Dual-Engine (Fitur D)

Buka menu **REA Lab** di dock bawah.

### 9.1 REA Native (tanpa Termux)

1. **Pilih Target**: tempel path file `.apk/.zip/.jar/.aar` (relatif terhadap folder proyek atau path
   absolut), atau tekan ikon cari untuk memindai arsip di folder proyek, lalu pilih dari chip yang muncul.
2. **Pilih Aksi**:

   | Aksi | Keterangan |
   |---|---|
   | Ringkasan APK (`overview`) | struktur arsip, ukuran, jumlah entri, ringkasan |
   | Manifest (`manifest`) | decode biner `AndroidManifest.xml` (AXML): paket, versi, SDK, izin, activity, service, receiver, provider |
   | Sertifikat (`certs`) | sertifikat penandatangan APK (subject, issuer, masa berlaku, SHA-256) |
   | Statistik DEX (`dex_stats`) | jumlah `classes.dex`, kelas, method, field |
   | Cari Kelas (`classes`) | cari kelas berdasarkan kata kunci (mis. `MainActivity`, `okhttp3`) |
   | Method (`method`) | daftar method untuk kelas/paket tertentu |
   | String & URL (`strings`) | ekstrak string/URL/endpoint mencurigakan (opsional filter) |
   | Laporan Keamanan (`security`) | rangkuman temuan keamanan (izin berbahaya, cleartext, flag debug, dll.) |
   | SQLite (`sqlite`) | buka file database di dalam APK (mis. `assets/databases/app.db`) lalu tampilkan tabel/isi |
   | Analisa HAR (`har`) | analisis berkas `.har`: host, endpoint, status, header/query mencurigakan |
   | Ekstrak Arsip (`archive_extract`) | ekstrak APK/ZIP ke folder tujuan relatif di dalam folder proyek |

3. Untuk aksi yang butuh masukan, isi kolom yang muncul (Kata Kunci Kelas, Filter String, Entri SQLite,
   Folder Tujuan Ekstraksi).
4. Tekan **Jalankan Analisis** → hasil Markdown muncul di panel **3. Hasil Analisis** (bisa disalin).
   Tombol **Ulangi** menjalankan ulang permintaan terakhir.

AI juga dapat menjalankan aksi yang sama lewat tool `Rea` saat Mode Agent.

### 9.2 REA Full (Termux) — Opsional

Hanya perlu jika Anda ingin memakai `rea-agents` (`morluto/rea`, Node.js) untuk analisis yang lebih berat.
Tanpa Termux, seluruh fitur di 9.1 tetap berjalan.

1. Pasang **Termux** (versi F-Droid), lalu jalankan:

   ```
   pkg update && pkg upgrade -y
   pkg install nodejs-lts git python -y
   npm i -g rea-agents
   rea setup
   ```

2. `rea mcp` bawaan berbicara lewat **stdio**, sehingga tidak bisa dipanggil langsung oleh aplikasi
   Android. Jalankan **server HTTP MCP lokal** di port `7860` yang meneruskan permintaan ke `rea-agents`
   (bridge HTTP/SSE). Jika sudah memiliki skrip bridge sendiri, cukup jalankan di Termux:

   ```
   node ~/rea-bridge.js   # pastikan mendengarkan di http://127.0.0.1:7860
   ```

3. Di aplikasi, buka **REA Lab → tab "REA Full (Termux)"**. Pada kartu **Pengaturan Bridge**:
   - **Base URL Bridge**: `http://127.0.0.1:7860`
   - **API Key Bridge** (opsional): dikirim sebagai `Authorization: Bearer …`
   - Tekan **Simpan**, lalu **Tes Koneksi**. Status hijau menampilkan jumlah tool dan latensi, beserta
     endpoint aktif. Aplikasi otomatis mencoba `/mcp`, `/sse`, lalu base URL.
4. (Opsional) nyalakan **"Izinkan AI memakai REA Termux"** agar AI boleh memanggil bridge lewat tool `Rea`
   (`termux_tools` untuk mencari tool, `termux_call` untuk memanggilnya). Jika mati, Anda tetap bisa
   memanggilnya manual: **Muat Ulang Daftar Tool** → cari tool → isi **Tool Terpilih** dan **Argumen (JSON)**
   → **Panggil Tool**.

**Catatan penting**

- Daftar tool REA sangat besar; karena itu AI mencari dulu dengan `termux_tools`, lalu memanggil dengan `termux_call`.
- Bridge hanya mendengarkan di perangkat ini (`127.0.0.1`). **Jangan membuka port ke internet.**
- Tombol **Tampilkan Panduan Setup** di aplikasi menampilkan ringkasan langkah yang sama.

---

## 10. MCP Server Manager (Fitur E)

Buka menu **MCP**. MCP (Model Context Protocol) memungkinkan AI memakai tool dari server luar, misalnya
**Context7** untuk dokumentasi pustaka terbaru.

1. Tekan **+** → isi:
   - **Nama Server**: mis. `Context7`
   - **URL Endpoint (HTTP / SSE)**: mis. `https://mcp.context7.com/mcp`
   - **Header** (opsional, satu per baris `Nama: Nilai`):

     ```
     Authorization: Bearer sk-xxxx
     CONTEXT7_API_KEY: xxxx
     ```

     Context7 menerima `CONTEXT7_API_KEY: <kunci>` atau `Authorization: Bearer <kunci>`.
   - **Transport**: **Otomatis**, **HTTP**, atau **SSE**.
   - **Aktifkan server**: tool dari server ini dikirim ke model saat Mode Agent.
2. Tekan **Simpan & Tes Koneksi** (atau **Simpan Saja**). Aplikasi menghubungi server, menemukan tool
   (nama memakai format `mcp__<server>__<tool>`), lalu menyimpannya. Status gagal/berhasil tampil di kartu server.
3. Tekan **Lihat N tool** untuk mencari dan melihat daftar tool (tool *read-only* ditandai).
4. Saat chat, AI memanggil tool MCP lewat tool `Mcp` (`list`/`search`/`call`/`refresh`); izinnya mengikuti
   kebijakan tool `Mcp` (bawaan: Tanya).
5. Server bisa diedit, dinonaktifkan sementara, atau dihapus (ikon pensil/tempat sampah).

Contoh header untuk server yang memakai bearer token: `Authorization: Bearer <token>`.

---

## 11. Skill & Perintah Kustom (Fitur F)

Buka menu **Skill**.

### Skill (`skill.md`)

- Tab **Skill** → **+** untuk menulis skill baru (Nama, Deskripsi singkat, Isi Markdown), atau impor berkas
  `.md` dari penyimpanan (judul diambil dari heading pertama `# …`).
- Skill yang **aktif** (sakelar) disuntikkan ke system prompt di setiap percakapan — pakai untuk gaya kerja,
  konvensi proyek, template laporan, atau aturan khusus.
- Skill bisa diedit, dinonaktifkan, dan dihapus kapan saja.

Contoh isi `skill.md`:

```markdown
# Gaya Review Proyek Saya

- Selalu jelaskan temuan dalam bahasa Indonesia.
- Format temuan: Lokasi, Masalah, Dampak, Saran perbaikan.
- Jangan pernah menampilkan API key lengkap di jawaban.
```

### Perintah Kustom (`/perintah`)

- Tab **Perintah** → **+** untuk menambah perintah (Pemicu, Judul, Deskripsi, Isi Prompt, aktif).
- Pemicu ditulis tanpa garis miring (mis. `deploy-check`), otomatis menjadi `/deploy-check` di chat.
- Di dalam prompt, gunakan placeholder **`$ARGUMEN`** (juga menerima `$ARGUMENTS` atau `$ARG`) untuk teks
  yang diketik setelah perintah. Contoh: `/review ChatAgentScreen.kt` → `$ARGUMEN` diganti
  `ChatAgentScreen.kt`. Jika tidak ada placeholder, teks tambahan ditambahkan di akhir prompt.
- Ketik `/` di kolom chat untuk melihat saran perintah yang cocok.

Perintah bawaan (bisa diubah/dinonaktifkan):

| Perintah | Fungsi |
|---|---|
| `/audit-apk` | Audit keamanan APK (manifest, izin, sertifikat, string sensitif) |
| `/fix-bug` | Mencari akar masalah lalu memperbaiki bug |
| `/ringkas` | Ringkasan arsitektur dan struktur proyek |
| `/review` | Code review mendalam untuk file/kode pada `$ARGUMEN` |
| `/jelaskan` | Menjelaskan cara kerja kode pada `$ARGUMEN` secara bertahap |

---

## 12. Pemecahan Masalah (FAQ)

**Test Koneksi gagal / HTTP 401 atau 403** — API key salah, kedaluwarsa, atau tidak berhak atas model
tersebut. Periksa kembali key, spasi berlebih saat menempel, dan Base URL. Untuk Anthropic pastikan
protokol **Anthropic Messages**; untuk OpenRouter/DeepSeek/GLM/Ollama pilih **OpenAI Chat**.

**Fetch Models kosong / model tidak muncul** — sebagian provider tidak menyediakan endpoint daftar model
atau memblokir permintaan. Ketik nama model secara manual langsung di kolom **Model Utama** (dan **Model
Cepat**) dengan nama persis dari dokumentasi provider.

**HTTP 404 pada chat** — Base URL kemungkinan salah. Contoh benar: `https://api.deepseek.com`
(otomatis `/chat/completions`), `https://openrouter.ai/api/v1` (otomatis `/v1/chat/completions`),
`https://api.anthropic.com` (otomatis `/v1/messages`). Hindari menulis endpoint lengkap seperti
`.../chat/completions` di Base URL.

**HTTP 400 / model tidak mendukung tool** — pilih model yang mendukung function calling untuk Model Utama.
Model khusus penalaran atau model kecil tertentu bisa menolak tool.

**Tidak bisa membaca/menulis file di folder proyek** — pilih folder lewat **SAF** (paling aman), atau bila
memakai **Path Langsung** aktifkan **Akses Semua Berkas** (Android 11+) dan izinkan akses penyimpanan
(Android 8–10). Ingat: agent hanya boleh mengakses di dalam folder proyek.

**Agent berhenti dengan pesan "batas langkah tercapai"** — naikkan **Batas Langkah per Giliran** di
Pengaturan, atau ketik **"lanjutkan"** agar agent meneruskan pekerjaan dari titik terakhir.

**Agent berhenti saat layar dikunci** — pastikan izin **Notifikasi** diberikan dan notifikasi
"Agent sedang berjalan" muncul. Jangan mematikan aplikasi dari daftar recent apps saat agent bekerja.

**Dialog persetujuan tidak muncul / agent menunggu terus** — periksa kebijakan izin tool: tool berstatus
**Tanya** akan menunggu jawaban Anda di dialog. Pilih **Izinkan** untuk menjalankan, **Tolak** untuk
melewati, atau nyalakan **Mode Otonom**.

**Shell gagal / perintah tidak ditemukan** — shell memakai `sh` Android standar tanpa root; sebagian
perintah Linux tidak tersedia. Periksa pesan error di kartu output tool.

**Error 429 / kuota habis** — tunggu sebentar atau ganti model/provider. Cek saldo/kuota di dasbor provider.

**REA Lab: file APK tidak ditemukan** — pastikan path relatif terhadap folder proyek atau path absolut
yang bisa diakses; tekan ikon cari untuk memindai arsip di folder proyek, atau ekstrak/dorong APK ke
folder proyek terlebih dahulu.

**REA Termux: tidak terhubung** — pastikan Termux masih berjalan, bridge mendengarkan di
`http://127.0.0.1:7860`, Base URL tanpa garis miring di akhir, dan API Key bridge (bila ada) benar.
Coba **Tes Koneksi** ulang; aplikasi mencoba `/mcp`, `/sse`, lalu base URL.

**Server MCP gagal mengambil tool** — periksa URL (harus HTTPS atau `http://127.0.0.1`), header
(penulisan `Nama: Nilai`), dan transport (**Otomatis** biasanya cukup). Untuk Context7 gunakan
`https://mcp.context7.com/mcp` dan header `CONTEXT7_API_KEY: <kunci>`.

**Perintah kustom tidak muncul** — pastikan pemicu aktif (sakelar) dan diketik persis setelah `/` tanpa spasi,
mis. `/review file.kt`. Teks setelah perintah otomatis menggantikan `$ARGUMEN`.

**APK baru gagal memperbarui APK lama ("aplikasi tidak terpasang")** — APK ditandatangani dengan keystore
berbeda. Gunakan `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` yang sama seperti rilis sebelumnya,
atau uninstall APK lama sekali saja (riwayat sesi di perangkat akan hilang).

**Build GitHub Actions gagal** — buka run yang gagal → *build-apk* → log langkah yang merah. Penyebab umum:
secret `KEYSTORE_BASE64`/`KEYSTORE_PASSWORD`/`KEY_ALIAS` belum diisi atau sandi keystore salah.

**Ganti tema / tampilan** — **Pengaturan → Tampilan → Ikuti Sistem / Gelap / Terang**.

---

## 13. Privasi & Keamanan

- API key, token MCP, riwayat chat, skill, dan pengaturan disimpan **hanya di perangkat**.
- Data hanya dikirim ke: (1) provider AI yang Anda pilih, (2) server MCP yang Anda tambahkan, (3) situs
  yang diakses lewat `WebSearch`/`WebFetch`, dan (4) bridge lokal `127.0.0.1` bila dipakai.
- Aplikasi mengizinkan koneksi HTTP biasa (`usesCleartextTraffic`) agar Ollama/LM Studio/bridge lokal di
  perangkat dapat dipakai. Untuk provider internet selalu gunakan **HTTPS**.
- Jangan membagikan tangkapan layar yang memuat API key; gunakan ikon mata untuk menyembunyikannya.

