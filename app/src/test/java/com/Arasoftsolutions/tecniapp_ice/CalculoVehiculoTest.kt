package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.aLectura
import com.Arasoftsolutions.tecniapp_ice.vehiculo.CalculoVehiculo
import com.Arasoftsolutions.tecniapp_ice.vehiculo.CalculoVehiculo.DIA
import com.Arasoftsolutions.tecniapp_ice.vehiculo.CalculoVehiculo.Revision
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Lectura
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Medida
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Nivel
import com.Arasoftsolutions.tecniapp_ice.vehiculo.Servicio
import com.Arasoftsolutions.tecniapp_ice.vehiculo.TipoServicio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CalculoVehiculoTest {
    private val hoy = LocalDate.of(2026, 12, 24)
    private val ahora = hoy.toEpochDay() * DIA + DIA / 2
    private fun hace(dias: Int, valor: Double) = Lectura(ahora - dias * DIA, valor)
    private fun servicio(tipo: TipoServicio, hace: Long, valor: Double?, proximo: Double? = null, fecha: LocalDate? = null) =
        Servicio("$tipo$hace", tipo, hoy.minusDays(hace), ahora - hace * DIA, valor, proximo, fecha)
    private fun vence(vararg s: Servicio, actual: Double, ritmo: Double? = null, m: Medida = Medida.KILOMETROS) =
        CalculoVehiculo.vencimientos(s.toList(), actual, ritmo, m, hoy)

    @Test
    fun elRitmoSaleDeLasLecturasYaAnotadas() {
        assertEquals(50.0, CalculoVehiculo.ritmoDiario(listOf(hace(40, 80_000.0), hace(20, 81_000.0), hace(0, 82_000.0)), ahora)!!, 0.01)
        assertNull(CalculoVehiculo.ritmoDiario(listOf(hace(3, 80_000.0), hace(0, 80_300.0)), ahora))
        assertNull(CalculoVehiculo.ritmoDiario(emptyList(), ahora))
    }

    @Test
    fun unaLecturaEquivocadaNoDistorsionaElRitmo() {
        val conError = listOf(hace(40, 80_000.0), hace(20, 810_000.0), hace(10, 81_500.0), hace(0, 82_000.0))
        assertEquals(50.0, CalculoVehiculo.ritmoDiario(conError, ahora)!!, 0.01)
    }

    @Test
    fun elUsoPorMesNoCuentaLaLecturaEquivocada() {
        val l = listOf(hace(90, 1_000.0), hace(40, 1_600.0), hace(30, 99_999.0), hace(28, 2_000.0), hace(3, 2_500.0))
        assertEquals(listOf(0.0, 0.0, 1_000.0, 500.0), CalculoVehiculo.usoPorMes(l, ahora, 4).map { it.second })
        assertTrue(CalculoVehiculo.usoPorMes(listOf(hace(3, 2_500.0)), ahora).isEmpty())
    }

    @Test
    fun soloCuentaElUltimoServicioDeCadaTipo() {
        val v = vence(
            servicio(TipoServicio.ACEITE, 400, 5_000.0, 10_000.0), servicio(TipoServicio.ACEITE, 10, 20_000.0, 25_000.0),
            servicio(TipoServicio.FRENOS, 90, 2_000.0, 22_000.0), actual = 21_000.0
        )
        assertEquals(listOf(TipoServicio.FRENOS, TipoServicio.ACEITE), v.map { it.servicio.tipo })
        assertEquals(1_000.0, v.first().restante!!, 0.0)
        assertEquals(Nivel.AL_DIA, v.first().nivel)
    }

    @Test
    fun vencePorKilometrosOPorFechaLoQueLleguePrimero() {
        val s = servicio(TipoServicio.ACEITE, 60, 80_000.0, 85_000.0, hoy.plusDays(120))
        val porUso = vence(s, actual = 83_000.0, ritmo = 50.0).single()
        assertTrue(porUso.estimada)
        assertEquals(hoy.plusDays(40), porUso.fecha)
        val porFecha = vence(s, actual = 80_100.0, ritmo = 5.0).single()
        assertFalse(porFecha.estimada)
        assertEquals(hoy.plusDays(120), porFecha.fecha)
        assertEquals(Nivel.VENCIDO, vence(s.copy(proximaFecha = hoy.minusDays(1)), actual = 80_100.0).single().nivel)
        assertEquals(Nivel.VENCIDO, vence(s, actual = 85_000.0).single().nivel)
    }

    @Test
    fun avisaConTiempo() {
        val s = servicio(TipoServicio.ACEITE, 60, 80_000.0, 85_000.0)
        assertEquals(Nivel.PRONTO, vence(s, actual = 84_600.0).single().nivel)
        // Faltan 1 000 km, pero a 100 por día son diez días.
        assertEquals(Nivel.PRONTO, vence(s, actual = 84_000.0, ritmo = 100.0).single().nivel)
        assertEquals(Nivel.AL_DIA, vence(s, actual = 84_000.0).single().nivel)
        assertEquals(Nivel.PRONTO, vence(servicio(TipoServicio.ACEITE, 9, 900.0, 1_150.0), actual = 1_130.0, m = Medida.HORAS).single().nivel)
        assertTrue(vence(servicio(TipoServicio.OTRO, 5, 80_000.0), actual = 80_100.0).isEmpty())
    }

    @Test
    fun lasLecturasDudosasPidenConfirmacion() {
        fun r(nueva: Double, actual: Double) = CalculoVehiculo.revisar(nueva, actual, ahora - 2 * DIA, 60.0, Medida.KILOMETROS, ahora)
        assertEquals(Revision.NORMAL, r(84_350.0, 84_200.0))
        assertEquals(Revision.MENOR, r(8_435.0, 84_200.0))
        assertEquals(Revision.SALTO, r(843_500.0, 84_200.0))
        assertEquals(Revision.NORMAL, r(84_200.0, 0.0))
    }

    @Test
    fun laUltimaLecturaMandaAunqueCorrijaHaciaAbajo() {
        val h = listOf(Lectura(100, 94_200.0), Lectura(200, 84_250.0))
        assertEquals(84_250.0, CalculoVehiculo.vigente(94_200.0, 100, h), 0.0)
        assertEquals(84_900.0, CalculoVehiculo.vigente(84_900.0, 300, h), 0.0)
        // Sin fecha publicada no se sabe cuál es más nueva: no se baja.
        assertEquals(94_200.0, CalculoVehiculo.vigente(94_200.0, null, h.drop(1)), 0.0)
        assertEquals(70.0, CalculoVehiculo.vigente(70.0, null, emptyList()), 0.0)
    }

    @Test
    fun reconoceLosNombresDeVersionesAnteriores() {
        assertEquals(TipoServicio.ACEITE, TipoServicio.de("Cambio de aceite"))
        assertEquals(TipoServicio.GENERAL, TipoServicio.de("Revisión"))
        assertEquals(TipoServicio.GENERAL, TipoServicio.de("Mantenimiento general"))
        assertEquals(TipoServicio.TECNICA, TipoServicio.de("Revisión técnica"))
        assertEquals(TipoServicio.OTRO, TipoServicio.de("Otros"))
        TipoServicio.entries.forEach { assertEquals(it, TipoServicio.de(it.texto)) }
    }

    @Test
    fun laLecturaAceptaSeparadoresDeMiles() {
        assertEquals(84_200.0, "84 200".aLectura()!!, 0.0)
        assertEquals(84_200.0, "84.200".aLectura()!!, 0.0)
        assertNull("".aLectura())
        assertNull("123456789".aLectura())
    }
}
