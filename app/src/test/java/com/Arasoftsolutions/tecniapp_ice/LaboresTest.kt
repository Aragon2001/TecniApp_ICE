package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.averias.MaterialUso
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.OrdenSap
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.TrabajoLabor
import com.Arasoftsolutions.tecniapp_ice.Database.sync.RtdbNodeResolver
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.EstadoGasto
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.FirmaDeGasto
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.LaborGastada
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.MaterialEntrega
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.ReglasDescargo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los mismos casos que `labores.test.ts` en la web. */
class LaboresTest {
    private val c = CatalogoLabores(File("src/main/res/raw/labores.json").readText())
    private val lista = CatalogoLabores.leerOrdenes(listOf(
        "C;707-4;Guápiles", "C;707-3;Cariari", "101;707-4;MANTO DE AISLADORES GUAPILES", "102;707-3;MANTO DE AISLADORES CARIARI", "103;;SUSPENDER SERVICIO GENERAL",
        "104;707-3;SUSPENDER SERVICIO CARIARI", "basura", "105;707-4;MEJORA; RED"
    ).joinToString("\n"))
    private val ordenes = lista.first

    @Test fun leeLaListaDeOrdenes() {
        assertEquals(listOf("101", "102", "103", "104", "105"), ordenes.map { it.orden })
        assertEquals("MEJORA; RED", ordenes[4].nombre)
        assertEquals("Guápiles", lista.second["707-4"])
    }

    @Test fun laOrdenSaleDelTrabajoYDelCircuito() {
        fun de(a: String, ct: String?) = c.ordenesPara(a, null, ct, ordenes).map { it.orden }
        assertEquals(listOf("101"), de("Mantener_Aisladores", "707-4"))
        assertEquals(2, de("Mantener_Aisladores", null).size)
        assertEquals(listOf("104"), de("Suspension", "707-3"))
        assertEquals(listOf("103"), de("Suspension", "709-1"))
        assertTrue(de("Apoyo_Interno", null).isEmpty())
        assertEquals(listOf("707-3", "707-4"), c.circuitosPara("Mantener_Aisladores", null, ordenes))
    }

    @Test fun diceQueFaltaParaDarConLaOrden() {
        fun de(a: String, ct: String?) = c.ayudaDeOrden(TrabajoLabor(a, ct = ct), ordenes)
        assertTrue(c.ayudaDeOrden(null, emptyList()).startsWith("Tu región aún"))
        assertTrue(de("Mantener_Aisladores", null).startsWith("Elige el circuito"))
        assertTrue("en ese circuito" in de("Mantener_Aisladores", "709-1"))
        assertTrue("no trae" in de("Apoyo_Interno", null))
        assertTrue(": " in c.elegibles.first { it.a == "Lectura" }.texto)
    }

    @Test fun unaOrdenDiceQueTrabajoEs() {
        assertEquals(TrabajoLabor("Mantener_Aisladores", ct = "707-4"), c.trabajoDeOrden(ordenes[0]))
        assertNull(c.trabajoDeOrden(OrdenSap("1", "ALGO RARO", emptyList())))
    }

    @Test fun muestraSoloLosCamposQueTocan() {
        val s = TrabajoLabor("Suspension", d = mapOf("cantidad" to "5"))
        assertEquals(listOf("cantidad", "usaSellos"), c.camposDe(s).map { it.id })
        val con = s.copy(d = s.d + mapOf("usaSellos" to "Sí", "selloInstalado" to " 99 "))
        assertTrue(c.camposDe(con).size > 3)
        assertEquals(mapOf("cantidad" to "5", "usaSellos" to "No"), c.limpio(con.copy(d = con.d + ("usaSellos" to "No"))).d)
        assertEquals("cantidad", c.faltaEn(TrabajoLabor("Suspension"))?.campo)
        assertEquals("Escribe solo números.", c.faltaEn(TrabajoLabor("Suspension", d = mapOf("cantidad" to "x")))?.mensaje)
        assertNull(c.faltaEn(s))
        assertEquals("s", c.faltaEn(TrabajoLabor("Lectura"))?.campo)
        assertEquals("a", c.faltaEn(TrabajoLabor("No_existe"))?.campo)
    }

    @Test fun seGuardaYSeLeeIgual() {
        val x = c.limpio(TrabajoLabor("Suspension", d = mapOf("cantidad" to "5"), ct = "707-4", f = listOf("nube://a"), m = listOf(MaterialUso("1", "Sello", 2), MaterialUso("2", "", 0))))
        assertEquals(1, x.m.size)
        val json = CatalogoLabores.escribir(x)
        assertEquals(x, CatalogoLabores.leerTrabajo(json))
        assertEquals("Cantidad: 5. Circuito: 707-4", c.resumenDe(x))
        assertEquals("Barrio Lomas. Cantidad: 5. Circuito: 707-4", c.detalleCompleto("Barrio Lomas.", json))
        assertNull(CatalogoLabores.leerTrabajo("{"))
        assertEquals("", c.detalleCompleto(null, null))
    }

