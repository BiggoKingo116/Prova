package it.roma.metroa

import kotlin.math.*

data class Station(val name: String, val lat: Double, val lon: Double, val interchange: String? = null)

/** Verso la prima stazione della linea (indice 0) o verso l'ultima. */
enum class Direction { TO_START, TO_END }

/** +1 verso la fine della linea (indici crescenti), -1 verso l'inizio. */
val Direction.step: Int get() = if (this == Direction.TO_END) 1 else -1

/**
 * Una linea della metro come la vede l'app: stazioni in fila (coordinate dal GTFS di Roma Mobilità, media
 * delle due banchine), colore e nomi delle direzioni nel database ([wireStart], [wireEnd]).
 * B e B1 hanno in comune il tratto Laurentina–Bologna (stessi indici, da 0 a 14): [routes] sono le linee
 * del GTFS i cui treni passano anche su questa.
 */
class Line(
    /** Identificativo nel database e nelle preferenze: "A", "B", "B1". */
    val id: String,
    /** route_id del GTFS dei treni di questa linea. */
    val routeId: String,
    val routes: Set<String>,
    val stations: List<Station>,
    val wireStart: String,
    val wireEnd: String,
    val color: Long,
    val colorDark: Long,
    val soft: Long,
    val softDark: Long,
    /** La stazione proposta quando non se ne conosce una migliore: Termini, o San Giovanni sulla C. */
    private val defaultName: String = "Termini",
) {
    val name get() = "Metro $id"
    val last get() = stations.lastIndex
    val indices get() = stations.indices
    val span get() = "${stations.first().name} – ${stations.last().name}"
    val defaultStation get() = stations.indexOfFirst { it.name == defaultName }.coerceAtLeast(0)

    /** Capolinea verso cui va la direzione. */
    fun terminus(d: Direction) = if (d == Direction.TO_END) last else 0

    fun terminusName(d: Direction) = stations[terminus(d)].name

    /** In questa stazione e direzione i treni finiscono la corsa: non ci sono partenze. */
    fun isEndOfLine(station: Int, d: Direction) = station == terminus(d)

    /** Capolinea da cui i treni di questa direzione partono. */
    fun isStartOfLine(station: Int, d: Direction) = station == last - terminus(d)

    /** Distanza in metri fra il punto e la stazione [i] (approssimazione piana, precisa a pochi metri in città). */
    fun distanceTo(lat: Double, lon: Double, i: Int): Double = distanceM(lat, lon, stations[i])

    /** Indice della stazione più vicina al punto, o null se è più lontana di [maxM] metri. */
    fun nearestStation(lat: Double, lon: Double, maxM: Double = 300.0): Int? =
        indices.minBy { distanceTo(lat, lon, it) }.takeIf { distanceTo(lat, lon, it) <= maxM }

    /** Il nome della direzione nel database ("TO_ANAGNINA"). */
    fun wire(d: Direction) = if (d == Direction.TO_END) wireEnd else wireStart

    fun parseDirection(s: String?): Direction? = when (s) {
        wireStart -> Direction.TO_START
        wireEnd -> Direction.TO_END
        else -> null
    }

    override fun toString() = id
}

fun distanceM(lat: Double, lon: Double, s: Station): Double =
    hypot((lon - s.lon) * cos(Math.toRadians(lat)) * 111_320.0, (lat - s.lat) * 110_540.0)

val LINE_A = Line(
    "A", "MEA", setOf("MEA"),
    listOf(
        Station("Battistini", 41.9063, 12.4149),
        Station("Cornelia", 41.9006, 12.4264),
        Station("Baldo degli Ubaldi", 41.8992, 12.4345),
        Station("Valle Aurelia", 41.9028, 12.4413, "FL3"),
        Station("Cipro", 41.9075, 12.4474),
        Station("Ottaviano", 41.9094, 12.4581),
        Station("Lepanto", 41.9114, 12.4661),
        Station("Flaminio", 41.9127, 12.4764, "Roma–Viterbo"),
        Station("Spagna", 41.9079, 12.4824),
        Station("Barberini", 41.9037, 12.4887),
        Station("Repubblica", 41.9027, 12.4963),
        Station("Termini", 41.9010, 12.5000, "B"),
        Station("Vittorio Emanuele", 41.8945, 12.5044),
        Station("Manzoni", 41.8906, 12.5065),
        Station("San Giovanni", 41.8856, 12.5095, "C"),
        Station("Re di Roma", 41.8818, 12.5141),
        Station("Ponte Lungo", 41.8777, 12.5190, "FL1"),
        Station("Furio Camillo", 41.8747, 12.5230),
        Station("Colli Albani", 41.8697, 12.5294),
        Station("Arco di Travertino", 41.8660, 12.5360),
        Station("Porta Furba", 41.8638, 12.5481),
        Station("Numidio Quadrato", 41.8620, 12.5526),
        Station("Lucio Sestio", 41.8597, 12.5572),
        Station("Giulio Agricola", 41.8566, 12.5627),
        Station("Subaugusta", 41.8536, 12.5681),
        Station("Cinecittà", 41.8496, 12.5740),
        Station("Anagnina", 41.8429, 12.5858),
    ),
    "TO_BATTISTINI", "TO_ANAGNINA",
    0xFFE4572E, 0xFFF06A40, 0xFFF7D7CB, 0xFF4A2519,
)

