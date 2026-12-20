package app.watchpdf.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _theme = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString("theme", null)!!) }.getOrDefault(ThemeMode.SYSTEM)
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _link = MutableStateFlow(
        runCatching { LinkMode.valueOf(prefs.getString("link", null)!!) }.getOrDefault(LinkMode.SIMULATED)
    )
    val linkModeFlow: StateFlow<LinkMode> = _link.asStateFlow()
    var linkMode: LinkMode
        get() = _link.value
        set(v) {
            prefs.edit().putString("link", v.name).apply()
            _link.value = v
        }

    /** Когда последний раз всё совпало с часами (мс), 0 — ни разу. */
    var lastSync: Long
        get() = prefs.getLong("lastSync", 0)
        set(v) = prefs.edit().putLong("lastSync", v).apply()

    fun setTheme(mode: ThemeMode) {
        prefs.edit().putString("theme", mode.name).apply()
        _theme.value = mode
    }
}
