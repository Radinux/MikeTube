package app.mikeneko.ui.components

import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlin.math.tanh
import androidx.compose.ui.unit.Density
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.settings.AppSettings
import app.mikeneko.ui.Route
import app.mikeneko.ui.glass.Backdrop
import app.mikeneko.ui.glass.LiquidGlass
import app.mikeneko.ui.icons.MkIcons
import app.mikeneko.ui.theme.GlassTextShadow
import app.mikeneko.ui.theme.Pelage
import app.mikeneko.ui.theme.Rounded
import app.mikeneko.ui.theme.clay
import app.mikeneko.ui.theme.jellyClickable
import app.mikeneko.ui.theme.plopOnSelect
import kotlin.math.abs

/** Les onglets du dock, dans l'ordre. L'onglet Shorts (2.20.0) disparaît avec le réglage « Pas de shorts ». */
// 4.0.0 : plus d'onglet Musique, c'est MikeTune (ce dock n'est que dans MikeTube), et un onglet Compte
// (profil et réglages ; avant, le bouton réglages de l'accueil)
private fun tabs(shorts: Boolean) =
    if (shorts) listOf(Route.Accueil, Route.Shorts, Route.Abonnements, Route.Bibliotheque, Route.Compte)
    else listOf(Route.Accueil, Route.Abonnements, Route.Bibliotheque, Route.Compte)

/** Largeur du dock en colonne (paysage). */
val DOCK_RAIL_WIDTH = 78.dp

/** Place laissée au contenu à droite en paysage (3.2.1 ; avant, à gauche) : marge + dock en colonne + écart. */
val DOCK_RAIL_SPACE = 12.dp + DOCK_RAIL_WIDTH + 6.dp

/**
 * Le dock flottant en liquid glass, toujours affiché. L'onglet actif est
 * marqué par une goutte en pâte à modeler qui glisse d'un onglet à l'autre : elle s'étire pendant
 * le trajet et tremblote en arrivant.
 */
@Composable
fun FloatingDock(
    backdrop: Backdrop,
    current: Route,
    visible: Boolean,
    modifier: Modifier = Modifier,
    /** Paysage : une colonne sur le côté droit (toute la hauteur reste au contenu). */
    vertical: Boolean = false,
    onSelect: (Route) -> Unit,
) {
    val hideShorts by AppSettings.hideShorts.collectAsState()
    val routes = remember(hideShorts) { tabs(shorts = !hideShorts) }
    val tabs = remember(routes) {
        routes.map { tab ->
            when (tab) {
                Route.Shorts -> DockTab(R.string.tab_shorts, MkIcons.Shorts)
                Route.Abonnements -> DockTab(R.string.tab_subscriptions, MkIcons.Subscriptions)
                Route.Bibliotheque -> DockTab(R.string.tab_library, MkIcons.Library)
                Route.Compte -> DockTab(R.string.tab_account, MkIcons.Person)
                else -> DockTab(R.string.tab_home, MkIcons.Home)
            }
        }
    }
    GlassDock(backdrop, tabs, routes.indexOf(current), visible, modifier, vertical) { onSelect(routes[it]) }
}

/** Un onglet du dock : son nom et son icône. */
class DockTab(@androidx.annotation.StringRes val label: Int, val icon: ImageVector)

/**
 * Le dock en verre, avec ses onglets ([selected] : l'onglet actif, -1 = aucun). 4.0.0 : à part de
 * [FloatingDock] (les écrans de MikeTube) pour le dock de MikeTune (Accueil, Recherche, Bibliothèque, Compte).
 */
@Composable
fun GlassDock(
    backdrop: Backdrop,
    tabs: List<DockTab>,
    selected: Int,
    visible: Boolean,
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    onSelect: (Int) -> Unit,
) {
    if (vertical) {
        DockRail(backdrop, tabs, selected, visible, modifier, onSelect)
        return
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow)) { it * 2 },
        exit = slideOutVertically(tween(300)) { it * 2 },
    ) {
        BubbleDock(backdrop, tabs, selected, onSelect)
    }
}

