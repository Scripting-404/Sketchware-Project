package id.kafana.gamecapturerecorder

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val requestCode = 4102

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(42, 64, 42, 32)
            setBackgroundColor(0xFF10131A.toInt())
        }

        val title = TextView(this).apply {
            text = "GAME CAPTURE RECORDER"
            textSize = 23f
            setTextColor(0xFFFFFFFF.toInt())
        }
        val description = TextView(this).apply {
            text = "Rekam layar atau pilih satu aplikasi melalui dialog sistem Android.\n\nVersi awal: video MP4, kontrol melalui notifikasi. Audio game terpisah dan Shizuku belum diaktifkan pada build awal."
            textSize = 15f
            setTextColor(0xFFCBD5E1.toInt())
            setPadding(0, 24, 0, 28)
        }
        val start = Button(this).apply {
            text = "MULAI REKAM"
            setOnClickListener {
                try {
                    val captureIntent = if (Build.VERSION.SDK_INT >= 34) {
                        manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())
                    } else {
                        manager.createScreenCaptureIntent()
                    }
                    startActivityForResult(captureIntent, requestCode)
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Tidak dapat membuka izin perekaman: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        val note = TextView(this).apply {
            text = "Catatan: pemilihan aplikasi bergantung pada dukungan Android. Jika dialog hanya menawarkan seluruh layar, gunakan mode layar penuh."
            textSize = 13f
            setTextColor(0xFF94A3B8.toInt())
            setPadding(0, 20, 0, 0)
        }
        layout.addView(title)
        layout.addView(description)
        layout.addView(start)
        layout.addView(note)
        setContentView(layout)
    }

    @Deprecated("Deprecated by Android, retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == this.requestCode && resultCode == RESULT_OK && data != null) {
            val service = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_START
                putExtra(RecordingService.EXTRA_RESULT_CODE, resultCode)
                putExtra(RecordingService.EXTRA_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
            Toast.makeText(this, "Perekaman dimulai. Gunakan notifikasi untuk menghentikan.", Toast.LENGTH_LONG).show()
        }
    }
}
