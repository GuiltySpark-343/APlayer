package remix.myplayer.ui.screen.library

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pins and layout survive a restart. Filter choices live only for the current library session. */
internal class LibraryBrowser(context: Context) {
  private val prefs = context.getSharedPreferences("library_browser", Context.MODE_PRIVATE)
  private val selection = MutableStateFlow(LibraryFilter())
  private val paths = MutableStateFlow(prefs.getStringSet("pins", null).orEmpty().toSet())
  private val covers = MutableStateFlow(prefs.getBoolean("grid", false))
  val filter = selection.asStateFlow()
  val pinned = paths.asStateFlow()
  val grid = covers.asStateFlow()

  fun select(value: LibraryFilter) {
    selection.value = value
  }

  fun setGrid(value: Boolean) {
    prefs.edit { putBoolean("grid", value) }
    covers.value = value
  }

  fun togglePin(path: String) {
    val before = paths.value
    val next = if (path in before) before - path else before + path
    prefs.edit { putStringSet("pins", next) }
    paths.value = next
  }
}
