package dev.likha.ide

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowCompat
import com.google.android.material.color.DynamicColors
import dev.likha.core.workspace.LikhaLocale

/** Base for every screen: Tagalog-first locale wrapping, AMOLED/dynamic themes and edge-to-edge. */
abstract class BaseActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LikhaLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = AppPrefs(this)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (prefs.amoled && night) {
            setTheme(R.style.Theme_Likha)
            theme.applyStyle(R.style.ThemeOverlay_Likha_Amoled, true)
        }
        super.onCreate(savedInstanceState)
        if (prefs.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { DynamicColors.applyToActivityIfAvailable(this) }
        }
    }

    /** Draws behind system bars and pads [root] for system bars and the IME. */
    protected fun setupEdgeToEdge(root: View) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val controller = WindowInsetsControllerCompat(window, root)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime(),
            )
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }
}
