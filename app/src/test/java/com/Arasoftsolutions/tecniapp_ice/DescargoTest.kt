package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.DatosBoleta
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.Descargo
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.EstadoDescargo
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.EstadoGasto
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.FirmaDeGasto
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.GastoDeTrabajo
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.MaterialEntrega
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.ReglasDescargo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mismos casos que `descargo.test.ts` en la web. */
class DescargoTest {
    private fun m(n: Double) = listOf(MaterialEntrega("100", "Fusible", n))
    private fun g(id: String, n: Double, orden: String = "", cuando: Long = 1) = GastoDeTrabajo(id, TipoTramo.AVERIA, "IM-1501483-3-453822", "", cuando, m(n), orden)
    private fun d(id: String, n: Double, estado: EstadoDescargo = EstadoDescargo.SOLICITADO) = Descargo("x", "7696", estado, listOf(g(id, n)), "u", "N", 1, 1)
    private fun f(estado: EstadoGasto) = FirmaDeGasto("AV_1", estado, "u", "N", "", 1, emptyList())

    @Test
    fun loSolicitadoSaleDeLaListaYLoAnuladoVuelve() {
        assertTrue(ReglasDescargo.porDescargar(listOf(g("AV_1", 2.0)), emptyList(), listOf(d("AV_1", 2.0))).isEmpty())
        assertEquals(1, ReglasDescargo.porDescargar(listOf(g("AV_1", 2.0)), emptyList(), listOf(d("AV_1", 2.0, EstadoDescargo.ANULADO))).size)
        assertEquals(1.0, ReglasDescargo.porDescargar(listOf(g("AV_1", 3.0)), emptyList(), listOf(d("AV_1", 2.0))).single().gasto.materiales.single().cantidad, 0.0)
    }

    @Test
    fun loDeOtroCamionEsperaLaAprobacion() {
        fun listo(vararg e: EstadoGasto) = ReglasDescargo.porDescargar(listOf(g("AV_1", 1.0)), e.map(::f), emptyList()).single().listo
        assertFalse(listo(EstadoGasto.POR_APROBAR))
        assertFalse(listo(EstadoGasto.RECHAZADO))
        assertTrue(listo(EstadoGasto.APROBADO))
        assertTrue(listo())
    }

    @Test
    fun alCorregirElCamionSeRetiraLaSolicitudAnterior() {
        assertTrue(ReglasDescargo.alGuardar("7696", "" to emptyList(), "7696" to m(1.0)).isEmpty())
        assertEquals(mapOf("9559" to (EstadoGasto.POR_APROBAR to m(1.0))), ReglasDescargo.alGuardar("7696", "" to emptyList(), "9559" to m(1.0)))
        assertEquals(mapOf("9559" to (EstadoGasto.RETIRADO to emptyList<MaterialEntrega>())), ReglasDescargo.alGuardar("7696", "9559" to m(1.0), "7696" to m(1.0)))
        // Guardar sin cambiar el material no pide otra aprobación.
        assertTrue(ReglasDescargo.alGuardar("7696", "9559" to m(1.0), "9559" to m(1.0)).isEmpty())
    }

    @Test
    fun elNumeroCortoDelCasoEsElDeSap() {
        assertEquals("453822", ReglasDescargo.casoSap(g("AV_1", 1.0)))
        assertEquals("453822", ReglasDescargo.casoSap(g("AV_1", 1.0).copy(referencia = "453822-48")))
        assertEquals("453822", ReglasDescargo.casoSap(g("CO_1", 1.0).copy(tipo = TipoTramo.COLABORACION, referencia = "Avería IM-1501483-3-453822")))
        assertNull(ReglasDescargo.casoSap(g("LU_1", 1.0).copy(tipo = TipoTramo.LUMINARIA, referencia = "453822")))
        assertNull(ReglasDescargo.casoSap(g("AV_1", 1.0).copy(referencia = "TA-0112-AB12")))
    }

    @Test
    fun laBoletaLlevaUnaColumnaPorOrden() {
        val datos = DatosBoleta("7696", "Guápiles", "N", emptyList(), "", "", null)
        val hoja = ReglasDescargo.boleta(datos, listOf(g("AV_1", 2.0, "10100447634"), g("AV_2", 1.0, "10100447634"))).single()
        val fila = hoja.filas.first { it.getOrNull(1)?.v == "100" }
        assertEquals(listOf<Any>(3.0, "", 3.0), listOf(fila[2].v, fila[3].v, fila.last().v))
        assertEquals(2, ReglasDescargo.boleta(datos, (1..13).map { g("AV_$it", 1.0, cuando = it.toLong()) }).size)
        // Ninguna celda se sale de la hoja ni pisa a otra.
        hoja.filas.forEach { l -> assertEquals(hoja.anchos.size, l.fold(0) { c, x -> assertEquals(c, x.c); c + x.n }) }
    }
}
