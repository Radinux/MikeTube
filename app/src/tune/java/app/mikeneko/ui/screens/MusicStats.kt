package app.mikeneko.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mikeneko.R
import app.mikeneko.data.Genres
import app.mikeneko.data.ListeningJournal
import app.mikeneko.data.ListeningStats
import app.mikeneko.data.ListeningStats.Period
import app.mikeneko.data.TrackTags
import app.mikeneko.ui.components.Capsule
import app.mikeneko.ui.theme.Pelage
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * L'onglet Stats des réglages (4.2.0) : ton écoute sur 4 semaines, 6 mois ou depuis toujours, tirée du journal
 * d'écoute ([ListeningStats]). Calculé hors du fil de l'écran ; recalculé quand des genres arrivent.
 */
@Composable
internal fun ListeningStatsSection() {
    val context = LocalContext.current
    var period by rememberSaveable { mutableStateOf(Period.Weeks4) }
    val genres by Genres.known.collectAsState()
    val tags by TrackTags.load(context).collectAsState()
    val stats by produceState<ListeningStats.Stats?>(null, period, genres.size, tags.size) {
        value = withContext(Dispatchers.IO) {
            val journal = ListeningJournal.get(context)
            val entries = journal.snapshot().associateBy { it.key }
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            ListeningStats.compute(
                journal.events(ListeningStats.since(period, now, zone)), entries, period, now, zone,
                genreOf = { Genres.families(it) },
                bpmOf = { tags[it]?.bpm },
                keyOf = { tags[it]?.camelot },
            )
        }
    }

    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Capsule(stringResource(R.string.stats_period_4w), selected = period == Period.Weeks4) { period = Period.Weeks4 }
            Capsule(stringResource(R.string.stats_period_6m), selected = period == Period.Months6) { period = Period.Months6 }
            Capsule(stringResource(R.string.stats_period_all), selected = period == Period.All) { period = Period.All }
        }
        val s = stats ?: return@Column
        if (s.empty) {
            Section(stringResource(R.string.stats_listening_time)) {
                Text(stringResource(R.string.stats_empty), Modifier.padding(16.dp), color = Secondary, fontSize = 14.sp)
            }
            return@Column
        }

        Section(stringResource(R.string.stats_listening_time)) {
            Column(Modifier.padding(16.dp)) {
                Text(durationLabel((s.totalMs / 60_000).toInt()), color = Pelage.Texte, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
                Text(stringResource(R.string.stats_summary, s.tracks, s.artists), color = Secondary, fontSize = 13.sp)
                val unitLabel = when (s.unit) {
                    ChronoUnit.DAYS -> R.string.stats_per_day
                    ChronoUnit.WEEKS -> R.string.stats_per_week
                    else -> R.string.stats_per_month
                }
                Caption(stringResource(unitLabel), Modifier.padding(top = 16.dp))
                Bars(s.bars.map { it.ms }, Modifier.padding(top = 8.dp))
                val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                s.bars.firstOrNull()?.let { Text(stringResource(R.string.stats_since, it.start.format(format)), color = Secondary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)) }
                Caption(stringResource(R.string.stats_hours), Modifier.padding(top = 16.dp))
                Bars(s.hours.toList(), Modifier.padding(top = 8.dp))
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    listOf("0 h", "6 h", "12 h", "18 h").forEach { Text(it, Modifier.weight(1f), color = Secondary, fontSize = 11.sp) }
                }
            }
        }

        if (s.topGenres.isNotEmpty() || s.artists > 0) {
            Section(stringResource(R.string.stats_top_genres)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val total = s.topGenres.sumOf { it.ms }.coerceAtLeast(1)
                    s.topGenres.forEach { g ->
                        Ranking(stringResource(g.item.label), "${(g.ms * 100 / total)} %", g.ms.toFloat() / s.topGenres.first().ms.coerceAtLeast(1))
                    }
                    if (s.artistsWithGenre < s.artists) {
                        Text(stringResource(R.string.stats_genres_pending, s.artistsWithGenre, s.artists), color = Secondary, fontSize = 12.sp)
                    }
                }
            }
        }

        Section(stringResource(R.string.stats_top_artists)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val top = s.topArtists.firstOrNull()?.ms?.coerceAtLeast(1) ?: 1
                s.topArtists.forEachIndexed { i, a -> Ranking("${i + 1}. ${a.item}", durationLabel((a.ms / 60_000).toInt()), a.ms.toFloat() / top) }
            }
        }

        Section(stringResource(R.string.stats_top_tracks)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val top = s.topTracks.firstOrNull()?.count?.coerceAtLeast(1) ?: 1
                s.topTracks.forEachIndexed { i, t ->
                    Ranking("${i + 1}. ${t.item.title}", pluralStringResource(R.plurals.stats_plays, t.count, t.count), t.count.toFloat() / top, t.item.artist)
                }
            }
        }

        if (s.skipped.isNotEmpty()) {
            Section(stringResource(R.string.stats_skipped)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    s.skipped.forEach { t -> Ranking(t.item.title, pluralStringResource(R.plurals.stats_skips, t.count, t.count), null, t.item.artist) }
                }
            }
        }

        Section(stringResource(R.string.stats_tempo)) {
            Column(Modifier.padding(16.dp)) {
                val bpm = s.averageBpm
                if (bpm == null) {
                    Text(stringResource(R.string.stats_no_tempo), color = Secondary, fontSize = 13.sp)
                } else {
                    Text(stringResource(R.string.stats_average_bpm, bpm), color = Pelage.Texte, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Bars(s.bpmBuckets.map { it.second }, Modifier.padding(top = 10.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        s.bpmBuckets.forEach { Text(it.first, Modifier.weight(1f), color = Secondary, fontSize = 11.sp, maxLines = 1) }
                    }
                    if (s.topKeys.isNotEmpty()) {
                        Text(
                            stringResource(R.string.stats_top_keys, s.topKeys.joinToString(" · ") { it.item }),
                            Modifier.padding(top = 12.dp),
                            color = Pelage.Texte,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = Pelage.Gris, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)

/** Un graphique en bâtons arrondis, le plus haut à pleine hauteur ; les vides restent un trait. */
@Composable
private fun Bars(values: List<Long>, modifier: Modifier = Modifier) {
    val accent = Pelage.Roux
    val empty = Color.White.copy(alpha = 0.08f)
    Canvas(modifier.fillMaxWidth().height(84.dp)) {
        if (values.isEmpty()) return@Canvas
        val max = values.max().coerceAtLeast(1)
        val slot = size.width / values.size
        val gap = (slot * 0.25f).coerceAtMost(6.dp.toPx())
        val width = slot - gap
        values.forEachIndexed { i, v ->
            val h = (size.height * v / max).coerceAtLeast(3.dp.toPx())
            drawRoundRect(
                color = if (v > 0) accent else empty,
                topLeft = Offset(i * slot + gap / 2, size.height - h),
                size = Size(width, h),
                cornerRadius = CornerRadius(minOf(width / 2, 6.dp.toPx())),
            )
        }
    }
}

/** Une ligne de classement : le nom, la valeur à droite, et une barre proportionnelle dessous ([share] null : sans). */
@Composable
private fun Ranking(title: String, value: String, share: Float?, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Pelage.Texte, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, color = Secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(value, Modifier.padding(start = 10.dp), color = Secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (share != null) {
            Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.08f))) {
                Box(Modifier.fillMaxWidth(share.coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Pelage.Roux))
            }
        }
    }
}