/**
 * Le dock en rangée (4.4.2, à la demande, d'après une vidéo d'écran) : l'onglet choisi est dans une capsule de
 * verre. Le doigt posé, elle gonfle en bulle (plus haute que le dock, elle déborde), grossit ce qu'il y a dessous
 * comme une loupe, et suit le doigt d'un onglet à l'autre ; lâchée, elle se pose sur l'onglet le plus proche,
 * le choisit et redevient une capsule. Un simple tap : elle gonfle, va à l'onglet et se pose. L'onglet sous la
 * bulle prend la couleur du thème. Liquide (4.11.1) : toujours en pilule, elle laisse une traîne derrière le doigt,
 * s'amincit en s'étirant et se rattrape en gelée ; tirée vers le haut ou le bas, elle suit un peu. (Avant : une goutte crème qui glissait en s'étirant ; elle reste sur le
 * dock en colonne, en paysage.)
 */
@Composable
private fun BubbleDock(backdrop: Backdrop, tabs: List<DockTab>, selected: Int, onSelect: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val count = tabs.size
    val index = selected.coerceAtLeast(0)
    /** Où est la bulle, en onglets (0, 1, 2…). */
    val position = remember { Animatable(index.toFloat()) }
    /** La traîne : elle rattrape [position] avec du retard ; entre les deux, la bulle s'étire. */
    val tail = remember { Animatable(index.toFloat()) }
    /** Tirée vers le haut ou le bas (px). */
    val pull = remember { Animatable(0f) }
    /** Le retour en capsule en cours : un nouveau doigt posé l'arrête. */
    var settling by remember { mutableStateOf<Job?>(null) }
    /** 0 : capsule posée dans le dock ; 1 : bulle gonflée sous le doigt. */
    val lift = remember { Animatable(0f) }
    var touching by remember { mutableStateOf(false) }
    // L'onglet change d'ailleurs (retour, lien…) : la bulle y va
    LaunchedEffect(index) {
        if (touching) return@LaunchedEffect
        launch { tail.animateTo(index.toFloat(), TAIL) }
        position.animateTo(index.toFloat(), spring(dampingRatio = 0.7f, stiffness = 260f))
    }
    /** L'onglet sous la bulle : lui prend la couleur du thème (pendant un glissé, celui qu'on survole). */
    val hovered by remember { derivedStateOf { position.value.roundToInt().coerceIn(0, count - 1) } }
    val shown = if (selected < 0 && !touching) -1 else hovered
    val pad = 6.dp
    val gap = 4.dp
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(DOCK_HEIGHT)
            .pointerInput(count) {
                val padPx = pad.toPx()
                val step = (size.width - 2 * padPx + gap.toPx()) / count
                val itemPx = step - gap.toPx()
                fun tabAt(x: Float) = ((x - padPx) / step).toInt().coerceIn(0, count - 1)
                fun positionAt(x: Float) = ((x - padPx - itemPx / 2f) / step).coerceIn(0f, (count - 1).toFloat())
                awaitEachGesture {
                    val down = awaitFirstDown()
                    settling?.cancel()
                    touching = true
                    val since = SystemClock.uptimeMillis()
                    val start = tabAt(down.position.x)
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    scope.launch { lift.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 420f)) }
                    // Un peu plus posé qu'avant (320 → 190) : sur un tap rapide, on ne voyait pas le trajet
                    scope.launch { position.animateTo(start.toFloat(), spring(dampingRatio = 0.75f, stiffness = 190f)) }
                    scope.launch { tail.animateTo(start.toFloat(), TAIL) }
                    var dragging = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (!dragging && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) dragging = true
                        if (dragging) {
                            change.consume()
                            val x = change.position.x
                            val to = positionAt(x)
                            val away = change.position.y - down.position.y
                            scope.launch { position.snapTo(to) }
                            scope.launch { tail.animateTo(to, TAIL) } // (garde son élan d'un mouvement à l'autre)
                            // De moins en moins loin à mesure qu'on tire
                            val most = PULL_MAX.toPx()
                            scope.launch { pull.snapTo(most * tanh(away / (most * 4f))) }
                        }
                    }
                    val target = if (dragging) position.value.roundToInt().coerceIn(0, count - 1) else start
                    settling = scope.launch {
                        launch { position.animateTo(target.toFloat(), spring(dampingRatio = 0.62f, stiffness = if (dragging) 280f else 190f)) }
                        launch { tail.animateTo(target.toFloat(), TAIL) }
                        launch { pull.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 300f)) }
                        // Gonflée au moins ce temps, même pour un tap très court : elle arrive avant de se poser
                        delay(LIFT_MIN_MS - (SystemClock.uptimeMillis() - since))
                        touching = false
                        lift.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 260f))
                    }
                    onSelect(target)
                }
            },
    ) {
        val itemWidth = (maxWidth - pad * 2 - gap * (count - 1)) / count
        val itemHeight = maxHeight - pad * 2
        val rowWidth = maxWidth - pad * 2
        // La forme de la bulle (lue à la mise en page) : une pilule entre le doigt et sa traîne
        fun Density.blob(full: Float): Blob {
            val up = lift.value.coerceAtLeast(0f)
            val item = itemWidth.toPx()
            val lag = ((position.value - tail.value) * (itemWidth + gap).toPx()).coerceIn(-item, item)
            val stretch = abs(lag) / item
            val w = item * (1f + 0.36f * up) + abs(lag) * 0.75f
            // Étirée, elle s'amincit (la même quantité de liquide)
            val h = itemHeight.toPx() * (1f + 0.24f * up) * (1f - 0.24f * stretch)
            val center = pad.toPx() + position.value * (itemWidth + gap).toPx() + item / 2f - lag * 0.375f
            // Au premier et au dernier onglet : elle ne sort presque pas du dock
            val out = 6.dp.toPx() * up - pad.toPx() * (1f - up.coerceAtMost(1f))
            return Blob(w, h, center.coerceIn(w / 2f - out, maxOf(w / 2f - out, full - w / 2f + out)))
        }
        // Les onglets (dans le dock et, grossis, dans la bulle) : les mêmes, l'onglet sous la bulle en couleur
        val row: @Composable (Modifier) -> Unit = { m ->
            Row(m, horizontalArrangement = Arrangement.spacedBy(gap)) {
                tabs.forEachIndexed { i, tab ->
                    key(tab.label) {
                        DockItem(
                            stringResource(tab.label),
                            tab.icon,
                            i == shown,
                            Modifier.weight(1f).fillMaxHeight(),
                            selectedColor = Pelage.RouxClair,
                            onClick = null,
                            onSemanticClick = { onSelect(i) },
                        )
                    }
                }
            }
        }
        LiquidGlass(backdrop, Modifier.fillMaxSize(), cornerRadius = 34.dp, bezel = 24.dp, refraction = 24.dp) {
            row(Modifier.fillMaxSize().padding(pad))
        }
        if (shown >= 0) {
            // La bulle : hors du verre du dock (elle déborde en gonflant), à la place de l'onglet survolé
            LiquidGlass(
                backdrop,
                Modifier.layout { measurable, constraints ->
                    val b = blob(constraints.maxWidth.toFloat())
                    val placeable = measurable.measure(Constraints.fixed(b.width.roundToInt(), b.height.roundToInt()))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place((b.center - b.width / 2f).roundToInt(), ((constraints.maxHeight - b.height) / 2f + pull.value).roundToInt())
                    }
                },
                cornerRadius = 60.dp, // toujours une pilule (4.11.1 ; 30 dp : gonflée, elle devenait carrée)
                bezel = 16.dp,
                refraction = 18.dp,
                tint = Color.White.copy(alpha = 0.1f),
                shadowElevation = 6.dp,
                magnification = 1.18f,
            ) {
                // Les onglets grossis, alignés sur ceux du dock sous la bulle (lu au dessin : rien ne se recompose)
                Box(
                    Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(Constraints.fixed(rowWidth.roundToPx(), itemHeight.roundToPx()))
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                val center = blob(rowWidth.toPx() + 2 * pad.toPx()).center - pad.toPx()
                                placeable.place((constraints.maxWidth / 2f - center).roundToInt(), ((constraints.maxHeight - placeable.height) / 2f - pull.value * 0.5f).roundToInt())
                            }
                        }
                        .graphicsLayer {
                            val center = blob(rowWidth.toPx() + 2 * pad.toPx()).center - pad.toPx()
                            transformOrigin = TransformOrigin(center / rowWidth.toPx(), 0.5f)
                            val zoom = 1f + 0.2f * lift.value.coerceAtLeast(0f)
                            scaleX = zoom
                            scaleY = zoom
                        },
                ) { row(Modifier.fillMaxSize()) }
            }
        }
    }
}

