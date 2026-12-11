package it.roma.metroa.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.roma.metroa.*

/** Altezza della riga di una stazione (nome e zona toccabile), centrata sulla sua posizione. */
private const val LABEL_H = 40f
/** Centro orizzontale delle due colonne: verso l'inizio della linea (Battistini) e verso la fine (Anagnina). */
private const val COL_START = 14f
private const val COL_END = 42f

/**
 * La linea con le stazioni e i treni, disegnata secondo le [settings]: distanza fra le stazioni (fissa o
 * proporzionale al tempo di viaggio), verso, stile e dimensione dei treni, minuti accanto ai nomi.
 * [range] limita le stazioni mostrate (l'anteprima nelle impostazioni ne usa poche).
 */
@Composable
fun LineView(
    line: Line,
    trains: List<Train>,
    settings: AppSettings,
    segmentSeconds: FloatArray?,
    selected: Int?,
    nearby: Int?,
    nextTrains: Map<Direction, List<Arrival?>>,
    range: IntRange = 0..line.last,
    /** Il treno su cui è l'utente ("sono sul treno"), evidenziato. */
    myTrainId: String? = null,
    onSelect: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val centers = remember(settings, segmentSeconds, line) { stationCenters(settings, segmentSeconds, line) }
    val top = range.minOf { centers[it] }
    val bottom = range.maxOf { centers[it] }
    val y = { c: Float -> (c - top + LABEL_H / 2).dp }

    Box(Modifier.fillMaxWidth().height((bottom - top + LABEL_H).dp)) {
        Canvas(Modifier.width(56.dp).fillMaxHeight()) {
            for (x in listOf(COL_START, COL_END)) {
                drawLine(p.accentSoft, Offset(x.dp.toPx(), y(top).toPx()), Offset(x.dp.toPx(), y(bottom).toPx()),
                    4.dp.toPx(), StrokeCap.Round)
            }
        }
        for (i in range) {
            val s = line.stations[i]
            val terminus = i == 0 || i == line.last
            val highlight = selected == i || nearby == i
            val nameColor by animateColorAsState(if (highlight) p.accent else p.ink, tween(250), label = "nome")
            Row(
                Modifier.offset(y = y(centers[i]) - (LABEL_H / 2).dp).fillMaxWidth().height(LABEL_H.dp)
                    .clip(RoundedCornerShape(12.dp)).clickable { onSelect(i) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.padding(start = 8.dp).size(40.dp, 12.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (terminus) p.accent else p.surface)
                        .border(2.dp, p.accent, RoundedCornerShape(6.dp))
                )
                Spacer(Modifier.width(24.dp))
                Text(s.name, fontSize = 17.sp, color = nameColor, maxLines = 1,
                    fontWeight = if (terminus || highlight) FontWeight.SemiBold else FontWeight.Normal)
                s.interchange?.let { Text("  $it", color = p.mute, fontSize = 12.sp, maxLines = 1) }
                if (StationRef(line, i) in settings.favorites) Text("  ★", color = p.accent, fontSize = 13.sp)
                if (nearby == i) Text("  · sei qui", color = p.accent, fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.weight(1f))
                NextTrainLabel(line, i, settings, nextTrains)
            }
        }
        val lo = range.first.toFloat(); val hi = range.last.toFloat()
        trains.filter { it.position in lo..hi }.forEach { t ->
            val col = if (t.direction == Direction.TO_START) COL_START else COL_END
            key(t.id) { TrainMarker(t, along = y(yAt(centers, t.position)), across = col.dp, horizontal = false, settings, mine = t.id == myTrainId) }
        }
    }
}

/** Minuti al prossimo treno accanto al nome della stazione, secondo l'impostazione scelta. */
@Composable
private fun NextTrainLabel(line: Line, station: Int, s: AppSettings, next: Map<Direction, List<Arrival?>>) {
    val p = LocalPalette.current
    val dirs = when (s.nextTrainLabels) {
        NextTrainLabels.NONE -> return
        NextTrainLabels.TO_START -> listOf(Direction.TO_START)
        NextTrainLabels.TO_END -> listOf(Direction.TO_END)
        NextTrainLabels.BOTH -> listOf(Direction.TO_START, Direction.TO_END)
    }
    val parts = dirs.mapNotNull { d ->
        if (line.isEndOfLine(station, d)) return@mapNotNull null
        val a = next[d]?.getOrNull(station)
        val text = when (a) {
            null -> "–"
            Arrival.AtStation -> "●"
            Arrival.Arriving -> "<1′"
            is Arrival.InMinutes -> "${a.minutes}′"
        }
        (if (dirs.size > 1) (if (movesUp(d, s)) "↑" else "↓") else "") + text
    }
    if (parts.isNotEmpty()) {
        Text(parts.joinToString("  "), color = p.mute, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(end = 6.dp))
    }
}

/**
 * Un treno sulla linea: [along] è la posizione lungo la linea (verticale o orizzontale), [across] il
 * centro della colonna (o riga) della sua direzione.
 */
