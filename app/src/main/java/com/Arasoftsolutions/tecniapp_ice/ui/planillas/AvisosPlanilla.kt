package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import com.Arasoftsolutions.tecniapp_ice.notifications.TipoAviso
import com.Arasoftsolutions.tecniapp_ice.notifications.tipo
import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity

/** Avisos que abren Planillas. */
internal object AvisosPlanilla {
    const val EXTRA_ABRIR = "abrir_planillas"
    const val EXTRA_DIA = "abrir_planillas_dia"
    const val EXTRA_SOLICITUD = "abrir_planillas_solicitud"
    const val EXTRA_INVENTARIO = "abrir_inventario"
    const val EXTRA_DESCARGO = "abrir_descargo"
    const val EXTRA_PROGRAMACION = "abrir_programacion"
    const val EXTRA_DESTINO = "abrir_destino"
    private const val CANAL = "planillas"
    private const val CANAL_EN_CURSO = "labor_en_curso"

    fun mostrar(context: Context, id: Int, tipo: TipoAviso, titulo: String, texto: String, dia: String? = null, solicitud: String? = null, caso: String? = null) =
        publicar(context, id, base(context, CANAL, id, tipo, titulo, texto, dia, if (caso != null) "Ver avería" else if (tipo == TipoAviso.ENTREGA) "Ver entrega" else if (tipo == TipoAviso.MATERIAL) "Ver material" else if (tipo == TipoAviso.PROGRAMACION) "Ver trabajo" else if (tipo == TipoAviso.PERSONAL) "Ver solicitudes" else if (tipo == TipoAviso.PERFIL) "Ver perfil" else if (solicitud != null) "Completar" else "Ver planilla", solicitud, caso).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH))

    fun enCurso(context: Context, id: Int, titulo: String, desde: Long) = publicar(
        context, id,
        base(context, CANAL_EN_CURSO, id, TipoAviso.LABOR_EN_CURSO, titulo, context.getString(R.string.planilla_aviso_en_curso))
            .setOngoing(true).setSilent(true).setWhen(desde).setShowWhen(true).setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
    )

    private fun base(
        context: Context, canal: String, id: Int, tipo: TipoAviso, titulo: String, texto: String,
        dia: String? = null, boton: String? = null, solicitud: String? = null, caso: String? = null
    ): NotificationCompat.Builder {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannels(
            listOf(
                NotificationChannel(CANAL, context.getString(R.string.planilla_canal), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CANAL_EN_CURSO, context.getString(R.string.planilla_canal_en_curso), NotificationManager.IMPORTANCE_LOW)
            )
        )
        val abrir = Intent(context, ActivityMain::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .apply { if (caso != null) putExtra("open_averia", caso).putExtra("openAveriaDetail", true) else putExtra(EXTRA_ABRIR, true) }
            .putExtra(EXTRA_DIA, dia)
            .putExtra(EXTRA_INVENTARIO, tipo == TipoAviso.ENTREGA || tipo == TipoAviso.MATERIAL)
            .putExtra(EXTRA_DESCARGO, tipo == TipoAviso.MATERIAL)
            .putExtra(EXTRA_PROGRAMACION, tipo == TipoAviso.PROGRAMACION)
            .putExtra(EXTRA_SOLICITUD, solicitud)
            .putExtra(EXTRA_DESTINO, when (tipo) { TipoAviso.PERSONAL -> R.id.nav_personal; TipoAviso.PERFIL -> R.id.nav_account; else -> 0 })
        // Un número por aviso: con uno común, todos abrían el día del último.
        val alTocar = PendingIntent.getActivity(context, id, abrir, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(context, canal)
            .tipo(context, tipo)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setContentIntent(alTocar)
            .apply { if (boton != null) addAction(tipo.icono, boton, alTocar) }
    }

    @SuppressLint("MissingPermission")
    private fun publicar(context: Context, id: Int, aviso: NotificationCompat.Builder) {
        val permitido = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (permitido) NotificationManagerCompat.from(context).notify(id, aviso.build())
    }
}

/** Cronómetro en la barra de estado mientras una labor sigue abierta. */
internal object AvisoLaborEnCurso {
    private const val ID = 7_311

    fun mostrar(context: Context, t: TramoEntity) = AvisosPlanilla.enCurso(context, ID, t.labor, t.inicio)
    fun quitar(context: Context) = NotificationManagerCompat.from(context).cancel(ID)
}
