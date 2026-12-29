package com.Arasoftsolutions.tecniapp_ice.ui.averias

data class AveriaDraft(
    val localizacion: String?,
    val causa: String?,
    val observaciones: String?,
    val vehiculo: String?,
    val horaLlegada: String?,
    val horaInicio: String?,
    val horaFinal: String?,
    val kmLlegada: String?,
    val kmInicio: String?,
    val kmFinal: String?,
    val tipoAfectacion: TipoAfectacion,
    val numeroMedidor: String?,
    val cliente: String?,
    val materiales: List<MaterialUso>,
    val tecnicos: List<TecnicoAtencion>,
    val evidencias: List<EvidenciaFoto>,
    val tecnicosQuitados: Set<String> = emptySet(),
    val restablecido: String? = null,
    val kmRestablecido: String? = null,
    val causaTipo: String? = null,
    val proteccion: String? = null,
    val danos: List<Dano> = emptyList(),
    val reporte: ReporteSupervisor? = null,
    /** Estado del caso al escribirlo: en otro estado ya no aplica. */
    val estado: String = "",
    val en: Long = 0,
    val diaSalida: Long? = null
) {
    fun isEmpty(): Boolean {
        return localizacion.isNullOrBlank() &&
            causa.isNullOrBlank() &&
            observaciones.isNullOrBlank() &&
            vehiculo.isNullOrBlank() &&
            horaLlegada.isNullOrBlank() &&
            horaInicio.isNullOrBlank() &&
            horaFinal.isNullOrBlank() &&
            kmLlegada.isNullOrBlank() &&
            kmInicio.isNullOrBlank() &&
            kmFinal.isNullOrBlank() &&
            numeroMedidor.isNullOrBlank() &&
            cliente.isNullOrBlank() &&
            materiales.isEmpty() &&
            tecnicos.isEmpty() &&
            tecnicosQuitados.isEmpty() &&
            evidencias.isEmpty() &&
            restablecido.isNullOrBlank() && kmRestablecido.isNullOrBlank() && causaTipo.isNullOrBlank() && proteccion.isNullOrBlank() && danos.isEmpty() && reporte == null
    }
}