@Composable
private fun TrainMarker(t: Train, along: Dp, across: Dp, horizontal: Boolean, s: AppSettings, mine: Boolean = false) {
    val p = LocalPalette.current
    // Le posizioni arrivano ogni secondo: un'interpolazione lineare di un secondo dà un movimento continuo
    val pos by animateDpAsState(along, if (s.smoothMotion) tween(1000, easing = LinearEasing) else snap(), label = "pos")
    val color by animateColorAsState(if (t.stopped) p.accent else p.ink, tween(400), label = "colore")
    val glyphColor by animateColorAsState(if (t.stopped) Color.White else p.bg, tween(400), label = "freccia")
    // Entrata: il treno compare crescendo invece che di colpo
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 300f)) }
    // Fermo in banchina: leggero "respiro"
    // Il "respiro" esiste solo per i treni fermi e solo se richiesto: un'animazione infinita su ogni treno
    // terrebbe lo schermo a ridisegnarsi di continuo, consumando batteria anche quando non si vede
    val breathe = if (t.stopped && s.pulseStopped) {
        rememberInfiniteTransition(label = "sosta").animateFloat(
            1f, 1.12f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "respiro"
        ).value
    } else 1f
    // Misure di un treno disegnato in verticale; in orizzontale il vagone si gira
    val (w0, h0) = when (s.trainStyle) {
        TrainStyle.ARROW -> 26f to 18f
        TrainStyle.DOT -> 14f to 14f
        TrainStyle.CAR -> 18f to 34f
    }
    val (w, h) = (if (horizontal && s.trainStyle == TrainStyle.CAR) h0 to w0 else w0 to h0)
        .let { (a, b) -> a * s.trainSize.scale to b * s.trainSize.scale }
    val up = movesUp(t.direction, s)
    val glyph = if (horizontal) (if (up) "◀" else "▶") else (if (up) "▲" else "▼")
    val (x, y) = if (horizontal) pos - (w / 2).dp to across - (h / 2).dp else across - (w / 2).dp to pos - (h / 2).dp
    Box(
        Modifier.offset(x = x, y = y)
            .graphicsLayer { alpha = appear.value; scaleX = appear.value; scaleY = appear.value }
            .scale(breathe)
            .size(w.dp, h.dp)
            .clip(if (s.trainStyle == TrainStyle.DOT) CircleShape else RoundedCornerShape((minOf(w, h) / 2).dp))
            .background(color)
            // Il proprio treno: anello del colore della linea
            .then(if (mine) Modifier.border(3.dp, p.accent,
                if (s.trainStyle == TrainStyle.DOT) CircleShape else RoundedCornerShape((minOf(w, h) / 2).dp)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (s.trainStyle != TrainStyle.DOT) Text(glyph, color = glyphColor, fontSize = (9 * s.trainSize.scale).sp)
    }
}

/** Margine prima della prima stazione e dopo l'ultima nella linea orizzontale. */
private const val H_PAD = 24f
/** Righe dei due binari nella linea orizzontale: in alto verso l'inizio della linea, in basso verso la fine. */
private const val ROW_START = 18f
private const val ROW_END = 46f

/**
 * La linea in orizzontale, per il telefono girato: stazioni da sinistra a destra (o al contrario se la
 * linea è capovolta), nomi in diagonale sotto i binari, stesse distanze e stessi treni della verticale.
 */
@Composable
fun HorizontalLineView(
    line: Line, trains: List<Train>, settings: AppSettings, segmentSeconds: FloatArray?,
    selected: Int?, nearby: Int?, myTrainId: String? = null, onSelect: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val centers = remember(settings, segmentSeconds, line) { stationCenters(settings, segmentSeconds, line) }
    val span = centers.max()
    val x = { c: Float -> (c + H_PAD).dp }
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        Box(Modifier.width((span + 2 * H_PAD + 120).dp).height(190.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                for (row in listOf(ROW_START, ROW_END)) {
                    drawLine(p.accentSoft, Offset(x(0f).toPx(), row.dp.toPx()), Offset(x(span).toPx(), row.dp.toPx()),
                        4.dp.toPx(), StrokeCap.Round)
                }
            }
            for (i in line.indices) {
                val terminus = i == 0 || i == line.last
                val highlight = selected == i || nearby == i
                val nameColor by animateColorAsState(if (highlight) p.accent else p.ink, tween(250), label = "nome")
                // Zona toccabile della stazione: la sua colonna sopra i binari
                Box(
                    Modifier.offset(x = x(centers[i]) - 16.dp).size(32.dp, 64.dp)
                        .clip(RoundedCornerShape(10.dp)).clickable { onSelect(i) }
                )
                Box(
                    Modifier.offset(x = x(centers[i]) - 6.dp, y = (ROW_START - 10).dp).size(12.dp, 48.dp)
                        .clip(RoundedCornerShape(6.dp)).background(if (terminus) p.accent else p.surface)
                        .border(2.dp, p.accent, RoundedCornerShape(6.dp))
                )
                Text(
                    line.stations[i].name + if (StationRef(line, i) in settings.favorites) " ★" else "",
                    color = nameColor, fontSize = 13.sp, maxLines = 1, softWrap = false,
                    fontWeight = if (terminus || highlight) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.offset(x = x(centers[i]) - 2.dp, y = 66.dp)
                        .graphicsLayer { rotationZ = 45f; transformOrigin = TransformOrigin(0f, 0f) }
                        .clickable { onSelect(i) },
                )
            }
            trains.forEach { t ->
                val row = if (t.direction == Direction.TO_START) ROW_START else ROW_END
                key(t.id) { TrainMarker(t, along = x(yAt(centers, t.position)), across = row.dp, horizontal = true, settings, mine = t.id == myTrainId) }
            }
        }
    }
}