/** La bulle du dock : sa taille et son milieu (px, depuis le bord gauche du dock). */
private class Blob(val width: Float, val height: Float, val center: Float)

/** La traîne : molle, elle dépasse un peu en se rattrapant. */
private val TAIL = spring<Float>(dampingRatio = 0.5f, stiffness = 110f)
private val PULL_MAX = 16.dp
/** Le temps minimum où la bulle reste gonflée après l'appui. */
private const val LIFT_MIN_MS = 280L

/** La hauteur du dock en rangée. */
private val DOCK_HEIGHT = 68.dp

/** Les onglets, avec le modificateur de place donné par la rangée ou la colonne. */
@Composable
private fun DockItems(tabs: List<DockTab>, selected: Int, itemModifier: Modifier, onSelect: (Int) -> Unit) {
    tabs.forEachIndexed { i, tab ->
        key(tab.label) { DockItem(stringResource(tab.label), tab.icon, i == selected, itemModifier, onClick = { onSelect(i) }) }
    }
}

/** Le dock en colonne (paysage) : même verre, même goutte, qui glisse de haut en bas. */
@Composable
private fun DockRail(backdrop: Backdrop, tabs: List<DockTab>, selected: Int, visible: Boolean, modifier: Modifier, onSelect: (Int) -> Unit) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        // Il arrive et repart par la droite, son côté
        enter = slideInHorizontally(spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow)) { it * 2 },
        exit = slideOutHorizontally(tween(300)) { it * 2 },
    ) {
        LiquidGlass(backdrop, Modifier.width(DOCK_RAIL_WIDTH).heightIn(max = 73.dp * tabs.size).fillMaxHeight(), cornerRadius = 34.dp, bezel = 24.dp, refraction = 24.dp) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(6.dp)) {
                val gap = 4.dp
                val itemHeight = (maxHeight - gap * (tabs.size - 1)) / tabs.size
                val index = selected.coerceAtLeast(0)
                val position = remember { Animatable(index.toFloat()) }
                LaunchedEffect(index) { position.animateTo(index.toFloat(), spring(dampingRatio = 0.55f, stiffness = 197f)) }
                Box(
                    Modifier
                        .size(maxWidth, itemHeight)
                        .graphicsLayer {
                            translationY = position.value * (itemHeight + gap).toPx()
                            val stretch = (abs(position.velocity) * 0.09f).coerceAtMost(0.32f)
                            scaleY = 1f + stretch
                            scaleX = 1f - stretch * 0.55f
                        }
                        .clay(Pelage.Creme.copy(alpha = 0.92f), RoundedCornerShape(28.dp), elevation = 4.dp),
                )
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    DockItems(tabs, selected, Modifier.weight(1f).fillMaxWidth(), onSelect)
                }
            }
        }
    }
}

