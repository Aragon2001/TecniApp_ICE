package com.Arasoftsolutions.tecniapp_ice.notifications

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.Arasoftsolutions.tecniapp_ice.R

/**
 * Ícono y color de cada aviso. La web usa los mismos (`herramientas/avisos.mjs` los toma de aquí y de
 * los `ic_aviso_*`); qué aviso lleva cuál está en su `public/avisos-sw.js`: cambiar los dos a la vez.
 */
enum class TipoAviso(@DrawableRes val icono: Int, @ColorRes val color: Int) {
    AVERIA_NUEVA(R.drawable.ic_aviso_averia_nueva, R.color.averia_notification_pending),
    AVERIA_ASIGNADA(R.drawable.ic_aviso_averia_asignada, R.color.averia_notification_accent),
    AVERIA_RESUELTA(R.drawable.ic_aviso_averia_resuelta, R.color.averia_notification_resolved),
    PROGRAMACION(R.drawable.ic_aviso_programacion, R.color.averia_notification_accent),
    PLANILLA(R.drawable.ic_aviso_planilla, R.color.averia_notification_accent),
    PLANILLA_APROBADA(R.drawable.ic_aviso_planilla_aprobada, R.color.averia_notification_resolved),
    PLANILLA_DEVUELTA(R.drawable.ic_aviso_planilla_devuelta, R.color.averia_notification_alerta),
    COLABORACION(R.drawable.ic_aviso_colaboracion, R.color.averia_notification_accent),
    ENTREGA(R.drawable.ic_aviso_entrega, R.color.averia_notification_accent),
    /** Material por aprobar o por descargar. */
    MATERIAL(R.drawable.ic_aviso_entrega, R.color.averia_notification_accent),
    /** Una cuenta o un cambio de lugar por aprobar, y su respuesta. */
    PERSONAL(R.drawable.ic_aviso_colaboracion, R.color.averia_notification_accent),
    PERFIL(R.drawable.ic_aviso_colaboracion, R.color.averia_notification_accent),
    LABOR_EN_CURSO(R.drawable.ic_aviso_labor_en_curso, R.color.averia_notification_accent),
    VEHICULO(R.drawable.ic_aviso_vehiculo, R.color.averia_notification_alerta),
    MANTENIMIENTO(R.drawable.ic_aviso_mantenimiento, R.color.averia_notification_alerta),
    SINCRONIZANDO(R.drawable.ic_aviso_sincronizando, R.color.averia_notification_accent),
    LISTO(R.drawable.ic_aviso_listo, R.color.averia_notification_resolved),
    ACTUALIZACION(R.drawable.ic_aviso_actualizacion, R.color.averia_notification_accent),
    INFORME(R.drawable.ic_aviso_informe, R.color.averia_notification_accent),
    AVISOS_ACTIVADOS(R.drawable.ic_aviso_activados, R.color.averia_notification_accent),
    AVISOS_APAGADOS(R.drawable.ic_aviso_apagados, R.color.averia_notification_accent);

    companion object {
        /** Lo que manda el servidor en `clase`; sin ese dato, una planilla. */
        fun dePlanilla(clase: String?): TipoAviso =
            if (clase == "TRABAJO") PROGRAMACION else if (clase == "SOLICITUD") PERSONAL else if (clase == "RESPUESTA") PERFIL else if (clase == "GASTO" || clase == "DESCARGO") MATERIAL else listOf(PLANILLA_APROBADA, PLANILLA_DEVUELTA, COLABORACION, ENTREGA).firstOrNull { it.name == clase } ?: PLANILLA
    }
}

fun NotificationCompat.Builder.tipo(context: Context, tipo: TipoAviso): NotificationCompat.Builder =
    setSmallIcon(tipo.icono).setColor(ContextCompat.getColor(context, tipo.color)).setLargeIcon(circulo(context, tipo))

/** Samsung y otros solo muestran el logo de la app en lugar del ícono pequeño: el tipo se ve en este círculo, igual que en la web. */
private fun circulo(context: Context, tipo: TipoAviso): Bitmap {
    val lado = (48 * context.resources.displayMetrics.density).toInt()
    val imagen = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
    val lienzo = Canvas(imagen)
    val fondo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, tipo.color) }
    lienzo.drawCircle(lado / 2f, lado / 2f, lado / 2f, fondo)
    val margen = (lado * 0.217f).toInt()
    ContextCompat.getDrawable(context, tipo.icono)?.apply { setBounds(margen, margen, lado - margen, lado - margen) }?.draw(lienzo)
    return imagen
}
