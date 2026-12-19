package dev.likha.core.lua

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.appbar.MaterialToolbar
import com.luajava.LuaObject
import com.luajava.LuaState
import kotlin.math.roundToInt

/**
 * A compact, safe layout-table engine for `.aly` files and Lua `loadlayout{...}` calls.
 * It deliberately renders a documented set of Material/Android widgets instead of executing
 * arbitrary reflection during previews.
 */
object LayoutRenderer {

    data class Table(
        val array: List<Any?>,
        val attributes: Map<String, Any?>,
    )

    private data class Rendered(val view: View, val attrs: Map<String, Any?>)

    private val widgetAliases: Map<String, String> = mapOf(
        "LinearLayout" to "android.widget.LinearLayout",
        "FrameLayout" to "android.widget.FrameLayout",
        "ScrollView" to "android.widget.ScrollView",
        "HorizontalScrollView" to "android.widget.HorizontalScrollView",
        "TextView" to "android.widget.TextView",
        "Button" to "com.google.android.material.button.MaterialButton",
        "MaterialButton" to "com.google.android.material.button.MaterialButton",
        "EditText" to "android.widget.EditText",
        "TextInputLayout" to "com.google.android.material.textfield.TextInputLayout",
        "TextInputEditText" to "com.google.android.material.textfield.TextInputEditText",
        "ImageView" to "androidx.appcompat.widget.AppCompatImageView",
        "Switch" to "com.google.android.material.switchmaterial.SwitchMaterial",
        "SwitchMaterial" to "com.google.android.material.switchmaterial.SwitchMaterial",
        "CheckBox" to "com.google.android.material.checkbox.MaterialCheckBox",
        "MaterialCheckBox" to "com.google.android.material.checkbox.MaterialCheckBox",
        "RadioButton" to "com.google.android.material.radiobutton.MaterialRadioButton",
        "ProgressBar" to "android.widget.ProgressBar",
        "CircularProgressIndicator" to "com.google.android.material.progressindicator.CircularProgressIndicator",
        "LinearProgressIndicator" to "com.google.android.material.progressindicator.LinearProgressIndicator",
        "SeekBar" to "android.widget.SeekBar",
        "MaterialCardView" to "com.google.android.material.card.MaterialCardView",
        "CardView" to "com.google.android.material.card.MaterialCardView",
        "MaterialToolbar" to "com.google.android.material.appbar.MaterialToolbar",
        "Toolbar" to "com.google.android.material.appbar.MaterialToolbar",
        "RecyclerView" to "androidx.recyclerview.widget.RecyclerView",
        "FloatingActionButton" to "com.google.android.material.floatingactionbutton.FloatingActionButton",
        "Chip" to "com.google.android.material.chip.Chip",
        "ChipGroup" to "com.google.android.material.chip.ChipGroup",
        "Space" to "android.widget.Space",
        "View" to "android.view.View",
    )