@Composable
private fun DockItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier,
    /** La couleur de l'onglet choisi : sombre sur la goutte crème (colonne), du thème sous la bulle (rangée). */
    selectedColor: Color = Pelage.Encre,
    /** null (le dock en rangée, 4.4.2) : c'est le dock qui suit le doigt ; [onSemanticClick] pour l'accessibilité. */
    onClick: (() -> Unit)?,
    onSemanticClick: () -> Unit = {},
) {
    val color by animateColorAsState(if (selected) selectedColor else Pelage.Texte, tween(220), label = "onglet")
    Column(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .then(
                if (onClick != null) Modifier.jellyClickable(role = Role.Tab, onClick = onClick)
                else Modifier.semantics(mergeDescendants = true) {
                    role = Role.Tab
                    this.selected = selected
                    onClick(label = label) { onSemanticClick(); true }
                },
            )
            .plopOnSelect(selected),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
        // Le texte rétrécit tout seul pour tenir dans sa bulle (« Abonnements », grandes polices…)
        BasicText(
            label,
            modifier = Modifier.padding(horizontal = 6.dp),
            style = TextStyle(
                color = color,
                fontFamily = Rounded,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                shadow = if (selected && selectedColor == Pelage.Encre) null else GlassTextShadow,
                textAlign = TextAlign.Center,
            ),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
        )
    }
}
