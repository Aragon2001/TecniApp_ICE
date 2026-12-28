package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.Database.entities.AveriaEntity
import com.Arasoftsolutions.tecniapp_ice.databinding.PiezaCasoBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.ReglasRotulo
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.PostesRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Cuántas averías pueden ser la misma falla, cuáles son y cómo unirlas. Igual que `MismaFalla.tsx` en la web. */
internal class MismaFallaView(
    private val pantalla: Fragment, private val vm: AveriasViewModel, private val caja: LinearLayout,
    private val puede: () -> Boolean, private val alAbrir: (String) -> Unit, private val alVerPoste: (localizacion: String) -> Unit, private val alCambiar: () -> Unit
) {
    private var todas = false
    private var parientes = emptyList<Pariente>()
    private var casos = emptyMap<String, AveriaUI>()
    private lateinit var a: AveriaUI
    private lateinit var yo: CasoDeRed
    private var nombres = emptyMap<String, String>()

    /** Las unidas a esta que siguen abiertas: se pueden resolver juntas. */
    val unidasAbiertas: List<AveriaUI> get() = parientes.filter { it.lazo == Lazo.VINCULADA && it.caso.estado != Estado.RESUELTA }.mapNotNull { casos[it.caso.caseId] }

    fun mostrar(averia: AveriaUI) {
        a = averia
        pantalla.viewLifecycleOwner.lifecycleScope.launch(ErrorReporter.handler) {
            val app = pantalla.requireContext().applicationContext
            val postes = if (a.localizacion.isNullOrBlank()) emptyList() else withContext(Dispatchers.IO) { runCatching { PostesRed.delPueblo(app, a.pueblo) }.getOrDefault(emptyList()) }
            val equipos = Protecciones.de(app, a.circuito)
            fun con(x: AveriaEntity) = x.enRed(if (postes.isEmpty() || x.puebloEfectivo() != a.pueblo) "" else FichaServicio.datosDelPoste(postes, x.localizacionEfectiva())?.transformador?.codigo.orEmpty(), if (x.deRed("c") == a.circuito) equipos.recloser(x.deRed("s"))?.clave.orEmpty() else "")
            pantalla.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(vm.observarFalla(a), vm.nombresPueblo) { l, n -> l to n }.collect { (lista, n) ->
                    val (enRed, uis) = withContext(Dispatchers.Default) { lista.map(::con) to lista.associate { it.caseId to it.aUi() } }
                    nombres = n; casos = uis
                    yo = enRed.firstOrNull { it.caseId == a.id } ?: return@collect
                    parientes = Fallas.mismaFalla(yo, enRed)
                    red = enRed
                    comun = equipos.comun(yo, parientes.map { it.caso })
                    pintar()
                    alCambiar()
                }
            }
        }
    }
    private var red = emptyList<CasoDeRed>()
    private var comun: RecloserComun? = null

    fun pintar() {
        caja.removeAllViews()
        if (parientes.isEmpty()) return
        caja.aviso(Fallas.titulo(parientes))
        comun?.let { c ->
            caja.tarjeta(c.equipo.titulo) {
                texto(c.aviso, tenue = true)
                if (c.equipo.poste.isNotEmpty()) boton("Ver el poste ${ReglasRotulo.codigo(c.equipo.poste)}") { alVerPoste(c.equipo.poste) }
            }
        }
        val vistas = if (todas) parientes else parientes.take(A_LA_VISTA)
        caja.tarjeta {
            vistas.groupBy { it.lazo }.forEach { (lazo, grupo) ->
                val cual = when (lazo) { Lazo.SECCION -> a.seccion; Lazo.CIRCUITO -> a.circuito; else -> "" }
                texto(lazo.titulo + if (cual.isEmpty()) "" else " ($cual)", R.style.TextAppearance_Tecni_TitleSmall)
                grupo.forEach { (caso, _) -> renglon(caso, lazo == Lazo.VINCULADA) }
            }
            if (parientes.size > A_LA_VISTA) boton(if (todas) "Ver menos" else "Ver las ${parientes.size}") { todas = !todas; pintar() }
        }
    }

    private fun LinearLayout.renglon(caso: CasoDeRed, unida: Boolean) {
        val x = casos[caso.caseId] ?: return
        val v = PiezaCasoBinding.inflate(LayoutInflater.from(context), this, true)
        v.tvTitulo.text = Lugar.titulo(x, nombres)
        v.tvDetalle.text = listOf(caso.numero, haceCuanto(caso.inicio), x.estado).joinToString(" · ")
        v.abrir.setOnClickListener { alAbrir(caso.caseId) }
        v.btnUnir.isVisible = puede()
        v.btnUnir.text = if (unida) "Separar" else "Unir"
        v.btnUnir.setOnClickListener {
            it.isEnabled = false
            if (unida) vm.unir(Fallas.alSoltar(caso, red), "Averías separadas") else vm.unir(Fallas.alVincular(yo, caso, red), "Averías unidas")
        }
    }

    private companion object { const val A_LA_VISTA = 4 }
}

/** Mismos textos que en la web. */
fun haceCuanto(ms: Long, ahora: Long = System.currentTimeMillis()): String = ((ahora - ms) / 60_000).coerceAtLeast(0).let { m ->
    when { m < 1 -> "ahora"; m < 60 -> "hace $m min"; m < 1440 -> "hace ${m / 60} h"; else -> "hace ${m / 1440} d" }
}
