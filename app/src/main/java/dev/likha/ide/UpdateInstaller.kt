package dev.likha.ide

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.widget.Toast

/** Opens release pages and hands release APK downloads to the system DownloadManager. */
object UpdateInstaller {

    fun openRelease(context: Context, info: UpdateInfo): Boolean {
        val url = info.releaseUrl.ifBlank { UpdateChecker.RELEASES_URL }
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(
                    if (context !is android.app.Activity) Intent.FLAG_ACTIVITY_NEW_TASK else 0,
                ),
            )
            true
        } catch (t: Throwable) {
            Toast.makeText(context, R.string.update_open_failed, Toast.LENGTH_SHORT).show()
            false
        }
    }

    /**
     * Enqueues the release-signed APK in the public Downloads folder. Android's download
     * notification opens the package installer when the user taps it, so Likha never needs the
     * install-packages permission itself.
     */
    fun download(context: Context, info: UpdateInfo): Boolean {
        val url = info.apkUrl
        if (url.isNullOrBlank()) {
            Toast.makeText(context, R.string.update_no_apk, Toast.LENGTH_LONG).show()
            return openRelease(context, info)
        }
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        if (manager == null) {
            Toast.makeText(context, R.string.update_download_failed, Toast.LENGTH_LONG).show()
            return false
        }
        val safeName = (info.apkName ?: "Likha-${info.version}.apk")
            .replace(Regex("[^A-Za-z0-9._-]"), "-")
            .ifBlank { "Likha-${info.version}.apk" }
        return try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(context.getString(R.string.update_download_title, info.version))
                .setDescription(context.getString(R.string.update_downloading))
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
            manager.enqueue(request)
            Toast.makeText(context, R.string.update_download_started, Toast.LENGTH_LONG).show()
            true
        } catch (t: Throwable) {
            Toast.makeText(context, R.string.update_download_failed, Toast.LENGTH_LONG).show()
            false
        }
    }
}
