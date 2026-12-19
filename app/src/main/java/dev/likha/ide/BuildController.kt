package dev.likha.ide

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import dev.likha.core.builder.ApkBuilder
import dev.likha.core.workspace.ProjectRepository
import dev.likha.core.workspace.WorkspaceException
import dev.likha.core.workspace.WorkspaceManager
import java.io.File

/** One-tap on-device APK build dialog shared by the workspace and editor screens. */
object BuildController {

    fun show(context: Context, projectId: String) {
        val activityContext = context
        val appContext = context.applicationContext
        val content = LayoutInflater.from(activityContext).inflate(R.layout.dialog_build, null)
        val progress = content.findViewById<LinearProgressIndicator>(R.id.build_progress)
        val status = content.findViewById<TextView>(R.id.build_status)
        val detail = content.findViewById<TextView>(R.id.build_detail)
        status.text = activityContext.getString(R.string.build_progress, projectId)
        var result: ApkBuilder.BuildResult? = null

        val dialog = MaterialAlertDialogBuilder(activityContext)
            .setTitle(R.string.build_title)
            .setView(content)
            .setPositiveButton(R.string.build_install, null)
            .setNeutralButton(R.string.build_share, null)
            .setNegativeButton(R.string.build_finished, null)
            .setCancelable(false)
            .create()

        dialog.setOnShowListener {
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            val negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            positive.visibility = View.GONE
            neutral.visibility = View.GONE
            negative.isEnabled = false
            negative.setOnClickListener { dialog.dismiss() }
            positive.setOnClickListener {
                val built = result ?: return@setOnClickListener
                if (installApk(activityContext, built.apkFile)) dialog.dismiss()
            }
            neutral.setOnClickListener {
                val built = result ?: return@setOnClickListener
                ShareUtils.shareFile(
                    activityContext,
                    built.apkFile,
                    "application/vnd.android.package-archive",
                    activityContext.getString(R.string.build_share_title),
                )
                dialog.dismiss()
            }
        }
        dialog.show()

        val mainHandler = Handler(Looper.getMainLooper())
        Thread({
            val computed = runCatching {
                val store = WorkspaceManager.get(appContext).store()
                val project = ProjectRepository(store).read(projectId)
                    ?: throw WorkspaceException("Project not found: $projectId")
                ApkBuilder(appContext).build(store, project) { message ->
                    mainHandler.post {
                        if (dialog.isShowing) {
                            status.text = message
                            detail.text = message
                        }
                    }
                }
            }
            mainHandler.post {
                if (!dialog.isShowing) return@post
                val negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                val neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                negative.isEnabled = true
                progress.visibility = View.GONE
                val built = computed.getOrNull()
                if (built != null) {
                    result = built
                    dialog.setTitle(R.string.build_title_done)
                    status.text = activityContext.getString(
                        R.string.build_success,
                        built.packageName,
                        "v" + built.versionName,
                        ShareUtils.formatBytes(activityContext, built.sizeBytes),
                    )
                    detail.text = activityContext.getString(
                        R.string.build_detail,
                        activityContext.getString(R.string.build_path_label),
                        built.apkFile.absolutePath,
                        activityContext.getString(R.string.build_success_signed),
                        built.fileCount,
                        built.durationMs,
                    )
                    positive.visibility = View.VISIBLE
                    neutral.visibility = View.VISIBLE
                    negative.text = activityContext.getString(R.string.build_finished)
                } else {
                    val error = computed.exceptionOrNull()
                    dialog.setTitle(R.string.build_title_failed)
                    status.text = error?.message ?: error?.javaClass?.simpleName ?: "error"
                    detail.text = error?.stackTraceToString()?.lines()?.take(10)?.joinToString("\n").orEmpty()
                    negative.text = activityContext.getString(R.string.action_close)
                }
            }
        }, "likha-build").start()
    }

    private fun installApk(context: Context, file: File): Boolean {
        return try {
            val uri = ShareUtils.uriFor(context, file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            Toast.makeText(context, context.getString(R.string.build_no_installer), Toast.LENGTH_SHORT).show()
            false
        }
    }
}
