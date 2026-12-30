package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.formatos.FilaGuardia
import com.Arasoftsolutions.tecniapp_ice.formatos.Firmas
import com.Arasoftsolutions.tecniapp_ice.formatos.OficialExcel
import com.Arasoftsolutions.tecniapp_ice.formatos.Oficiales
import com.Arasoftsolutions.tecniapp_ice.formatos.PersonaDeHoras
import com.Arasoftsolutions.tecniapp_ice.formatos.Plantillas
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TipoTramo
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.DatosBoleta
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.GastoDeTrabajo
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.MaterialEntrega
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate

/** Las hojas del ICE. Los mismos casos de `oficiales.test.ts` en la web. */
class OficialesTest {
    private val plantillas = Plantillas(File("src/main/res/raw/oficiales.json").readText())
    private val lunes = LocalDate.of(2026, 12, 14)
    private val ana = PersonaDeHoras("ANA PRUEBA", "101110111", "TNE1A", "1510", "Guápiles", Contrato.P08)
    private fun tramos(n: Int) = List(n) { i -> lunes.plusDays(i % 5L).let { d -> TramoEntity(id = "$i", uid = "u", dia = d.toString(), inicio = d.aMillis(1080 + i / 5 * 60), fin = d.aMillis(1110 + i / 5 * 60), tipo = "AVERIA", labor = "Atención de avería", referencia = "453822-48") } }

    @Test fun lasHorasQueNoCabenAgreganFilasYCorrenLasFirmas() {
        val o = Oficiales.horasExtras(ana, lunes, lunes.plusDays(5), tramos(15), ParametrosJornada(), lunes, Firmas("REVISA", "APRUEBA"))
        assertEquals(39, o.filas.size)
        assertEquals(listOf<Any?>(7.5, "ANA PRUEBA", "REVISA", "APRUEBA"), listOf(o.valores[23 to 6], o.valores[25 to 1], o.valores[27 to 1], o.valores[30 to 1]))
        val h = plantillas.armar(o)
        assertEquals("TOTALES", h.celdas.first { it.f == 23 && it.c == 0 }.texto)
        assertTrue(listOf(22, 7, 22, 8) in h.unidas)
    }

    @Test fun laBoletaSeparaAveriasDeActividades() {
        fun g(id: String, t: TipoTramo, ref: String, orden: String, m: Int) = GastoDeTrabajo(id, t, ref, "", lunes.aMillis(600), List(m) { MaterialEntrega("C$it", "Material $it", 1.5) }, orden)
        val d = DatosBoleta("103-9559", "S.GUAPILES", "ANA PRUEBA", listOf("ANA PRUEBA"), "12", "34", null, lunes, mapOf("77" to "303-4"))
        val l = Oficiales.boleta(d, listOf(g("a", TipoTramo.AVERIA, "IM-1501483-3-453822", "55", 1), g("b", TipoTramo.LABOR, "Descuaje", "77", 36)))
        assertEquals(listOf("Boleta 1", "Boleta 2"), l.map { it.hoja })
        val v = l[0].valores
        assertEquals(listOf<Any?>("453822", "55", "Descuaje", "303-4", "77", "103-", "9559"), listOf(v[27 to 1], v[26 to 7], v[12 to 8], v[12 to 5], v[12 to 16], v[9 to 11], v[9 to 12]))
        assertEquals(1.5, l[0].valores[35 to 9])
    }

    @Test fun elExcelSaleComoLaHojaDelIce() {
        val l = Oficiales.deGuardia("Guápiles", lunes, lunes.plusDays(6), listOf(FilaGuardia(ana, true, tramos(2))), ParametrosJornada(), lunes)
        val bytes = ByteArrayOutputStream().also { OficialExcel.escribir(plantillas, l, it) }.toByteArray()
        WorkbookFactory.create(bytes.inputStream()).use { libro ->
            assertEquals(listOf("Guardia", "Horas extras"), libro.map { it.sheetName })
            val g = libro.getSheet("Guardia")
            assertEquals(listOf("Sub Región Guápiles", "Reporte de Guardías", "14/12/2026 AL 20/12/2026", "ENCARGADO"), listOf(g.getRow(2).getCell(0), g.getRow(3).getCell(0), g.getRow(10).getCell(3), g.getRow(10).getCell(4)).map { it.stringCellValue })
            assertEquals("Monotype Corsiva", libro.getFontAt(g.getRow(3).getCell(0).cellStyle.fontIndex).fontName)
            assertEquals(2, libro.allPictures.size)
        }
    }
}
