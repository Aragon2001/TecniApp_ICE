package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.formatos.Formato
import com.Arasoftsolutions.tecniapp_ice.formatos.Firmas
import com.Arasoftsolutions.tecniapp_ice.formatos.Formatos
import com.Arasoftsolutions.tecniapp_ice.formatos.FilaGuardia
import com.Arasoftsolutions.tecniapp_ice.formatos.FormatoExcel
import com.Arasoftsolutions.tecniapp_ice.formatos.PersonaDeHoras
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Contrato
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DocumentoPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.MisHorasFragment
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate

/** Planillas 01 y 08 y formatos oficiales. Las mismas comprobaciones que `formato.test.ts` en la web. */
class PlanillasIceTest {
    private val p = ParametrosJornada()
    private val lunes = LocalDate.of(2026, 12, 14)
    private val sabado = LocalDate.of(2026, 12, 19)
    private val c01 = Contrato.P01
    private val c08 = Contrato.P08

    private fun m(h: String) = h.take(2).toInt() * 60 + h.drop(3).toInt()
    private fun de(dia: LocalDate, a: String, b: String, c: Contrato?, averia: Boolean = true, antes: Int = 0, despues: Int = 0) =
        Intervalo(dia.aMillis(m(a)), dia.aMillis(m(b)), averia, c, antes, despues)
    private fun extras(vararg i: Intervalo) = CalculoJornada.clasificar(i.toList(), p).extras

    @Test fun laPlanilla01PagaDosHorasComoMinimoPorSalida() {
        assertEquals(120, extras(de(lunes, "17:30", "17:45", c01)))
        assertEquals(240, extras(de(lunes, "17:30", "17:45", c01), de(lunes, "20:00", "20:20", c01)))
        assertEquals(180, extras(de(lunes, "18:00", "21:00", c01)))
        assertEquals(120, extras(de(lunes, "04:00", "04:30", c01)))
        // Sin interrupción con la jornada solo cuenta el tiempo efectivo.
        assertEquals(60, extras(de(lunes, "16:30", "18:00", c01)))
        assertEquals(20, extras(de(lunes, "16:00", "17:00", c01, averia = false), de(lunes, "17:00", "17:20", c01)))
        assertEquals(Horas(feriado = 120), CalculoJornada.clasificar(listOf(de(sabado, "10:00", "10:15", c01)), p))
        assertTrue(CalculoJornada.reconocidos(listOf(de(lunes, "18:00", "18:10", c01, averia = false)), p).isEmpty())
    }

    @Test fun laPlanilla08SumaElTrasladoConTope() {
        assertEquals(15, extras(de(lunes, "17:30", "17:45", c08)))
        assertEquals(65, extras(de(lunes, "17:30", "17:45", c08, antes = 20, despues = 50)))
        assertEquals(45, extras(de(lunes, "15:30", "17:45", c08, antes = 20)))
        assertEquals(15, extras(de(lunes, "17:30", "17:45", null, antes = 20)))
        assertEquals(listOf(c08, c01, c01, null), listOf("8", "01", "1", "").map { Contrato.de(it) })
    }

    @Test fun laHojaSumaLoMismoQueLaPlanilla() {
        val l = listOf(de(lunes, "15:00", "19:30", c01), de(lunes, "19:00", "20:00", c01), de(lunes, "22:00", "22:10", c01), de(sabado, "08:00", "11:00", c01))
        val x = CalculoJornada.extrasDe(l, p)
        assertEquals(listOf(150, 30, 120, 180), x.map { it.minutos })
        assertEquals(CalculoJornada.clasificar(l, p).fueraDeJornada, x.sumOf { it.minutos })
        fun tipo(a: String, b: String) = CalculoJornada.tipoDeJornada(lunes.aMillis(m(a)), lunes.aMillis(m(b))).texto
        assertEquals(listOf("Diurna", "Mixta", "Nocturna", "Nocturna", "Mixta"), listOf(tipo("17:00", "19:00"), tipo("17:00", "20:00"), tipo("20:00", "21:00"), tipo("17:00", "23:00"), tipo("03:00", "05:30")))
    }

    private fun tramo(id: String, a: String, b: String) = TramoEntity(
        id = id, uid = "u", dia = lunes.toString(), inicio = lunes.aMillis(m(a)), fin = lunes.aMillis(m(b)), tipo = "AVERIA", labor = "Atención de avería", referencia = "IM-1501483-3-453822"
    )
    private val tramos = listOf(tramo("a", "17:30", "17:45"), tramo("b", "17:45", "18:00"))

    @Test fun laGarantiaQuedaEnElPrimerTrabajoDeLaSalida() {
        val d = DocumentoPlanilla("t", "p", "n", "c", "v", "a", tramos, p, contrato = c01, atenciones = 2)
        assertEquals(listOf(105, 15), d.filas.map { it.horas.extras })
        assertEquals(120, d.total.extras)
    }

    @Test fun elExcelTraeLosDatos() {
        val ana = PersonaDeHoras("Ana <Prueba> & Cía", "101110111", "TNE1A", "1510", "Guácimo", c01)
        val l: List<Formato> = Formatos.deGuardia("Guápiles", lunes, sabado, listOf(FilaGuardia(ana, true, tramos)), p, sabado, Firmas("QUIEN REVISA", "QUIEN APRUEBA"))
        val bytes = ByteArrayOutputStream().also { FormatoExcel.escribir(l, it) }.toByteArray()
        WorkbookFactory.create(bytes.inputStream()).use { libro ->
            assertEquals(listOf("Guardia", "Horas extras"), libro.map { it.sheetName })
            val texto = libro.getSheet("Horas extras").flatMap { f -> f.map { it.toString() } }.joinToString("|")
            listOf("Caso 453822", "Ana <Prueba> & Cía", "garantía por salida", "Planilla 01", "QUIEN REVISA", "QUIEN APRUEBA").forEach { assertTrue(it, it in texto) }
            assertEquals(2.0, libro.getSheet("Horas extras").first { it.getCell(0)?.toString() == "TOTALES" }.getCell(6).numericCellValue, 0.0)
            assertEquals("Encargado", libro.getSheet("Guardia").getRow(5).getCell(4).stringCellValue)
        }
        assertEquals(listOf("453822-03", "453822-48", "453822-49", "453822-52", "453822"), listOf("Guápiles", "Guácimo", "Río Frío", "Juan Viñas", null).map { Formatos.arandaCorto("IM-1501483-3-453822", it) })
    }

    @Test fun lasQuincenas() {
        fun d(mes: Int, dia: Int) = LocalDate.of(2026, mes, dia)
        assertEquals(listOf(d(12, 16) to d(12, 28), d(12, 1) to d(12, 15), d(11, 16) to d(11, 30)), MisHorasFragment.quincenas(d(12, 28)))
    }
}
