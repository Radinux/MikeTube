package app.mikeneko.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

/** Jumeau Linux : la sortie audio est celle du bureau ; rien à montrer dans le lecteur. */
class AudioOutput(val label: String, val icon: ImageVector)

@Composable
fun rememberAudioOutput(refreshKey: Any?): AudioOutput? = null
