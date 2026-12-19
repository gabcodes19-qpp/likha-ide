package dev.likha.ide

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dev.likha.core.mcp.McpMode
import dev.likha.core.mcp.McpRuntime
import dev.likha.core.mcp.McpService
import dev.likha.core.mcp.McpSettings
import dev.likha.core.mcp.McpSettingsStore
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * AI / MCP tab: start and stop the LAN MCP foreground service, show the Streamable HTTP endpoint
 * as text + QR, edit port / access mode / allowed root / bearer token and read the audit log.
 */
class McpFragment : Fragment() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var worker: ExecutorService? = null
    private var appContext: Context? = null
    private var polling = false
    private var startingRequested = false
    private var lastQrUrl: String? = null
    private var lastAuditText: String? = null

    private lateinit var statusView: TextView
    private lateinit var statusDetail: TextView
    private lateinit var btnToggle: MaterialButton
    private lateinit var urlView: TextView
    private lateinit var urlExtra: TextView
    private lateinit var qrView: ImageView
    private lateinit var portLayout: TextInputLayout
    private lateinit var portInput: TextInputEditText
    private lateinit var modeGroup: RadioGroup
    private lateinit var rootLayout: TextInputLayout
    private lateinit var rootInput: TextInputEditText
    private lateinit var tokenInput: TextInputEditText
    private lateinit var btnSave: MaterialButton
    private lateinit var auditView: TextView

    private val pollRunnable = object : Runnable {
        override fun run() {
            refreshState()
            if (polling) mainHandler.postDelayed(this, 500L)
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            context?.let { Toast.makeText(it, R.string.mcp_notification_denied, Toast.LENGTH_SHORT).show() }
        }
        if (startingRequested) {
            startingRequested = false
            startServiceNow()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val app = requireContext().applicationContext
        appContext = app
        worker = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "likha-mcp-ui").apply { isDaemon = true } }

        statusView = view.findViewById(R.id.mcp_status)
        statusDetail = view.findViewById(R.id.mcp_status_detail)
        btnToggle = view.findViewById(R.id.btn_mcp_toggle)
        urlView = view.findViewById(R.id.mcp_url)
        urlExtra = view.findViewById(R.id.mcp_url_extra)
        qrView = view.findViewById(R.id.mcp_qr)
        portLayout = view.findViewById(R.id.mcp_port_layout)
        portInput = view.findViewById(R.id.mcp_port)
        modeGroup = view.findViewById(R.id.mcp_mode_group)
        rootLayout = view.findViewById(R.id.mcp_root_layout)
        rootInput = view.findViewById(R.id.mcp_allowed_root)
        tokenInput = view.findViewById(R.id.mcp_token)
        btnSave = view.findViewById(R.id.btn_save_mcp)
        auditView = view.findViewById(R.id.mcp_audit_log)

        loadSettingsIntoForm()

        btnToggle.setOnClickListener { toggleServer() }
        btnSave.setOnClickListener { saveAndApply() }
        view.findViewById<View>(R.id.btn_copy_url).setOnClickListener {
            ShareUtils.copyText(requireContext(), getString(R.string.mcp_url_label), urlView.text.toString())
        }
        view.findViewById<View>(R.id.btn_copy_token).setOnClickListener {
            ShareUtils.copyText(requireContext(), getString(R.string.mcp_token), tokenInput.text?.toString().orEmpty())
        }
        view.findViewById<View>(R.id.btn_regen_token).setOnClickListener {
            tokenInput.setText(McpSettingsStore(app).generateToken())
            Toast.makeText(requireContext(), R.string.mcp_token_regenerated, Toast.LENGTH_SHORT).show()
        }
        view.findViewById<View>(R.id.btn_clear_audit).setOnClickListener {
            McpRuntime.audit(app).clear()
            refreshAudit()
        }
        refreshState()
    }

    override fun onResume() {
        super.onResume()
        polling = true
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.post(pollRunnable)
    }

    override fun onPause() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
        super.onPause()
    }

    override fun onDestroyView() {
        polling = false
        mainHandler.removeCallbacksAndMessages(null)
        worker?.shutdownNow()
        worker = null
        super.onDestroyView()
    }

    private fun loadSettingsIntoForm() {
        val app = appContext ?: return
        val settings = McpRuntime.settings(app)
        portInput.setText(settings.port.toString())
        rootInput.setText(settings.allowedRoot)
        tokenInput.setText(settings.token)
        modeGroup.check(
            when (settings.mode) {
                McpMode.READ_WRITE -> R.id.mcp_mode_read_write
                McpMode.FULL -> R.id.mcp_mode_full
                McpMode.READ_ONLY -> R.id.mcp_mode_read_only
            },
        )
    }

    private fun selectedMode(): McpMode = when (modeGroup.checkedRadioButtonId) {
        R.id.mcp_mode_read_write -> McpMode.READ_WRITE
        R.id.mcp_mode_full -> McpMode.FULL
        else -> McpMode.READ_ONLY
    }

    private fun toggleServer() {
        if (McpRuntime.state().running) {
            stopServer()
        } else {
            requestStart()
        }
    }

    private fun requestStart() {
        val ctx = context ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            startingRequested = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startServiceNow()
        }
    }

    private fun startServiceNow() {
        val app = appContext ?: return
        try {
            ContextCompat.startForegroundService(app, McpService.startIntent(app))
        } catch (t: Throwable) {
            if (isAdded) {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.generic_error, t.message ?: t.javaClass.simpleName),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
        mainHandler.postDelayed({ if (isAdded) refreshState() }, 300L)
    }

    private fun stopServer() {
        val app = appContext ?: return
        McpRuntime.stop()
        runCatching { app.stopService(Intent(app, McpService::class.java)) }
        mainHandler.postDelayed({ if (isAdded) refreshState() }, 200L)
    }

    private fun saveAndApply() {
        val app = appContext ?: return
        val executor = worker ?: return
        portLayout.error = null
        rootLayout.error = null

        val port = portInput.text?.toString()?.trim()?.toIntOrNull()
        if (port == null || port < McpSettings.MIN_PORT || port > McpSettings.MAX_PORT) {
            portLayout.error = getString(R.string.mcp_port_invalid)
            return
        }
        val rawRoot = rootInput.text?.toString()?.trim().orEmpty()
        val sanitizedRoot = McpSettingsStore.sanitizeRoot(rawRoot)
        if (rawRoot.isNotEmpty() && sanitizedRoot.isEmpty()) {
            rootLayout.error = getString(R.string.mcp_root_invalid)
            return
        }
        val typedToken = tokenInput.text?.toString()?.trim().orEmpty()
        val token = if (typedToken.isNotEmpty()) typedToken else McpSettingsStore(app).generateToken()
        val settings = McpSettings(port = port, token = token, mode = selectedMode(), allowedRoot = sanitizedRoot)

        btnSave.isEnabled = false
        executor.execute {
            val result = runCatching { McpRuntime.applySettings(app, settings) }
            mainHandler.post {
                if (!isAdded || view == null) return@post
                btnSave.isEnabled = true
                val state = result.getOrNull()
                val error = result.exceptionOrNull()
                val message = when {
                    error != null -> getString(R.string.mcp_saved_restart_failed, error.message ?: error.javaClass.simpleName)
                    state == null -> getString(R.string.mcp_saved_idle)
                    state.running -> getString(R.string.mcp_saved_running)
                    state.error != null -> getString(R.string.mcp_saved_restart_failed, state.error)
                    else -> getString(R.string.mcp_saved_idle)
                }
                Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
                tokenInput.setText(settings.token)
                lastQrUrl = null
                refreshState()
            }
        }
    }

    private fun refreshAudit() {
        if (!isAdded || view == null || !::auditView.isInitialized) return
        val app = appContext ?: return
        val text = McpRuntime.audit(app).recentText(80).trim().ifEmpty { getString(R.string.mcp_audit_empty) }
        if (text != lastAuditText) {
            lastAuditText = text
            auditView.text = text
        }
    }

    private fun refreshState() {
        if (!isAdded || view == null || !::statusView.isInitialized) return
        val ctx = requireContext()
        val app = appContext ?: return
        val state = McpRuntime.state()

        val statusText = when {
            state.running -> getString(R.string.mcp_status_running)
            state.error != null -> getString(R.string.mcp_status_error, state.error)
            else -> getString(R.string.mcp_status_stopped)
        }
        statusView.text = statusText
        statusDetail.text = if (state.error != null && !state.running) {
            getString(R.string.mcp_status_error, state.error)
        } else {
            getString(R.string.mcp_status_line, statusText)
        }
        if (state.running) {
            btnToggle.text = getString(R.string.mcp_stop)
            btnToggle.setIconResource(R.drawable.ic_close)
        } else {
            btnToggle.text = getString(R.string.mcp_start)
            btnToggle.setIconResource(R.drawable.ic_play)
        }

        val url = McpRuntime.url(ctx)
        if (url != lastQrUrl) {
            lastQrUrl = url
            urlView.text = url
            val bitmap = ShareUtils.qrBitmap(url, 512, Color.BLACK, Color.WHITE)
            if (bitmap != null) {
                qrView.setImageBitmap(bitmap)
            } else {
                qrView.setImageResource(R.drawable.ic_qr)
            }
        }

        val ips = McpRuntime.localIpv4Addresses()
        val extras = if (ips.size > 1) ips.drop(1) else emptyList()
        if (extras.isEmpty()) {
            urlExtra.visibility = View.GONE
        } else {
            urlExtra.visibility = View.VISIBLE
            urlExtra.text = getString(R.string.mcp_url_extra, extras.joinToString(", "))
        }
        refreshAudit()
    }
}
