package app.mikeneko.ui.tv

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.data.VideoItem
import app.mikeneko.data.formatViews
import app.mikeneko.data.uploadedLabel
import app.mikeneko.ui.components.VideoThumbnail
import app.mikeneko.ui.theme.Pelage
import coil3.compose.AsyncImage

// L'interface TV de MikeTube : même appli, même APK, mais des écrans pensés pour la télécommande
// (flèches, OK, retour) quand l'appli tourne sur Android TV / Google TV.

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

/**
 * Une vidéo dans une rangée : la miniature, le titre et la chaîne. OK l'ouvre ; [onFocus] dit à
 * l'écran laquelle est sous le focus (pour l'en-tête qui la présente en grand).
 */
@Composable
fun TvVideoCard(
    video: VideoItem,
    modifier: Modifier = Modifier.width(Tv.CARD),
    onFocus: (VideoItem) -> Unit = {},
    /** L'aperçu après 5 s sous le focus ([TvPreview]) ; pas sous le lecteur, qui a déjà sa vidéo. */
    preview: Boolean = true,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus(video)
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().tvFocus(focused, shape)) {
            VideoThumbnail(video, Modifier.fillMaxWidth(), corner = 14.dp)
            if (preview) TvPreview(video, focused, Modifier.matchParentSize().clip(shape))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            video.title,
            color = if (focused) Pelage.Creme else Pelage.Texte.copy(alpha = 0.85f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(video.channel, color = Pelage.Gris, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Une rangée de vidéos sous un titre. Le focus revient sur la dernière vidéo choisie quand on y
 * remonte ou redescend (focusRestorer).
 */
@Composable
fun TvVideoRow(
    title: String,
    videos: List<VideoItem>,
    onFocus: (VideoItem) -> Unit,
    onOpen: (VideoItem, List<VideoItem>) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Text(
            title,
            color = Pelage.Texte,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 24.dp, bottom = 10.dp),
        )
        LazyRow(
            Modifier.fillMaxWidth().focusRestorer(),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(videos, key = { it.url }) { video ->
                TvVideoCard(video, onFocus = onFocus) { onOpen(video, videos) }
            }
        }
    }
}

/**
 * Le haut d'un écran de rangées : la vidéo sous le focus en grand (miniature fondue à droite,
 * titre, chaîne, vues et date à gauche), comme sur l'accueil d'une TV.
 */
@Composable
fun TvHero(video: VideoItem?, placeholder: String, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = TV_HERO_HEIGHT) {
    Box(modifier.fillMaxWidth().height(height)) {
        if (video != null) {
            AsyncImage(
                model = video.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxWidth(0.62f)
                    .fillMaxSize()
                    .drawWithContent {
                        drawContent()
                        // Fondu vers la gauche et vers le bas : le texte se lit, les rangées suivent
                        drawRect(Brush.horizontalGradient(0f to Pelage.Nuit, 0.45f to Pelage.Nuit.copy(alpha = 0.35f), 1f to Color.Transparent))
                        drawRect(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Pelage.Nuit))
                    },
            )
        }
        Column(
            Modifier.align(Alignment.CenterStart).fillMaxWidth(0.55f).padding(start = 24.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                video?.title ?: placeholder,
                color = Pelage.Creme,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 29.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (video != null) {
                Text(video.channel, color = Pelage.RouxClair, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                val details = listOfNotNull(formatViews(video.views), video.uploadedLabel()).joinToString(" · ")
                if (details.isNotEmpty()) Text(details, color = Pelage.Gris, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** Un message à la place des rangées (rien à montrer, pas de réseau…). */
@Composable
fun TvMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp)) {
        Text(text, color = Pelage.Gris, fontSize = 16.sp, lineHeight = 22.sp)
    }
}

val TV_HERO_HEIGHT = 168.dp
