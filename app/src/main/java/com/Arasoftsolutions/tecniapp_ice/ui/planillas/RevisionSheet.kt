package com.Arasoftsolutions.tecniapp_ice.ui.planillas

import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.setFragmentResult
import com.Arasoftsolutions.tecniapp_ice.ui.inventario.OrdenesSap
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetRevisionBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.EstadoPlanilla
import com.Arasoftsolutions.tecniapp_ice.jornada.TramoEntity
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.jornada.PlanillaEquipo
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.google.firebase.auth.FirebaseAuth

class RevisionSheet : HojaPlanilla(R.layout.sheet_revision) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Tras recrear el proceso ya no está la planilla cargada; se vuelve a abrir desde la lista.
        val q = elegida ?: return dismissAllowingStateLoss()
        val b = SheetRevisionBinding.bind(view)
        val repo = JornadaRepository.getInstance(requireContext())
        b.tvTitulo.text = q.nombre
        b.tvSubtitulo.text = listOf(q.dia.larga(), q.placa, q.agencia).filter { it.isNotBlank() }.joinToString(" · ")
        b.firma.soloLectura = true
        b.firma.firma = q.firma
        b.firma.isVisible = q.firma != null
        b.etComentario.setText(q.comentario)
        // Nadie aprueba ni devuelve la suya; el servidor tampoco lo permite.
        val ajena = q.uid != FirebaseAuth.getInstance().currentUser?.uid
        b.btnAprobar.isVisible = ajena && (q.estado == EstadoPlanilla.ENVIADA || q.estado == EstadoPlanilla.DEVUELTA)
        b.btnDevolver.isVisible = ajena && (q.estado == EstadoPlanilla.ENVIADA || q.estado == EstadoPlanilla.APROBADA)
        b.tilComentario.isVisible = b.btnDevolver.isVisible
        lanzar {
            val p = repo.parametros()
            val ahora = System.currentTimeMillis()
            val horas = CalculoJornada.clasificar(q.tramos.map { it.intervalo(ahora, q.contrato) }, p)
            b.tvOrdinarias.text = duracionTexto(horas.ordinarias)
            b.tvExtras.text = duracionTexto(horas.extras)
            b.tvFeriado.text = duracionTexto(horas.feriado)
            val falta = CalculoJornada.porRegistrar(q.dia, q.tramos.map { it.intervalo(ahora, q.contrato) }, p)
            if (falta > 0 && (q.dia < JornadaRepository.hoy() || q.estado == EstadoPlanilla.ENVIADA)) b.tvSubtitulo.append("\n" + getString(R.string.planilla_revision_falta, duracionTexto(falta)))
            fun lista(l: List<TramoEntity>, listo: Boolean) {
                b.listaTramos.removeAllViews()
                l.forEach { t -> filaTramo(b.listaTramos, t, p, ahora, contrato = q.contrato, sinOrden = listo, aviso = getString(R.string.planilla_corregido).takeIf { t.editado && t.esAtencion }) }
            }
            lista(q.tramos, false)
            lanzar { lista(OrdenesSap.enTramos(requireContext(), q.tramos), true) }
            b.btnPdf.setOnClickListener {
                descargarPlanilla(it, excel = false) {
                    listOf(
                        DocumentoPlanilla(
                            getString(R.string.planilla_doc_diaria), q.dia.larga(), q.nombre, q.cedula, q.placa, q.agencia, OrdenesSap.enTramos(requireContext(), q.tramos), p,
                            q.estado, q.firma, q.revisadoPor, q.contrato, q.puesto, q.centroGestor
                        )
                    )
                }
            }
        }
        b.btnAprobar.setOnClickListener { revisar(it, repo, q, EstadoPlanilla.APROBADA, b.etComentario.texto()) }
        b.btnDevolver.setOnClickListener {
            val comentario = b.etComentario.texto()
            if (b.tilComentario.exigir(comentario.isNotBlank(), R.string.planilla_falta_comentario)) {
                revisar(it, repo, q, EstadoPlanilla.DEVUELTA, comentario)
            }
        }
    }

    private fun revisar(boton: View, repo: JornadaRepository, q: PlanillaEquipo, estado: EstadoPlanilla, comentario: String) =
        guardarYCerrar(boton) {
            repo.revisar(listOf(q), estado, comentario.ifBlank { null })
            setFragmentResult(REVISADA, bundleOf())
        }

    companion object {
        const val REVISADA = "planilla_revisada"
        private var elegida: PlanillaEquipo? = null

        fun nueva(q: PlanillaEquipo) = RevisionSheet().also { elegida = q }
    }
}
