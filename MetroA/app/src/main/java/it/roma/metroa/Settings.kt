package it.roma.metroa

import android.content.SharedPreferences

enum class TrainStyle(val label: String) { ARROW("Freccia"), DOT("Pallino"), CAR("Vagone") }
enum class TrainSize(val label: String, val scale: Float) { SMALL("Piccoli", 0.8f), MEDIUM("Medi", 1f), LARGE("Grandi", 1.3f) }
/** Minuti accanto alle stazioni: per nessuna direzione, verso l'inizio o la fine della linea, o per entrambe. */
enum class NextTrainLabels {
    NONE, TO_START, TO_END, BOTH;

    fun label(line: Line) = when (this) {
        NONE -> "No"
        TO_START -> "↑ ${line.terminusName(Direction.TO_START)}"
        TO_END -> "↓ ${line.terminusName(Direction.TO_END)}"
        BOTH -> "Entrambi"
    }
}
enum class ThemeMode(val label: String) { SYSTEM("Sistema"), LIGHT("Chiaro"), DARK("Scuro") }
/** Risparmio energetico: spento, automatico (segue il risparmio energetico del telefono) o sempre attivo. */
enum class PowerSaving(val label: String) { OFF("No"), AUTO("Automatico"), ON("Sempre") }

/** Il risparmio energetico è attivo adesso? [systemSaver]: il telefono ha il suo risparmio energetico acceso. */
fun isSaving(setting: PowerSaving, systemSaver: Boolean) = when (setting) {
    PowerSaving.OFF -> false
    PowerSaving.AUTO -> systemSaver
    PowerSaving.ON -> true
}

/** Preferenze dell'utente; i valori predefiniti riproducono l'aspetto originale dell'app. */
data class AppSettings(
    /** La linea mostrata: l'ultima scelta. */
    val line: Line = LINE_A,
    /** Distanza fra una stazione e la successiva sulla linea, in dp. */
    val stationSpacing: Int = 46,
    /** Tratte lunghe (in minuti di viaggio) disegnate più lunghe. */
    val proportionalSpacing: Boolean = false,
    /** L'ultima stazione della linea in alto invece della prima (Anagnina invece di Battistini). */
    val reversed: Boolean = false,
    val nextTrainLabels: NextTrainLabels = NextTrainLabels.NONE,
    val trainStyle: TrainStyle = TrainStyle.ARROW,
    val trainSize: TrainSize = TrainSize.MEDIUM,
    /** Treni che scorrono in modo continuo invece di saltare ogni secondo. */
    val smoothMotion: Boolean = true,
    /** Treni fermi in banchina che "respirano". */
    val pulseStopped: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val keepScreenOn: Boolean = false,
    val useLocation: Boolean = true,
    /** Stazioni preferite (anche di linee diverse), nell'ordine in cui sono state aggiunte; la prima è quella del widget. */
    val favorites: List<StationRef> = emptyList(),
    /** Con il telefono girato la linea si dispone in orizzontale. */
    val horizontalInLandscape: Boolean = true,
    /** Quanti minuti prima dell'arrivo suona l'avviso "il treno sta arrivando". */
    val alertLeadMinutes: Int = 2,
    /** Durante "sono sul treno" condivide anche il percorso GPS (visibile solo al gestore del database). Scelta dell'utente. */
    val shareGpsTrack: Boolean = false,
    /** Meno animazioni, aggiornamenti più radi e posizione meno frequente; di base segue il telefono. */
    val powerSaving: PowerSaving = PowerSaving.AUTO,
) {
    /** Come disegnare la linea: col risparmio energetico niente movimento continuo né "respiro" dei treni fermi. */
    fun forDisplay(saving: Boolean) = if (saving) copy(smoothMotion = false, pulseStopped = false) else this

    companion object {
        const val MIN_SPACING = 36
        const val MAX_SPACING = 96
        val ALERT_LEADS = listOf(1, 2, 3, 5)
    }

    fun toggleFavorite(ref: StationRef) =
        copy(favorites = if (ref in favorites) favorites - ref else favorites + ref)

    /** Le impostazioni predefinite, tenendo linea e preferite: sono scelte, non aspetto. */
    fun reset() = AppSettings(line = line, favorites = favorites)
}

