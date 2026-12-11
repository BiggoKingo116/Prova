package it.roma.metroa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.roma.metroa.*
import kotlinx.coroutines.delay

/** Tratto di linea usato nell'anteprima: due stazioni prima e dopo Termini (sulla A da Barberini a Manzoni). */
private fun previewRange(line: Line) = (line.defaultStation - 2)..(line.defaultStation + 2)
private val PREVIEW_HEIGHT = 170.dp

@Composable
fun SettingsScreen(vm: MetroViewModel, state: UiState, s: AppSettings, onBack: () -> Unit) {
    val p = LocalPalette.current
    val set = vm::updateSettings
    val line = s.line

    Column(Modifier.fillMaxSize().background(p.bg).windowInsetsPadding(WindowInsets.systemBars)) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp), modifier = Modifier.padding(top = 12.dp)) {
                Text("← Linea", color = p.accent)
            }
            Text("Impostazioni", color = p.ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)
        ) {
            // L'anteprima scorre via con il resto della pagina; ha un'altezza fissa perché con la linea molto
            // allungata non occupi da sola tutto lo schermo
            InfoCard(Modifier.padding(top = 8.dp)) {
                Text("Anteprima", color = p.mute, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                Box(Modifier.fillMaxWidth().height(PREVIEW_HEIGHT).clipToBounds()) {
                    Box(Modifier.wrapContentHeight(Alignment.Top, unbounded = true)) { Preview(line, s.forDisplay(state.powerSaving), state.segmentSeconds) }
                }
            }

            Section("Linea")
            InfoCard {
                Text("Distanza fra le stazioni", color = p.ink, fontSize = 16.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(
                        value = s.stationSpacing.toFloat(),
                        onValueChange = { v -> set { it.copy(stationSpacing = v.toInt()) } },
                        valueRange = AppSettings.MIN_SPACING.toFloat()..AppSettings.MAX_SPACING.toFloat(),
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent),
                    )
                    Text(
                        when {
                            s.stationSpacing < 44 -> "Compatta"
                            s.stationSpacing < 64 -> "Normale"
                            else -> "Larga"
                        },
                        color = p.mute, fontSize = 13.sp, modifier = Modifier.width(72.dp).padding(start = 8.dp),
                    )
                }
                Toggle("Distanze reali", "Le tratte più lunghe da percorrere sono disegnate più lunghe",
                    s.proportionalSpacing) { v -> set { it.copy(proportionalSpacing = v) } }
                Toggle("Capovolgi la linea",
                    "${line.stations.last().name} in alto, ${line.stations.first().name} in basso (vale per tutte le linee)",
                    s.reversed) { v ->
                    set { it.copy(reversed = v) }
                }
                Choice("Minuti accanto alle stazioni", NextTrainLabels.entries, s.nextTrainLabels, { it.label(line) }) { v ->
                    set { it.copy(nextTrainLabels = v) }
                }
                Toggle("Linea orizzontale col telefono girato", "Stazioni da sinistra a destra, nomi in diagonale",
                    s.horizontalInLandscape) { v -> set { it.copy(horizontalInLandscape = v) } }
            }

            Section("Stazioni preferite")
            InfoCard {
                if (s.favorites.isEmpty()) {
                    Text("Nessuna. Tocca una stazione sulla linea e poi ☆ Preferita: comparirà in cima con i " +
                        "prossimi treni, e la prima anche nel widget della schermata home.",
                        color = p.mute, fontSize = 14.sp, lineHeight = 19.sp)
                }
                s.favorites.forEachIndexed { n, st ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LineBadge(st.line, size = 22)
                        Text(st.name, color = p.ink, fontSize = 16.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
                        if (n == 0) Text("widget", color = p.mute, fontSize = 12.sp)
                        // Portare in cima: diventa la stazione del widget
                        if (n > 0) TextButton(onClick = { set { it.copy(favorites = listOf(st) + (it.favorites - st)) } }) {
                            Text("In cima", color = p.accent)
                        }
                        TextButton(onClick = { set { it.toggleFavorite(st) } }) { Text("Togli", color = p.mute) }
                    }
                }
            }

            Section("Avvisi")
            InfoCard {
                Choice("Avvisami prima dell'arrivo di", AppSettings.ALERT_LEADS, s.alertLeadMinutes, { "$it min" }) { v ->
                    set { it.copy(alertLeadMinutes = v) }
                }
                Text("Nel pannello di una stazione tocca 🔔 Avvisami: arriva una notifica prima del prossimo treno.",
                    color = p.mute, fontSize = 13.sp, lineHeight = 18.sp)
            }

            Section("Treni")
            InfoCard {
                Choice("Forma", TrainStyle.entries, s.trainStyle, { it.label }) { v -> set { it.copy(trainStyle = v) } }
                Choice("Dimensione", TrainSize.entries, s.trainSize, { it.label }) { v -> set { it.copy(trainSize = v) } }
                Toggle("Movimento fluido",
                    if (state.powerSaving) "Ora spento dal risparmio energetico" else "Se spento i treni si spostano a scatti, ogni secondo",
                    s.smoothMotion) { v ->
                    set { it.copy(smoothMotion = v) }
                }
                Toggle("Treni fermi che pulsano",
                    if (state.powerSaving) "Ora spento dal risparmio energetico" else "Evidenzia i treni fermi in banchina",
                    s.pulseStopped) { v ->
                    set { it.copy(pulseStopped = v) }
                }
            }

            Section("Batteria")
            InfoCard {
                Choice("Risparmio energetico", PowerSaving.entries, s.powerSaving, { it.label }) { v ->
                    set { it.copy(powerSaving = v) }
                }
                Text(
                    "Automatico: si attiva quando è acceso il risparmio energetico del telefono. Quando è attivo: " +
                        "treni a scatti e senza animazioni, linea aggiornata ogni 5 secondi, posizione ogni 30 secondi " +
                        "senza GPS (ogni 15 in \"Sono sul treno\"), sincronizzazione ogni 3 minuti.",
                    color = p.mute, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    if (state.powerSaving) "🔋 Adesso è attivo" else "Adesso è spento",
                    color = if (state.powerSaving) p.accent else p.mute, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            Section("Generale")
            InfoCard {
                Choice("Tema", ThemeMode.entries, s.theme, { it.label }) { v -> set { it.copy(theme = v) } }
                Toggle("Schermo sempre acceso", "Mentre l'app è aperta, utile in banchina", s.keepScreenOn) { v ->
                    set { it.copy(keepScreenOn = v) }
                }
                Toggle("Usa la posizione", "Per la stazione più vicina e per riconoscere le stazioni in viaggio", s.useLocation) { v ->
                    set { it.copy(useLocation = v) }
                }
                Toggle("Condividi il percorso GPS nei viaggi",
                    "Solo durante \"Sono sul treno\", un punto ogni 10 s. Lo vede solo il gestore del database",
                    s.shareGpsTrack) { v -> set { it.copy(shareGpsTrack = v) } }
            }

            OutlinedButton(
                // Le stazioni preferite restano: sono una scelta, non un'impostazione di aspetto
                onClick = { set { it.reset() } },
                enabled = s != s.reset(),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                shape = RoundedCornerShape(50),
            ) {
                Text("Ripristina le impostazioni predefinite",
                    color = if (s != s.reset()) p.accent else p.mute)
            }
        }
    }
}

