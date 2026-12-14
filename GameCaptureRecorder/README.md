# Game Capture Recorder

Project Android Kotlin untuk membangun APK melalui GitHub Actions.

## Status build awal
Build awal ini menyediakan:
- Persetujuan MediaProjection resmi dari Android.
- Pada Android 14+, meminta dialog pemilihan layar/aplikasi melalui `createConfigForUserChoice()` (ketersediaan pilihan bergantung OEM/OS).
- Rekaman video MP4 H.264, 1080p sesuai resolusi layar perangkat, 30 FPS target.
- Foreground service dan notifikasi STOP.
- Android 10+.

## Batasan yang belum diimplementasikan
- Audio game saja / filter UID belum diimplementasikan pada build awal.
- Shizuku belum diintegrasikan.
- Floating overlay, pause/resume, dan pemilihan game dari daftar belum diimplementasikan.
- MediaProjection tidak menjamin semua popup/overlay pihak lain hilang dari hasil rekaman.
- Game yang membatasi capture atau konten terlindungi mungkin menghasilkan layar hitam/tidak terekam.
- File tersimpan di folder privat aplikasi: Android/data/id.kafana.gamecapturerecorder/files/Movies.

Fitur-fitur tersebut memerlukan implementasi dan pengujian perangkat lebih lanjut. Jangan menganggap audio game terpisah sudah tersedia pada APK awal ini.

## Build
GitHub Actions menjalankan `gradle assembleDebug` pada setiap push ke `main`/`master`.
Unduh APK dari tab **Actions** > workflow **Android APK Build** > **Artifacts**.
