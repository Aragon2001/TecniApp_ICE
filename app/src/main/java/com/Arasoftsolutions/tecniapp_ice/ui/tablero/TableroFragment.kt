package com.Arasoftsolutions.tecniapp_ice.ui.tablero

import android.app.Application
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.fragment.findNavController
import com.Arasoftsolutions.tecniapp_ice.formatos.Emisor
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentTableroBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.reportes.Columna
import com.Arasoftsolutions.tecniapp_ice.reportes.Informe
import com.Arasoftsolutions.tecniapp_ice.reportes.InformeExcel
import com.Arasoftsolutions.tecniapp_ice.reportes.InformePdf
import com.Arasoftsolutions.tecniapp_ice.reportes.Tabla
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Protecciones
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.Descarga
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DescargaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.descargar
import com.Arasoftsolutions.tecniapp_ice.ui.programacion.NuevaProgramacionFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ParteTablero { REGION, PERSONAS, CUADRILLAS, DESCUAJE }

data class EstadoTablero(
    val region: String = "", val regiones: List<String> = emptyList(), val plazo: Int = 30, val cargando: Boolean = true, val error: Boolean = false,
    val datos: List<Pair<String, ResumenDia>> = emptyList(), val abonados: Abonados? = null,
    val parte: ParteTablero = ParteTablero.REGION, /** Nulo mientras no se ha bajado. */ val rinde: List<Pair<String, RendimientoDia>>? = null, val redes: Map<String, Protecciones> = emptyMap(),
    /** Cómo se llama cada circuito. */ val nombres: Map<String, String> = emptyMap()
) {
    fun circuito(c: String): String = Protecciones.conNombre(c, nombres)
    fun protege(x: Descuaje): String = redes[Protecciones.claveDe(x.circuito)]?.recloser(x.seccion)?.titulo.orEmpty()
}

class TableroViewModel(app: Application) : AndroidViewModel(app) {
    private val _estado = MutableStateFlow(EstadoTablero())
    val estado: StateFlow<EstadoTablero> = _estado
    private var carga: Job? = null

    init {
        viewModelScope.launch(ErrorReporter.handler) {
            val repo = RoomRepository.getInstance(app)
            val mia = ReglasZona.region(FirebaseAuth.getInstance().currentUser?.uid?.let { repo.obtenerUsuario(it) }?.region)
            val todas = (repo.observarRegiones().first().map { ReglasZona.region(it.nombre) } + mia).filter { it.isNotEmpty() }.distinct().sorted()
            _estado.update { it.copy(regiones = todas) }
            JornadaRepository.getInstance(app).circuitos().let { n -> _estado.update { it.copy(nombres = n) } }
            elegir(mia)
        }
    }

    fun plazo(dias: Int) = _estado.update { it.copy(plazo = dias) }

    fun parte(p: ParteTablero) {
        _estado.update { it.copy(parte = p) }
        if (p != ParteTablero.REGION && _estado.value.rinde == null) elegir(_estado.value.region)
    }

