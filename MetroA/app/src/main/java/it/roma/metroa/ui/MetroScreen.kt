package it.roma.metroa.ui

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.roma.metroa.*
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Le pagine dell'app: la linea, le segnalazioni (aperte da una stazione o no) e le impostazioni. */
private sealed interface Page {
    data object Line : Page
    data class Feedback(val fromStation: Int?) : Page
    data object Settings : Page
}

/** Per ricordare la pagina aperta anche dopo una rotazione dello schermo. */
private val PageSaver = androidx.compose.runtime.saveable.Saver<Page, Int>(
    save = { when (it) { Page.Line -> -3; Page.Settings -> -2; is Page.Feedback -> it.fromStation ?: -1 } },
    restore = { when (it) { -3 -> Page.Line; -2 -> Page.Settings; -1 -> Page.Feedback(null); else -> Page.Feedback(it) } },
)

@Composable
fun MetroScreen(vm: MetroViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var page by rememberSaveable(stateSaver = PageSaver) { mutableStateOf<Page>(Page.Line) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.startLocation()
    }
    val requestLocation = {
        askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    // Le due schermate scorrono di lato come pagine
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            val forward = targetState != Page.Line
            (slideInHorizontally(tween(320)) { if (forward) it / 3 else -it / 3 } + fadeIn(tween(320))) togetherWith
                (slideOutHorizontally(tween(320)) { if (forward) -it / 5 else it / 5 } + fadeOut(tween(200)))
        },
        label = "schermata",
    ) { current ->
        if (current != Page.Line) BackHandler { page = Page.Line }
        when (current) {
            Page.Line -> LineScreen(
                vm, state, settings,
                onFeedback = { page = Page.Feedback(it) },
                onSettings = { page = Page.Settings },
                onRequestLocation = requestLocation,
            )
            is Page.Feedback -> FeedbackScreen(vm, state, current.fromStation, onRequestLocation = requestLocation) {
                page = Page.Line
            }
            Page.Settings -> SettingsScreen(vm, state, settings) { page = Page.Line }
        }
    }
}

