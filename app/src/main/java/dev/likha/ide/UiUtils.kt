package dev.likha.ide

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small shared UI helpers used by fragments and dialogs. */
object UiUtils {

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    fun color(context: Context, attr: Int, fallback: Int): Int =
        MaterialColors.getColor(context, attr, fallback)

    fun templateLabel(context: Context, key: String): String = when (key.lowercase(Locale.US)) {
        "material3" -> context.getString(R.string.template_material3)
        "canvas" -> context.getString(R.string.template_canvas)
        "service" -> context.getString(R.string.template_service)
        else -> context.getString(R.string.template_blank)
    }

    fun formatTime(millis: Long): String =
        SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(millis))

    /** Programmatic borderless Material button used by the symbol and terminal key rows. */
    fun textButton(context: Context): MaterialButton {
        val button = MaterialButton(context)
        button.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        button.setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, 0xFF006B57.toInt()))
        button.elevation = 0f
        button.setStrokeWidth(0)
        button.isAllCaps = false
        button.minWidth = 0
        button.minimumWidth = 0
        button.setInsetTop(0)
        button.setInsetBottom(0)
        return button
    }
}
