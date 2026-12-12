package android.view

object HapticFeedbackConstants {
    const val KEYBOARD_TAP = 3
    const val CLOCK_TICK = 4
    const val CONFIRM = 16
    const val REJECT = 17
    const val LONG_PRESS = 0
    const val VIRTUAL_KEY = 1
    const val CONTEXT_CLICK = 6
    const val GESTURE_START = 12
    const val GESTURE_END = 13
    const val SEGMENT_TICK = 26
    const val SEGMENT_FREQUENT_TICK = 27
}

/** La vue d'Android : sur Linux, rien ne vibre. */
object View {
    fun performHapticFeedback(type: Int) = false
    var keepScreenOn = false
    val parent: Any? = null
}