    /**
     * Parse an `.aly` layout literal and render it to a View using a short-lived Lua engine.
     * Syntax errors are thrown as [IllegalArgumentException] so previews can recover gracefully.
     */
    fun renderAly(context: Context, text: String, ids: MutableMap<String, View>? = null): View {
        val engine = Lua53Engine(LuaEngineRequest(context = context, installLayoutBridge = true))
        engine.open()
        try {
            val trimmed = text.trim().trimEnd(';', ',', '\n', '\r')
            val code = "local __view = loadlayout({\n$trimmed\n})\n__likha_capture(__view)"
            return engine.evaluateLayout(code, "=layout.aly")
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (t: Throwable) {
            throw IllegalArgumentException(t.message ?: "Invalid layout table", t)
        } finally {
            engine.close()
        }
    }

    fun readTable(lua: LuaState, idx: Int): Table {
        // Resolve negative indices before pushing anything: the table must stay addressable
        // while iteration pushes key/value pairs (and recurses into nested tables).
        val tableIndex = if (idx < 0) lua.getTop() + idx + 1 else idx
        val numeric = sortedMapOf<Long, Any?>()
        val attrs = LinkedHashMap<String, Any?>()
        lua.pushNil()
        while (lua.next(tableIndex) != 0) {
            if (lua.isNumber(-2)) {
                val k = lua.toInteger(-2)
                numeric[k] = readValue(lua, -1)
            } else if (lua.isString(-2)) {
                val key = lua.toString(-2)
                attrs[key] = readAttrValue(lua, -1, key)
            }
            lua.pop(1)
        }
        return Table(numeric.values.toList(), attrs)
    }

    private fun readAttrValue(lua: LuaState, idx: Int, key: String): Any? {
        if ((key == "onClick" || key == "onLongClick" || key == "onCheckedChange" || key == "onItemClick") &&
            (lua.isTable(idx) || lua.isFunction(idx))
        ) {
            return lua.getLuaObject(idx)
        }
        return readValue(lua, idx)
    }

    private fun readValue(lua: LuaState, idx: Int): Any? = when {
        lua.isNil(idx) -> null
        lua.isBoolean(idx) -> lua.toBoolean(idx)
        lua.isString(idx) -> lua.toString(idx)
        lua.isNumber(idx) -> if (lua.isInteger(idx)) lua.toInteger(idx) else lua.toNumber(idx)
        lua.isTable(idx) -> readTable(lua, idx)
        lua.isFunction(idx) -> lua.getLuaObject(idx)
        lua.isObject(idx) -> runCatching { lua.getObjectFromUserdata(idx) }.getOrNull()
        else -> null
    }

    fun resolveClass(value: Any?): Class<*> {
        if (value is Class<*>) return value
        val raw = value?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) throw IllegalArgumentException("Layout table must start with a widget class")
        val fqcn = widgetAliases[raw] ?: raw
        return try {
            Class.forName(fqcn)
        } catch (e: ClassNotFoundException) {
            throw IllegalArgumentException("Unsupported widget '$raw'")
        }
    }

    fun render(context: Context, table: Table, ids: MutableMap<String, View>? = null): View {
        val node = renderNode(context, table, ids)
        node.view.layoutParams = FrameLayout.LayoutParams(pickWidth(node.attrs), pickHeight(node.attrs))
        return node.view
    }

