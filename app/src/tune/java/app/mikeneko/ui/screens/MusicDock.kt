package app.mikeneko.ui.screens

import app.mikeneko.ui.components.artwork
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.NearbyPlay
import app.mikeneko.data.VideoItem
import app.mikeneko.data.sameTrack
import app.mikeneko.player.PlayerHolder
import app.mikeneko.ui.components.kindIcon
import app.mikeneko.ui.components.nearbyClock
import app.mikeneko.ui.components.rememberNearbyFraction
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.GlassTextShadow
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.Rounded
import coil3.compose.AsyncImage
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.flow.collectLatest

// La pilule de la musique : pochette, titre, lecture / suivant.

/**
 * Le contenu de la pilule : pochette, titre, lecture / suivant. Glisser à gauche / à droite change
 * de morceau (le titre suit le doigt).
 */
@Composable
internal fun MusicDockRow(
    /** La pilule se voit : le vinyle tourne (sinon, fenêtre ouverte, il s'arrête et rien ne se redessine). */
    spinning: () -> Boolean = { true },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = musicNow()
    val playing = PlayerHolder.isPlaying.collectAsState().value && now != null
    val queue by PlayerHolder.queue.collectAsState()
    val queueIndex by PlayerHolder.queueIndex.collectAsState()
    val loading = PlayerHolder.loading.collectAsState().value && now != null
    val haptic = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    val canSwipe = now != null && queue.size > 1
    /** Décalage horizontal du titre pendant un glissé (la pochette, elle, reste en place). */
    val swipe = remember { Animatable(0f) }
    /** La largeur de la zone du titre : le titre voisin arrive juste à côté. */
    var textWidth by remember { mutableFloatStateOf(0f) }
    /** Le morceau sur lequel on vient de glisser, montré tout de suite (le temps que la file suive). */
    var landed by remember { mutableStateOf<VideoItem?>(null) }

    // Pendant le chargement du morceau suivant, on montre déjà son nom et sa pochette
    val pending = if (loading) queue.getOrNull(queueIndex)?.takeIf { it.url != now?.url } else null
    /**
     * Glissé vers un suivant encore inconnu (fin de la file en mix : la suite se charge) : le morceau
     * qu'on quitte, dont le titre reste caché jusqu'à ce que le nouveau soit connu (3.11.0).
     */
    var leaving by remember { mutableStateOf<String?>(null) }
    // 3.11.0 : 2 s → 8 s. Le morceau visé peut mettre plus de 2 s à devenir le morceau en cours (fondu de
    // sortie, puis la fiche demandée à YouTube) : le titre retombait sur un autre morceau entre-temps
    LaunchedEffect(now?.url, pending?.url, landed) {
        val target = landed ?: return@LaunchedEffect
        if (sameTrack(now?.url, target.url) || sameTrack(pending?.url, target.url)) landed = null
        else { delay(8_000); landed = null } // au cas où la file ne suivrait pas
    }
    LaunchedEffect(now?.url, pending?.url, leaving) {
        val left = leaving ?: return@LaunchedEffect
        if (pending != null || !sameTrack(now?.url, left)) leaving = null
        else { delay(8_000); leaving = null }
    }
    val shownTitle = landed?.title ?: pending?.title ?: now?.title
    // La pochette du morceau (4.0.0) : celle de son album, la même que dans les listes et le lecteur
    val covers by app.mikeneko.data.AlbumArt.covers.collectAsState()
    val shownThumbnail = remember(landed, pending, now?.url, now?.thumbnail, now?.albumId, covers) {
        (landed ?: pending)?.let { app.mikeneko.data.AlbumArt.of(it) } ?: now?.artwork()
    }
    val shownSubtitle = landed?.let { stringResource(R.string.radio_loading_suffix, it.channel) }
        ?: pending?.let { stringResource(R.string.radio_loading_suffix, it.channel) }
        ?: now?.let { if (it.live) stringResource(R.string.radio_live_suffix, it.channel) else it.channel }
    // Les voisins dans la file (elle boucle) : le titre suivant arrive dès qu'on commence à glisser.
    // Vers la droite, c'est toujours le morceau d'avant (3.2.2 : avant, après 3 s de lecture, le glissé
    // remettait seulement le morceau au début, comme le bouton)
    val index = (landed ?: pending)?.let { t -> queue.indexOfFirst { sameTrack(it.url, t.url) } }?.takeIf { it >= 0 } ?: queueIndex
    // En mix, au bout de la file, le suivant n'est pas le premier de la file (elle va s'allonger) : pas
    // de voisin à montrer (3.11.0 ; avant, le premier morceau s'affichait, puis le vrai suivant)
    val mixing by PlayerHolder.autoMix.collectAsState()
    val nextItem = if (canSwipe && !(mixing && index >= queue.size - 1)) queue.getOrNull((index + 1) % queue.size) else null
    // Et au début d'un mix, le morceau d'avant n'est pas le dernier du mix (la file ne boucle pas vers
    // l'arrière) : pas de voisin, le glissé remet le morceau de départ au début (4.0.0)
    val previousItem = if (canSwipe && !(mixing && index <= 0)) queue.getOrNull((index - 1 + queue.size) % queue.size) else null
    val nextLabel = stringResource(R.string.radio_next)
    val previousLabel = stringResource(R.string.radio_previous)

    /** Glissé validé : le titre voisin finit d'arriver à sa place, puis le morceau change. */
    fun skipBySwipe(forward: Boolean) {
        val target = if (forward) nextItem else previousItem
        if (!forward && target == null) {
            // Rien avant (début d'un mix) : le titre revient en place et le morceau repart du début
            scope.launch {
                swipe.animateTo(0f, spring(dampingRatio = 0.65f))
            }
            PlayerHolder.seekTo(0)
            return
        }
        // Sa place attendue dans la file ([playSwiped])
        val size = queue.size
        val expected = if (size == 0) -1 else if (forward) (index + 1) % size else (index - 1 + size) % size
        scope.launch {
            val out = if (textWidth > 0f) textWidth + SWIPE_GAP else 400f
            swipe.animateTo(if (forward) -out else out, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow))
            if (target != null) landed = target else leaving = now?.url
            swipe.snapTo(0f) // le voisin devient le titre affiché, exactement au même endroit
            runCatching {
                playSwiped(context, target, expected, forward)
            }.onFailure {
                landed = null
                leaving = null
                Toast.makeText(context, context.getString(R.string.radio_station_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Le geste ne se relance pas à chaque morceau (pointerInput garde sa première version) : il appelle
    // toujours la version à jour du glissé. Avant (4.0.0), il gardait les voisins du moment où le glissé
    // était devenu possible, et dans une playlist chaque glissé relançait le même morceau du début de la liste
    val swipeTo by rememberUpdatedState<(Boolean) -> Unit> { forward -> skipBySwipe(forward) }

    Row(
        Modifier
            .fillMaxSize()
            .pointerInput(canSwipe) {
                if (!canSwipe) return@pointerInput
                var crossed = false
                detectHorizontalDragGestures(
                    onDragStart = {
                        crossed = false
                        scope.launch { swipe.stop() }
                    },
                    onDragEnd = {
                        val distance = swipe.value
                        when {
                            distance <= -threshold -> swipeTo(true)
                            distance >= threshold -> swipeTo(false)
                            else -> scope.launch { swipe.animateTo(0f, spring(dampingRatio = 0.65f)) }
                        }
                    },
                    onDragCancel = { scope.launch { swipe.animateTo(0f, spring(dampingRatio = 0.65f)) } },
                ) { change, dx ->
                    change.consume()
                    val next = swipe.value + dx * 0.9f
                    // Petit retour sous le doigt au moment où le glissé « compte »
                    val past = abs(next) >= threshold
                    if (past && !crossed) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    crossed = past
                    scope.launch { swipe.snapTo(next) }
                }
            }
            .semantics {
                if (canSwipe) {
                    customActions = listOf(
                        CustomAccessibilityAction(nextLabel) { skipBySwipe(true); true },
                        CustomAccessibilityAction(previousLabel) { skipBySwipe(false); true },
                    )
                }
            }
            .padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // La pochette reste en place (elle change en fondu) ; seul le titre suit le doigt, et le titre du
        // morceau voisin arrive à côté dès le début du glissé. 3.10.1 : un vinyle, la pochette en étiquette,
        // qui tourne pendant la lecture
        DockVinyl(shownThumbnail, playing, spinning)
        Box(
            Modifier
                .weight(1f)
                .padding(horizontal = 10.dp)
                .clipToBounds()
                .onSizeChanged { textWidth = it.width.toFloat() },
        ) {
            val offset = swipe.value
            val travel = (textWidth + SWIPE_GAP).coerceAtLeast(1f)
            val hidden = leaving != null && landed == null && pending == null && sameTrack(now?.url, leaving)
            TrackText(
                shownTitle ?: stringResource(R.string.radio_pick),
                shownSubtitle ?: stringResource(R.string.radio_tap),
                Modifier.graphicsLayer {
                    translationX = offset
                    alpha = if (hidden) 0f else 1f - (abs(offset) / travel).coerceIn(0f, 0.9f)
                },
            )
            val neighbour = when {
                offset < 0f -> nextItem
                offset > 0f -> previousItem
                else -> null
            }
            if (neighbour != null) {
                TrackText(
                    neighbour.title,
                    neighbour.channel,
                    Modifier.graphicsLayer {
                        translationX = if (offset < 0f) offset + travel else offset - travel
                        alpha = (abs(offset) / travel).coerceIn(0.15f, 1f)
                    },
                )
            }
        }
        when {
            now != null -> IconTap(if (playing) MkIcons.Pause else MkIcons.Play, stringResource(if (playing) R.string.pause else R.string.play)) { PlayerHolder.togglePlay() }
        }
        if (now != null && queue.size > 1) IconTap(MkIcons.Next, nextLabel) { scope.launch { runCatching { PlayerHolder.next(context) } } }
    }
}

/**
 * La pilule quand la musique joue sur un autre de tes appareils (4.12.1) : son morceau, le nom de l'appareil, et de quoi
 * la mettre en pause ou passer au suivant, là-bas. [onDevices] : choisir où elle joue.
 */
@Composable
internal fun ElsewhereDockRow(device: NearbyPlay.Device, spinning: () -> Boolean, onDevices: () -> Unit) {
    val passing by NearbyPlay.passing.collectAsState()
    val clock = nearbyClock(device)
    Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        DockVinyl(device.image, device.playing, spinning)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                device.title,
                style = TextStyle(fontFamily = Rounded, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, shadow = GlassTextShadow),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(kindIcon(device), null, tint = Pelage.RouxClair, modifier = Modifier.size(14.dp))
                Text(
                    device.name,
                    Modifier.weight(1f, fill = false).padding(start = 5.dp),
                    style = TextStyle(fontFamily = Rounded, color = Pelage.RouxClair, fontSize = 12.sp, fontWeight = FontWeight.Bold, shadow = GlassTextShadow),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (clock.isNotEmpty()) Text(
                    clock,
                    Modifier.padding(start = 6.dp),
                    style = TextStyle(fontFamily = Rounded, color = Color(0xFFEDE6DF), fontSize = 11.sp, shadow = GlassTextShadow),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (passing != null) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Pelage.RouxClair) }
        } else {
            IconTap(MkIcons.Devices, stringResource(R.string.devices), onDevices)
        }
        IconTap(if (device.playing) MkIcons.Pause else MkIcons.Play, stringResource(if (device.playing) R.string.pause else R.string.play)) {
            if (device.playing) NearbyPlay.pause(device) else NearbyPlay.play(device)
        }
        IconTap(MkIcons.Next, stringResource(R.string.radio_next)) { NearbyPlay.next(device) }
    }
}

@Composable
private fun IconTap(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp))
    }
}

