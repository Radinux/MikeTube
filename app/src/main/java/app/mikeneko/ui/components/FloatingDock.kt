package app.mikeneko.ui.components

import androidx.compose.animation.AnimatedVisibility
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
        LiquidGlass(backdrop, Modifier.fillMaxWidth().height(68.dp), cornerRadius = 34.dp, bezel = 24.dp, refraction = 24.dp) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(6.dp)) {
                val gap = 4.dp
                val itemWidth = (maxWidth - gap * (tabs.size - 1)) / tabs.size
                val index = selected.coerceAtLeast(0)
                // La position de la goutte, en onglets (0, 1, 2…) ; sa vitesse l'étire
                val position = remember { Animatable(index.toFloat()) }
                // Raideur 197 : 15 % plus lent que 260 (la durée d'un ressort varie comme 1/√raideur)
                LaunchedEffect(index) { position.animateTo(index.toFloat(), spring(dampingRatio = 0.55f, stiffness = 197f)) }
                Box(
                    Modifier
                        .size(itemWidth, maxHeight)
                        .graphicsLayer {
                            translationX = position.value * (itemWidth + gap).toPx()
                            val stretch = (abs(position.velocity) * 0.09f).coerceAtMost(0.32f)
                            scaleX = 1f + stretch
                            scaleY = 1f - stretch * 0.55f
                        }
                        .clay(Pelage.Creme.copy(alpha = 0.92f), RoundedCornerShape(28.dp), elevation = 4.dp),
                )
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    DockItems(tabs, selected, Modifier.weight(1f).fillMaxHeight(), onSelect)
                }
            }
        }
    }
}

/** Les onglets, avec le modificateur de place donné par la rangée ou la colonne. */
@Composable
private fun DockItems(tabs: List<DockTab>, selected: Int, itemModifier: Modifier, onSelect: (Int) -> Unit) {
    tabs.forEachIndexed { i, tab ->
        key(tab.label) { DockItem(stringResource(tab.label), tab.icon, i == selected, itemModifier) { onSelect(i) } }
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
private fun DockItem(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) Pelage.Encre else Pelage.Texte, tween(220), label = "onglet")
    Column(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .jellyClickable(role = Role.Tab, onClick = onClick)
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
                shadow = if (selected) null else GlassTextShadow,
                textAlign = TextAlign.Center,
            ),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
        )
    }
}
