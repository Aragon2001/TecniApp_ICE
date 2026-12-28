package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.inventario.Entrega
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.Entregas
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.EntregasDeCamion
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.EstadoEntrega
import org.junit.Assert.assertEquals
import org.junit.Test

class EntregasTest {
    private fun e(id: String, de: String, a: String, estado: EstadoEntrega, en: Long) =
        Entrega(id, de, a, de, a, emptyList(), estado, "u", "Ana", "", en, en)

    @Test fun `la placa se escribe igual que en el servidor`() {
        assertEquals("1037696", Entregas.cuadrilla("0-103-7696"))
        assertEquals("", Entregas.cuadrilla(null))
    }

    @Test fun `cada entrega queda en su lugar`() {
        val v = EntregasDeCamion.de(
            listOf(e("1", "A", "B", EstadoEntrega.PENDIENTE, 1), e("2", "B", "A", EstadoEntrega.PENDIENTE, 2), e("3", "A", "B", EstadoEntrega.PENDIENTE, 3)) +
                (4L..10L).map { e("$it", "A", "B", EstadoEntrega.APROBADA, it) }, "B"
        )
        assertEquals(listOf("3", "1"), v.recibir.map { it.id })
        assertEquals(listOf("2"), v.enviadas.map { it.id })
        assertEquals(listOf("10", "9", "8", "7", "6"), v.cerradas.map { it.id })
    }
}