/** L'écart entre le titre affiché et le titre voisin qui arrive pendant un glissé. */
private const val SWIPE_GAP = 40f

/** Le titre et la ligne du dessous d'un morceau, dans la pilule. */
@Composable
private fun TrackText(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(
            title,
            style = TextStyle(fontFamily = Rounded, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, shadow = GlassTextShadow),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            subtitle,
            style = TextStyle(fontFamily = Rounded, color = Color(0xFFEDE6DF), fontSize = 12.sp, shadow = GlassTextShadow),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Un tour de vinyle en 33 ⅓ tours par minute : 200 degrés par seconde. */
private const val VINYL_DEGREES_PER_SECOND = 200f

/**
 * La petite pochette de la pilule en vinyle (3.10.1) : un disque noir aux sillons fins, la pochette en
 * étiquette ronde au centre, et un reflet qui, lui, reste immobile (c'est le disque qui tourne dessous).
 * L'angle avance avec l'horloge réelle (pas l'horloge des animations, accélérée dans l'appli), seulement
 * pendant la lecture et quand la pilule se voit ; il n'est lu qu'au dessin.
 *
 * 4.0.0 à 4.3 : il suivait le tempo du morceau. 4.4.0 : de nouveau les vitesses d'une platine, selon l'effet
 * audio ([vinylSpeed]) ; il passe de l'une à l'autre en douceur, comme un plateau qui accélère.
 */
@Composable
private fun DockVinyl(thumbnail: Any?, playing: Boolean, visible: () -> Boolean) {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        snapshotFlow { visible() }.collectLatest { shown ->
            if (!shown) return@collectLatest
            var last = System.nanoTime()
            var speed = vinylSpeed()
            while (true) {
                withFrameNanos { }
                val now = System.nanoTime()
                val dt = (now - last) / 1e9f
                speed += (vinylSpeed() - speed) * (1f - kotlin.math.exp(-dt / VINYL_SPEED_EASE_S))
                angle = (angle + dt * VINYL_DEGREES_PER_SECOND * speed) % 360f
                last = now
            }
        }
    }
    Box(
        Modifier
            .size(48.dp)
            .shadow(6.dp, CircleShape)
            .clip(CircleShape)
            .background(VINYL_BLACK)
            .drawWithContent {
                val r = size.minDimension / 2f
                // Les sillons : des cercles fins un peu plus clairs que le disque
                var g = r * 0.92f
                while (g > r * 0.6f) {
                    drawCircle(VINYL_GROOVE, radius = g, style = Stroke(0.6.dp.toPx()))
                    g -= 1.6.dp.toPx()
                }
                drawContent()
                // Le reflet immobile : deux quartiers de lumière opposés
                drawCircle(
                    Brush.sweepGradient(
                        0f to Color.Transparent,
                        0.1f to Color.White.copy(alpha = 0.16f),
                        0.2f to Color.Transparent,
                        0.6f to Color.Transparent,
                        0.7f to Color.White.copy(alpha = 0.1f),
                        0.8f to Color.Transparent,
                    ),
                    radius = r,
                )
                // Le trou du centre
                drawCircle(VINYL_BLACK, radius = 2.dp.toPx())
            },
        contentAlignment = Alignment.Center,
    ) {
        // L'étiquette : la pochette, ronde, qui tourne avec le disque
        Box(Modifier.size(26.dp).graphicsLayer { rotationZ = angle }.clip(CircleShape).background(Pelage.RouxNuit)) {
            Crossfade(thumbnail, animationSpec = tween(220), label = "pochette") { thumb ->
                AsyncImage(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/**
 * La vitesse du vinyle par rapport au 33 tours (4.4.0) : de nouveau les vitesses d’une vraie platine (sans le
 * tempo du morceau), qui changent selon l’effet audio : 16 tours en Slowed, 45 tours en Sped up, 78 tours en
 * Nightcore, 33 tours sinon.
 */
private fun vinylSpeed(): Float = when (app.mikeneko.player.AudioEffects.preset) {
    app.mikeneko.player.AudioPreset.Slowed -> 16f / 33.333f
    app.mikeneko.player.AudioPreset.SpedUp -> 45f / 33.333f
    app.mikeneko.player.AudioPreset.Nightcore -> 78f / 33.333f
    else -> 1f
}

private const val VINYL_SPEED_EASE_S = 0.6f

private val VINYL_BLACK = Color(0xFF0E0C0B)
private val VINYL_GROOVE = Color(0xFF2A2624)

/**
 * La durée du morceau autour de la pilule (3.10.1) : une bande qui suit son contour, partie du milieu
 * en haut et qui fait le tour dans le sens des aiguilles d'une montre jusqu'à la fin du morceau, sur une
 * piste à peine visible. La position est relue 4 fois par seconde pendant la lecture, quand la pilule
 * se voit ; seul le dessin suit (rien ne se recompose).
 */
@Composable
internal fun DockProgressBand(key: String?, visible: () -> Boolean, modifier: Modifier = Modifier, elsewhere: NearbyPlay.Device? = null) {
    val playing = PlayerHolder.isPlaying.collectAsState().value && key != null
    var fraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(key, playing) {
        if (key == null) {
            fraction = 0f
            return@LaunchedEffect
        }
        snapshotFlow { visible() }.collectLatest { shown ->
            if (!shown) return@collectLatest
            val (p, d) = PlayerHolder.progress()
            fraction = if (d > 0) (p.toFloat() / d).coerceIn(0f, 1f) else 0f
            // Pendant la lecture : à chaque image, à vitesse constante (4.2.0 ; 4.1.0 : la position relue à chaque
            // image, par petits bonds ; avant : toutes les 250 ms)
            if (playing) app.mikeneko.ui.components.smoothPlayerProgress { fraction = it }
        }
    }
    // La musique d'un autre appareil (4.12.1) : sa progression à lui, en direct
    val away = elsewhere?.let { rememberNearbyFraction(it, visible = visible) }
    if (key == null && away == null) return
    Spacer(
        modifier.drawWithCache {
            val stroke = 2.5.dp.toPx()
            val inset = 2.dp.toPx() + stroke / 2f
            val w = size.width - 2 * inset
            val h = size.height - 2 * inset
            val r = (h / 2f).coerceAtMost(w / 2f)
            val left = inset
            val top = inset
            // Le contour, du milieu en haut, dans le sens des aiguilles d'une montre
            val outline = Path().apply {
                moveTo(left + w / 2f, top)
                lineTo(left + w - r, top)
                arcTo(Rect(left + w - 2 * r, top, left + w, top + 2 * r), -90f, 180f, false)
                lineTo(left + r, top + h)
                arcTo(Rect(left, top, left + 2 * r, top + 2 * r), 90f, 180f, false)
                close()
            }
            val measure = PathMeasure().apply { setPath(outline, false) }
            val length = measure.length
            val done = Path()
            val style = Stroke(stroke, cap = StrokeCap.Round)
            onDrawBehind {
                drawPath(outline, Color.White.copy(alpha = 0.12f), style = Stroke(stroke))
                val f = away?.floatValue ?: fraction
                if (f > 0f && length > 0f) {
                    done.reset()
                    measure.getSegment(0f, length * f, done, true)
                    drawPath(done, Pelage.RouxClair, style = style)
                }
            }
        },
    )
}