/** Tratto di linea con treni simulati che si muovono come quelli veri, per vedere subito l'effetto delle scelte. */
@Composable
private fun Preview(line: Line, s: AppSettings, segmentSeconds: FloatArray?) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    val range = previewRange(line)
    val span = (range.last - range.first).toFloat()
    // Un treno per senso che percorre il tratto in 20 secondi, e uno fermo prima di Termini per metà del tempo
    val f = (tick % 20) / 20f
    val stop = range.first + 1
    val trains = listOf(
        Train("a${tick / 20}", range.first + span * f, Direction.TO_END),
        Train("b${(tick + 10) / 20}", range.last - span * ((tick + 10) % 20) / 20f, Direction.TO_START),
        Train("c", stop.toFloat(), Direction.TO_END, stopped = true).takeIf { tick % 10 < 5 },
    ).filterNotNull()
    val next = Direction.entries.associateWith { d ->
        List(line.stations.size) { i -> if (i == stop && d == Direction.TO_END) Arrival.AtStation else Arrival.InMinutes(1 + (i * 3 + tick / 20) % 7) }
    }
    LineView(line, trains, s, segmentSeconds, selected = null, nearby = null, nextTrains = next, range = range) {}
}

@Composable
private fun Section(title: String) {
    Text(title, color = LocalPalette.current.mute, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 18.dp, bottom = 2.dp, start = 4.dp))
}

@Composable
private fun Toggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.ink, fontSize = 16.sp)
            Text(subtitle, color = p.mute, fontSize = 13.sp, lineHeight = 17.sp)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = Color.White),
        )
    }
}

@Composable
private fun <T> Choice(title: String, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(title, color = p.ink, fontSize = 16.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o ->
                FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }, colors = chipColors())
            }
        }
    }
}
