package app.mikeneko.ui.tv

import android.app.Activity
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.Pelage

// Le socle de l'interface TV, commun à MikeTube et MikeTune (4.6.0) : les marges, le focus, les boutons, la barre
// latérale et la recherche vocale. Les écrans de chaque appli sont dans src/tube et src/tune (ui/tv).

object Tv {
    /** L'appli tourne sur une TV : l'interface à la télécommande remplace celle du téléphone. */
    fun detect(context: Context): Boolean {
        val mode = context.getSystemService(UiModeManager::class.java)?.currentModeType
        return mode == Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    /** Les marges de sécurité d'une TV : certains téléviseurs rognent les bords de l'image. */
    val SAFE_H = 48.dp
    val SAFE_V = 27.dp

    /** La largeur d'une carte vidéo dans une rangée. */
    val CARD = 232.dp
}

/** Le contour et le léger grossissement de ce qui a le focus de la télécommande. */
@Composable
fun Modifier.tvFocus(focused: Boolean, shape: RoundedCornerShape, scale: Float = 1.08f): Modifier {
    val grow by animateFloatAsState(if (focused) scale else 1f, label = "focus")
    return this
        .graphicsLayer {
            scaleX = grow
            scaleY = grow
        }
        .then(if (focused) Modifier.border(3.dp, Pelage.Creme, shape) else Modifier)
}

/** Un message à la place des rangées (rien à montrer, pas de réseau…). */
@Composable
fun TvMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp)) {
        Text(text, color = Pelage.Gris, fontSize = 16.sp, lineHeight = 22.sp)
    }
}

/** Un bouton-pilule (icône + texte), crème avec le focus. */
@Composable
internal fun TvPill(text: String, icon: ImageVector, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .height(42.dp)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape, scale = 1.06f)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Coussin, shape)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (focused) Pelage.Encre else Pelage.RouxClair, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = if (focused) Pelage.Encre else Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Un bouton rond à icône (micro, commandes du lecteur) : clair quand il a le focus. */
@Composable
fun TvRoundButton(
    icon: ImageVector,
    label: String,
    size: Dp = 52.dp,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, RoundedCornerShape(size / 2), scale = 1.12f)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Coussin.copy(alpha = 0.85f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (focused) Pelage.Encre else tint ?: Pelage.Texte, modifier = Modifier.size(size * 0.46f))
    }
}

/** La recherche vocale de la télécommande (Android TV fournit la reconnaissance) : [onResult] reçoit le texte. */
@Composable
fun rememberVoiceSearch(onResult: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.ifEmpty { null }?.let(onResult)
        }
    }
    return {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        try {
            voice.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.tv_voice_missing, Toast.LENGTH_SHORT).show()
        }
    }
}

/** Le titre d'une partie de page. */
@Composable
fun TvSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 4.dp, bottom = 4.dp), color = Pelage.Texte, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
}

/** Une ancienne recherche : OK la relance. */
@Composable
fun TvPastSearch(text: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .height(44.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else Pelage.Nuit, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MkIcons.Clock, null, tint = if (focused) Pelage.Encre else Pelage.Gris, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, color = if (focused) Pelage.Encre else Pelage.Texte, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Une pilule de texte (recherche proposée, ambiance…) ; [selected] : allumée, c'est le choix en cours. */
@Composable
fun TvChip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) Pelage.Creme else if (selected) Pelage.Roux else Pelage.Coussin, shape)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(text, color = if (focused || selected) Pelage.Encre else Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * La barre latérale : des icônes, qui s'ouvrent sur leurs noms quand le focus y est. Passer sur une
 * rubrique l'affiche ; y revenir depuis l'écran ramène sur la rubrique affichée.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun <T> TvRail(
    tabs: List<T>,
    current: T,
    icon: (T) -> ImageVector,
    label: (T) -> Int,
    focusFor: Map<T, FocusRequester>,
    onFocusInside: (Boolean) -> Unit,
    onSelect: (T) -> Unit,
    /** Au-dessus des rubriques (MikeTune : ce qui joue). [open] : la barre est ouverte. */
    top: @Composable (open: Boolean) -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (open) RAIL_OPEN else RAIL_COLLAPSED, label = "rail")
    Column(
        Modifier
            .fillMaxHeight()
            .width(width)
            .background(Pelage.Nuit) // opaque ; l'écran à droite se resserre quand elle s'ouvre
            .padding(start = 14.dp, end = 10.dp, top = Tv.SAFE_V, bottom = Tv.SAFE_V)
            .onFocusChanged {
                open = it.hasFocus
                onFocusInside(it.hasFocus)
            }
            // Y entrer mène toujours sur la rubrique affichée (un focusRestorer ramenait la dernière rubrique
            // touchée, l'accueil après une recherche lancée depuis lui : la barre y repassait en revenant
            // de la recherche vocale)
            .focusProperties { enter = { focusFor.getValue(current) } }
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        top(open)
        for (tab in tabs) {
            RailItem(icon(tab), label(tab), selected = tab == current, open = open, focus = focusFor.getValue(tab), onFocused = { onSelect(tab) })
        }
    }
}

@Composable
private fun RailItem(icon: ImageVector, label: Int, selected: Boolean, open: Boolean, focus: FocusRequester, onFocused: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .height(48.dp)
            .focusRequester(focus)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onFocused)
            .background(if (focused) Pelage.Creme else Color.Transparent, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = when {
            focused -> Pelage.Encre
            selected -> Pelage.Roux
            else -> Pelage.Gris
        }
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        AnimatedVisibility(open, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            Row {
                Spacer(Modifier.width(14.dp))
                Text(
                    stringResource(label),
                    color = if (focused) Pelage.Encre else Pelage.Texte,
                    fontSize = 16.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
                Spacer(Modifier.width(10.dp))
            }
        }
    }
}

private val RAIL_COLLAPSED = 76.dp
private val RAIL_OPEN = 240.dp