    private fun renderNode(context: Context, table: Table, ids: MutableMap<String, View>?): Rendered {
        if (table.array.isEmpty()) throw IllegalArgumentException("Layout table is missing its widget class")
        val clazz = resolveClass(table.array.first())
        val view = instantiate(context, clazz)
        val attrs = table.attributes
        applyBase(context, view, attrs, ids)

        val children = table.array.drop(1).filterNotNull()
        if (view is ScrollView || view is HorizontalScrollView) {
            val wrapper = LinearLayout(context)
            wrapper.orientation = if (view is HorizontalScrollView) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            wrapper.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            for (childValue in children) {
                val childTable = childValue as? Table ?: throw IllegalArgumentException("Children must be layout tables")
                val child = renderNode(context, childTable, ids)
                wrapper.addView(child.view, makeLayoutParams(wrapper, child.attrs))
            }
            if (view is ScrollView) {
                view.addView(wrapper, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            } else {
                (view as HorizontalScrollView).addView(wrapper, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        } else if (view is ViewGroup) {
            for (childValue in children) {
                val childTable = childValue as? Table ?: throw IllegalArgumentException("Children must be layout tables")
                val child = renderNode(context, childTable, ids)
                view.addView(child.view, makeLayoutParams(view, child.attrs))
            }
        } else if (children.isNotEmpty()) {
            throw IllegalArgumentException("${clazz.simpleName} cannot contain child views")
        }
        return Rendered(view, attrs)
    }

    private fun instantiate(context: Context, clazz: Class<*>): View {
        return try {
            clazz.getConstructor(Context::class.java).newInstance(context) as View
        } catch (e: Exception) {
            throw IllegalArgumentException("Cannot create ${clazz.simpleName}: ${e.cause?.message ?: e.message}")
        }
    }

    private fun applyBase(context: Context, view: View, attrs: Map<String, Any?>, ids: MutableMap<String, View>?) {
        val res = context.resources
        val density = res.displayMetrics.density
        val scaled = res.displayMetrics.scaledDensity

        (attrs["id"] as? String)?.let {
            ids?.put(it, view)
            view.tag = it
        }
        attrs["alpha"]?.let { view.alpha = it.toFloatSafe(1f) }
        attrs["enabled"]?.let { view.isEnabled = it.toBoolSafe(true) }
        attrs["visibility"]?.let {
            view.visibility = when (it.toString().lowercase()) {
                "invisible", "4" -> View.INVISIBLE
                "gone", "8" -> View.GONE
                else -> View.VISIBLE
            }
        }
        attrs["contentDescription"]?.let { view.contentDescription = it.toString() }
        attrs["elevation"]?.let { view.elevation = it.toDimension(density) }
        attrs["minHeight"]?.let { view.minimumHeight = it.toDimension(density).toInt() }
        attrs["background"]?.let { setBackground(context, view, it, attrs["cornerRadius"], null) }
        attrs["backgroundColor"]?.let { setBackground(context, view, it, attrs["cornerRadius"], null) }

        val pad = attrs["padding"]?.toDimension(density)?.toInt()
        val padH = attrs["paddingHorizontal"]?.toDimension(density)?.toInt()
        val padV = attrs["paddingVertical"]?.toDimension(density)?.toInt()
        if (pad != null) view.setPadding(pad, pad, pad, pad)
        if (padH != null) view.setPadding(padH, view.paddingTop, padH, view.paddingBottom)
        if (padV != null) view.setPadding(view.paddingLeft, padV, view.paddingRight, padV)
        attrs["paddingLeft"]?.let { view.setPadding(it.toDimension(density).toInt(), view.paddingTop, view.paddingRight, view.paddingBottom) }
        attrs["paddingTop"]?.let { view.setPadding(view.paddingLeft, it.toDimension(density).toInt(), view.paddingRight, view.paddingBottom) }
        attrs["paddingRight"]?.let { view.setPadding(view.paddingLeft, view.paddingTop, it.toDimension(density).toInt(), view.paddingBottom) }
        attrs["paddingBottom"]?.let { view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, it.toDimension(density).toInt()) }
        attrs["paddingStart"]?.let { view.setPaddingRelative(it.toDimension(density).toInt(), view.paddingTop, view.paddingEnd, view.paddingBottom) }
        attrs["paddingEnd"]?.let { view.setPaddingRelative(view.paddingStart, view.paddingTop, it.toDimension(density).toInt(), view.paddingBottom) }

        when (view) {
            is LinearLayout -> {
                view.orientation = when (attrs["orientation"]?.toString()?.lowercase()) {
                    "horizontal", "0", "h" -> LinearLayout.HORIZONTAL
                    else -> LinearLayout.VERTICAL
                }
                attrs["gravity"]?.let { view.gravity = parseGravity(it) }
                attrs["weightSum"]?.let { view.weightSum = it.toFloatSafe(1f) }
            }
        }

        if (view is TextView) {
            attrs["text"]?.let { view.text = it.toString() }
            attrs["hint"]?.let { view.hint = it.toString() }
            attrs["textSize"]?.let {
                val value = it.toFloatSafe(14f)
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, value)
            }
            (attrs["textColor"] ?: attrs["textColorHint"])?.let { color ->
                val c = parseColor(color)
                if (c != null) view.setTextColor(c)
            }
            attrs["textStyle"]?.let {
                val s = it.toString().lowercase()
                val bold = "bold" in s
                val italic = "italic" in s
                val style = when {
                    bold && italic -> Typeface.BOLD_ITALIC
                    bold -> Typeface.BOLD
                    italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
                view.setTypeface(view.typeface, style)
            }
            attrs["gravity"]?.let { view.gravity = parseGravity(it) }
            attrs["singleLine"]?.let { view.isSingleLine = it.toBoolSafe(false) }
            attrs["maxLines"]?.let { view.maxLines = it.toString().toIntOrNull() ?: Int.MAX_VALUE }
            attrs["minLines"]?.let { view.minLines = it.toString().toIntOrNull() ?: 0 }
            attrs["allCaps"]?.let { view.isAllCaps = it.toBoolSafe(false) }
            attrs["letterSpacing"]?.let { view.letterSpacing = it.toFloatSafe(0f) }
            attrs["ellipsize"]?.let {
                view.ellipsize = when (it.toString().lowercase()) {
                    "start" -> android.text.TextUtils.TruncateAt.START
                    "middle" -> android.text.TextUtils.TruncateAt.MIDDLE
                    "end" -> android.text.TextUtils.TruncateAt.END
                    "marquee" -> android.text.TextUtils.TruncateAt.MARQUEE
                    else -> null
                }
            }
            if (view is EditText) {
                attrs["inputType"]?.let { view.inputType = parseInputType(it.toString()) }
                attrs["textPassword"]?.let { if (it.toBoolSafe(false)) view.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
            }
        }
        if (view is MaterialButton) {
            attrs["cornerRadius"]?.let { view.cornerRadius = it.toDimension(density).toInt() }
            attrs["iconGravity"]?.let { view.iconGravity = if (it.toString() == "start") MaterialButton.ICON_GRAVITY_START else MaterialButton.ICON_GRAVITY_TEXT_START }
            attrs["strokeWidth"]?.let { view.strokeWidth = it.toDimension(density).toInt() }
        }
        if (view is MaterialCardView) {
            attrs["cardCornerRadius"]?.let { view.radius = it.toDimension(density) }
            attrs["cornerRadius"]?.let { view.radius = it.toDimension(density) }
            attrs["cardElevation"]?.let { view.cardElevation = it.toDimension(density) }
            attrs["strokeWidth"]?.let { view.strokeWidth = it.toDimension(density).toInt() }
            attrs["strokeColor"]?.let { parseColor(it)?.let { c -> view.strokeColor = c } }
            attrs["cardBackgroundColor"]?.let { parseColor(it)?.let { c -> view.setCardBackgroundColor(c) } }
            attrs["checkable"]?.let { view.isCheckable = it.toBoolSafe(false) }
            attrs["checked"]?.let { view.isChecked = it.toBoolSafe(false) }
        }
        if (view is MaterialToolbar) {
            attrs["title"]?.let { view.title = it.toString() }
            attrs["subtitle"]?.let { view.subtitle = it.toString() }
            attrs["titleCentered"]?.let { view.isTitleCentered = it.toBoolSafe(false) }
        }
        if (view is TextInputLayout) {
            attrs["hint"]?.let { view.hint = it.toString() }
            attrs["helperText"]?.let { view.helperText = it.toString() }
            attrs["errorEnabled"]?.let { view.isErrorEnabled = it.toBoolSafe(false) }
            attrs["boxBackgroundMode"]?.let {
                view.boxBackgroundMode = when (it.toString().lowercase()) {
                    "filled" -> TextInputLayout.BOX_BACKGROUND_FILLED
                    "none" -> TextInputLayout.BOX_BACKGROUND_NONE
                    else -> TextInputLayout.BOX_BACKGROUND_OUTLINE
                }
            }
        }
        if (view is CompoundButton) {
            attrs["checked"]?.let { view.isChecked = it.toBoolSafe(false) }
            attrs["text"]?.let { view.text = it.toString() }
        }
        if (view is ProgressBar) {
            attrs["max"]?.let { view.max = it.toString().toIntOrNull() ?: 100 }
            attrs["progress"]?.let { view.progress = it.toString().toIntOrNull() ?: 0 }
            attrs["indeterminate"]?.let { view.isIndeterminate = it.toBoolSafe(false) }
        }
        if (view is LinearProgressIndicator) {
            attrs["progress"]?.let { view.setProgressCompat(it.toString().toIntOrNull() ?: 0, true) }
            attrs["indeterminate"]?.let { view.isIndeterminate = it.toBoolSafe(false) }
        }
        if (view is CircularProgressIndicator) {
            attrs["progress"]?.let { view.setProgressCompat(it.toString().toIntOrNull() ?: 0, true) }
            attrs["indeterminate"]?.let { view.isIndeterminate = it.toBoolSafe(false) }
        }
        if (view is SeekBar) {
            attrs["max"]?.let { view.max = it.toString().toIntOrNull() ?: 100 }
            attrs["progress"]?.let { view.progress = it.toString().toIntOrNull() ?: 0 }
        }
        if (view is ImageView) {
            attrs["scaleType"]?.let {
                view.scaleType = when (it.toString().lowercase()) {
                    "center" -> ImageView.ScaleType.CENTER
                    "centercrop", "center_crop" -> ImageView.ScaleType.CENTER_CROP
                    "centerinside", "center_inside" -> ImageView.ScaleType.CENTER_INSIDE
                    "fitxy", "fit_xy" -> ImageView.ScaleType.FIT_XY
                    "fitstart" -> ImageView.ScaleType.FIT_START
                    "fitend" -> ImageView.ScaleType.FIT_END
                    else -> ImageView.ScaleType.FIT_CENTER
                }
            }
        }
        attrs["onClick"]?.let { value ->
            if (value is LuaObject) {
                try {
                    view.setOnClickListener(value.createProxy(View.OnClickListener::class.java) as View.OnClickListener)
                } catch (e: Exception) {
                    throw IllegalArgumentException("onClick handler is invalid: ${e.message}")
                }
            }
        }
        attrs["onLongClick"]?.let { value ->
            if (value is LuaObject) {
                try {
                    view.setOnLongClickListener(value.createProxy(View.OnLongClickListener::class.java) as View.OnLongClickListener)
                } catch (e: Exception) {
                    throw IllegalArgumentException("onLongClick handler is invalid: ${e.message}")
                }
            }
        }
        if (view is CompoundButton) {
            attrs["onCheckedChange"]?.let { value ->
                if (value is LuaObject) {
                    try {
                        view.setOnCheckedChangeListener(value.createProxy(CompoundButton.OnCheckedChangeListener::class.java) as CompoundButton.OnCheckedChangeListener)
                    } catch (e: Exception) {
                        throw IllegalArgumentException("onCheckedChange handler is invalid: ${e.message}")
                    }
                }
            }
        }
    }

    private fun setBackground(context: Context, view: View, value: Any?, cornerRadius: Any?, fallback: Int?) {
        val color = parseColor(value) ?: fallback ?: return
        if (cornerRadius != null) {
            val radius = cornerRadius.toDimension(context.resources.displayMetrics.density)
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(color)
                this.cornerRadius = radius
            }
            view.background = drawable
        } else {
            view.setBackgroundColor(color)
        }
    }

    private fun makeLayoutParams(parent: ViewGroup, attrs: Map<String, Any?>): ViewGroup.LayoutParams {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        val width = pickWidth(attrs)
        val height = pickHeight(attrs)
        val lp: ViewGroup.LayoutParams = when (parent) {
            is LinearLayout -> LinearLayout.LayoutParams(width, height).apply {
                attrs["layout_weight"]?.let { weight = it.toFloatSafe(0f) }
                attrs["layout_gravity"]?.let { gravity = parseGravity(it) }
            }
            is FrameLayout, is MaterialCardView, is ScrollView, is HorizontalScrollView -> FrameLayout.LayoutParams(width, height).apply {
                attrs["layout_gravity"]?.let { gravity = parseGravity(it) }
            }
            else -> ViewGroup.LayoutParams(width, height)
        }
        if (lp is ViewGroup.MarginLayoutParams) {
            fun margin(key: String): Int? = attrs[key]?.toDimension(density)?.toInt()
            margin("layout_margin")?.let { lp.setMargins(it, it, it, it) }
            margin("layout_marginLeft")?.let { lp.leftMargin = it }
            margin("layout_marginTop")?.let { lp.topMargin = it }
            margin("layout_marginRight")?.let { lp.rightMargin = it }
            margin("layout_marginBottom")?.let { lp.bottomMargin = it }
            margin("layout_marginHorizontal")?.let { lp.leftMargin = it; lp.rightMargin = it }
            margin("layout_marginVertical")?.let { lp.topMargin = it; lp.bottomMargin = it }
            margin("layout_marginStart")?.let { lp.marginStart = it }
            margin("layout_marginEnd")?.let { lp.marginEnd = it }
        }
        return lp
    }

    private fun pickWidth(attrs: Map<String, Any?>): Int {
        val raw = attrs["layout_width"] ?: attrs["width"] ?: return ViewGroup.LayoutParams.MATCH_PARENT
        return sizeToPx(raw, ViewGroup.LayoutParams.MATCH_PARENT, isHeight = false)
    }

    private fun pickHeight(attrs: Map<String, Any?>): Int {
        val raw = attrs["layout_height"] ?: attrs["height"] ?: return ViewGroup.LayoutParams.WRAP_CONTENT
        return sizeToPx(raw, ViewGroup.LayoutParams.WRAP_CONTENT, isHeight = true)
    }

    private fun sizeToPx(raw: Any?, fallback: Int, isHeight: Boolean): Int {
        if (raw == null) return fallback
        if (raw is Number) return raw.toInt()
        val s = raw.toString().trim().lowercase()
        return when (s) {
            "match", "match_parent", "fill", "fill_parent" -> ViewGroup.LayoutParams.MATCH_PARENT
            "wrap", "wrap_content" -> ViewGroup.LayoutParams.WRAP_CONTENT
            else -> {
                val dm = android.content.res.Resources.getSystem().displayMetrics
                val n = Regex("(-?[\\d.]+)").find(s)?.groupValues?.get(1)?.toFloatOrNull() ?: return fallback
                when {
                    s.endsWith("px") -> n.toInt()
                    s.endsWith("dp") || s.endsWith("dip") -> (n * dm.density).roundToInt()
                    s.endsWith("sp") -> (n * dm.scaledDensity).roundToInt()
                    else -> (n * dm.density).roundToInt()
                }
            }
        }
    }

    private fun Any.toDimension(density: Float): Float {
        if (this is Number) return this.toFloat() * density
        val s = toString().trim().lowercase()
        val n = Regex("(-?[\\d.]+)").find(s)?.groupValues?.get(1)?.toFloatOrNull() ?: return 0f
        return when {
            s.endsWith("px") -> n
            s.endsWith("dp") || s.endsWith("dip") -> n * density
            s.endsWith("sp") -> n * density
            else -> n * density
        }
    }

    private fun Any.toFloatSafe(fallback: Float): Float = when (this) {
        is Number -> toFloat()
        else -> toString().toFloatOrNull() ?: fallback
    }

    private fun Any.toBoolSafe(fallback: Boolean): Boolean = when (this) {
        is Boolean -> this
        is Number -> this.toInt() != 0
        else -> when (toString().lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> fallback
        }
    }

    private fun parseGravity(value: Any): Int {
        if (value is Number) return value.toInt()
        var result = 0
        for (part in value.toString().split('|')) {
            result = result or when (part.trim().lowercase()) {
                "center" -> Gravity.CENTER
                "center_horizontal" -> Gravity.CENTER_HORIZONTAL
                "center_vertical" -> Gravity.CENTER_VERTICAL
                "left", "start" -> Gravity.START
                "right", "end" -> Gravity.END
                "top" -> Gravity.TOP
                "bottom" -> Gravity.BOTTOM
                "fill", "fill_horizontal" -> Gravity.FILL_HORIZONTAL
                "fill_vertical" -> Gravity.FILL_VERTICAL
                "clip_vertical" -> Gravity.CLIP_VERTICAL
                "clip_horizontal" -> Gravity.CLIP_HORIZONTAL
                else -> 0
            }
        }
        return result
    }

    private fun parseInputType(value: String): Int = when (value.lowercase()) {
        "number" -> InputType.TYPE_CLASS_NUMBER
        "numbersigned", "number_signed" -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        "numberdecimal", "number_decimal" -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        "phone" -> InputType.TYPE_CLASS_PHONE
        "textpassword", "text_password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        "textemailaddress", "text_email_address" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        "texturi", "text_uri" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        "textmultiline", "text_multiline" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        else -> InputType.TYPE_CLASS_TEXT
    }

    fun parseColor(value: Any?): Int? {
        if (value == null) return null
        if (value is Number) return value.toInt()
        var s = value.toString().trim()
        if (s.startsWith("0x", ignoreCase = true)) s = "#" + s.substring(2)
        return when (s.lowercase()) {
            "black" -> Color.BLACK
            "white" -> Color.WHITE
            "transparent" -> Color.TRANSPARENT
            "red" -> Color.RED
            "green" -> Color.GREEN
            "blue" -> Color.BLUE
            "gray", "grey" -> Color.GRAY
            "yellow" -> Color.YELLOW
            "cyan" -> Color.CYAN
            "magenta" -> Color.MAGENTA
            else -> runCatching { Color.parseColor(s) }.getOrNull()
        }
    }
}
