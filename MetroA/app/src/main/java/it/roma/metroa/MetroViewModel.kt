package it.roma.metroa

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.util.UUID

/** Stato del collegamento col database condiviso. */
data class SyncStatus(
    /** false se l'app è stata compilata senza indirizzo del server: le segnalazioni restano sul telefono. */
    val configured: Boolean,
    val pending: Int = 0,
    val lastSyncMs: Long? = null,
    val error: String? = null,
)

data class UiState(
    /** La linea mostrata; tutto il resto dello stato (treni, ritardi, avvisi) è di questa linea. */
    val line: Line = LINE_A,
    val trains: List<Train> = emptyList(),
    /** Scaricamento/elaborazione dell'orario in corso. */
    val progress: Progress? = null,
    val error: String? = null,
    val scheduleDownloadedAtMs: Long? = null,
    val delays: Map<Direction, DelayEstimate> = emptyMap(),
    /** Segnalazioni degli ultimi 20 minuti, di tutti, dalla più recente. */
    val recentReports: List<Report> = emptyList(),
    val alerts: List<Alert> = emptyList(),
    /** Direzioni per cui chiedere "è così?": c'è una stima dal vivo e l'utente non ha già risposto. */
    val askConfirm: List<Direction> = emptyList(),
    val location: Where = Where.NoPermission,
    val sync: SyncStatus = SyncStatus(configured = false),
    /** Durata media delle tratte, per la linea "a distanze reali"; null finché l'orario non è caricato. */
    val segmentSeconds: FloatArray? = null,
    /** Avviso "il treno sta arrivando" impostato e non ancora passato. */
    val trainAlert: TrainAlert? = null,
    /** Messaggio da mostrare una volta, per esempio una segnalazione rifiutata dal server. */
    val notice: String? = null,
    /** Risparmio energetico attivo adesso (scelto, o automatico col risparmio energetico del telefono). */
    val powerSaving: Boolean = false,
)

class MetroViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = ScheduleRepository(app.filesDir, app.cacheDir)
    private val db = ReportDb(app)
    private val prefs = app.getSharedPreferences("metroa", 0)
    private val api = reportApiOrNull()
    private val deviceId: String = deviceId(app)

    @Volatile private var schedule: Schedule? = null
    @Volatile private var model = DelayModel(emptyList())
    private var loadJob: Job? = null
    private val syncLock = Mutex()

    /** Quando l'utente ha segnalato o risposto per ultimo, per linea e direzione: non richiedere conferma subito dopo. */
    private val answeredAt = java.util.concurrent.ConcurrentHashMap<Pair<Line, Direction>, Long>()

    private val settingsStore = SettingsStore(app.getSharedPreferences("settings", 0))
    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<AppSettings> = _settings

    private val _state = MutableStateFlow(UiState(line = _settings.value.line, sync = SyncStatus(configured = api != null)))
    val state: StateFlow<UiState> = _state

    private val line: Line get() = _settings.value.line

    fun updateSettings(change: (AppSettings) -> AppSettings) {
        val old = _settings.value
        val new = change(old)
        _settings.value = new
        settingsStore.save(new)
        if (new.useLocation != old.useLocation) startLocation()
        if (new.powerSaving != old.powerSaving) checkPowerSaving()
        if (new.favorites != old.favorites) updateWidget()
        if (new.line != old.line) {
            _state.update {
                it.copy(line = new.line, segmentSeconds = schedule?.get(new.line)?.segmentSeconds, trains = emptyList())
            }
            lastFix?.let { f -> _state.update { it.copy(location = whereFrom(f.lat, f.lon, f.acc, f.precise, new.line)) } }
            refresh()
        }
    }

    /** Mostra un'altra linea (la scelta resta per la prossima apertura). */
    fun selectLine(l: Line) = updateSettings { it.copy(line = l) }

    /** Viaggio "sono sul treno" in corso o appena concluso (riepilogo). */
    val trip: StateFlow<TripState?> = TripTracker.state

    init {
        app.deleteDatabase("observations.db") // registro locale delle versioni precedenti, sostituito da reports.db
        TripTracker.load(app)
        load()
        viewModelScope.launch { reloadReports() }
        // Ogni stazione registrata nel viaggio è una segnalazione: aggiorna le stime e sincronizza
        viewModelScope.launch {
            var passages = -1
            trip.collect { t ->
                val n = t?.passages?.size ?: 0
                if (n != passages) { passages = n; reloadReports(); sync() }
            }
        }
    }

    fun startTrip(dir: Direction, boardStation: Int) =
        TripTracker.start(getApplication(), line, dir, boardStation, shareTrack = _settings.value.shareGpsTrack)
    fun markNextStation() = TripTracker.markNextStation(getApplication())
    fun finishTrip() = TripTracker.finish(getApplication())
    fun dismissTrip() = TripTracker.dismiss(getApplication())

    /** Carica l'orario salvato e, se è vecchio o assente, riscarica il GTFS. */
    fun load() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            _state.update { it.copy(error = null) }
            val cached = schedule ?: repo.loadCached()
            if (cached != null) use(cached)
            if (!repo.needsRefresh(cached, ZonedDateTime.now(ROME).toLocalDate())) return@launch
            try {
                use(repo.download { p -> _state.update { it.copy(progress = p) } })
            } catch (e: Exception) {
                // Con un orario già salvato si continua a usare quello
                _state.update {
                    it.copy(error = if (cached == null) e.message ?: "Errore di rete" else null)
                }
            } finally {
                _state.update { it.copy(progress = null) }
            }
        }
    }

    private fun use(s: Schedule) {
        schedule = s
        _state.update { it.copy(scheduleDownloadedAtMs = s.downloadedAtMs, segmentSeconds = s[line].segmentSeconds) }
        refresh()
    }

    /**
     * Finché l'app è in primo piano: posizioni dei treni ogni secondo (scorrono in modo continuo),
     * server ogni minuto, posizione del telefono di continuo.
     */
    suspend fun poll() {
        checkPowerSaving(force = true)
        try {
            var lastSync = 0L
            while (true) {
                checkPowerSaving()
                val saving = _state.value.powerSaving
                val now = System.currentTimeMillis()
                // Server ogni minuto, ogni 3 col risparmio energetico; il widget si aggiorna da solo ogni 30 minuti
                if (now - lastSync >= if (saving) 180_000 else 60_000) {
                    lastSync = now
                    sync()
                    if (!saving) updateWidget()
                }
                refresh()
                delay(if (saving) 5_000 else 1_000)
            }
        } finally {
            locationJob?.cancel() // app in background: niente GPS
        }
    }

    /**
     * Aggiorna lo stato del risparmio energetico (impostazione dell'app o risparmio energetico del telefono);
     * se cambia, la posizione si richiede di nuovo col ritmo giusto.
     */
    private fun checkPowerSaving(force: Boolean = false) {
        val pm = getApplication<Application>().getSystemService(android.os.PowerManager::class.java)
        val saving = isSaving(_settings.value.powerSaving, pm?.isPowerSaveMode == true)
        if (!force && saving == _state.value.powerSaving) return
        _state.update { it.copy(powerSaving = saving) }
        startLocation()
    }

    private var locationJob: Job? = null

    /** L'ultima posizione usata, per ricalcolare la stazione vicina quando si cambia linea. */
    private class Fix(val lat: Double, val lon: Double, val acc: Float, val precise: Boolean)
    @Volatile private var lastFix: Fix? = null

    /** (Ri)avvia la ricerca della stazione vicina: all'apertura dell'app e dopo la risposta sul permesso. */
    fun startLocation() {
        locationJob?.cancel()
        locationJob = viewModelScope.launch { trackLocation() }
    }

    private suspend fun trackLocation() {
        val app = getApplication<Application>()
        when {
            !_settings.value.useLocation -> return _state.update { it.copy(location = Where.Disabled) }
            !hasLocationPermission(app) -> return _state.update { it.copy(location = Where.NoPermission) }
            !isLocationOn(app) -> return _state.update { it.copy(location = Where.Off) }
        }
        val precise = hasPreciseLocation(app)
        _state.update { if (it.location is Where.Found) it else it.copy(location = Where.Searching) }
        var best: android.location.Location? = null
        // Col risparmio energetico: ogni 30 s, senza tenere acceso il GPS (basta per "sei a …")
        val saving = _state.value.powerSaving
        locationUpdates(app, intervalMs = if (saving) 30_000 else 5_000, lowPower = saving).collect { loc ->
            val acc = if (loc.hasAccuracy()) loc.accuracy else 100f
            if (!isBetterFix(loc.time, acc, best?.time, best?.let { if (it.hasAccuracy()) it.accuracy else 100f })) return@collect
            best = loc
            lastFix = Fix(loc.latitude, loc.longitude, acc, precise)
            _state.update { it.copy(location = whereFrom(loc.latitude, loc.longitude, acc, precise, line)) }
        }
    }

    private fun delayFor(l: Line, dir: Direction, now: ZonedDateTime) =
        model.forDirection(l, dir, now.toInstant().toEpochMilli(), now.hour)

    private fun refresh() {
        val l = line
        val now = ZonedDateTime.now(ROME)
        val nowMs = now.toInstant().toEpochMilli()
        val delays = Direction.entries.associateWith { delayFor(l, it, now) }
        val trains = schedule?.get(l)?.trainsAt(now) { delays.getValue(it).medianS } ?: emptyList()
        val recent = model.recent(l, nowMs).sortedByDescending { it.timeMs }
        val ask = Direction.entries.filter { d ->
            delays.getValue(d).live && (answeredAt[l to d]?.let { nowMs - it > LIVE_WINDOW_MS } ?: true)
        }
        val alert = TrainAlerts.current(getApplication())
        _state.update {
            // Cambio di linea nel frattempo: questi dati sono della linea vecchia
            if (it.line != l) return@update it
            it.copy(
                trains = trains, delays = delays, recentReports = recent, alerts = model.alerts(l, nowMs),
                askConfirm = ask, trainAlert = alert,
            )
        }
    }

    /** Prossimo treno per [dir] in ogni stazione, per i minuti scritti accanto ai nomi sulla linea. */
    fun nextAtEveryStation(dir: Direction): List<Arrival?> {
        val l = line
        val now = ZonedDateTime.now(ROME)
        return schedule?.get(l)?.nextAtEveryStation(dir, now, delayFor(l, dir, now).medianS) ?: List(l.stations.size) { null }
    }

    private fun updateWidget() {
        viewModelScope.launch(Dispatchers.IO) { runCatching { NextTrainsWidget.updateAll(getApplication()) } }
    }

    /**
     * Imposta l'avviso per il primo treno verso [dir] in [station] che arriva fra più di
     * [AppSettings.alertLeadMinutes] minuti; suona quei minuti prima. Null se non ci sono treni adatti.
     */
    fun setTrainAlert(station: Int, dir: Direction): TrainAlert? {
        val l = line
        val s = schedule?.get(l) ?: return null
        val now = ZonedDateTime.now(ROME)
        val leadMs = _settings.value.alertLeadMinutes * 60_000L
        val nowMs = now.toInstant().toEpochMilli()
        val trainAt = s.nextArrivalTimes(station, dir, now, delayFor(l, dir, now).medianS, count = 10)
            .firstOrNull { it - nowMs >= leadMs + 30_000 } ?: return null
        val alert = TrainAlert(l, station, dir, trainAt, trainAt - leadMs)
        TrainAlerts.set(getApplication(), alert)
        _state.update { it.copy(trainAlert = alert) }
        return alert
    }

    fun cancelTrainAlert() {
        TrainAlerts.cancel(getApplication())
        _state.update { it.copy(trainAlert = null) }
    }

    /** Prossimi arrivi in una stazione di una linea qualsiasi (le preferite possono essere su altre linee). */
    fun arrivals(l: Line, station: Int, dir: Direction): List<Arrival> {
        val now = ZonedDateTime.now(ROME)
        val passages = schedule?.get(l)?.passages(station, dir, now) ?: return emptyList()
        return board(passages, delayFor(l, dir, now).medianS)
    }

    fun arrivals(station: Int, dir: Direction) = arrivals(line, station, dir)

    /**
     * "Il treno è arrivato adesso": lo scarto si calcola dal passaggio programmato più vicino.
     * Restituisce lo scarto in secondi, o null se entro 10 minuti non c'è un passaggio in orario.
     */
    fun reportArrivedNow(station: Int, dir: Direction): ReportOutcome {
        val offset = schedule?.get(line)?.offsetFromNearest(station, dir, ZonedDateTime.now(ROME)) ?: return ReportOutcome.NoTrain
        return submit(station, dir, offset, ReportSource.ARRIVAL)
    }

    /** Segnalazione a mano: [offsetS] positivo = treni in ritardo, negativo = in anticipo, 0 = in orario. */
    fun reportManual(station: Int, dir: Direction, offsetS: Int) = submit(station, dir, offsetS, ReportSource.MANUAL)

    /**
     * Conferma con un tocco (o smentita, che vale "in orario") della stima dal vivo di [dir].
     * La stazione è quella vicina se nota, altrimenti quella della segnalazione più recente.
     */
    fun answerLive(dir: Direction, confirm: Boolean): ReportOutcome {
        val l = line
        val now = System.currentTimeMillis()
        val estimate = model.forDirection(l, dir, now, ZonedDateTime.now(ROME).hour)
        val station = _state.value.location.stationOn(l)
            ?: model.recent(l, now).filter { it.direction == dir }.maxByOrNull { it.timeMs }?.station
            ?: return ReportOutcome.NoTrain
        val outcome = if (confirm) submit(station, dir, estimate.medianS, ReportSource.CONFIRM)
            else submit(station, dir, 0, ReportSource.DENY)
        // Già segnalato da poco: la domanda sparisce comunque, la risposta c'è già
        if (outcome == ReportOutcome.TooSoon) answeredAt[l to dir] = now
        return outcome
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    /** Le proprie segnalazioni degli ultimi secondi, per non mandarne due che il server rifiuterebbe. */
    private val ownRecent = ArrayList<Report>()

    /** C'è già una propria segnalazione (anche di un viaggio in corso) per questa stazione e direzione da meno di 30 s? */
    private fun tooSoon(l: Line, station: Int, dir: Direction, nowMs: Long): Boolean {
        ownRecent.removeAll { nowMs - it.timeMs >= SAME_STATION_GAP_MS }
        val trip = TripTracker.state.value
        return ownRecent.any { it.line == l && it.station == station && it.direction == dir } ||
            (trip != null && trip.line == l && trip.direction == dir &&
                trip.passages.any { it.station == station && nowMs - it.timeMs < SAME_STATION_GAP_MS })
    }

    private fun submit(station: Int, dir: Direction, offsetS: Int, source: ReportSource): ReportOutcome {
        val r = Report(UUID.randomUUID().toString(), System.currentTimeMillis(), line, station, dir, offsetS, source)
        if (tooSoon(r.line, station, dir, r.timeMs)) return ReportOutcome.TooSoon
        ownRecent += r
        answeredAt[r.line to dir] = r.timeMs
        model = DelayModel(model.reports + r)
        refresh()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.save(listOf(r), uploaded = false) }
            sync()
        }
        return ReportOutcome.Sent(offsetS)
    }

    /** Invia le segnalazioni in attesa e scarica quelle nuove degli altri (una sincronizzazione alla volta). */
    fun sync() {
        if (!syncLock.tryLock()) return
        viewModelScope.launch {
            try {
                syncNow()
            } finally {
                syncLock.unlock()
            }
        }
    }

    private suspend fun syncNow() = withContext(Dispatchers.IO) {
        val api = api
        if (api != null) try {
            val rejected = uploadPending(db, api, deviceId)
            if (rejected.isNotEmpty()) {
                val r = rejected.last()
                _state.update {
                    it.copy(notice = "Segnalazione su ${r.report.line.stations[r.report.station].name} " +
                        "(${r.report.line.name}) non accettata dal server: " +
                        rejectionText(r.reason) + if (rejected.size > 1) " (e altre ${rejected.size - 1})" else "")
                }
            }
            val since = System.currentTimeMillis() - 60L * 24 * 3600 * 1000
            var seq = prefs.getLong("last_seq", 0)
            while (true) {
                val (page, maxSeq) = api.fetch(seq, since)
                db.save(page, uploaded = true)
                seq = maxSeq
                if (page.size < 1000) break
            }
            prefs.edit().putLong("last_seq", seq).apply()
            // Ogni 10 minuti: togliere dal telefono le segnalazioni cancellate sul server
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("last_reconcile", 0) > 10 * 60_000) {
                db.deleteMissing(api.fetchIds(since), since)
                prefs.edit().putLong("last_reconcile", now).apply()
            }
            _state.update { it.copy(sync = it.sync.copy(lastSyncMs = System.currentTimeMillis(), error = null)) }
        } catch (e: Exception) {
            _state.update { it.copy(sync = it.sync.copy(error = e.message ?: "Server non raggiungibile")) }
        }
        reloadReports()
    }

    private suspend fun reloadReports() = withContext(Dispatchers.IO) {
        val reports = db.recent()
        val pending = db.pending().size
        model = DelayModel(reports)
        _state.update { it.copy(sync = it.sync.copy(pending = pending)) }
        refresh()
    }

    override fun onCleared() = db.close()
}
