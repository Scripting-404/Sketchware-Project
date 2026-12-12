# Sketchware MCP – Full Control (relay v1.1.0)

Menambah 31 tool baru di atas 9 tool lama. Semua perubahan data tetap lewat persetujuan (Allow/Deny)
kecuali "Full Control" dinyalakan di layar MCP Relay.

## Cara pasang (Termux)
    cd ~/Sketchware-Project
    unzip -o /sdcard/Download/Sketchware-MCP-FullControl-update.zip -d .
    git add -A && git commit -m "MCP full control" && git push origin main   # GitHub Actions membuat APK
    bash deploy_relay.sh        # worker yang sama (sketchware-mcp), pairing tidak hilang
Setelah APK baru terpasang: buka layar MCP Relay > Connect, lalu di AI refresh daftar tool connector.

## Tool baru
Proyek & blok : read_project_data, write_project_data (view, logic, library, resource, file), list_project_backups,
                restore_project_data, close_project_editor, open_in_app
Izin & library: get/set_permissions, get_libraries, set_library, list_local_libraries
Aset          : list_resources, add_resource (image/sound), write_binary_file, set_app_icon
Info proyek   : update_project_info, get_project_settings, set_project_setting
Pengamanan    : get/set_security_config (ProGuard/R8, shrink, obfuscate, optimize, StringFog, aturan custom)
Global        : read/write_system_data (custom block, palette, komponen, warna)
Build & log   : build_project, get_build_status, cancel_build, get_compile_log, get_logcat

## Mengikuti kerja AI
- Setiap tool memasang notifikasi "AI is working: ..." yang membuka layar terkait (kode, editor blok, izin, library, build, log).
- Saat Anda membuka layar MCP Relay, aplikasi langsung melompat ke yang terakhir dikerjakan AI (bisa dimatikan).
- Opsi "Open that screen by itself" membuka layarnya otomatis; butuh izin "Display over other apps".

## Alur edit blok yang aman
1. close_project_editor(save=true)  2. read_project_data(section=logic)  3. write_project_data (isi lengkap)
4. open_in_app(target=events)       Backup otomatis di data/<id>/mcp_backup.

## Yang harus diuji di HP (belum dikompilasi di sini)
- Build dari CI: kode baru belum pernah dikompilasi (tidak ada Android SDK di lingkungan saya; sintaks sudah dicek).
- Format permission (nama penuh atau pendek) mengikuti isi file yang ada; cek di Permission Manager.
- Edit blok = edit teks file `logic`; formatnya harus dibaca dulu oleh AI. File rusak bisa dipulihkan lewat restore_project_data.
- Android 10+ bisa memblokir pembukaan layar dari latar belakang; build_project tetap jalan setelah Sketchware dibuka sekali.
- Install APK tetap butuh satu ketukan konfirmasi dari Android.
- Belum ada: Event manager global, import/export proyek, dan font (hanya daftar).

## Identitas perangkat permanen (relay v1.2.0)
- Aplikasi tidak lagi memakai kunci acak yang hilang saat uninstall. Kuncinya diturunkan dari ANDROID_ID perangkat
  (HMAC-SHA256, ANDROID_ID tidak pernah dikirim mentah), jadi install ulang APK tetap dikenali worker.
- Berubah hanya jika HP di-factory reset, atau APK ditandatangani dengan kunci (keystore) yang berbeda.
- Migrasi otomatis: instalasi lama mengirim kunci lamanya sekali (header X-Legacy-Key), worker memindahkannya ke identitas baru.
- URUTAN: 1) bash deploy_relay.sh  2) pasang APK baru (timpa, jangan uninstall dulu).
- Jika sudah terlanjur uninstall sebelum update: worker menolak (403). Deploy ulang dengan nama worker baru, atau hapus data
  Durable Object di dashboard Cloudflare, lalu sambungkan lagi.

## Deploy langsung dari aplikasi (tanpa Termux)
Layar MCP Relay > "DEPLOY / UPDATE WORKER FROM THIS PHONE" (juga ada di layar "Setup guide & worker code").
Formulir:
- Jenis      : Update Worker yang sudah ada (isi alamat workers.dev-nya) atau Worker baru (isi nama).
- Sumber kode: kode dari aplikasi (versi bawaan atau salinan yang Anda edit & SAVE) atau dari website (URL file worker.js; link
               github.com/.../blob/... otomatis diubah ke raw).
- Cloudflare : API token (template "Edit Cloudflare Workers") + Account ID. Token boleh disimpan terenkripsi (opsional).
Sebelum upload ada konfirmasi berisi nama Worker, ukuran, versi, dan SHA-256 kode. Update menolak jika Worker tidak ada,
Worker baru menolak jika namanya sudah dipakai (tidak menimpa tanpa sengaja). Setelah sukses, alamat Worker otomatis tersimpan
di aplikasi dan tombol CONNECT NOW tersedia.
Catatan keamanan: Worker meneruskan perintah AI ke HP Anda, jadi hanya upload kode dari sumber yang Anda percaya.

## Paket UI (tahap 2: Sketchware Next)
- Nama aplikasi: Sketchware Next. Ikon baru (gradien indigo-cyan, simbol "next" »), adaptive + themed icon.
- Sidebar: satu entri MCP (relay ada di dalam layar MCP), Profile, System language, Animations & effects.
- Tombol kembali pada layar tambahan sudah diperbaiki (toolbar mengganti listener yang dipasang sebelum setSupportActionBar).
- Animasi seluruh interaksi: efek tekan (tombol/kartu/baris menyusut lalu memantul), animasi daftar masuk, animasi isi layar
  saat dibuka, plus transisi layar; semua bisa diatur (3 tingkat intensitas) di Animations & effects.
- Tema: sudut komponen Material lebih bulat (14/20/28dp).
- Profile: nama, username (gratis sekali, lalu maks. 2x per 30 hari), foto; lokal di HP.
- System language: bahasa bawaan (Inggris, Turki, Persia, Pashto) + 80an bahasa lain yang diterjemahkan Google Translate untuk
  seluruh teks aplikasi (internet sekali), disimpan di HP, lalu dipakai offline. Bisa dilanjutkan jika terhenti. RTL otomatis.
  Batas: dialog/pop-up/toast bisa tetap Inggris; terjemahan mesin tidak sempurna; memakai endpoint gratis tidak resmi.

## Paket UI (tahap 3)
- Ikon: logo S pen-nib asli dipertahankan, label PRO menjadi NEXT, latar gradien biru yang lebih modern + efek kaca.
- Nama: semua teks "Sketchware Pro" di string aplikasi (semua bahasa) menjadi "Sketchware Next".
- Tab Profile dihapus.
- Halaman tambahan (MCP relay/deploy/guide, System language, Animations, Custom theme, Installation mode) memakai komponen baru:
  kartu membulat, tombol Material beranimasi, kolom input dengan garis aktif, daftar masuk bertahap.
- Settings > Custom theme: 12 palet aksen + mode gelap hitam pekat (AMOLED). Butuh Android 10+.
- Settings > Installation mode: System installer / Shizuku / Root. Jika mode tidak tersedia, otomatis memakai installer sistem.
  Pengguna lama yang mengaktifkan "install with root" tetap dianggap mode Root sampai memilih mode baru.