@Composable
private fun LineScreen(
    vm: MetroViewModel, state: UiState, settings: AppSettings,
    onFeedback: (Int?) -> Unit, onSettings: () -> Unit, onRequestLocation: () -> Unit,
) {
    val p = LocalPalette.current
    val line = state.line
    // Stazione col pannello aperto; può essere di un'altra linea solo per un attimo, mentre si passa a quella
    var selectedRef by remember { mutableStateOf<StationRef?>(null) }
    val selected = selectedRef?.takeIf { it.line == line }?.station
    val select = { i: Int? -> selectedRef = i?.let { StationRef(line, it) } }
    /** Apre una stazione di qualsiasi linea (preferita, stazione vicina), passando alla sua linea se serve. */
    val open = { ref: StationRef ->
        if (ref.line != line) vm.selectLine(ref.line)
        selectedRef = ref
    }
    var startingTrip by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Minuti e arrivi si ricalcolano ogni secondo, ogni 5 col risparmio energetico
    LaunchedEffect(state.powerSaving) {
        while (true) { now = System.currentTimeMillis(); delay(if (state.powerSaving) 5_000 else 1_000) }
    }
    val shown = settings.forDisplay(state.powerSaving)

    Column(
        Modifier.fillMaxSize().background(p.bg)
            .windowInsetsPadding(WindowInsets.systemBars)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp)
    ) {
        Header(state, onRetry = vm::load, onSettings = onSettings)
        LinePicker(line) { l -> selectedRef = null; vm.selectLine(l) }
        Appearing(visible = state.notice != null) { NoticeCard(state.notice.orEmpty(), vm::dismissNotice) }

        val trip by vm.trip.collectAsStateWithLifecycle()
        val t = trip
        Appearing(visible = t != null) {
            if (t != null) {
                TripCard(t, now, locationTracked = state.location is Where.Found,
                    onMark = vm::markNextStation, onFinish = vm::finishTrip, onDismiss = vm::dismissTrip)
            }
        }

        state.alerts.forEach { a -> key("alert", a.direction) { Appearing { AlertCard(a) } } }

        val context = LocalContext.current
        val found = (state.location as? Where.Found)?.ref?.takeIf { it.line == line }?.station
        val nearbyArrivals = remember(found, line, now / 1000) {
            found?.let { n -> Direction.entries.associateWith { vm.arrivals(n, it) } }
        }
        LocationCard(
            state.location, line, arrivals = { d -> nearbyArrivals?.get(d).orEmpty() },
            onOpenStation = open,
            onAskPermission = onRequestLocation,
            onOpenSettings = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
        )

        val favoriteArrivals = remember(settings.favorites, now / 1000) {
            settings.favorites.associateWith { ref ->
                Direction.entries.associateWith { vm.arrivals(ref.line, ref.station, it).firstOrNull() }
            }
        }
        Appearing(visible = settings.favorites.isNotEmpty()) {
            FavoritesCard(settings.favorites, arrivals = { ref, d -> favoriteArrivals[ref]?.get(d) }, onOpenStation = open)
        }
        val alert = state.trainAlert
        Appearing(visible = alert != null) { if (alert != null) TrainAlertCard(alert, onCancel = vm::cancelTrainAlert) }

        Direction.entries.forEach { d ->
            Appearing(visible = d in state.askConfirm) {
                ConfirmCard(line, d, state.delays[d] ?: NO_DATA) { yes -> vm.answerLive(d, yes) }
            }
        }

        // Stima in corso per direzione, se ci sono segnalazioni (anche solo storiche)
        Appearing(visible = state.delays.values.any { it.count > 0 }) {
            InfoCard {
                Direction.entries.forEach { d -> DelayLine(line, d, state.delays[d] ?: NO_DATA) }
            }
        }

        val haptic = LocalHapticFeedback.current
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onFeedback(null) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = Color.White),
                contentPadding = PaddingValues(vertical = 14.dp),
            ) { Text("Segnala", fontSize = 16.sp) }
            OutlinedButton(
                onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); startingTrip = true },
                enabled = trip?.active != true,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(vertical = 14.dp),
            ) { Text("🚇 Sono sul treno", fontSize = 16.sp, color = if (trip?.active != true) p.accent else p.mute) }
        }

        val nextTrains = remember(settings.nextTrainLabels, line, now / 1000) {
            if (settings.nextTrainLabels == NextTrainLabels.NONE) emptyMap()
            else Direction.entries.associateWith { vm.nextAtEveryStation(it) }
        }
        InfoCard(Modifier.padding(top = 8.dp)) {
            Row(Modifier.padding(bottom = 6.dp)) {
                val first = line.stations.first().name
                val last = line.stations.last().name
                val (up, down) = if (settings.reversed) last to first else first to last
                Text("↑ $up  ↓ $down", Modifier.weight(1f), color = p.mute, fontSize = 12.sp)
                Text("in rosso: fermi in stazione", color = p.mute, fontSize = 12.sp)
            }
            val myTrain = trip?.takeIf { it.active }?.match?.tripId
            // Telefono girato: linea in orizzontale (se non disattivato nelle impostazioni)
            val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            if (landscape && settings.horizontalInLandscape) {
                HorizontalLineView(line, state.trains, shown, state.segmentSeconds, selected, state.location.stationOn(line), myTrain) {
                    select(it)
                }
            } else {
                LineView(line, state.trains, shown, state.segmentSeconds, selected, state.location.stationOn(line), nextTrains,
                    myTrainId = myTrain) {
                    select(it)
                }
            }
        }
        Footer(line)
    }

    // Avviso "il treno sta arrivando": su Android 13+ serve prima il permesso per le notifiche
    val context = LocalContext.current
    var alertAfterPermission by remember { mutableStateOf<Pair<Int, Direction>?>(null) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        alertAfterPermission?.let { (st, d) -> if (granted) vm.setTrainAlert(st, d) }
        alertAfterPermission = null
    }
    val setAlert = { st: Int, d: Direction ->
        if (!TrainAlerts.canNotify(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            alertAfterPermission = st to d
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            "Consenti le notifiche per ricevere l'avviso"
        } else {
            vm.setTrainAlert(st, d)?.let { "Ti avviso ${settings.alertLeadMinutes} min prima del treno" }
                ?: "Nessun treno abbastanza lontano da avvisare"
        }
    }

    // Inizio viaggio: la notifica fissa del viaggio richiede il permesso per le notifiche (Android 13+)
    var tripAfterPermission by remember { mutableStateOf<Pair<Direction, Int>?>(null) }
    val askTripNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tripAfterPermission?.let { (d, st) -> vm.startTrip(d, st) }
        tripAfterPermission = null
    }
    if (startingTrip) {
        StartTripSheet(
            line, state.location.stationOn(line), shareTrack = settings.shareGpsTrack,
            onShareTrackChange = { v -> vm.updateSettings { it.copy(shareGpsTrack = v) } },
            onDismiss = { startingTrip = false },
        ) { d, st ->
            startingTrip = false
            if (!TrainAlerts.canNotify(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                tripAfterPermission = d to st
                askTripNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                vm.startTrip(d, st)
            }
        }
    }

    selected?.let { i ->
        // Ricalcolati a ogni secondo, così i minuti scalano mentre il pannello è aperto
        val toStart = remember(i, line, now / 1000) { vm.arrivals(i, Direction.TO_START) }
        val toEnd = remember(i, line, now / 1000) { vm.arrivals(i, Direction.TO_END) }
        val ref = StationRef(line, i)
        StationSheet(
            line, i, toStart, toEnd,
            favorite = ref in settings.favorites,
            alert = state.trainAlert?.takeIf { it.line == line && it.station == i },
            onToggleFavorite = { vm.updateSettings { it.toggleFavorite(ref) } },
            onArrived = { dir -> vm.reportArrivedNow(i, dir) },
            onAlert = { dir -> setAlert(i, dir) },
            onCancelAlert = vm::cancelTrainAlert,
            onFeedback = { select(null); onFeedback(i) },
        ) { select(null) }
    }
}

