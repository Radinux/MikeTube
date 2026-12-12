package androidx.compose.ui.window

/** La fenêtre d'un dialogue Android : sur Linux, les réglages d'assombrissement n'existent pas. */
interface DialogWindowProvider {
    val window: DialogWindow
}

class DialogWindow {
    fun setDimAmount(amount: Float) = Unit
    fun setWindowAnimations(id: Int) = Unit
}