/** Legge e scrive [AppSettings] nelle SharedPreferences; un valore mancante o sconosciuto torna al predefinito. */
class SettingsStore(private val prefs: SharedPreferences) {
    fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            line = lineById(prefs.getString("line", null)),
            stationSpacing = prefs.getInt("stationSpacing", d.stationSpacing)
                .coerceIn(AppSettings.MIN_SPACING, AppSettings.MAX_SPACING),
            proportionalSpacing = prefs.getBoolean("proportionalSpacing", d.proportionalSpacing),
            reversed = prefs.getBoolean("reversed", d.reversed),
            nextTrainLabels = when (val v = prefs.getString("nextTrainLabels", null)) {
                // Nomi delle versioni con la sola linea A
                "TO_BATTISTINI" -> NextTrainLabels.TO_START
                "TO_ANAGNINA" -> NextTrainLabels.TO_END
                else -> NextTrainLabels.entries.firstOrNull { it.name == v } ?: d.nextTrainLabels
            },
            trainStyle = enumPref("trainStyle", d.trainStyle),
            trainSize = enumPref("trainSize", d.trainSize),
            smoothMotion = prefs.getBoolean("smoothMotion", d.smoothMotion),
            pulseStopped = prefs.getBoolean("pulseStopped", d.pulseStopped),
            theme = enumPref("theme", d.theme),
            keepScreenOn = prefs.getBoolean("keepScreenOn", d.keepScreenOn),
            useLocation = prefs.getBoolean("useLocation", d.useLocation),
            favorites = prefs.getString("favorites", "").orEmpty().split(',')
                .mapNotNull { StationRef.parse(it) }.distinct(),
            horizontalInLandscape = prefs.getBoolean("horizontalInLandscape", d.horizontalInLandscape),
            alertLeadMinutes = prefs.getInt("alertLeadMinutes", d.alertLeadMinutes)
                .takeIf { it in AppSettings.ALERT_LEADS } ?: d.alertLeadMinutes,
            shareGpsTrack = prefs.getBoolean("shareGpsTrack", d.shareGpsTrack),
            powerSaving = enumPref("powerSaving", d.powerSaving),
        )
    }

    fun save(s: AppSettings) {
        prefs.edit()
            .putString("line", s.line.id)
            .putInt("stationSpacing", s.stationSpacing)
            .putBoolean("proportionalSpacing", s.proportionalSpacing)
            .putBoolean("reversed", s.reversed)
            .putString("nextTrainLabels", s.nextTrainLabels.name)
            .putString("trainStyle", s.trainStyle.name)
            .putString("trainSize", s.trainSize.name)
            .putBoolean("smoothMotion", s.smoothMotion)
            .putBoolean("pulseStopped", s.pulseStopped)
            .putString("theme", s.theme.name)
            .putBoolean("keepScreenOn", s.keepScreenOn)
            .putBoolean("useLocation", s.useLocation)
            .putString("favorites", s.favorites.joinToString(",") { it.key })
            .putBoolean("horizontalInLandscape", s.horizontalInLandscape)
            .putInt("alertLeadMinutes", s.alertLeadMinutes)
            .putBoolean("shareGpsTrack", s.shareGpsTrack)
            .putString("powerSaving", s.powerSaving.name)
            .apply()
    }

    private inline fun <reified E : Enum<E>> enumPref(key: String, default: E): E =
        prefs.getString(key, null)?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: default
}

/**
 * Posizione verticale (in dp, dal centro della prima stazione in alto) del centro di ogni stazione.
 * Con [AppSettings.proportionalSpacing] ogni tratta è lunga in proporzione al tempo di viaggio medio
 * ([segmentSeconds]), ma mai meno di [AppSettings.MIN_SPACING] perché i nomi restino leggibili.
 */
fun stationCenters(s: AppSettings, segmentSeconds: FloatArray?, line: Line): FloatArray {
    val last = line.last
    val gaps = FloatArray(last) { seg ->
        if (!s.proportionalSpacing || segmentSeconds == null) s.stationSpacing.toFloat()
        else maxOf(AppSettings.MIN_SPACING.toFloat(), s.stationSpacing * segmentSeconds[seg] / segmentSeconds.average().toFloat())
    }
    val centers = FloatArray(line.stations.size)
    // In alto c'è la prima stazione (Battistini), o l'ultima se la linea è capovolta
    var y = 0f
    var prev: Int? = null
    for (i in if (s.reversed) (last downTo 0) else (0..last)) {
        if (prev != null) y += gaps[minOf(i, prev)]
        centers[i] = y
        prev = i
    }
    return centers
}

/** Posizione verticale di un treno all'indice frazionario [pos], fra i centri delle due stazioni vicine. */
fun yAt(centers: FloatArray, pos: Float): Float {
    val i = pos.toInt().coerceIn(0, centers.lastIndex)
    val j = minOf(i + 1, centers.lastIndex)
    return centers[i] + (centers[j] - centers[i]) * (pos - i)
}

/** Sullo schermo il treno va verso l'alto? Dipende dalla direzione e da quale capolinea sta in alto. */
fun movesUp(d: Direction, s: AppSettings) = (d == Direction.TO_START) != s.reversed
