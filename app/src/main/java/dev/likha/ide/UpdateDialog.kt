package dev.likha.ide

import android.app.Activity
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.LayoutInflater
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The animated "new release" sheet. Notes come straight from the GitHub Release body, with light
 * Markdown formatting, and the primary action downloads the release-signed APK.
 */
object UpdateDialog {

    fun show(activity: Activity, info: UpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return
        val prefs = AppPrefs(activity)
        val content = LayoutInflater.from(activity).inflate(R.layout.dialog_update, null)
        val primary = MaterialColors.getColor(activity, com.google.android.material.R.attr.colorPrimary, 0xFF006B57.toInt())
        val tertiary = MaterialColors.getColor(activity, com.google.android.material.R.attr.colorTertiary, 0xFFFFC857.toInt())
        val onSurface = MaterialColors.getColor(activity, com.google.android.material.R.attr.colorOnSurface, 0xFF171D1B.toInt())

        content.findViewById<UpdateHeroView>(R.id.update_hero).setPalette(primary, tertiary, onSurface)
        content.findViewById<TextView>(R.id.update_title).text =
            activity.getString(R.string.update_title, info.version)
        content.findViewById<TextView>(R.id.update_current).text =
            activity.getString(R.string.update_current, BuildConfig.VERSION_NAME)
        val released = info.publishedAt.take(10).takeIf { Regex("\\d{4}-\\d{2}-\\d{2}").matches(it) }
        val size = if (info.apkSize > 0) ShareUtils.formatBytes(activity, info.apkSize) else null
        content.findViewById<TextView>(R.id.update_meta).text = when {
            released != null && size != null -> activity.getString(R.string.update_meta, released, size)
            released != null -> activity.getString(R.string.update_meta_no_size, released)
            size != null -> activity.getString(R.string.update_meta_size_only, size)
            else -> info.title
        }
        val notes = info.notes.ifBlank { activity.getString(R.string.update_notes_empty) }
        content.findViewById<TextView>(R.id.update_notes).text =
            formatNotes(activity, notes, primary, tertiary)
        content.findViewById<MaterialCheckBox>(R.id.update_skip).isChecked = false

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(content)
            .setPositiveButton(
                if (info.apkUrl != null) R.string.update_download else R.string.update_release_page,
                null,
            )
            .setNeutralButton(R.string.update_release_page, null)
            .setNegativeButton(R.string.update_later, null)
            .setCancelable(true)
            .create()

        dialog.window?.attributes?.windowAnimations = R.style.Animation_Likha_Update

        dialog.setOnShowListener {
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            val negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            val skip = content.findViewById<MaterialCheckBox>(R.id.update_skip)
            positive.setOnClickListener {
                if (info.apkUrl != null) {
                    if (skip.isChecked) prefs.skippedUpdate = info.version
                    UpdateInstaller.download(activity, info)
                    dialog.dismiss()
                } else {
                    UpdateInstaller.openRelease(activity, info)
                }
            }
            neutral.setOnClickListener {
                UpdateInstaller.openRelease(activity, info)
            }
            if (info.apkUrl == null) neutral.visibility = View.GONE
            negative.setOnClickListener { dialog.dismiss() }
            animateIn(content, listOf(positive, neutral, negative))
        }
        dialog.setOnDismissListener {
            if (content.findViewById<MaterialCheckBox>(R.id.update_skip).isChecked) {
                prefs.skippedUpdate = info.version
            }
        }
        dialog.show()
    }

