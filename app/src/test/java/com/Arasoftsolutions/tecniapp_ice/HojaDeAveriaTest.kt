package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.ui.averias.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/** Los mismos casos de `hojaAveria` en la web. */
class HojaDeAveriaTest {
    private val c = CatalogoTrabajo(File("src/main/res/raw/trabajo.json").readText())
    private val inicio = LocalDateTime.parse("2026-12-28T08:00").atZone(ZONA_CR).toInstant().toEpochMilli()
    private fun min(m: Int) = inicio + m * 60_000L
    private val caso = AveriaEntity(caseId = "IM-1501483-3-453822", estado = "Resuelta", fechaInicioMillis = inicio, localizacion = "483081700025").aUi().copy(
        pueblo = "0483", atendidoPor = "Persona Uno", atendidoPorUid = "u1",
        tecnicosAtendieron = listOf(TecnicoAtencion("u1", "111", "Persona Uno"), TecnicoAtencion(null, "222", "Persona Dos"), TecnicoAtencion(null, "222", "Persona Tres")),
        horaAtencionInicio = min(20), horaLlegada = min(45), restablecidoMillis = min(180), horaAtencionFinal = min(200),
        kilometrajeInicio = 1000.0, kilometrajeRestablecido = 1012.5, kilometrajeFinal = 1030.0
    )
    private fun armar(a: AveriaUI) = HojaDeAveria.armar(a, c, mapOf("0483" to "Pueblo de Prueba"), "Sin hora registrada")
    private fun filas(a: AveriaUI, t: String) = (armar(a).bloques.first { it.titulo == t } as HojaDeAveria.Cuadro).filas
    private fun datos(a: AveriaUI, t: String) = (armar(a).bloques.first { it.titulo == t } as HojaDeAveria.Datos).datos.toMap()

    @Test fun laOrdenSapSaleSoloSiYaExiste() {
        fun orden(o: String) = (HojaDeAveria.armar(caso, c, emptyMap(), "", orden = o).bloques.first { it.titulo == "Asignación" } as HojaDeAveria.Datos).datos.toMap()["Orden SAP"]
        assertEquals("10100447700", orden("10100447700"))
        assertEquals(null, orden(""))
    }

    @Test fun horasYKilometrajeDeRestablecido() {
        assertTrue(listOf("Servicio restablecido", "28/12/2026", "11:00", "1012.5") in filas(caso, "Horas y kilometraje"))
        assertEquals("3 h", datos(caso, "Resumen de tiempos")["Tiempo sin servicio"])
        assertEquals("30 km", datos(caso, "Resumen de tiempos")["Recorrido"])
        assertEquals("Sin hora registrada", datos(caso.copy(restablecidoMillis = null), "Resumen de tiempos")["Tiempo sin servicio"])
    }

    @Test fun unaFilaPorTecnicoConSuCedula() {
        assertEquals(listOf(listOf("111", "Persona Uno", "Encargado"), listOf("222", "Persona Dos", "Miembro")), filas(caso, "Técnicos que atendieron"))
    }

    @Test fun soloLoQueAplica() {
        val sin = armar(caso).bloques.map { it.titulo }
        assertTrue(sin.none { it in listOf("Cambio de medidor", "Reportado a la jefatura", "Lo que reportó el ICE") })
        val con = armar(caso.copy(causaTipo = "FLORA", reporte = ReporteSupervisor("PODA", "Todo el tramo"), danos = listOf(Dano("FUSIBLE", mapOf("instalado" to "15 A"))))).bloques.map { it.titulo }
        assertTrue("Reportado a la jefatura" in con)
        assertTrue(con.any { it.startsWith("Equipo: ") })
        assertEquals("4830-817-000-25 · Pueblo de Prueba", armar(caso).lugar)
    }

    @Test fun mandaLaJefaturaDelLugarMasCercano() {
        fun jefe(n: String, cargo: String) = Jefe("1", n, cargo)
        val j = Jefaturas(mapOf("GUACIMO" to jefe("Ana", "supervisor")), mapOf("S_GUAPILES" to jefe("Luis", "supervisor")), mapOf("HUETAR_ATLANTICA" to jefe("Rosa", "coordinador")))
        assertEquals("Ana" to "Rosa", j.de("Guácimo", "S.GUAPILES", "Huetar Atlántica").let { (s, c) -> s?.nombre to c?.nombre })
        assertEquals("Luis", j.de("Guápiles", "S.GUAPILES", "HUETAR ATLANTICA").first?.nombre)
        assertEquals(null to null, Jefaturas().de("Guácimo", "", "Brunca"))
    }
}