/** Il tratto Laurentina–Bologna, comune a B e B1. */
private val B_TRUNK = listOf(
    Station("Laurentina", 41.8272, 12.4806),
    Station("EUR Fermi", 41.8287, 12.4709),
    Station("EUR Palasport", 41.8301, 12.4660),
    Station("EUR Magliana", 41.8396, 12.4635, "Roma–Lido"),
    Station("Marconi", 41.8488, 12.4755),
    Station("Basilica San Paolo", 41.8560, 12.4783, "Roma–Lido"),
    Station("Garbatella", 41.8665, 12.4831),
    Station("Piramide", 41.8757, 12.4821, "Roma–Lido, FS"),
    Station("Circo Massimo", 41.8834, 12.4878),
    Station("Colosseo", 41.8913, 12.4915, "C"),
    Station("Cavour", 41.8951, 12.4938),
    Station("Termini", 41.9010, 12.5002, "A"),
    Station("Castro Pretorio", 41.9062, 12.5055),
    Station("Policlinico", 41.9087, 12.5122),
)

private const val B_COLOR = 0xFF0570B5
private const val B_COLOR_DARK = 0xFF4A9BE0
private const val B_SOFT = 0xFFCFE2F3
private const val B_SOFT_DARK = 0xFF15324C

val LINE_B = Line(
    "B", "MEB", setOf("MEB", "MEB1"),
    B_TRUNK + listOf(
        Station("Bologna", 41.9136, 12.5208, "B1"),
        Station("Tiburtina", 41.9101, 12.5302, "FS"),
        Station("Quintiliani", 41.9148, 12.5390),
        Station("Monti Tiburtini", 41.9160, 12.5476),
        Station("Pietralata", 41.9141, 12.5556),
        Station("Santa Maria del Soccorso", 41.9160, 12.5614),
        Station("Ponte Mammolo", 41.9209, 12.5652),
        Station("Rebibbia", 41.9257, 12.5727),
    ),
    "TO_LAURENTINA", "TO_REBIBBIA",
    B_COLOR, B_COLOR_DARK, B_SOFT, B_SOFT_DARK,
)

val LINE_B1 = Line(
    "B1", "MEB1", setOf("MEB", "MEB1"),
    B_TRUNK + listOf(
        Station("Bologna", 41.9136, 12.5208, "B"),
        Station("Sant'Agnese/Annibaliano", 41.9238, 12.5163),
        Station("Libia", 41.9317, 12.5192),
        Station("Conca d'Oro", 41.9390, 12.5274),
        Station("Jonio", 41.9473, 12.5278),
    ),
    "TO_LAURENTINA", "TO_JONIO",
    B_COLOR, B_COLOR_DARK, B_SOFT, B_SOFT_DARK,
)

val LINE_C = Line(
    "C", "MEC", setOf("MEC"),
    listOf(
        Station("Pantano", 41.8656, 12.7077),
        Station("Graniti", 41.8656, 12.6978),
        Station("Finocchio", 41.8655, 12.6879),
        Station("Bolognetta", 41.8652, 12.6810),
        Station("Borghesiana", 41.8648, 12.6666),
        Station("Fontana Candida", 41.8649, 12.6581),
        Station("Grotte Celoni", 41.8629, 12.6461),
        Station("Torre Gaia", 41.8641, 12.6356),
        Station("Torre Angela", 41.8643, 12.6255),
        Station("Torrenova", 41.8633, 12.6167),
        Station("Giardinetti", 41.8640, 12.6103),
        Station("Torre Maura", 41.8668, 12.5969),
        Station("Torre Spaccata", 41.8692, 12.5865),
        Station("Alessandrino", 41.8709, 12.5790),
        Station("Parco di Centocelle", 41.8745, 12.5684),
        Station("Mirti", 41.8810, 12.5667),
        Station("Gardenie", 41.8860, 12.5621),
        Station("Teano", 41.8894, 12.5514),
        Station("Malatesta", 41.8873, 12.5402),
        Station("Pigneto", 41.8883, 12.5286),
        Station("Lodi", 41.8870, 12.5188),
        Station("San Giovanni", 41.8855, 12.5098, "A"),
        Station("Porta Metronia", 41.8826, 12.5035),
        Station("Colosseo – Fori Imperiali", 41.8913, 12.4913, "B"),
    ),
    "TO_PANTANO", "TO_COLOSSEO",
    0xFF008456, 0xFF3DBB8A, 0xFFCDEBDD, 0xFF113D2B,
    defaultName = "San Giovanni",
)

val LINES = listOf(LINE_A, LINE_B, LINE_B1, LINE_C)

/** La linea con questo id; una sconosciuta (dati di versioni precedenti) è la A. */
fun lineById(id: String?): Line = LINES.firstOrNull { it.id == id } ?: LINE_A

/** Una stazione di una linea: per preferite, posizione e avvisi, che possono essere su linee diverse. */
data class StationRef(val line: Line, val station: Int) {
    val name: String get() = line.stations[station].name
    /** "B:11", come si salva nelle preferenze. */
    val key: String get() = "${line.id}:$station"

    companion object {
        /** Da "B:11"; un numero da solo (versioni con la sola linea A) è una stazione della A. */
        fun parse(s: String): StationRef? {
            val parts = s.trim().split(':')
            val line = if (parts.size == 2) LINES.firstOrNull { it.id == parts[0] } ?: return null else LINE_A
            val i = parts.last().toIntOrNull()?.takeIf { it in line.indices } ?: return null
            return StationRef(line, i)
        }
    }
}
