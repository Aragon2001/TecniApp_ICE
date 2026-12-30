package com.Arasoftsolutions.tecniapp_ice.ui.inventario

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetEntregaBinding
import com.Arasoftsolutions.tecniapp_ice.jornada.ZONA_CR
import com.Arasoftsolutions.tecniapp_ice.jornada.diaCr
import com.Arasoftsolutions.tecniapp_ice.ui.averias.CuadrillasAverias
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.campo
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.formatos.Hojas
import com.Arasoftsolutions.tecniapp_ice.formatos.Oficiales
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.descargarFormatos
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.elegirDiseno
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import com.Arasoftsolutions.tecniapp_ice.ui.visor.Documentos
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

internal fun ViewGroup.materiales(l: List<MaterialEntrega>) = pares(l.map { it.descripcion.ifBlank { it.codigo } to ReglasDescargo.cantidad(it.cantidad) })
private val HORA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
internal fun fechaHora(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZONA_CR).format(HORA)

/** Pide el descargo de los trabajos elegidos, con la orden SAP de cada uno. Igual que `Solicitar` en `Descargo.tsx` de la web. */
class SolicitarDescargoSheet : HojaPlanilla(R.layout.sheet_entrega) {
    private val vm: InventarioViewModel by viewModels({ requireParentFragment() })
    private var id = ""
    private val ordenes = mutableMapOf<String, String>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetEntregaBinding.bind(view)
        id = savedInstanceState?.getString("id") ?: UUID.randomUUID().toString()
        savedInstanceState?.getBundle("ordenes")?.let { o -> o.keySet().forEach { k -> ordenes[k] = o.getString(k).orEmpty() } }
        b.titulo.setText(R.string.descargo_solicitar)
        b.btnCerrar.setOnClickListener { dismiss() }
        val elegidos = requireArguments().getStringArray("trabajos").orEmpty().toSet()
        lanzar {
            val e = vm.descargo.first { it.porDescargar.isNotEmpty() }
            val gastos = e.porDescargar.filter { it.listo && it.gasto.trabajo in elegidos }.map { it.gasto }
            Descargos.ordenes(vm.yo()?.subregion.orEmpty(), gastos).forEach { (k, v) -> ordenes.putIfAbsent(k, v) }
            b.contenido.removeAllViews()
            b.contenido.texto("Camión ${e.placa}. La orden de cada avería se busca sola por el número del caso.", tenue = true)
            val faltan = gastos.count { ordenes[it.trabajo].isNullOrEmpty() }
            if (faltan > 0) b.contenido.aviso(if (faltan == 1) "A un trabajo le falta la orden SAP." else "A $faltan trabajos les falta la orden SAP.", "Puedes escribirla o solicitar sin ella.", TonoAviso.INFO)
            gastos.forEach { g ->
                b.contenido.campo(g.titulo, ordenes[g.trabajo].orEmpty(), InputType.TYPE_CLASS_NUMBER, 14, g.materiales.joinToString { "${ReglasDescargo.cantidad(it.cantidad)} ${it.descripcion}" }) { ordenes[g.trabajo] = it.trim() }
            }
            b.contenido.boton("Solicitar", tipo = TipoBoton.PRINCIPAL) { boton ->
                guardarYCerrar(boton) { vm.solicitar(e.placa, id, gastos.map { it.copy(orden = ordenes[it.trabajo].orEmpty()) }) }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("id", id)
        outState.putBundle("ordenes", Bundle().apply { ordenes.forEach { (k, v) -> putString(k, v) } })
    }

    companion object {
        fun nueva(trabajos: Collection<String>) = SolicitarDescargoSheet().apply { arguments = bundleOf("trabajos" to trabajos.toTypedArray()) }
    }
}

/** Una solicitud: la boleta en PDF o Excel y, para la jefatura, el registro de lo que dio SAP. */
class DescargoSheet : HojaPlanilla(R.layout.sheet_entrega) {
    private val vm: InventarioViewModel by viewModels({ requireParentFragment() })
    private var reserva = ""
    private var migo = ""
    private var nota = ""

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetEntregaBinding.bind(view)
        savedInstanceState?.let { reserva = it.getString("reserva").orEmpty(); migo = it.getString("migo").orEmpty() }
        b.titulo.setText(R.string.descargo_titulo)
        b.btnCerrar.setOnClickListener { dismiss() }
        val id = requireArguments().getString("id")
        lanzar {
            val e = vm.descargo.first { x -> x.solicitudes.any { it.id == id } }
            val d = e.solicitudes.first { it.id == id }
            val yo = vm.yo() ?: return@lanzar
            val c = b.contenido
            c.removeAllViews()
            c.texto(d.estado.texto, R.style.TextAppearance_Tecni_TitleMedium)
            c.texto(
                listOf(
                    "Camión ${d.placa}. La hizo ${d.nombre}, ${fechaHora(d.creada)}.", if (d.estado == EstadoDescargo.SOLICITADO) "" else "${d.respondioNombre}, ${fechaHora(d.updatedAt)}.",
                    if (d.reserva.isBlank()) "" else "Reserva ${d.reserva}.", if (d.migo.isBlank()) "" else "MIGO ${d.migo}.", d.nota
                ).filter { it.isNotBlank() }.joinToString(" "), tenue = true
            )
            d.gastos.forEach { g ->
                c.tarjeta(g.titulo) {
                    texto(if (g.orden.isBlank()) "Sin orden SAP" else "Orden ${g.orden}", tenue = true)
                    materiales(g.materiales)
                }
            }
            c.elegirDiseno()
            c.boton("Boleta en PDF", R.drawable.ic_pdf) { sacar(it, d, false) }
            c.boton("Boleta en Excel", R.drawable.ic_excel) { sacar(it, d, true) }
            if (d.estado != EstadoDescargo.SOLICITADO) return@lanzar
            if (yo.esSupervisor) c.tarjeta("Marcar como descargado en SAP") {
                campo("Reserva", reserva, maximo = 30) { reserva = it }
                campo("MIGO", migo, maximo = 30) { migo = it }
                boton("Descargado", R.drawable.ic_check, TipoBoton.PRINCIPAL) { boton ->
                    if (reserva.isBlank() && migo.isBlank()) avisar("Escribe el número de reserva o de MIGO.")
                    else guardarYCerrar(boton) { vm.cerrar("Descargo registrado") { Descargos.descargar(d.placa, d.id, reserva, migo) } }
                }
            }
            if (yo.esSupervisor || d.uid == yo.uid) {
                val caja = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
                c.boton("Anular solicitud") { primero ->
                    primero.visibility = View.GONE
                    caja.campo("Por qué se anula", nota, maximo = 300, nota = "El material vuelve a la lista por descargar.") { nota = it }
                    caja.boton("Anular", tipo = TipoBoton.PELIGRO) { boton ->
                        if (nota.isBlank()) avisar("Escribe por qué.") else guardarYCerrar(boton) { vm.cerrar("Solicitud anulada") { Descargos.anular(d.placa, d.id, nota) } }
                    }
                }
                c.addView(caja, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        }
    }

    private fun sacar(boton: View, d: Descargo, excel: Boolean) = descargarFormatos(boton, Documentos.nombre("Descargo", d.placa, com.Arasoftsolutions.tecniapp_ice.formatos.Formatos.fecha(d.creada.diaCr()).replace('/', '-')), excel) {
        val yo = vm.yo()
        val v = vm.uiState.value.vehiculos.firstOrNull { VehiculoPlacaUtils.mismaPlaca(it.placaRaw?.ifBlank { null } ?: it.placa.toString(), d.placa) }
        val cuadrilla = CuadrillasAverias.integrantes(listOf(v?.agencia ?: yo?.agencia.orEmpty())).filter { VehiculoPlacaUtils.mismaPlaca(it.placa, d.placa) }.map { it.nombre }.sorted()
        val circuitos = JornadaRepository.getInstance(requireContext()).circuitoDeOrdenes()
        val datos = DatosBoleta(d.placa, yo?.nombreSubregion.orEmpty(), d.nombre, cuadrilla, d.reserva, d.migo, if (d.estado == EstadoDescargo.DESCARGADO) d.updatedAt.diaCr() else null, d.creada.diaCr(), circuitos)
        // Es solo el papel: lo gastado y lo descargado viven en los registros. Cuando SAP lo reciba directo, se quita esto y nada más.
        Hojas({ Oficiales.boleta(datos, d.gastos) }, { ReglasDescargo.boleta(datos, d.gastos) })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("reserva", reserva)
        outState.putString("migo", migo)
    }

    companion object {
        fun de(id: String) = DescargoSheet().apply { arguments = bundleOf("id" to id) }
    }
}
