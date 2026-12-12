package androidx.compose.foundation.layout

import androidx.compose.runtime.Composable

/** Pas de barre d'état sur le bureau : aucune place à garder. */
val WindowInsets.Companion.statusBarsIgnoringVisibility: WindowInsets
    @Composable get() = WindowInsets(0, 0, 0, 0)

val WindowInsets.Companion.navigationBarsIgnoringVisibility: WindowInsets
    @Composable get() = WindowInsets(0, 0, 0, 0)

val WindowInsets.Companion.systemBarsIgnoringVisibility: WindowInsets
    @Composable get() = WindowInsets(0, 0, 0, 0)
