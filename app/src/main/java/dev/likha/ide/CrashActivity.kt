package dev.likha.ide

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.appbar.MaterialToolbar

/** Readable crash screen with Copy, Share and Jump-to-Line actions. */
class CrashActivity : BaseActivity() {

    private var report: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_crash)
        setupEdgeToEdge(findViewById(R.id.crash_root))

        val toolbar = findViewById<MaterialToolbar>(R.id.crash_toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        val loaded = CrashHandler.readReport(this)
        if (loaded.isNullOrBlank()) {
            Toast.makeText(this, R.string.crash_no_report, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        report = loaded
        CrashHandler.clear(this)

        val lines = report.lines()
        val version = lines.firstOrNull { it.startsWith("Version:") }?.substringAfter("Version:")?.trim().orEmpty()
        val android = lines.firstOrNull { it.startsWith("Android:") }?.substringAfter("Android:")?.trim().orEmpty()
        val device = lines.firstOrNull { it.startsWith("Device:") }?.substringAfter("Device:")?.trim().orEmpty()
        val exception = lines.firstOrNull { it.startsWith("Exception:") }?.substringAfter("Exception:")?.trim()
            ?: lines.firstOrNull { it.isNotBlank() && !it.startsWith("Likha") }.orEmpty()

        findViewById<TextView>(R.id.crash_message).text = exception
        findViewById<TextView>(R.id.crash_info).text = getString(R.string.crash_app_info, version, android, device)
        findViewById<TextView>(R.id.crash_trace).text = report

        findViewById<Button>(R.id.btn_crash_copy).setOnClickListener {
            ShareUtils.copyText(this, getString(R.string.crash_title), report)
        }
        findViewById<Button>(R.id.btn_crash_share).setOnClickListener {
            ShareUtils.shareText(this, report, getString(R.string.crash_share_title))
        }
        findViewById<Button>(R.id.btn_crash_jump).setOnClickListener { jump() }
        findViewById<Button>(R.id.btn_crash_close).setOnClickListener { finish() }
    }

    private fun jump() {
        val location = CrashHandler.findLocation(report)
        if (location == null) {
            Toast.makeText(this, R.string.crash_no_location, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_JUMP_FILE, location.first)
            putExtra(MainActivity.EXTRA_JUMP_LINE, location.second)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
        finish()
    }
}