    private fun animateIn(content: View, buttons: List<View>) {
        val hero = content.findViewById<View>(R.id.update_hero)
        val ordered = listOf(
            hero,
            content.findViewById<View>(R.id.update_kicker),
            content.findViewById<View>(R.id.update_title),
            content.findViewById<View>(R.id.update_meta),
            content.findViewById<View>(R.id.update_current),
            content.findViewById<View>(R.id.update_notes_header),
            content.findViewById<View>(R.id.update_notes_scroll),
            content.findViewById<View>(R.id.update_skip),
        )
        ordered.forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = dp(view, 16f)
            if (view === hero) {
                view.scaleX = 0.86f
                view.scaleY = 0.86f
                view.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(40L)
                    .setDuration(620L)
                    .setInterpolator(OvershootInterpolator(1.1f))
                    .start()
            } else {
                view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(120L + index * 55L)
                    .setDuration(340L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
        buttons.forEachIndexed { index, button ->
            button.alpha = 0f
            button.animate()
                .alpha(1f)
                .setStartDelay(520L + index * 60L)
                .setDuration(260L)
                .start()
        }
    }

    private fun dp(view: View, value: Float): Float = value * view.resources.displayMetrics.density

    /**
     * Converts the small Markdown subset used in release notes into readable spans. Headings become
     * bold accent text, bullets get a coloured marker, and inline bold/code markers are removed.
     */
    fun formatNotes(activity: Activity, markdown: String, headingColor: Int, codeColor: Int): CharSequence {
        val out = SpannableStringBuilder()
        var inCode = false
        for (rawLine in markdown.lines()) {
            val trimmed = rawLine.trimEnd()
            if (trimmed.trimStart().startsWith("```")) {
                inCode = !inCode
                continue
            }
            if (inCode) {
                appendInline(out, trimmed, codeColor, codeColor, monospace = true)
                out.append('\n')
                continue
            }
            when {
                trimmed.startsWith("### ") -> appendHeading(out, trimmed.removePrefix("### "), 1.06f, headingColor)
                trimmed.startsWith("## ") -> appendHeading(out, trimmed.removePrefix("## "), 1.14f, headingColor)
                trimmed.startsWith("# ") -> appendHeading(out, trimmed.removePrefix("# "), 1.2f, headingColor)
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    val body = trimmed.drop(2)
                    val start = out.length
                    out.append("• ")
                    out.setSpan(ForegroundColorSpan(codeColor), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    appendInline(out, stripLinks(body), headingColor, codeColor)
                    out.append('\n')
                }
                trimmed.matches(Regex("^\\d+\\.\\s+.*")) -> {
                    val marker = trimmed.takeWhile { it != ' ' }
                    val body = trimmed.substringAfter(' ')
                    val start = out.length
                    out.append(marker).append("  ")
                    out.setSpan(ForegroundColorSpan(codeColor), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    appendInline(out, stripLinks(body), headingColor, codeColor)
                    out.append('\n')
                }
                trimmed.isBlank() -> {
                    if (out.length > 0 && !out.endsWith("\n\n")) out.append('\n')
                }
                trimmed.startsWith("> ") -> {
                    val start = out.length
                    appendInline(out, stripLinks(trimmed.removePrefix("> ")), headingColor, codeColor)
                    out.setSpan(StyleSpan(Typeface.ITALIC), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.append('\n')
                }
                else -> {
                    appendInline(out, stripLinks(trimmed), headingColor, codeColor)
                    out.append('\n')
                }
            }
        }
        while (out.length > 0 && out[out.length - 1] == '\n') out.delete(out.length - 1, out.length)
        return out
    }

    private fun appendHeading(out: SpannableStringBuilder, text: String, scale: Float, color: Int) {
        if (out.length > 0 && !out.endsWith("\n")) out.append('\n')
        val start = out.length
        appendInline(out, stripLinks(text), color, color)
        out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.setSpan(RelativeSizeSpan(scale), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.setSpan(ForegroundColorSpan(color), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.append('\n')
    }

    private fun stripLinks(text: String): String =
        text.replace(Regex("\\[([^\\]]+)]\\(([^)]+)\\)"), "\$1")

    private fun appendInline(
        out: SpannableStringBuilder,
        text: String,
        boldColor: Int,
        codeColor: Int,
        monospace: Boolean = false,
    ) {
        if (monospace) {
            val start = out.length
            out.append(text)
            out.setSpan(TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(ForegroundColorSpan(codeColor), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return
        }
        val pattern = Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`")
        var cursor = 0
        for (match in pattern.findAll(text)) {
            if (match.range.first > cursor) out.append(text, cursor, match.range.first)
            val bold = match.groups[1]
            if (bold != null) {
                val start = out.length
                out.append(bold.value)
                out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(ForegroundColorSpan(boldColor), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                val code = match.groups[2]?.value.orEmpty()
                val start = out.length
                out.append(code)
                out.setSpan(TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(ForegroundColorSpan(codeColor), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) out.append(text, cursor, text.length)
    }
}
