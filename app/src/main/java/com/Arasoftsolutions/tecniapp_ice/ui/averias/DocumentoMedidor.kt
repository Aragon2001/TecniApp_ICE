package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.reportes.Columna
import com.Arasoftsolutions.tecniapp_ice.reportes.Informe
import com.Arasoftsolutions.tecniapp_ice.reportes.Tabla
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** Solicitud para que el centro de operación cambie el medidor en el sistema del ICE. Igual que `logica/cambioMedidor.ts` en la web. */
object DocumentoMedidor {
    private val FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

    /** La app guarda la hora de Costa Rica sin zona; la web, con ella. */
    fun fecha(v: String): String = runCatching { OffsetDateTime.parse(v).atZoneSameInstant(ZONA_CR).format(FECHA) }
        .recoverCatching { LocalDateTime.parse(v).format(FECHA) }.getOrDefault(v)

    fun armar(a: AveriaUI, c: CambioMedidorData): Informe {
        val datos = listOf(
            "Cliente" to a.cliente, "NISE" to a.nise, "Localización" to ReglasRotulo.codigo(a.localizacion.orEmpty()).ifEmpty { a.localizacion }, "Dirección" to a.direccion,
            "Circuito" to a.red.c, "Material usado" to c.materialUsado, "Causa" to a.causa, "Observaciones" to a.observaciones
        ).filter { !it.second.isNullOrBlank() }
        return Informe(
            "Solicitud de cambio de medidor", fecha(c.fechaCambio),
            listOf("Avería" to a.numero, "Región" to a.region, "Agencia" to a.agencia, "Técnico" to c.tecnicoNombre.orEmpty(), "Vehículo" to a.vehiculo.orEmpty()),
            listOf(
                "Medidor retirado" to c.medidorAnterior.orEmpty().ifEmpty { "Sin número" }, "Lectura final" to (c.lecturaAnterior ?: "No visible"),
                "Medidor instalado" to c.medidorInstalado, "Lectura inicial" to c.lecturaNueva.orEmpty()
            ),
            listOf(Tabla("Datos del servicio", listOf(Columna("Dato", 170f), Columna("Valor", 558f)), datos.map { listOf(it.first, it.second) })),
            listOf("Técnico responsable", "Recibido en el centro de operación")
        )
    }
}
