package com.Arasoftsolutions.tecniapp_ice.ui.averias

import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.Database.entities.UserEntity
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Un caso asignado a la cuadrilla no tiene técnico: pertenece a quien lleva ese vehículo. */
fun AveriaEntity.esDe(user: UserEntity): Boolean =
    tecnicoAsignadoUid?.takeIf { it.isNotBlank() }?.equals(user.uid, ignoreCase = true) ?: VehiculoPlacaUtils.mismaPlaca(vehiculoAsignado, user.placaVehiculo)

/** Si le toca atenderlo o terminarlo. */
fun AveriaEntity.pendientePara(user: UserEntity): Boolean = when (Estado.fromLabel(estado)) {
    Estado.EN_ATENCION -> atendidoPorUid?.takeIf { it.isNotBlank() }?.equals(user.uid, ignoreCase = true) ?: esDe(user)
    Estado.ASIGNADA -> esDe(user) && !estadoClor.equals("Resuelta", ignoreCase = true)
    else -> false
}

data class Integrante(val nombre: String, val placa: String)
data class CuadrillaAverias(val placa: String, val agencia: String, val integrantes: List<String>, val guardia: Boolean, val enCurso: Int) {
    val carga get() = if (enCurso == 0) "Libre" else "$enCurso en curso"
}

/** Cuadrillas para asignar una avería. Mismo orden y textos que `logica/cuadrillas.ts` en la web: cambiar los dos. */
object CuadrillasAverias {
    /** Primero la que está de guardia, luego la que tiene gente y la que lleva menos casos. [casos]: vehículo y estado. */
    fun armar(vehiculos: List<VehiculoUI>, personas: List<Integrante>, casos: List<Pair<String?, Estado>>, deGuardia: Set<String>): List<CuadrillaAverias> = vehiculos.map { v ->
        CuadrillaAverias(
            v.placa, v.agencia, personas.filter { VehiculoPlacaUtils.mismaPlaca(it.placa, v.placa) }.map { it.nombre }.sorted(), v.placa in deGuardia,
            casos.count { (placa, estado) -> (estado == Estado.ASIGNADA || estado == Estado.EN_ATENCION) && VehiculoPlacaUtils.mismaPlaca(placa, v.placa) }
        )
    }.sortedWith(compareByDescending<CuadrillaAverias> { it.guardia }.thenByDescending { it.integrantes.isNotEmpty() }.thenBy { it.enCurso }.thenBy { it.placa })

    /** Las de la agencia de quien asigna y, aparte, las demás de la subregión. Sin agencia en el perfil, todas juntas. */
    fun <T> repartir(lista: List<T>, agencia: String, de: (T) -> String): Pair<List<T>, List<T>> =
        ReglasZona.etiqueta(agencia).let { suya -> if (suya.isEmpty()) lista to emptyList() else lista.partition { ReglasZona.etiqueta(de(it)) == suya } }

    /** Qué pasó con la solicitud. [avisados]: a cuántas personas les llegó; nulo si el servidor aún no contesta. */
    fun resultadoSolicitud(cuadrilla: String, enviada: Boolean, avisados: Int?): String = when {
        !enviada -> "Sin señal: la solicitud a $cuadrilla se enviará sola al volver la conexión."
        avisados == null -> "Solicitud enviada a la cuadrilla $cuadrilla."
        avisados == 0 -> "Solicitud enviada, pero nadie con la app lleva el vehículo $cuadrilla. Avísales por otro medio."
        else -> "Solicitud enviada: le llegó a ${if (avisados == 1) "1 persona" else "$avisados personas"} de la cuadrilla $cuadrilla."
    }

    /** Lo que falta para enviar la respuesta a una solicitud; nulo si está completa. */
    fun faltaEnRespuesta(horas: Boolean, kmInicio: Double?, kmFin: Double?, tecnicos: Int, materiales: Int, sinMateriales: Boolean): String? = when {
        !horas -> "Indica las horas de inicio y final; el final no puede estar en el futuro."
        kmInicio == null || kmFin == null -> "Escribe el kilometraje inicial y el final."
        kmFin < kmInicio -> "El kilometraje final es menor que el inicial."
        tecnicos == 0 -> "Agrega al menos un técnico."
        materiales == 0 && !sinMateriales -> "Agrega los materiales o marca que no usaron."
        else -> null
    }

    /** Quién va en cada vehículo de esas agencias. Lo mantiene el servidor: no se descargan los perfiles. */
    suspend fun integrantes(agencias: Collection<String>): List<Integrante> = coroutineScope {
        val nodo = FirebaseDatabase.getInstance("https://tecniapp-ice-averias.firebaseio.com/").getReference("cuadrillas")
        agencias.map(ReglasZona::etiqueta).filter { it.isNotEmpty() }.distinct().map { a ->
            async {
                try {
                    nodo.child(a).get().awaitRtdb(10_000L).children.map { Integrante(it.child("nombre").value?.toString().orEmpty(), it.child("placa").value?.toString().orEmpty()) }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            }
        }.awaitAll().flatten()
    }
}
