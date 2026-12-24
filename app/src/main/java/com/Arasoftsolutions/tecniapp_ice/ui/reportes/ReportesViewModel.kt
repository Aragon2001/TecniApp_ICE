package com.Arasoftsolutions.tecniapp_ice.ui.reportes

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.Arasoftsolutions.tecniapp_ice.Database.entities.ReporteGeneradoEntity
import com.Arasoftsolutions.tecniapp_ice.Database.room.AppDatabase
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.JornadaRepository
import com.Arasoftsolutions.tecniapp_ice.reportes.Periodo
import com.Arasoftsolutions.tecniapp_ice.reportes.Reporte
import com.Arasoftsolutions.tecniapp_ice.reportes.ReportesRepository
import com.Arasoftsolutions.tecniapp_ice.reportes.TipoPeriodo
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.Descarga
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.DescargaPlanilla
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ParteReporte { RESUMEN, TRABAJOS, MATERIALES, CORREGIR }

data class EstadoReportes(
    val periodo: Periodo, val parte: ParteReporte = ParteReporte.RESUMEN,
    val reporte: Reporte? = null, val cargando: Boolean = true
)

class ReportesViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = ReportesRepository(app)
    private val historialDao = AppDatabase.getInstance(app).reporteGeneradoDao()
    private val hoy get() = JornadaRepository.hoy()
    private val _estado = MutableStateFlow(EstadoReportes(Periodo.de(TipoPeriodo.MES, hoy, hoy)))
    val estado: StateFlow<EstadoReportes> = _estado
    private var carga: Job? = null

    fun ver(parte: ParteReporte) = _estado.update { it.copy(parte = parte) }
    fun mover(n: Long) = usar(_estado.value.periodo.mover(n))
    fun elegir(tipo: TipoPeriodo) = usar(Periodo.de(tipo, hoy, hoy))
    fun entre(a: LocalDate, b: LocalDate) = usar(Periodo.entre(a, b, hoy))

    private fun usar(p: Periodo) {
        _estado.update { it.copy(periodo = p, reporte = null) }
        cargar()
    }

    /** Al volver de corregir un dato, el reporte se rehace con lo que hay ahora en el teléfono. */
    fun cargar() {
        carga?.cancel()
        val p = _estado.value.periodo
        carga = viewModelScope.launch(ErrorReporter.handler) {
            _estado.update { it.copy(cargando = true) }
            try {
                val r = repo.cargar(p.desde, p.hasta)
                _estado.update { it.copy(reporte = r) }
            } finally {
                if (_estado.value.periodo == p) _estado.update { it.copy(cargando = false) }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val historial: Flow<List<ReporteGeneradoEntity>> = _estado.map { it.reporte?.yo?.uid }.filterNotNull().distinctUntilChanged()
        .flatMapLatest { historialDao.observarReportes(it) }.map { it.take(MAXIMO_HISTORIAL) }

    internal suspend fun anotar(tipo: String, d: Descarga, uri: Uri) {
        historialDao.insertar(
            ReporteGeneradoEntity(
                id = UUID.randomUUID().toString(), tipoReporte = tipo, formato = if (d.tipo == DescargaPlanilla.PDF) "PDF" else "EXCEL",
                nombreArchivo = d.nombre, rutaLocal = uri.toString(), fechaGeneracion = System.currentTimeMillis(),
                usuarioUid = _estado.value.reporte?.yo?.uid.orEmpty()
            )
        )
    }

    fun olvidar(r: ReporteGeneradoEntity) {
        viewModelScope.launch(ErrorReporter.handler) { historialDao.eliminar(r) }
    }

    private companion object {
        const val MAXIMO_HISTORIAL = 10
    }
}
