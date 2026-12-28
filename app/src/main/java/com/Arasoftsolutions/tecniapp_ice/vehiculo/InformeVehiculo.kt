package com.Arasoftsolutions.tecniapp_ice.vehiculo

import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.horaTexto
import com.Arasoftsolutions.tecniapp_ice.jornada.minutoDelDia
import com.Arasoftsolutions.tecniapp_ice.reportes.Columna
import com.Arasoftsolutions.tecniapp_ice.reportes.Informe
import com.Arasoftsolutions.tecniapp_ice.reportes.Informes
import com.Arasoftsolutions.tecniapp_ice.reportes.Tabla
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private fun LocalDate?.corta() = this?.format(FECHA).orEmpty()

/** Hoja de vida de un vehículo: lo que sigue, lo hecho, los daños y el uso. Igual que `informeDeVehiculo` en la web. */
fun informeDeVehiculo(f: FichaVehiculo, ahora: Long = System.currentTimeMillis()): Informe {
    val u = f.medida.unidad
    fun columnas(vararg c: Pair<String, Int>) = c.map { (t, ancho) -> Columna(t.removePrefix("#"), ancho.toFloat(), t.startsWith("#")) }
    return Informe(
        "Historial del vehículo", JornadaRepository.hoy().corta(),
        listOf("Vehículo" to f.placa, "Tipo" to f.vehiculo.tipo, "Agencia" to f.vehiculo.agencia).filter { it.second.isNotBlank() },
        listOf(
            "Lectura" to "${Informes.cantidad(f.lectura)} $u", "Uso por día" to (f.ritmo?.let { "${Math.round(it)} $u" } ?: "Sin datos"),
            "Mantenimientos" to "${f.servicios.size}", "Daños sin reparar" to "${f.danosAbiertos.size}"
        ),
        listOf(
            Tabla("Qué sigue", columnas("Mantenimiento" to 188, "Estado" to 120, "#Próxima lectura" to 140, "Fecha" to 140, "#Falta" to 140), f.vencimientos.map {
                listOf(it.servicio.tipo.texto, when (it.nivel) { Nivel.VENCIDO -> "Vencido"; Nivel.PRONTO -> "Toca pronto"; Nivel.AL_DIA -> "Al día" }, it.servicio.proximo, it.fecha.corta(), it.restante?.let(Math::round))
            }),
            Tabla("Mantenimientos hechos", columnas("Fecha" to 70, "Mantenimiento" to 120, "#Lectura" to 80, "#Próximo" to 80, "Fecha próxima" to 80, "Notas" to 178, "Registró" to 120), f.servicios.map {
                listOf(it.dia.corta(), it.tipo.texto, it.valor, it.proximo, it.proximaFecha.corta(), it.notas, it.por)
            }),
            Tabla("Daños", columnas("Fecha" to 70, "Daño" to 238, "Impide usarlo" to 80, "Reparado" to 80, "Qué se reparó" to 150, "Reportó" to 110), f.danos.map {
                listOf(it.dia.corta(), it.detalle, if (it.detiene) "Sí" else "No", it.resueltoEn?.let { r -> CalculoVehiculo.diaDe(r).corta() } ?: "Pendiente", it.solucion, it.por)
            }),
            Tabla("Uso por mes", columnas("Mes" to 364, "#Recorrido ($u)" to 364), CalculoVehiculo.usoPorMes(f.lecturas, ahora, 12).map { (mes, uso) -> listOf(mes.format(DateTimeFormatter.ofPattern("MM/yyyy")), Math.round(uso)) }),
            Tabla("Lecturas", columnas("Fecha" to 160, "Hora" to 120, "#Lectura" to 160, "Registró" to 288), f.lecturas.sortedByDescending { it.en }.take(200).map {
                listOf(CalculoVehiculo.diaDe(it.en).corta(), horaTexto(it.en.minutoDelDia()), it.valor, it.por)
            })
        ).filter { it.filas.isNotEmpty() }
    )
}