    fun elegir(region: String) {
        carga?.cancel()
        _estado.update { it.copy(region = region, cargando = region.isNotEmpty(), error = false, datos = emptyList(), abonados = null, rinde = null) }
        if (region.isEmpty()) return
        carga = viewModelScope.launch(ErrorReporter.handler) {
            val base = FirebaseDatabase.getInstance("https://tecniapp-ice-averias.firebaseio.com/")
            val clave = ReglasZona.etiqueta(region)
            try {
                val dias = base.getReference("resumenes/$clave").get().awaitRtdb(20_000L).children.mapNotNull { n -> CalculoTablero.leerDia(n.value)?.let { n.key.orEmpty() to it } }
                val abonados = CalculoTablero.leerAbonados(base.getReference("abonados/$clave").get().awaitRtdb(20_000L).value)
                // Lo de técnicos y líneas solo se baja al abrir una de esas partes.
                val rinde = if (_estado.value.parte == ParteTablero.REGION) null
                else FirebaseDatabase.getInstance(JornadaRepository.URL_PLANILLAS).getReference("rendimiento/$clave").get().awaitRtdb(20_000L).children.mapNotNull { n -> CalculoRendimiento.leer(n.value)?.let { n.key.orEmpty() to it } }
                _estado.update { it.copy(cargando = false, datos = dias, abonados = abonados, rinde = rinde) }
                val circuitos = rinde.orEmpty().flatMap { (_, r) -> r.lineas.values.filter { it.flora > 0 }.map { Protecciones.claveDe(it.circuito) } }.distinct()
                if (circuitos.isNotEmpty()) _estado.update { it.copy(redes = circuitos.associateWith { c -> Protecciones.de(getApplication(), c) }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ErrorReporter.registrar("tablero", e)
                _estado.update { it.copy(cargando = false, error = true) }
            }
        }
    }
}

/** Continuidad del servicio y averías de la región. Lee totales ya calculados, así que sirve igual con años de datos. */
class TableroFragment : Fragment(R.layout.fragment_tablero) {
    private val vm: TableroViewModel by viewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = FragmentTableroBinding.bind(view)
        val plazos = mapOf(R.id.btn30 to 30, R.id.btn182 to 182, R.id.btn365 to 365)
        b.grupoPlazo.addOnButtonCheckedListener { _, id, si -> if (si) vm.plazo(plazos.getValue(id)) }
        val partes = mapOf(R.id.btnRegion to ParteTablero.REGION, R.id.btnPersonas to ParteTablero.PERSONAS, R.id.btnCuadrillas to ParteTablero.CUADRILLAS, R.id.btnDescuaje to ParteTablero.DESCUAJE)
        b.grupoParte.addOnButtonCheckedListener { _, id, si -> if (si) vm.parte(partes.getValue(id)) }
        viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.estado.collect { pintar(b, it) } }
        }
    }

    private fun pintar(b: FragmentTableroBinding, e: EstadoTablero) {
        if (b.cajaRegion.tag != e.regiones to e.region) {
            b.cajaRegion.tag = e.regiones to e.region
            b.cajaRegion.removeAllViews()
            if (e.regiones.isNotEmpty()) b.cajaRegion.lista("Región", e.regiones.map { it to it }, e.region) { vm.elegir(it) }
        }
        b.progreso.isVisible = e.cargando
        val c = b.contenido
        c.removeAllViews()
        if (e.cargando) return
        if (e.error) { c.aviso("No se pudo cargar el tablero.", "Revisa la conexión e intenta de nuevo.", TonoAviso.PELIGRO); return }
        val hoy = LocalDate.now(ZoneId.of("America/Costa_Rica"))
        if (e.parte == ParteTablero.REGION) pintarDatos(c, e, hoy) else pintarRinde(c, e, hoy, ::exportar, ::podar)
    }

    private fun exportar(boton: View, informe: Informe) {
        val app = requireContext().applicationContext
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.vehiculo_exportar).setItems(arrayOf("PDF", "Excel")) { _, i ->
            descargar(boton) {
                if (i == 0) Descarga("${informe.nombreArchivo}.pdf", DescargaPlanilla.PDF) { InformePdf(app, informe).escribir(it) }
                else Descarga("${informe.nombreArchivo}.xlsx", DescargaPlanilla.EXCEL) { InformeExcel.escribir(informe, it, Emisor.de(app)) }
            }
        }.show()
    }

    /** La orden se abre ya escrita. */
    private fun podar(x: Descuaje) = findNavController().navigate(R.id.nuevaProgramacionFragment, bundleOf(NuevaProgramacionFragment.PODA to "${lineaDe(x, vm.estado.value)}. ${x.motivo}"))

    companion object {
        private val MESES = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
        private fun pct(n: Double) = "${n.roundToInt()} %"
        private fun decimal(n: Double, cifras: Int) = String.format(Locale.ROOT, "%.${cifras}f", n).replace('.', ',')
        private fun cantidad(n: Int) = String.format(Locale.ROOT, "%,d", n).replace(',', '.')

        private val CLAVE = DateTimeFormatter.BASIC_ISO_DATE
        private fun fechaDe(d: String) = "${d.drop(6)}/${d.substring(4, 6)}/${d.take(4)}"
        private fun lineaDe(x: Descuaje, e: EstadoTablero) = "Circuito ${e.circuito(x.circuito)}" + if (x.seccion.isEmpty()) "" else ", sección ${x.seccion}"
        private fun columnas(vararg c: Pair<String, Int>) = c.map { (t, ancho) -> Columna(t.removePrefix("#"), ancho.toFloat(), t.startsWith("#")) }

        /** Técnicos, cuadrillas o descuaje, con los mismos datos y textos que la web. */
        internal fun pintarRinde(c: LinearLayout, e: EstadoTablero, hoy: LocalDate, exportar: (View, Informe) -> Unit, podar: (Descuaje) -> Unit) {
            val d0 = hoy.minusDays(e.plazo.toLong()).format(CLAVE)
            val d1 = hoy.format(CLAVE)
            val periodo = "${fechaDe(d0)} al ${fechaDe(d1)}"
            val datos = e.rinde.orEmpty()
            if (e.parte == ParteTablero.DESCUAJE) {
                val l = CalculoRendimiento.descuaje(datos, d0, d1, e.abonados?.total)
                if (l.isEmpty()) { c.aviso("Sin fallas por vegetación en este período.", "Aquí salen las líneas donde ramas, árboles o bejucos dejaron clientes sin servicio.", TonoAviso.INFO); return }
                c.boton("Exportar") { exportar(it, informeDeDescuaje(l, e, periodo)) }
                c.texto("Sale de la causa que anotan los técnicos y de la que reporta el ICE. Tres fallas en el período, o dos en el último mes, dan prioridad alta.", tenue = true)
                l.forEach { x ->
                    c.tarjeta(lineaDe(x, e)) {
                        val tono = when (x.prioridad) { Prioridad.ALTA -> TonoAviso.PELIGRO; Prioridad.MEDIA -> TonoAviso.ALERTA; Prioridad.BAJA -> TonoAviso.INFO }
                        aviso("Prioridad ${x.prioridad.titulo.lowercase()}", x.motivo, tono)
                        texto(listOfNotNull(
                            e.protege(x).ifEmpty { null }, "${x.flora} de ${x.fallas} ${if (x.fallas == 1) "falla" else "fallas"} por vegetación", "la última el ${fechaDe(x.ultima)}",
                            x.dpir?.takeIf { it > 0 }?.let { "${CalculoTablero.horas(it)} de DPIR" }
                        ).joinToString(", "), tenue = true)
                        boton("Programar poda") { podar(x) }
                    }
                }
                return
            }
            val cuadrillas = e.parte == ParteTablero.CUADRILLAS
            val l = CalculoRendimiento.rendimiento(datos, d0, d1, e.abonados?.total) { if (cuadrillas) it.cuadrillas else it.personas }
            if (l.isEmpty()) { c.aviso("Todavía no hay datos de este período.", "El primer cálculo queda listo la madrugada siguiente.", TonoAviso.INFO); return }
            c.boton("Exportar") { exportar(it, informeDeRinde(l, e.region, periodo, cuadrillas)) }
            c.texto("«En llegar» va desde que se toma la avería hasta llegar al sitio; «En reparar», desde ahí hasta devolver el servicio. El DPIR es el tiempo sin servicio de sus averías repartido entre los abonados de la región: depende de cuántos clientes afectó cada una, no solo de la rapidez.", tenue = true)
            l.forEach { x ->
                c.tarjeta(if (cuadrillas) "Camión ${x.nombre}" else x.nombre) {
                    pares(listOf(
                        "Averías" to cantidad(x.casos), "En llegar" to CalculoTablero.duracion(x.llegar), "En reparar" to CalculoTablero.duracion(x.reparar),
                        "Luminarias" to cantidad(x.luminarias), "Por luminaria" to CalculoTablero.duracion(x.porLuminaria), "DPIR" to (x.dpir?.let(CalculoTablero::horas) ?: "—")
                    ))
                }
            }
        }

        private fun informeDeRinde(l: List<FilaRinde>, region: String, periodo: String, cuadrillas: Boolean) = Informe(
            if (cuadrillas) "Rendimiento por cuadrilla" else "Rendimiento por técnico", periodo, listOf("Región" to region),
            listOf("Averías atendidas" to cantidad(l.sumOf { it.casos }), "Luminarias" to cantidad(l.sumOf { it.luminarias })),
            listOf(Tabla(if (cuadrillas) "Cuadrillas" else "Técnicos", columnas("Nombre" to 228, "#Averías" to 70, "En llegar" to 90, "En reparar" to 90, "#Luminarias" to 70, "Por luminaria" to 90, "DPIR" to 90), l.map {
                listOf(it.nombre, it.casos, CalculoTablero.duracion(it.llegar), CalculoTablero.duracion(it.reparar), it.luminarias, CalculoTablero.duracion(it.porLuminaria), it.dpir?.let(CalculoTablero::horas).orEmpty())
            }))
        )
        private fun informeDeDescuaje(l: List<Descuaje>, e: EstadoTablero, periodo: String) = Informe(
            "Plan de descuaje", periodo, listOf("Región" to e.region), listOf("Líneas con fallas por vegetación" to "${l.size}", "Prioridad alta" to "${l.count { it.prioridad == Prioridad.ALTA }}"),
            listOf(Tabla("Líneas", columnas("Circuito" to 105, "Sección" to 60, "Lo protege" to 120, "Prioridad" to 60, "#Por vegetación" to 80, "#Fallas" to 50, "Última" to 70, "Qué conviene" to 183), l.map {
                listOf(e.circuito(it.circuito), it.seccion, e.protege(it), it.prioridad.titulo, it.flora, it.fallas, fechaDe(it.ultima), it.motivo)
            }))
        )

        internal fun pintarDatos(c: LinearLayout, e: EstadoTablero, hoy: LocalDate) {
            val clave = DateTimeFormatter.BASIC_ISO_DATE
            val t = CalculoTablero.sumar(e.datos, hoy.minusDays(e.plazo.toLong()).format(clave), hoy.format(clave), e.abonados)
            if (t.n == 0) { c.aviso("Todavía no hay datos de este período.", "El primer resumen queda listo la madrugada siguiente.", TonoAviso.INFO); return }
            // El límite es anual: se compara con la parte que corresponde al período.
            val limite = CalculoTablero.LIMITE_DPIR * e.plazo / 365
            val periodo = when (e.plazo) { 30 -> "30 días"; 182 -> "6 meses"; else -> "1 año" }
            fun barras(titulo: String, filas: List<Barra>, nota: String = "", tope: Double? = null) {
                if (filas.isEmpty()) return
                c.tarjeta(titulo) {
                    if (nota.isNotEmpty()) texto(nota, tenue = true)
                    addView(BarrasView(context, filas, tope), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            }
            fun indices(l: List<Indice>) = l.take(15).map { Barra(it.nombre, it.dpir, CalculoTablero.horas(it.dpir), it.dpir > limite) }
            val total = t.total
            if (total == null) c.aviso("Para calcular el DPIR falta la cantidad de abonados de esta región.", tono = TonoAviso.INFO)
            else c.tarjeta("DPIR: horas sin servicio por abonado") {
                pares(listOf(
                    "DPIR" to CalculoTablero.horas(total.dpir), "Del límite (${CalculoTablero.horas(limite)})" to pct(100 * total.dpir / limite),
                    "FPI: cortes por abonado" to "${decimal(total.fpi, 2)} de ${decimal(CalculoTablero.LIMITE_FPI * e.plazo / 365, 1)}"
                ))
                if (total.dpir > limite) aviso("Por encima del límite para $periodo.", tono = TonoAviso.PELIGRO)
                texto("Abonados afectados por horas, entre los ${cantidad(e.abonados!!.total)} abonados de la región. Cuentan los cortes de más de 5 minutos. El límite de la ARESEP es de 6 horas y 7 cortes al año." +
                    if (t.sinDato > 0) " En ${cantidad(t.sinDato)} averías el ICE no indicó cuántos abonados afectó y se contó uno: el valor real es mayor." else "", tenue = true)
            }
            barras("DPIR por agencia", indices(t.porAgencia), "La línea es el límite para $periodo.", limite)
            barras("DPIR por circuito", indices(t.porCircuito.map { it.copy(nombre = e.circuito(it.nombre)) }), "Los que más tiempo dejan sin servicio.", limite)
            if (e.plazo != 30) barras("DPIR por mes", t.meses.map { (m, h) -> Barra("${MESES[m.drop(4).toInt() - 1]} ${m.take(4)}", h, CalculoTablero.horas(h), h > CalculoTablero.LIMITE_DPIR / 12) }, tope = CalculoTablero.LIMITE_DPIR / 12)
            barras("Tiempo en devolver el servicio", t.plazos.map { Barra(it.nombre, it.pct, "${pct(it.pct)} · ${cantidad(it.n)}") }, "Porcentaje de las averías resueltas.")
            c.tarjeta("Averías") {
                pares(listOf("Averías" to cantidad(t.n), "Resueltas" to pct(100.0 * t.resueltas / t.n), "Promedio en salir" to CalculoTablero.duracion(t.salida), "Promedio sin servicio" to CalculoTablero.duracion(t.servicio)))
            }
            barras("Por agencia", t.agencias.take(15).map { Barra(it.nombre, it.n.toDouble(), "${cantidad(it.n)} · ${pct(100.0 * it.resueltas / it.n.coerceAtLeast(1))}") })
            barras("Causas", t.causas.take(10).map { Barra(it.nombre, it.n.toDouble(), cantidad(it.n)) })
            if (e.plazo == 30) barras("Por día", t.dias.takeLast(31).reversed().map { (d, n) -> Barra("${d.drop(6)}/${d.substring(4, 6)}/${d.take(4)}", n.toDouble(), cantidad(n)) })
        }
    }
}