    @Test fun todoSePuedeElegirYTieneNombre() {
        assertTrue(c.elegibles.size > 100)
        c.elegibles.forEach { l -> assertTrue(l.texto in c.nombreDe(l.a, l.s)); c.camposDe(TrabajoLabor(l.a, l.s)) }
    }

    @Test fun laMismaRegionConOtroNombre() {
        listOf("HUETAR", "Huetar Atlántica", "Región Huetar Atlántica", "Región Huetar Caribe", "HUETAR_ATLANTICA").forEach { assertTrue(it, RtdbNodeResolver.mismaRegion("huetar", it)) }
        listOf("Región Chorotega", "Huetar Norte", "").forEach { assertFalse(it, RtdbNodeResolver.mismaRegion("huetar", it)) }
    }

    @Test fun lasRespuestasLlevanALaOrden() {
        val x = TrabajoLabor("Mantener_Aisladores")
        assertTrue(c.faltaCircuito(x, ordenes))
        assertFalse(c.faltaCircuito(x.copy(ct = "707-4"), ordenes))
        assertFalse(c.faltaCircuito(TrabajoLabor("Apoyo_Interno"), ordenes))
        assertEquals("101", c.ordenQueQueda("", ordenes.take(1)))
        assertEquals("102", c.ordenQueQueda("102", ordenes.take(2)))
        assertEquals("", c.ordenQueQueda("104", ordenes.take(2)))
        assertEquals("", c.ordenQueQueda("104", emptyList()))
        assertFalse(c.trabajoElegido(TrabajoLabor("Lectura")))
        assertTrue(c.trabajoElegido(TrabajoLabor("Lectura", c.actividadDe("Lectura")!!.subs[0].id)))
        assertTrue(c.trabajoElegido(TrabajoLabor("Suspension")))
        assertFalse(c.trabajoElegido(TrabajoLabor("No_existe")))
    }

    @Test fun elMaterialDeUnaLaborSeDescarga() {
        val m = listOf(MaterialEntrega("1", "Fusible", 2.0))
        fun firma(id: String, l: LaborGastada?) = FirmaDeGasto(id, EstadoGasto.RETIRADO, "u", "Ana", "Mantenimiento", 50, m, labor = l)
        val r = ReglasDescargo.deLabores(listOf(firma("a", LaborGastada("Guácimo", 100, "101")), firma("b", LaborGastada("", 10, "")), firma("c", null)), 60)
        assertEquals(1, r.size)
        assertEquals(TipoTramo.LABOR, r[0].tipo)
        assertEquals("101", r[0].orden)
    }

    @Test
    fun laCuentaDeUnaLamparaEsLaDeAlumbradoCorrectivoDeSuCircuito() {
        val o = listOf(
            OrdenSap("900003", "MANTENIMIENTO CORRECTIVO ALUM PÚBLICO CABEZOTE", listOf("101-1")),
            OrdenSap("900002", "MANTO CORRECTIVO DE ALUMBRADO PÚBLICO NORTE", listOf("101-1")),
            OrdenSap("900001", "MANTO CORRECTIVO DE ALUMBRADO PÚBLICO NORTE UNO", listOf("101-1")),
            OrdenSap("900010", "MANTO CORRECTIVO DE ALUMBRADO PÚBLICO SUR", listOf("102-1")),
            OrdenSap("900011", "MANTO PREVENTIVO DE ALUMBRADO PÚBLICO SUR", listOf("102-1"))
        )
        assertEquals("900001", c.cuentaDeAlumbrado("101-1", o)?.orden)
        assertEquals("900010", c.cuentaDeAlumbrado("102-1", o)?.orden)
        assertEquals(null, c.cuentaDeAlumbrado("707-1", o))
        assertEquals(null, c.cuentaDeAlumbrado("", o))
    }

    @Test fun unTrabajoProgramadoTomaSuOrdenPorElNombreYUnaAusenciaNoLleva() {
        assertEquals("102", c.ordenDeNombre("Mantenimiento de aisladores", "707-3", ordenes))
        assertEquals("", c.ordenDeNombre("Mantenimiento de aisladores", "", ordenes))
        assertEquals("", c.ordenDeNombre("Algo sin nombre conocido", "707-3", ordenes))
        assertTrue(CatalogoLabores.pideOrden(TipoTramo.LUMINARIA.name, null))
        assertFalse(CatalogoLabores.pideOrden(TipoTramo.LABOR.name, CatalogoLabores.escribir(TrabajoLabor("Tiempo_No_Laborado", "Vacaciones"))))
        assertTrue(CatalogoLabores.pideOrden(TipoTramo.LABOR.name, CatalogoLabores.escribir(TrabajoLabor("Suspension"))))
        assertEquals("10300000777", CatalogoLabores.ordenDeCuenta(" 10300000777 "))
        assertEquals(null, CatalogoLabores.ordenDeCuenta("Poda"))
    }
}
