package dev.likha.ide

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.materialswitch.MaterialSwitch
import dev.likha.core.workspace.LikhaLocale
import dev.likha.core.workspace.WorkspaceManager

/** Settings: default Tagalog/English language, Material You theme and AMOLED, editor font size, workspace root and about. */
class SettingsActivity : BaseActivity() {

    private val prefs by lazy { AppPrefs(this) }
    private var rootText: TextView? = null
    private var bindingLanguage = false
    private var bindingTheme = false
    private var bindingSwitches = false
    private var bindingUpdates = false
    private var reloading = false

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        val app = applicationContext
        Thread({
            val result = runCatching { WorkspaceManager.get(app).useSafRoot(uri) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.isSuccess) {
                    refreshRootUi()
                    Toast.makeText(this, R.string.workspace_root_changed, Toast.LENGTH_SHORT).show()
                } else {
                    val error = result.exceptionOrNull()
                    val reason = error?.message ?: error?.javaClass?.simpleName.orEmpty()
                    Toast.makeText(this, getString(R.string.workspace_root_failed, reason), Toast.LENGTH_LONG).show()
                }
            }
        }, "likha-settings-root").start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        setupEdgeToEdge(findViewById(R.id.root))

        findViewById<MaterialToolbar>(R.id.settings_toolbar).setNavigationOnClickListener { finish() }

        wireLanguage()
        wireTheme()
        wireSwitches()
        wireFontSize()
        wireWorkspaceRoot()
        wireAbout()
        wireUpdates()
    }

    private fun wireLanguage() {
        val group = findViewById<RadioGroup>(R.id.lang_group)
        bindingLanguage = true
        group.check(if (LikhaLocale.currentTag(this) == LikhaLocale.ENGLISH) R.id.rb_lang_en else R.id.rb_lang_tl)
        bindingLanguage = false
        group.setOnCheckedChangeListener { _, checkedId ->
            if (bindingLanguage) return@setOnCheckedChangeListener
            val tag = if (checkedId == R.id.rb_lang_en) LikhaLocale.ENGLISH else LikhaLocale.TAGALOG
            if (tag == LikhaLocale.currentTag(this)) return@setOnCheckedChangeListener
            LikhaLocale.setLanguage(applicationContext, tag)
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            startActivity(intent)
            finishAffinity()
        }
    }

    private fun wireTheme() {
        val group = findViewById<RadioGroup>(R.id.theme_group)
        bindingTheme = true
        group.check(
            when (prefs.themeMode) {
                AppPrefs.THEME_LIGHT -> R.id.rb_theme_light
                AppPrefs.THEME_DARK -> R.id.rb_theme_dark
                else -> R.id.rb_theme_system
            },
        )
        bindingTheme = false
        group.setOnCheckedChangeListener { _, checkedId ->
            if (bindingTheme) return@setOnCheckedChangeListener
            val mode = when (checkedId) {
                R.id.rb_theme_light -> AppPrefs.THEME_LIGHT
                R.id.rb_theme_dark -> AppPrefs.THEME_DARK
                else -> AppPrefs.THEME_SYSTEM
            }
            if (mode == prefs.themeMode) return@setOnCheckedChangeListener
            prefs.themeMode = mode
            reloading = true
            AppCompatDelegate.setDefaultNightMode(prefs.nightMode)
            Toast.makeText(this, R.string.settings_theme_reload, Toast.LENGTH_SHORT).show()
        }
    }

    private fun wireSwitches() {
        val amoled = findViewById<MaterialSwitch>(R.id.switch_amoled)
        val dynamic = findViewById<MaterialSwitch>(R.id.switch_dynamic)
        val note = findViewById<TextView>(R.id.dynamic_note)
        val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        bindingSwitches = true
        amoled.isChecked = prefs.amoled
        dynamic.isChecked = supportsDynamic && prefs.dynamicColor
        if (!supportsDynamic) {
            dynamic.isEnabled = false
            dynamic.alpha = 0.5f
            note.visibility = View.VISIBLE
        } else {
            note.visibility = View.GONE
        }
        bindingSwitches = false

        amoled.setOnCheckedChangeListener { _, checked ->
            if (bindingSwitches) return@setOnCheckedChangeListener
            prefs.amoled = checked
            reloadOnce()
        }
        dynamic.setOnCheckedChangeListener { _, checked ->
            if (bindingSwitches) return@setOnCheckedChangeListener
            prefs.dynamicColor = checked
            reloadOnce()
        }
    }

    private fun reloadOnce() {
        if (reloading) return
        reloading = true
        recreate()
    }

    private fun wireFontSize() {
        val seek = findViewById<SeekBar>(R.id.font_size_seek)
        val label = findViewById<TextView>(R.id.font_size_label)
        seek.max = (AppPrefs.MAX_FONT_SP - AppPrefs.MIN_FONT_SP).toInt()
        seek.progress = (prefs.fontSp - AppPrefs.MIN_FONT_SP).toInt().coerceIn(0, seek.max)
        val updateLabel: () -> Unit = {
            val sp = (AppPrefs.MIN_FONT_SP + seek.progress).toInt()
            label.text = getString(R.string.settings_font_size, sp)
        }
        updateLabel()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    prefs.fontSp = AppPrefs.MIN_FONT_SP + progress
                    updateLabel()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun wireWorkspaceRoot() {
        rootText = findViewById(R.id.settings_root_text)
        refreshRootUi()
        findViewById<View>(R.id.btn_settings_internal).setOnClickListener {
            val app = applicationContext
            Thread({
                WorkspaceManager.get(app).useInternalRoot()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    refreshRootUi()
                    Toast.makeText(this, R.string.workspace_root_internal_set, Toast.LENGTH_SHORT).show()
                }
            }, "likha-settings-root").start()
        }
        findViewById<View>(R.id.btn_settings_folder).setOnClickListener {
            runCatching { folderPicker.launch(null) }.onFailure {
                Toast.makeText(this, R.string.root_picker_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshRootUi() {
        val view = rootText ?: return
        val manager = WorkspaceManager.get(applicationContext)
        val storeLabel = manager.rootDisplayName()
        val resolved = if (manager.isUsingSaf()) storeLabel else getString(R.string.workspace_root_internal) + " · " + storeLabel
        view.text = getString(R.string.settings_root_current, resolved)
    }

    private fun wireAbout() {
        findViewById<TextView>(R.id.about_text).text = getString(R.string.settings_about_body, BuildConfig.VERSION_NAME)
        findViewById<View>(R.id.btn_repo).setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)))
            } catch (t: Throwable) {
                Toast.makeText(this, R.string.settings_link_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun wireUpdates() {
        val auto = findViewById<MaterialSwitch>(R.id.switch_update_auto)
        bindingUpdates = true
        auto.isChecked = prefs.autoCheckUpdates
        bindingUpdates = false
        auto.setOnCheckedChangeListener { _, checked ->
            if (bindingUpdates) return@setOnCheckedChangeListener
            prefs.autoCheckUpdates = checked
        }
        findViewById<View>(R.id.btn_check_updates).setOnClickListener {
            UpdatePrompt.checkNow(this)
        }
    }

    companion object {
        const val REPO_URL = "https://github.com/gabcodes19-qpp/likha-ide"
    }
}
