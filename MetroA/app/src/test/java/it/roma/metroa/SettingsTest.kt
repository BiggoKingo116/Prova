package it.roma.metroa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    @Test fun uniformSpacing() {
        val c = stationCenters(AppSettings(stationSpacing = 50), null, LINE_A)
        assertEquals(0f, c[0], 0f)
        assertEquals(50f, c[1], 0f)
        assertEquals(50f * LINE_A.last, c[LINE_A.last], 0f)
    }

    @Test fun reversedPutsAnagninaOnTop() {
        val c = stationCenters(AppSettings(stationSpacing = 50, reversed = true), null, LINE_A)
        assertEquals(0f, c[LINE_A.last], 0f)
        assertEquals(50f * LINE_A.last, c[0], 0f)
        assertTrue(movesUp(Direction.TO_END, AppSettings(reversed = true)))
        assertFalse(movesUp(Direction.TO_END, AppSettings()))
    }

    @Test fun proportionalSpacingFollowsTravelTimeButStaysReadable() {
        // Una tratta lunga il doppio delle altre, una lunghissima e una brevissima
        val seconds = FloatArray(LINE_A.last) { 90f }.also { it[3] = 180f; it[10] = 30f }
        val c = stationCenters(AppSettings(stationSpacing = 60, proportionalSpacing = true), seconds, LINE_A)
        val gap = { i: Int -> c[i + 1] - c[i] }
        assertTrue(gap(3) > 1.9f * gap(0))
        // Mai sotto il minimo, perché i nomi non si sovrappongano
        assertEquals(AppSettings.MIN_SPACING.toFloat(), gap(10), 0.01f)
        // Con la spaziatura fissa l'orario non conta
        val fixed = stationCenters(AppSettings(stationSpacing = 60), seconds, LINE_A)
        assertEquals(60f, fixed[4] - fixed[3], 0f)
    }

    @Test fun powerSavingFollowsSettingAndPhone() {
        assertFalse(isSaving(PowerSaving.OFF, systemSaver = true))   // spento: anche col risparmio del telefono
        assertTrue(isSaving(PowerSaving.ON, systemSaver = false))    // sempre: anche senza
        assertTrue(isSaving(PowerSaving.AUTO, systemSaver = true))   // automatico: segue il telefono
        assertFalse(isSaving(PowerSaving.AUTO, systemSaver = false))
        assertEquals(PowerSaving.AUTO, AppSettings().powerSaving)    // di base automatico
    }

    @Test fun powerSavingTurnsOffAnimationsButKeepsChoices() {
        val s = AppSettings(smoothMotion = true, pulseStopped = true, trainStyle = TrainStyle.CAR)
        val saving = s.forDisplay(saving = true)
        assertFalse(saving.smoothMotion)
        assertFalse(saving.pulseStopped)
        assertEquals(TrainStyle.CAR, saving.trainStyle)
        // Le scelte dell'utente restano: quando il risparmio si spegne tornano come prima
        assertEquals(s, s.forDisplay(saving = false))
    }

    @Test fun favoritesKeepOrderAndToggle() {
        val termini = StationRef(LINE_A, 11)
        val jonio = StationRef(LINE_B1, LINE_B1.last)
        val s = AppSettings().toggleFavorite(termini).toggleFavorite(jonio)
        assertEquals(listOf(termini, jonio), s.favorites)
        assertEquals(listOf(jonio), s.toggleFavorite(termini).favorites)
        // Termini della B è un'altra preferita rispetto a Termini della A
        assertEquals(3, s.toggleFavorite(StationRef(LINE_B, 11)).favorites.size)
    }

    @Test fun stationRefsSurviveSavingAndOldFormat() {
        assertEquals(StationRef(LINE_B1, 18), StationRef.parse(StationRef(LINE_B1, 18).key))
        // Le versioni con la sola linea A salvavano solo il numero
        assertEquals(StationRef(LINE_A, 11), StationRef.parse("11"))
        assertEquals(null, StationRef.parse("B:40"))
        assertEquals(null, StationRef.parse("Z:1"))
        // Reimpostare non cambia linea e preferite
        val s = AppSettings(line = LINE_B, favorites = listOf(StationRef(LINE_B, 3)), stationSpacing = 80)
        assertEquals(AppSettings(line = LINE_B, favorites = listOf(StationRef(LINE_B, 3))), s.reset())
    }

    @Test fun eachLineHasItsOwnLength() {
        val b1 = stationCenters(AppSettings(stationSpacing = 50), null, LINE_B1)
        assertEquals(LINE_B1.stations.size, b1.size)
        assertEquals(50f * LINE_B1.last, b1.last(), 0f)
        assertEquals("↓ Rebibbia", NextTrainLabels.TO_END.label(LINE_B))
    }

    @Test fun trainsSitBetweenStationCenters() {
        val c = stationCenters(AppSettings(stationSpacing = 40), null, LINE_A)
        assertEquals(40f * 2.5f, yAt(c, 2.5f), 0.001f)
        assertEquals(c[LINE_A.last], yAt(c, LINE_A.last.toFloat()), 0f)
        val r = stationCenters(AppSettings(stationSpacing = 40, reversed = true), null, LINE_A)
        assertEquals((r[2] + r[3]) / 2, yAt(r, 2.5f), 0.001f)
    }
}
