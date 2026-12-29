package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.jornada.Ausencias
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.Intervalo
import com.Arasoftsolutions.tecniapp_ice.jornada.ParametrosJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.aMillis
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.CatalogoLabores
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Los mismos casos que `ausencias.test.ts` en la web. */
class AusenciasTest {
    private val p = ParametrosJornada()
    private val c = CatalogoLabores(File("src/main/res/raw/labores.json").readText())
    private fun d(n: Int): LocalDate = LocalDate.of(2026, 12, n)

    // Lunes 28 de diciembre de 2026; el viernes 25 es feriado.
    @Test fun soloDeLunesAViernesSinFeriadosNiHoy() =
        assertEquals(listOf(14, 15, 16, 17, 18, 21, 22, 23, 24).map(::d), Ausencias.diasSinActividad(d(28), emptySet(), p))

    @Test fun sinLosRegistradosNiLosDeAntesDeLaCuenta() =
        assertEquals(listOf(d(21), d(24)), Ausencias.diasSinActividad(d(28), setOf(d(22), d(23)), p, d(18).aMillis(600)))

    @Test fun seRecuerdaElUltimoDiaDeTrabajo() {
        assertEquals(d(24), Ausencias.ultimoLaboral(d(28), p))
        assertEquals(d(22), Ausencias.ultimoLaboral(d(23), p))
    }

    @Test fun elMotivoLlenaLaJornadaSinElAlmuerzoNiExtras() {
        val l = Ausencias.laboresDe(d(24), "Vacaciones", p, c)
        assertEquals(listOf(d(24).aMillis(420) to d(24).aMillis(720), d(24).aMillis(780) to d(24).aMillis(1020)), l.map { it.inicio to it.fin })
        assertEquals("Tiempo No Laborado: Vacaciones", l[0].labor)
        assertEquals(Horas(ordinarias = 540), CalculoJornada.clasificar(l.map { Intervalo(it.inicio, it.fin) }, p))
        assertEquals(listOf("Capacitacion", "Vacaciones", "Incapacidad", "Permiso_Cita", "Permiso"), Ausencias.motivos(c).map { it.first })
    }
}
