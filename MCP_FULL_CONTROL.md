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
