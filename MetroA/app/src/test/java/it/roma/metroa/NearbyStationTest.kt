package it.roma.metroa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyStationTest {
    @Test fun atStationWithin500m() {
        val termini = LINE_A.stations[11]
        val w = whereFrom(termini.lat, termini.lon, 15f, precise = true)
        assertEquals(StationRef(LINE_A, 11), w.ref)
        assertTrue(w.atStation)
        assertEquals(11, (w as Where).stationOn(LINE_A))
        // Circa 1 km oltre il capolinea Anagnina: si mostra la stazione più vicina, ma non "sei qui"
        val anagnina = LINE_A.stations[LINE_A.last]
        val far = whereFrom(anagnina.lat, anagnina.lon + 0.012, 15f, precise = true)
        assertEquals(StationRef(LINE_A, LINE_A.last), far.ref)
        assertFalse(far.atStation)
        assertTrue(far.distanceM.toString(), far.distanceM in 900..1100)
        assertNull((far as Where).stationOn(LINE_A))
    }

    @Test fun vagueFixIsNeverAtAStation() {
        val flaminio = LINE_A.stations[7]
        assertTrue(whereFrom(flaminio.lat, flaminio.lon, 30f, precise = true).atStation)
        // Stesso punto ma errore di 600 m (sola rete, in galleria): non si dice "sei a Flaminio"
        assertFalse(whereFrom(flaminio.lat, flaminio.lon, 600f, precise = true).atStation)
    }

    @Test fun everyStationIsItsOwnNearest() {
        for (line in LINES) line.stations.forEachIndexed { i, s ->
            assertEquals("${line.id} ${s.name}", StationRef(line, i), whereFrom(s.lat, s.lon, 10f, true, preferred = line).ref)
        }
    }

    /** Termini e il tratto comune di B e B1 sono su più linee: vince quella che si sta guardando. */
    @Test fun sharedStationsFollowTheShownLine() {
        val termini = LINE_A.stations[11]
        assertEquals(LINE_A, whereFrom(termini.lat, termini.lon, 10f, true, preferred = LINE_A).ref.line)
        assertEquals(StationRef(LINE_B, 11), whereFrom(termini.lat, termini.lon, 10f, true, preferred = LINE_B).ref)
        val bologna = LINE_B.stations[14]
        assertEquals(StationRef(LINE_B1, 14), whereFrom(bologna.lat, bologna.lon, 10f, true, preferred = LINE_B1).ref)
        // A Jonio, guardando la A: la stazione vicina è comunque Jonio, sulla B1
        val jonio = LINE_B1.stations.last()
        val w = whereFrom(jonio.lat, jonio.lon, 10f, true, preferred = LINE_A)
        assertEquals(StationRef(LINE_B1, LINE_B1.last), w.ref)
        assertNull((w as Where).stationOn(LINE_A))
        assertEquals(LINE_B1.last, (w as Where).stationOn(LINE_B1))
    }

    @Test fun directionsHaveDatabaseNamesPerLine() {
        assertEquals("TO_ANAGNINA", LINE_A.wire(Direction.TO_END))
        assertEquals("TO_BATTISTINI", LINE_A.wire(Direction.TO_START))
        assertEquals("TO_REBIBBIA", LINE_B.wire(Direction.TO_END))
        assertEquals("TO_JONIO", LINE_B1.wire(Direction.TO_END))
        assertEquals(Direction.TO_START, LINE_B1.parseDirection("TO_LAURENTINA"))
        assertNull(LINE_B.parseDirection("TO_ANAGNINA"))
        assertEquals("Rebibbia", LINE_B.terminusName(Direction.TO_END))
        assertEquals(11, LINE_B.defaultStation)
        assertEquals("TO_COLOSSEO", LINE_C.wire(Direction.TO_END))
        assertEquals("San Giovanni", LINE_C.stations[LINE_C.defaultStation].name)
        // San Giovanni c'è su A e C: vince la linea che si sta guardando
        val sg = LINE_A.stations[14]
        assertEquals(StationRef(LINE_C, 21), whereFrom(sg.lat, sg.lon, 10f, true, preferred = LINE_C).ref)
        assertEquals(StationRef(LINE_A, 14), whereFrom(sg.lat, sg.lon, 10f, true, preferred = LINE_A).ref)
        // B e B1 hanno lo stesso tratto Laurentina–Bologna, con gli stessi indici
        val trunk = { l: Line -> l.stations.take(15).map { Triple(it.name, it.lat, it.lon) } }
        assertEquals(trunk(LINE_B), trunk(LINE_B1))
    }

    @Test fun terminusByDirection() {
        assertTrue(LINE_A.isEndOfLine(LINE_A.last, Direction.TO_END))
        assertTrue(LINE_A.isEndOfLine(0, Direction.TO_START))
        assertTrue(LINE_A.isStartOfLine(0, Direction.TO_END))
        assertTrue(LINE_A.isStartOfLine(LINE_A.last, Direction.TO_START))
        assertFalse(LINE_A.isEndOfLine(11, Direction.TO_END) || LINE_A.isStartOfLine(11, Direction.TO_END))
    }

    @Test fun keepsTheBetterFix() {
        assertTrue(isBetterFix(1_000, 50f, null, null))
        // Più precisa: meglio, anche se di poco più vecchia
        assertTrue(isBetterFix(1_000, 20f, 5_000, 200f))
        // Meno precisa e non più recente: peggio
        assertFalse(isBetterFix(5_000, 900f, 5_000, 30f))
        // Poco più recente e precisione simile: meglio (ci si sta muovendo)
        assertTrue(isBetterFix(8_000, 60f, 5_000, 30f))
        // Una posizione di rete molto vaga non sostituisce un buon GPS di poco prima (in galleria sbaglia stazione)...
        assertFalse(isBetterFix(100_000, 900f, 5_000, 10f))
        // ...ma dopo 2 minuti sì: la vecchia non dice più dove si è
        assertTrue(isBetterFix(130_000, 900f, 5_000, 10f))
        // Molto più vecchia perde comunque
        assertFalse(isBetterFix(5_000, 5f, 100_000, 900f))
    }
}
