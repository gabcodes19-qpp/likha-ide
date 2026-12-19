package dev.likha.ide

import android.app.Activity
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Entry points for checking GitHub Releases. Automatic checks run at most once every 12 hours;
 * manual checks always hit the network and always give feedback.
 */
object UpdatePrompt {

    private const val CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
    private val checking = AtomicBoolean(false)

    fun autoCheck(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val prefs = AppPrefs(activity)
        if (!prefs.autoCheckUpdates) return
        val now = System.currentTimeMillis()
        if (now - prefs.lastUpdateCheck in 0L until CHECK_INTERVAL_MS) return
        check(activity, manual = false)
    }

    fun checkNow(activity: Activity) {
        check(activity, manual = true)
    }

    private fun check(activity: Activity, manual: Boolean) {
        if (!checking.compareAndSet(false, true)) {
            if (manual) Toast.makeText(activity, R.string.update_checking, Toast.LENGTH_SHORT).show()
            return
        }
        if (manual) Toast.makeText(activity, R.string.update_checking, Toast.LENGTH_SHORT).show()
        Thread({
            val result = UpdateChecker.fetchLatest(BuildConfig.VERSION_NAME)
            activity.runOnUiThread {
                checking.set(false)
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val prefs = AppPrefs(activity)
                prefs.lastUpdateCheck = System.currentTimeMillis()
                result.onSuccess { info ->
                    val newer = UpdateChecker.isNewer(info.version, BuildConfig.VERSION_NAME)
                    when {
                        newer && info.version == prefs.skippedUpdate -> {
                            if (manual) {
                                Toast.makeText(
                                    activity,
                                    activity.getString(R.string.update_skipped, info.version),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        newer -> UpdateDialog.show(activity, info)
                        manual -> Toast.makeText(
                            activity,
                            activity.getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }.onFailure { error ->
                    if (manual) {
                        val reason = error.message ?: error.javaClass.simpleName
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.update_check_failed, reason),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }, "likha-update-check").apply {
            isDaemon = true
            start()
        }
    }
}
