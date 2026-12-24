package com.Arasoftsolutions.tecniapp_ice.ui.vehiculo

data class RegistroDiarioEntity(
    val vehiculoId:     Int,
    val fecha:          String,
    val valor:          Double,                    // km inicio (valorInicial)
    val unidad:         String  = "km",
    val registradoEn:   Long    = System.currentTimeMillis(),
    val registradoPor:  String? = null,
    val syncStatus:     String  = "PENDING",

    // campos ETM que antes no existían en el modelo
    val cerrado:        Boolean = false,
    val kmFinal:        Double? = null,            // km fin (valorFinal)
    val actividad:      String? = null,
    val cuenta:         String? = null,
    val numeroCaso:     String? = null,
    val lugar:          String? = null,
    val horasLaboradas: Int?    = null,
    val combustible:    String? = null,
    val observaciones:  String? = null,
)
