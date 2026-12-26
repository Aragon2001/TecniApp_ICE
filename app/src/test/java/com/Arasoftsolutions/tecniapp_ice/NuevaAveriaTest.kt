package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.averias.CampoNueva
import com.Arasoftsolutions.tecniapp_ice.ui.averias.DatosNuevaAveria
import com.Arasoftsolutions.tecniapp_ice.ui.averias.NuevaAveria
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Los mismos casos de `nuevaAveria.test.ts` en la web. */
class NuevaAveriaTest {
    private fun a(dia: Int, hora: Int, min: Int) = LocalDateTime.of(2026, 1, dia, hora, min).atZone(ZoneId.of("America/Costa_Rica")).toInstant().toEpochMilli()
    private val ahora = a(5, 13, 42)
    private val base = DatosNuevaAveria(agencia = "Guácimo", direccion = "Frente a la escuela", descripcion = "Poste caído", minuto = 13 * 60 + 30)

    @Test fun numeroProvisionalConFecha() = assertEquals("TA-0105-AAAA", NuevaAveria.numeroProvisional(ahora) { 0 })

    @Test fun unaHoraQueNoHaLlegadoEsDeAyer() {
        assertEquals(a(5, 13, 30), NuevaAveria.horaDelReporte(13 * 60 + 30, ahora))
        assertEquals(a(4, 23, 50), NuevaAveria.horaDelReporte(23 * 60 + 50, ahora))
    }

    @Test fun pideLoIndispensable() {
        fun campo(d: DatosNuevaAveria, existe: Boolean = false) = NuevaAveria.validar(d, existe)?.first
        assertNull(campo(base))
        assertEquals(CampoNueva.AGENCIA, campo(base.copy(agencia = "")))
        assertEquals(CampoNueva.DIRECCION, campo(base.copy(direccion = "")))
        assertNull(campo(base.copy(direccion = "", lat = 10.0, lng = -83.0)))
        assertEquals(CampoNueva.LOCALIZACION, campo(base.copy(localizacion = "123")))
        assertEquals(CampoNueva.DESCRIPCION, campo(base.copy(descripcion = " ")))
        assertEquals(CampoNueva.NUMERO, campo(base.copy(numeroIce = "a/b")))
        assertEquals(CampoNueva.NUMERO, campo(base.copy(numeroIce = "2026-8"), existe = true))
        assertNull(campo(base.copy(numeroIce = "2026-9")))
    }

    @Test fun guardaConElFormatoDelServidor() {
        val d = base.copy(localizacion = "483081700", medidor = "55", nombreCliente = "Luis")
        val pendiente = NuevaAveria.crear(d, "u1", "Ana", "103001", "Huetar Atlántica", false, ahora)
        assertEquals(listOf("Pendiente", "GUACIMO", "048308170000", null, null, "Poste caído", "u1", null),
            pendiente.run { listOf(estado, agenciaTag, localizacion, numeroMedidor, cliente, observacionesClor, registradaPorUid, vehiculoAsignado) })
        val propia = NuevaAveria.crear(d.copy(cliente = true), "u1", "Ana", "103001", "Huetar Atlántica", true, ahora)
        assertEquals(listOf("Asignada", "u1", "103001", "55", "Luis"), propia.run { listOf(estado, tecnicoAsignadoUid, vehiculoAsignado, numeroMedidor, cliente) })
    }
}
