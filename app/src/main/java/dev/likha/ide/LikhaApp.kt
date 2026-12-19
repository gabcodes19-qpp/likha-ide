package dev.likha.ide

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import dev.likha.core.workspace.LikhaLocale

class LikhaApp : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LikhaLocale.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(AppPrefs(this).nightMode)
        CrashHandler.install(this)
    }
}