/** Contenuto che entra aprendosi e sfumando, ed esce chiudendosi: niente salti nella pagina. */
@Composable
fun Appearing(visible: Boolean = true, content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(false) }.apply { targetState = visible }
    AnimatedVisibility(
        visibleState = state,
        enter = expandVertically(spring(stiffness = 300f)) + fadeIn(tween(300)),
        exit = shrinkVertically(spring(stiffness = 300f)) + fadeOut(tween(200)),
    ) { content() }
}

@Composable
private fun Header(state: UiState, onRetry: () -> Unit, onSettings: () -> Unit) {
    val p = LocalPalette.current
    val line = state.line
    Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AnimatedContent(line, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(250)) }, label = "simbolo") {
            LineBadge(it)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(line.name, color = p.ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text(line.span, color = p.mute, fontSize = 14.sp, maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.End) {
            AnimatedContent(
                targetState = state.trains.size,
                transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(250)) },
                label = "treni",
            ) { n -> Text("$n", color = p.ink, fontSize = 30.sp, fontWeight = FontWeight.Light) }
            Text("treni in linea", color = p.mute, fontSize = 12.sp)
        }
        IconButton(onClick = onSettings) { Text("⚙", fontSize = 22.sp, color = p.mute) }
    }
    if (state.powerSaving) {
        Text("🔋 Risparmio energetico: linea aggiornata ogni 5 s, posizione ogni 30 s", color = p.mute, fontSize = 12.sp,
            modifier = Modifier.padding(bottom = 4.dp))
    }
    val progress = state.progress
    Box(Modifier.animateContentSize(spring(stiffness = 400f)).padding(bottom = 6.dp)) {
        when {
            progress != null -> Column {
                val pct = progress.fraction?.let { " ${(it * 100).toInt()}%" } ?: "…"
                Text("${progress.label}$pct", color = p.mute, fontSize = 13.sp)
                val animated by animateFloatAsState(progress.fraction ?: 0f, tween(400), label = "progresso")
                val bar = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(50))
                if (progress.fraction != null) {
                    LinearProgressIndicator({ animated }, bar, color = p.accent, trackColor = p.rule)
                } else {
                    LinearProgressIndicator(bar, color = p.accent, trackColor = p.rule)
                }
            }
            state.error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Orario non disponibile: ${state.error}", Modifier.weight(1f), color = p.accent, fontSize = 13.sp)
                TextButton(onClick = onRetry) { Text("Riprova", color = p.accent) }
            }
            state.scheduleDownloadedAtMs != null -> {
                val day = SimpleDateFormat("d/M", Locale.ITALY).format(Date(state.scheduleDownloadedAtMs))
                Text("Stime dall'orario ATAC del $day corrette con le segnalazioni", color = p.mute, fontSize = 13.sp)
            }
            else -> Text("Carico l'orario…", color = p.mute, fontSize = 13.sp)
        }
    }
}

