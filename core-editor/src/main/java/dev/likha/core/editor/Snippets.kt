package dev.likha.core.editor

/** Built-in snippet library shared by the editor and documented in the README. */
object Snippets {

    data class Snippet(
        val key: String,
        val titleKey: String,
        val language: String,
        val descriptionKey: String,
        val code: String,
    )

    val all: List<Snippet> = listOf(
        Snippet(
            key = "card",
            titleKey = "snippet_card",
            language = "xml",
            descriptionKey = "snippet_card_desc",
            code = """<!-- Material 3 card; requires the Material Components theme -->
<com.google.android.material.card.MaterialCardView
    xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:layout_margin="16dp"
    app:cardBackgroundColor="?attr/colorSurfaceContainer"
    app:cardCornerRadius="24dp"
    app:cardElevation="0dp"
    app:strokeColor="?attr/colorOutlineVariant"
    app:strokeWidth="1dp">

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="vertical"
        android:padding="20dp">

        <TextView
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:text="Card title"
            android:textAppearance="?attr/textAppearanceTitleMedium" />

        <TextView
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="6dp"
            android:text="Supporting copy that explains the card."
            android:textAppearance="?attr/textAppearanceBodyMedium" />
    </LinearLayout>
</com.google.android.material.card.MaterialCardView>
""",
        ),
        Snippet(
            key = "bottom_sheet",
            titleKey = "snippet_bottom_sheet",
            language = "xml",
            descriptionKey = "snippet_bottom_sheet_desc",
            code = """<!-- Inflate as the content view of a BottomSheetDialog -->
<LinearLayout
    xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:background="?attr/colorSurfaceContainerLow"
    android:orientation="vertical"
    android:paddingHorizontal="24dp"
    android:paddingTop="12dp"
    android:paddingBottom="28dp">

    <View
        android:layout_width="36dp"
        android:layout_height="4dp"
        android:layout_gravity="center_horizontal"
        android:background="?attr/colorOutlineVariant" />

    <TextView
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginTop="20dp"
        android:text="Sheet title"
        android:textAppearance="?attr/textAppearanceTitleLarge" />

    <TextView
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginTop="8dp"
        android:text="Short, focused content or quick actions live here."
        android:textAppearance="?attr/textAppearanceBodyMedium" />

    <com.google.android.material.button.MaterialButton
        android:id="@+id/sheetAction"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginTop="20dp"
        android:text="Continue" />
</LinearLayout>
""",
        ),
        Snippet(
            key = "top_app_bar",
            titleKey = "snippet_top_app_bar",
            language = "xml",
            descriptionKey = "snippet_top_app_bar_desc",
            code = """<com.google.android.material.appbar.AppBarLayout
    xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:liftOnScroll="true">

    <com.google.android.material.appbar.MaterialToolbar
        android:id="@+id/topAppBar"
        android:layout_width="match_parent"
        android:layout_height="?attr/actionBarSize"
        app:menu="@menu/toolbar_menu"
        app:title="Likha"
        app:titleCentered="true" />
</com.google.android.material.appbar.AppBarLayout>
""",
        ),
        Snippet(
            key = "recycler_view",
            titleKey = "snippet_recycler_view",
            language = "xml",
            descriptionKey = "snippet_recycler_view_desc",
            code = """<!-- Requires androidx.recyclerview:recyclerview -->
<androidx.recyclerview.widget.RecyclerView
    xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:id="@+id/recyclerView"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:clipToPadding="false"
    android:padding="12dp"
    app:layoutManager="androidx.recyclerview.widget.LinearLayoutManager" />

<!-- In your adapter's onCreateViewHolder, inflate a Material card row:
     MaterialCardView (match_parent x wrap_content, margin 4dp, radius 20dp)
       -> LinearLayout (vertical, padding 16dp)
            -> TextView title (textAppearanceTitleMedium)
            -> TextView subtitle (textAppearanceBodySmall) -->
""",
        ),
        Snippet(
            key = "http_client",
            titleKey = "snippet_http_client",
            language = "lua",
            descriptionKey = "snippet_http_client_desc",
            code = """-- HTTP client (Lua 5.3 + LuaJava / java.net)
local function httpGet(url)
  local conn = luajava.newInstance("java.net.URL", url).openConnection()
  conn.setRequestMethod("GET")
  conn.setConnectTimeout(10000)
  conn.setReadTimeout(15000)
  conn.setRequestProperty("Accept", "application/json")
  conn.setRequestProperty("User-Agent", "Likha/1.0")
  local status = conn.getResponseCode()
  local stream = status >= 400 and conn.getErrorStream() or conn.getInputStream()
  local body = ""
  if stream then
    local reader = luajava.newInstance("java.io.BufferedReader",
      luajava.newInstance("java.io.InputStreamReader", stream, "UTF-8"))
    local parts = {}
    local line = reader.readLine()
    while line ~= nil do
      table.insert(parts, line)
      line = reader.readLine()
    end
    reader.close()
    body = table.concat(parts, "\n")
  end
  conn.disconnect()
  return status, body
end

async(function()
  local ok, status, body = pcall(httpGet, "https://example.com")
  if ok then
    print("HTTP " .. tostring(status) .. "\n" .. tostring(body):sub(1, 400))
  else
    print("HTTP error: " .. tostring(status))
  end
end)
""",
        ),
        Snippet(
            key = "shared_prefs",
            titleKey = "snippet_shared_prefs",
            language = "lua",
            descriptionKey = "snippet_shared_prefs_desc",
            code = """-- SharedPreferences (Lua 5.3 + Android activity global)
local prefs = activity.getSharedPreferences("likha_demo", 0)
local launches = prefs.getInt("launches", 0) + 1
prefs.edit()
  .putInt("launches", launches)
  .putLong("last_opened", luajava.bindClass("java.lang.System").currentTimeMillis())
  .apply()
print("Launches: " .. launches)
toast("Launches: " .. launches)
""",
        ),
    )

    fun byKey(key: String): Snippet? = all.firstOrNull { it.key == key }
}
