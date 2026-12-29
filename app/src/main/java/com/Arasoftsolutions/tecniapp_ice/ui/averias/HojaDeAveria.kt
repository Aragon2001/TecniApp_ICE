package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.ui.mapa.RedMapa
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import com.Arasoftsolutions.tecniapp_ice.reportes.Columna
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Todo lo que lleva la hoja de una avería, en el orden en que se lee. Misma hoja que `logica/hojaAveria.ts` en la web: cambiar las dos. */
class HojaDeAveria(val lugar: String, val caso: String, val estado: String, val bloques: List<Bloque>, /** Quien firma la hoja. */ val responsable: Atendio) {
    sealed class Bloque(val titulo: String)
    class Datos(titulo: String, val datos: List<Pair<String, String>>) : Bloque(titulo)
    class Cuadro(titulo: String, val columnas: List<Columna>, val filas: List<List<String>>) : Bloque(titulo)
    data class Atendio(val nombre: String, val cedula: String, val aCargo: Boolean)

    companion object {
        private val DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        private fun dia(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZONA_CR).format(DIA)
        fun diaYHora(ms: Long) = "${dia(ms)} ${horaTexto(ms.minutoDelDia())}"

        /** Quienes atendieron, sin repetir; primero quien fue encargado. */
        fun atendieron(a: AveriaUI): List<Atendio> {
            val cargo = a.atendidoPor.trim()
            val suyo = a.tecnicosAtendieron.firstOrNull { (!it.uid.isNullOrBlank() && it.uid == a.atendidoPorUid) || it.nombre.trim().equals(cargo, true) }
            val otros = a.tecnicosAtendieron.filter { cargo.isEmpty() || it !== suyo }.map { Atendio(it.nombre.trim(), it.cedula?.trim().orEmpty(), false) }
            return ((if (cargo.isEmpty()) emptyList() else listOf(Atendio(cargo, suyo?.cedula?.trim().orEmpty(), true))) + otros)
                .filter { it.nombre.isNotEmpty() || it.cedula.isNotEmpty() }.distinctBy { it.cedula.ifEmpty { it.nombre.lowercase() } }
        }

        private fun detalle(m: MaterialUso): String {
            val lecturas = m.medidorInstalado?.lectura.orEmpty().split("|").map { it.trim() }
            return listOf("Sello" to m.selloNumero, "Medidor" to m.medidorInstalado?.numero, "Lectura" to lecturas.getOrNull(0), "Lectura anterior" to lecturas.getOrNull(1))
                .filter { !it.second.isNullOrBlank() }.joinToString("\n") { "${it.first}: ${it.second}" }
        }

        /** [volvio]: texto cuando no hay hora de restablecido. */
        fun armar(a: AveriaUI, c: CatalogoTrabajo, pueblos: Map<String, String>, volvio: String, protege: Pair<String, String> = "" to "", jefes: Pair<Jefe?, Jefe?> = null to null, orden: String = ""): HojaDeAveria {
            fun entre(x: Long?, y: Long?) = if (x != null && y != null && x > 0 && y > x) duracionTexto(Math.round((y - x) / 60_000.0).toInt()) else ""
            val vuelve = a.restablecidoMillis ?: a.cierreIce
            val km = a.kilometrajeInicio?.let { i -> a.kilometrajeFinal?.takeIf { it >= i }?.let { "${ReglasDeCaso.verKm(Math.round((it - i) * 10) / 10.0)} km" } }.orEmpty()
            val causa = c.nombreDeCausa(a.causaTipo)
            val bloques = buildList {
                add(Datos("Servicio", listOf(
                    "Cliente" to a.cliente.orEmpty(), "Afectación" to if (a.tipoAfectacion == TipoAfectacion.CLIENTE) "Un cliente" else "Sector",
                    "Medidor" to a.numeroMedidor.orEmpty().ifBlank { a.red.m }, "NISE" to a.nise, "Localización" to Lugar.localizacion(a), "Pueblo" to pueblos[a.pueblo].orEmpty(),
                    "Dirección" to a.direccion.orEmpty(), "Clientes afectados" to a.clientes,
                    "Coordenadas" to if (a.lat != 0.0 && a.lng != 0.0) "%.6f, %.6f".format(Locale.ROOT, a.lat, a.lng) else ""
                )))
                add(Datos("Red eléctrica", listOf("Circuito" to a.circuito, "Sector de la red" to a.seccion, protege, "Fase" to RedMapa.verFases(a.red.f), "Voltaje" to if (a.red.v.isBlank()) "" else "${a.red.v} V")))
                add(Datos("Asignación", listOf(
                    "Orden SAP" to orden,
                    "Asignada a" to a.tecnico.ifBlank { "Sin asignar" }, "Vehículo" to a.vehiculo.orEmpty(), "Agencia" to a.agencia, "Región" to a.region,
                    "Registrada por" to if (a.manual) a.registradaPor.orEmpty().ifBlank { "El técnico" } else "", "Permiso de emergencia" to a.emergencia, "Misma falla que la avería" to a.vinculadaA,
                    "Unión de averías" to if (a.vinculadaA.isEmpty()) "" else a.union?.texto.orEmpty()
                )))
                add(Cuadro("Horas y kilometraje", listOf(Columna("Momento", 40f), Columna("Fecha", 22f), Columna("Hora", 16f), Columna("Kilometraje", 22f, true)), listOf(
                    Triple("Inicio de la avería", a.fechaMillis, null), Triple("Inicio de atención", a.horaAtencionInicio, a.kilometrajeInicio), Triple("Llegada", a.horaLlegada, a.kilometrajeLlegada),
                    Triple("Servicio restablecido", vuelve, a.kilometrajeRestablecido), Triple("Fin de atención", a.horaAtencionFinal, a.kilometrajeFinal)
                ).map { (t, ms, k) -> val n = ms?.takeIf { it > 0 }; listOf(t, n?.let(::dia) ?: NADA, n?.let { horaTexto(it.minutoDelDia()) } ?: NADA, k?.let(ReglasDeCaso::verKm) ?: NADA) }))
                add(Datos("Resumen de tiempos", listOf("Tiempo sin servicio" to entre(a.fechaMillis, vuelve).ifEmpty { volvio }, "Tiempo de atención" to entre(a.horaAtencionInicio, a.horaAtencionFinal), "Tiempo hasta llegar" to entre(a.horaAtencionInicio, a.horaLlegada), "Recorrido" to km)))
                add(Datos("Causa y trabajo realizado", listOf("Causa" to causa.ifEmpty { a.causa }, "Detalle de la causa" to if (causa.isNotEmpty() && a.causa != causa) a.causa else "", "Protección que operó" to c.nombreDeProteccion(a.proteccion), "Observaciones" to a.observaciones)))
                add(Datos("Lo que reportó el ICE", listOf("Estado" to a.estadoIce, "Causa" to a.causaClor.orEmpty(), "Observaciones" to a.observacionesClor.orEmpty())))
                a.danos.forEach { d -> add(Datos("Equipo: ${c.nombre(d).lowercase()}", c.filas(d).filter { it.first != "Acción" })) }
                a.cambio?.let { add(Datos("Cambio de medidor", listOf("Medidor retirado" to it.medidorAnterior.orEmpty().ifBlank { "Sin número" }, "Lectura final" to it.lecturaAnterior.orEmpty().ifBlank { "No visible" }, "Medidor instalado" to it.medidorInstalado, "Lectura inicial" to it.lecturaNueva.orEmpty()))) }
                add(Cuadro("Materiales utilizados", listOf(Columna("Código", 18f), Columna("Descripción", 46f), Columna("Detalle", 24f), Columna("Cantidad", 12f, true)),
                    a.materialesDetalle.filter { it.cantidad > 0 }.map { listOf(it.codigo, it.descripcion.ifBlank { it.codigo }, detalle(it), it.cantidad.toString()) }))
                add(Cuadro("Técnicos que atendieron", listOf(Columna("Cédula", 22f), Columna("Nombre completo", 54f), Columna("Función", 24f)), atendieron(a).map { listOf(it.cedula.ifEmpty { "Sin registrar" }, it.nombre, if (it.aCargo) "Encargado" else "Miembro") }))
                add(Datos("Jefatura a cargo", listOf("Supervisión" to jefes.first?.nombre.orEmpty(), "Cédula de supervisión" to jefes.first?.cedula.orEmpty(), "Coordinación" to jefes.second?.nombre.orEmpty(), "Cédula de coordinación" to jefes.second?.cedula.orEmpty())))
                a.reporte?.let { add(Datos("Reportado a la jefatura", listOf("Trabajo" to c.nombreDeTrabajo(it.tipo), "Detalle" to it.detalle))) }
            }
            return HojaDeAveria(Lugar.titulo(a, pueblos), a.numero, if (a.estadoClor.equals("RESUELTA", true)) "Resuelta" else a.estado,
                bloques.map { b -> if (b is Datos) Datos(b.titulo, b.datos.filter { it.second.isNotBlank() }) else b }.filter { it !is Datos || it.datos.isNotEmpty() },
                atendieron(a).firstOrNull() ?: Atendio(a.tecnico.trim(), "", true))
        }
        private const val NADA = "—"
    }
}
