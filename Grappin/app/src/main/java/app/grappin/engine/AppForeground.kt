package app.grappin.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the app's UI is on screen (set by MainActivity). Used to decide if a question can be asked. */
object AppForeground {
    private val _resumed = MutableStateFlow(false)
    val resumed: StateFlow<Boolean> = _resumed.asStateFlow()
    fun set(v: Boolean) { _resumed.value = v }
}