/** Le linee fra cui scegliere, in pulsanti della stessa larghezza: la B1 è la diramazione della B da Bologna a Jonio. */
@Composable
private fun LinePicker(current: Line, onSelect: (Line) -> Unit) {
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LINES.forEach { l ->
            val chosen = l == current
            Surface(
                onClick = { if (!chosen) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSelect(l) } },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                color = if (chosen) Color(l.color) else p.surface,
                border = if (chosen) null else androidx.compose.foundation.BorderStroke(1.dp, p.rule),
            ) {
                Text(
                    l.id, color = if (chosen) Color.White else Color(l.color), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun Footer(line: Line) {
    val p = LocalPalette.current
    Text(
        "Colonna sinistra: verso ${line.stations.first().name}. Destra: verso ${line.stations.last().name}. " +
            "Tocca una stazione per i prossimi passaggi.\n\n" +
            (if (line == LINE_B || line == LINE_B1) "Fra Laurentina e Bologna passano i treni della B e della B1: qui sono mostrati " +
                "quelli della ${line.id} e quelli dell'altra diramazione diretti a Laurentina.\n\n" else "") +
            "Il feed in tempo reale di Roma Mobilità non include la metropolitana: posizioni e arrivi sono " +
            "calcolati dall'orario programmato (GTFS di Roma Mobilità, dati ATAC) e corretti con le segnalazioni " +
            "degli utenti. Quelle degli ultimi 20 minuti contano di più; altrimenti si usa la media della stessa fascia oraria.",
        color = p.mute, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 20.dp, start = 4.dp, end = 4.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StationSheet(
    line: Line, index: Int, toStart: List<Arrival>, toEnd: List<Arrival>,
    favorite: Boolean, alert: TrainAlert?,
    onToggleFavorite: () -> Unit, onArrived: (Direction) -> ReportOutcome, onAlert: (Direction) -> String,
    onCancelAlert: () -> Unit, onFeedback: () -> Unit, onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = p.surface) {
        Column(Modifier.padding(horizontal = 22.dp).padding(bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(line.stations[index].name, color = p.ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggleFavorite() }) {
                    AnimatedContent(favorite, label = "preferita") { fav ->
                        Text(if (fav) "★ Preferita" else "☆ Preferita", color = if (fav) p.accent else p.mute, fontSize = 15.sp)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            for (dir in listOf(Direction.TO_START, Direction.TO_END)) {
                DirectionRow(
                    line, index, dir, if (dir == Direction.TO_START) toStart else toEnd,
                    alert = alert?.takeIf { it.direction == dir },
                    onArrived = { onArrived(dir) }, onAlert = { onAlert(dir) }, onCancelAlert = onCancelAlert,
                )
            }
            HorizontalDivider(color = p.rule)
            TextButton(onClick = onFeedback, contentPadding = PaddingValues(0.dp)) {
                Text("Treni in anticipo o in ritardo? Segnala", color = p.accent)
            }
        }
    }
}

@Composable
private fun DirectionRow(
    line: Line, station: Int, dir: Direction, arrivals: List<Arrival>, alert: TrainAlert?,
    onArrived: () -> ReportOutcome, onAlert: () -> String, onCancelAlert: () -> Unit,
) {
    // Al capolinea di partenza si segnala la partenza invece dell'arrivo
    val departure = line.isStartOfLine(station, dir)
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    var result by remember { mutableStateOf<String?>(null) }
    HorizontalDivider(color = p.rule)
    Column(Modifier.padding(vertical = 10.dp).animateContentSize(spring(stiffness = 400f))) {
        Text(directionLabel(line, dir), color = p.mute, fontSize = 14.sp)
        if (line.isEndOfLine(station, dir)) {
            Text("Capolinea", color = p.mute, fontSize = 16.sp)
        } else {
            if (arrivals.isEmpty()) {
                Text("Nessun treno in programma", color = p.mute, fontSize = 16.sp)
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    ArrivalText(arrivals.first(), fontSize = 30, departure = departure)
                    if (arrivals.size > 1) {
                        Text("   poi ${arrivals.drop(1).joinToString(", ") { arrivalLabel(it) }}", color = p.ink, fontSize = 17.sp,
                            modifier = Modifier.padding(bottom = 4.dp))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        result = outcomeText(onArrived())
                    },
                    contentPadding = PaddingValues(0.dp),
                ) { Text(if (departure) "Treno partito adesso" else "Treno arrivato adesso", color = p.accent) }
                Spacer(Modifier.weight(1f))
                if (alert != null) {
                    TextButton(onClick = onCancelAlert, contentPadding = PaddingValues(0.dp)) {
                        Text("🔔 Annulla avviso", color = p.accent)
                    }
                } else {
                    TextButton(
                        onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); result = onAlert() },
                        contentPadding = PaddingValues(0.dp),
                    ) { Text("🔔 Avvisami", color = p.accent) }
                }
            }
            result?.let { Text(it, color = p.mute, fontSize = 12.sp) }
        }
    }
}

/** Inizio del viaggio: direzione e stazione di salita (quella vicina, se nota). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartTripSheet(
    line: Line, nearby: Int?, shareTrack: Boolean, onShareTrackChange: (Boolean) -> Unit,
    onDismiss: () -> Unit, onStart: (Direction, Int) -> Unit,
) {
    val p = LocalPalette.current
    var station by remember { mutableIntStateOf(nearby ?: line.defaultStation) }
    var dir by remember { mutableStateOf<Direction?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = p.surface) {
        Column(Modifier.padding(horizontal = 22.dp).padding(bottom = 28.dp)) {
            Text("🚇 Sono sul treno della ${line.id}", color = p.ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "L'app riconosce le stazioni che passi (anche a schermo spento) e le condivide con l'orario: così " +
                    "tutti vedono quanto ci mettono davvero i treni. Di base condivide solo stazione e ora.",
                color = p.mute, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Text("Sei salito a", color = p.mute, fontSize = 14.sp)
            StationPicker(line, station) { station = it }
            Text("Direzione", color = p.mute, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Direction.entries.filterNot { line.isEndOfLine(station, it) }.forEach { d ->
                    FilterChip(selected = dir == d, onClick = { dir = d }, label = { Text(directionLabel(line, d)) }, colors = chipColors())
                }
            }
            // Scelta dell'utente, spenta di base: il percorso GPS aiuta a riconoscere meglio le stazioni
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Aiuta anche con il percorso GPS", color = p.ink, fontSize = 15.sp)
                    Text("Un punto ogni 10 s durante il viaggio. Lo vede solo il gestore del database, " +
                        "non gli altri utenti; serve a migliorare il riconoscimento delle stazioni.",
                        color = p.mute, fontSize = 12.sp, lineHeight = 16.sp)
                }
                Switch(checked = shareTrack, onCheckedChange = onShareTrackChange,
                    colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = Color.White))
            }
            val chosen = dir?.takeIf { !line.isEndOfLine(station, it) }
            Button(
                onClick = { chosen?.let { onStart(it, station) } },
                enabled = chosen != null,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = Color.White),
                contentPadding = PaddingValues(vertical = 14.dp),
            ) { Text("Inizia il viaggio", fontSize = 16.sp) }
        }
    }
}
