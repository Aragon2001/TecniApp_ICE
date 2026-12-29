package com.Arasoftsolutions.tecniapp_ice.ui.reportes

import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.TextAppearanceSpan
import android.view.View
import android.widget.RadioGroup
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.formatos.Emisor
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ReporteGeneradoEntity
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.ItemReporteRenglonBinding
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetInformeBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.reportes.InformeExcel
import com.Arasoftsolutions.tecniapp_ice.reportes.InformePdf
import com.Arasoftsolutions.tecniapp_ice.reportes.Informes
import com.Arasoftsolutions.tecniapp_ice.reportes.Reporte
import com.Arasoftsolutions.tecniapp_ice.reportes.TipoInforme
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.Descarga
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DescargaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DocumentoPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.abrirArchivo
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.corta
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.descargaDePlanillas
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.descargar
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.hora
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import java.io.File

/** Elegir qué informe sacar y en qué formato; debajo, los últimos generados. */
class InformeSheet : HojaPlanilla(R.layout.sheet_informe) {

    private val vm: ReportesViewModel by viewModels({ requireParentFragment() })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetInformeBinding.bind(view)
        val p = vm.estado.value.periodo
        b.tvPeriodo.text = Informes.periodo(p.desde, p.hasta)
        TipoInforme.values().forEach { t -> b.grupoTipos.addView(opcion(t), RadioGroup.LayoutParams.MATCH_PARENT, RadioGroup.LayoutParams.WRAP_CONTENT) }
        if (savedInstanceState == null) b.grupoTipos.check(BASE + TipoInforme.COMPLETO.ordinal)
        fun elegido() = TipoInforme.values()[(b.grupoTipos.checkedRadioButtonId - BASE).coerceAtLeast(0)]
        b.btnPdf.setOnClickListener { generar(it, elegido(), excel = false) }
        b.btnExcel.setOnClickListener { generar(it, elegido(), excel = true) }
        lanzar { vm.historial.collect { pintarHistorial(b, it) } }
    }

    private fun opcion(t: TipoInforme) = MaterialRadioButton(requireContext()).apply {
        id = BASE + t.ordinal
        minHeight = resources.getDimensionPixelSize(com.google.android.material.R.dimen.mtrl_min_touch_target_size)
        val alto = (8 * resources.displayMetrics.density).toInt()
        setPadding(paddingLeft + alto, alto, 0, alto)
        text = SpannableStringBuilder()
            .append(t.titulo, TextAppearanceSpan(context, R.style.TextAppearance_Tecni_TitleMedium), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            .append("\n")
            .append(t.contenido, TextAppearanceSpan(context, R.style.TextAppearance_Tecni_BodyMedium), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun generar(boton: View, tipo: TipoInforme, excel: Boolean) =
        descargar(boton, alGuardar = { d, uri -> vm.anotar(tipo.titulo, d, uri) }) {
            vm.estado.value.reporte?.let { preparar(it, tipo, excel) }
        }

    private suspend fun preparar(r: Reporte, tipo: TipoInforme, excel: Boolean): Descarga? {
        val app = requireContext().applicationContext
        if (tipo == TipoInforme.HORAS) {
            if (r.tramos.isEmpty()) return null
            return descargaDePlanillas(app, listOf(DocumentoPlanilla.de(r.yo, tipo.titulo, Informes.periodo(r.desde, r.hasta), OrdenesSap.enTramos(app, r.tramos), r.parametros)), excel)
        }
        val i = Informes.armar(tipo, r.copy(trabajos = OrdenesSap.enTrabajos(app, r.trabajos)))
        if (i.tablas.all { it.filas.isEmpty() }) return null
        return if (excel) Descarga("${i.nombreArchivo}.xlsx", DescargaPlanilla.EXCEL) { InformeExcel.escribir(i, it, Emisor.de(app)) }
        else Descarga("${i.nombreArchivo}.pdf", DescargaPlanilla.PDF) { InformePdf(app, i).escribir(it) }
    }

    private fun pintarHistorial(b: SheetInformeBinding, lista: List<ReporteGeneradoEntity>) {
        b.tituloHistorial.isVisible = lista.isNotEmpty()
        b.listaHistorial.removeAllViews()
        lista.forEach { r ->
            val f = ItemReporteRenglonBinding.inflate(layoutInflater, b.listaHistorial, true)
            f.tvNombre.text = r.tipoReporte
            f.tvDetalle.text = "${r.fechaGeneracion.diaCr().corta()}, ${r.fechaGeneracion.hora()}"
            f.tvValor.setText(if (r.formato == "PDF") R.string.reportes_pdf else R.string.reportes_excel)
            f.barra.isVisible = false
            f.root.setOnClickListener { opciones(r) }
        }
    }

    private fun opciones(r: ReporteGeneradoEntity) {
        val tipo = if (r.formato == "PDF") DescargaPlanilla.PDF else DescargaPlanilla.EXCEL
        val acciones = arrayOf(getString(R.string.planilla_abrir), getString(R.string.planilla_compartir), getString(R.string.reportes_quitar))
        MaterialAlertDialogBuilder(requireContext()).setTitle(r.nombreArchivo).setItems(acciones) { _, i ->
            val uri = if (i < 2) archivo(r) else null
            when {
                i == 2 -> vm.olvidar(r)
                uri == null -> avisar(getString(R.string.reportes_archivo_ausente))
                i == 0 -> abrirArchivo(uri, tipo)
                else -> startActivity(DescargaPlanilla.compartir(uri, tipo))
            }
        }.show()
    }

    /** Las versiones anteriores guardaban una ruta en vez de una dirección. Nulo si el archivo ya no existe. */
    private fun archivo(r: ReporteGeneradoEntity): Uri? = runCatching {
        val app = requireContext()
        val uri = if (r.rutaLocal.startsWith("/")) FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", File(r.rutaLocal)) else Uri.parse(r.rutaLocal)
        app.contentResolver.openFileDescriptor(uri, "r")?.use { uri }
    }.getOrNull()

    private companion object {
        const val BASE = 100
    }
}
