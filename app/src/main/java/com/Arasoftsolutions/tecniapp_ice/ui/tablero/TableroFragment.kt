package com.Arasoftsolutions.tecniapp_ice.ui.tablero

import android.app.Application
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.room.RoomRepository
import com.Arasoftsolutions.tecniapp_ice.Database.sync.awaitRtdb
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.FragmentTableroBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.averias.ReglasZona
import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.lista
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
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

data class EstadoTablero(
    val region: String = "", val regiones: List<String> = emptyList(), val plazo: Int = 30, val cargando: Boolean = true, val error: Boolean = false,
    val datos: List<Pair<String, ResumenDia>> = emptyList(), val abonados: Abonados? = null
)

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
            elegir(mia)
        }
    }

    fun plazo(dias: Int) = _estado.update { it.copy(plazo = dias) }

    fun elegir(region: String) {
        carga?.cancel()
        _estado.update { it.copy(region = region, cargando = region.isNotEmpty(), error = false, datos = emptyList(), abonados = null) }
        if (region.isEmpty()) return
        carga = viewModelScope.launch(ErrorReporter.handler) {
            val base = FirebaseDatabase.getInstance("https://tecniapp-ice-averias.firebaseio.com/")
            val clave = ReglasZona.etiqueta(region)
            try {
                val dias = base.getReference("resumenes/$clave").get().awaitRtdb(20_000L).children.mapNotNull { n -> CalculoTablero.leerDia(n.value)?.let { n.key.orEmpty() to it } }
                val abonados = CalculoTablero.leerAbonados(base.getReference("abonados/$clave").get().awaitRtdb(20_000L).value)
                _estado.update { it.copy(cargando = false, datos = dias, abonados = abonados) }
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
        pintarDatos(c, e, LocalDate.now(ZoneId.of("America/Costa_Rica")))
    }

    companion object {
        private val MESES = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
        private fun pct(n: Double) = "${n.roundToInt()} %"
        private fun decimal(n: Double, cifras: Int) = String.format(Locale.ROOT, "%.${cifras}f", n).replace('.', ',')
        private fun cantidad(n: Int) = String.format(Locale.ROOT, "%,d", n).replace(',', '.')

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
            barras("DPIR por circuito", indices(t.porCircuito), "Los que más tiempo dejan sin servicio.", limite)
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
