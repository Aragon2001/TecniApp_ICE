package com.Arasoftsolutions.tecniapp_ice.ui.jefatura

import com.Arasoftsolutions.tecniapp_ice.ui.common.TonoAviso
import com.Arasoftsolutions.tecniapp_ice.session.NombreRol
import com.Arasoftsolutions.tecniapp_ice.session.Permisos
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.R
import com.Arasoftsolutions.tecniapp_ice.databinding.SheetFormularioBinding
import com.Arasoftsolutions.tecniapp_ice.diagnostics.ErrorReporter
import com.Arasoftsolutions.tecniapp_ice.jornada.CalculoJornada
import com.Arasoftsolutions.tecniapp_ice.jornada.Horas
import com.Arasoftsolutions.tecniapp_ice.jornada.duracionTexto
import com.Arasoftsolutions.tecniapp_ice.ui.averias.AveriaDeepLink
import com.Arasoftsolutions.tecniapp_ice.ui.common.TipoBoton
import com.Arasoftsolutions.tecniapp_ice.ui.common.aviso
import com.Arasoftsolutions.tecniapp_ice.ui.common.boton
import com.Arasoftsolutions.tecniapp_ice.ui.common.fila
import com.Arasoftsolutions.tecniapp_ice.ui.common.pares
import com.Arasoftsolutions.tecniapp_ice.ui.common.tarjeta
import com.Arasoftsolutions.tecniapp_ice.ui.common.texto
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.HojaPlanilla
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.larga
import com.Arasoftsolutions.tecniapp_ice.ui.planillas.resumen
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** Ficha de una persona: datos, acceso, casos en curso y planillas del último mes. */
class PersonaSheet : HojaPlanilla(R.layout.sheet_formulario) {
    private val vm: PersonalViewModel by viewModels({ requireParentFragment() })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = SheetFormularioBinding.bind(view)
        b.btnCerrar.setOnClickListener { dismiss() }
        // Tras cerrarse la app la lista vuelve vacía: se abre de nuevo desde ella.
        val p = vm.persona(requireArguments().getString(UID).orEmpty()) ?: return dismiss()
        val e = vm.estado.value
        val puede = e.administra(p)
        b.tvTitulo.text = p.nombre
        b.btnGuardar.isVisible = puede || p.uid == e.yo?.uid
        b.btnGuardar.setText(R.string.personal_editar)
        b.btnGuardar.setOnClickListener {
            EditarPersonaSheet.de(p.uid).show(parentFragmentManager, "editar")
            dismiss()
        }
        val c = b.contenido
        if (p.sinCuenta) {
            b.btnGuardar.text = "Cambiar agencia o vehículo"
            c.aviso("Todavía no ha hecho su cuenta.", "Cuando se registre con esta cédula y su correo institucional, quedará en esta agencia y vehículo sin más trámite.", TonoAviso.INFO)
            c.pares(listOf("Cédula" to p["cedula"], "Agencia" to p["agencia"], "Vehículo" to p["placaVehiculo"].ifEmpty { "Sin asignar" }, "Subregión" to p.subregion))
            if (puede) c.boton("Quitar asignación", tipo = TipoBoton.PELIGRO) { boton ->
                MaterialAlertDialogBuilder(requireContext()).setTitle("Quitar asignación").setMessage("${p.nombre} dejará de aparecer en su cuadrilla.")
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton("Quitar") { _, _ -> ejecutar(boton, "Asignación quitada", cerrar = true) { vm.quitarAsignacion(p["cedula"]) } }.show()
            }
            return
        }
        if (!p.activo) c.aviso("Acceso suspendido.", "No puede entrar a TecniApp.")
        c.pares(listOf(
            "Rol" to p.rol.texto, "Vehículo" to p["placaVehiculo"].ifEmpty { "Sin asignar" }, "Agencia" to p["agencia"], "Subregión" to p.subregion, "Cédula" to p["cedula"],
            "Planilla" to (p.contrato?.let { "Planilla ${it.codigo}" } ?: "Sin indicar"), "Puesto" to p["puesto"], "Trabajo" to p["tipo_trabajo"].let { if (it.isEmpty()) "" else Ficha.etiqueta(Ficha.LABORES, it) },
            "Departamento" to if (p.rol == NombreRol.TECNICO) Ficha.etiqueta(Permisos.DEPARTAMENTOS, p["departamento"].ifEmpty { "mantenimiento" }) else "",
            "Permisos" to if (p.rol == NombreRol.TECNICO) p.permisos.let { x -> listOf(when (x.averias) { Permisos.ATENDER -> "Atiende averías"; Permisos.VER -> "Consulta averías"; else -> "Sin averías" }, "Guardias".takeIf { x.guardias }, "Luminarias".takeIf { x.luminarias }, "Medidores".takeIf { x.medidores }).filterNotNull().joinToString(", ") } else "",
            "Equipo" to p["equipo"].let { if (it.isEmpty()) "" else Ficha.etiqueta(Ficha.EQUIPOS, it) }, "Disponibilidad" to Ficha.etiqueta(Ficha.DISPONIBILIDAD, p["disponibilidad"]),
            "A cargo de" to e.personas.firstOrNull { it.uid == p["supervisor_uid"] }?.nombre, "Teléfono" to p["telefono"], "Correo" to p["email"]
        ))
        val telefono = p["telefono"].filter(Char::isDigit)
        if (telefono.length >= 8) c.boton("Llamar", R.drawable.ic_phone) { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$telefono"))) }

        c.tarjeta("Últimos 30 días") {
            val espera = texto("Cargando…", tenue = true)
            lanzar {
                val desde = System.currentTimeMillis() - 30 * 86_400_000L
                val (enCurso, resueltas) = vm.casos(p, desde)
                val horas = try { vm.planillas(p) } catch (x: CancellationException) { throw x } catch (x: Exception) { ErrorReporter.registrar("ficha", x); null }
                removeView(espera)
                val ahora = System.currentTimeMillis()
                val dias = horas?.let { (l, reglas) -> l.map { q -> q to CalculoJornada.clasificar(q.tramos.map { it.intervalo(ahora, q.contrato) }, reglas) } }.orEmpty()
                pares(listOf(
                    "Averías resueltas" to "$resueltas", "En curso" to "${enCurso.size}",
                    "Horas ordinarias" to horas?.let { duracionTexto(dias.sumOf { it.second.ordinarias }) }, "Horas extras" to horas?.let { duracionTexto(dias.sumOf { it.second.fueraDeJornada }) }
                ))
                enCurso.forEach { a ->
                    fila(a.localizacion?.ifBlank { null } ?: a.caseId, "${a.estado} · ${a.numeroIce ?: a.caseId}") {
                        AveriaDeepLink.pendingCaseId = a.caseId
                        (activity as? ActivityMain)?.abrirSeccion(R.id.nav_averias)
                        dismiss()
                    }
                }
                if (horas == null) texto("No se pudieron cargar sus planillas. Revisa la conexión.", tenue = true)
                dias.sortedByDescending { it.first.dia }.forEach { (q, h: Horas) -> texto("${q.dia.larga()}: ${h.resumen().ifEmpty { "sin horas" }}") }
            }
        }
        if (!puede) return
        c.tarjeta("Acceso") {
            boton("Restablecer contraseña") { ejecutar(it, "Enlace enviado a ${p["email"]}") { FirebaseAuth.getInstance().sendPasswordResetEmail(p["email"]).await() } }
            boton("Reenviar invitación", R.drawable.ic_email_send) { ejecutar(it, "Invitación enviada") { vm.cambiar("invitar", p.uid) } }
            if (!p.activo) boton("Reactivar acceso") { ejecutar(it, "Acceso reactivado", cerrar = true) { vm.cambiar("reactivar", p.uid) } }
            else boton("Suspender acceso", tipo = TipoBoton.PELIGRO) { boton ->
                MaterialAlertDialogBuilder(requireContext()).setTitle("Suspender acceso")
                    .setMessage("${p.nombre} saldrá de la app y no podrá volver a entrar hasta que reactives su acceso. Sus registros se conservan.")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Suspender") { _, _ -> ejecutar(boton, "Acceso suspendido", cerrar = true) { vm.cambiar("suspender", p.uid) } }.show()
            }
        }
    }

    private fun ejecutar(boton: MaterialButton, listo: String, cerrar: Boolean = false, accion: suspend () -> Unit) {
        boton.isEnabled = false
        lanzar {
            val mensaje = try { accion(); listo } catch (e: CancellationException) { throw e } catch (e: Exception) {
                ErrorReporter.registrar("personal", e)
                (e as? IllegalStateException)?.message ?: "No se pudo completar. Revisa la conexión."
            }
            boton.isEnabled = true
            if (cerrar && mensaje == listo) dismissAllowingStateLoss() else avisar(mensaje)
        }
    }

    companion object {
        private const val UID = "uid"
        fun de(uid: String) = PersonaSheet().apply { arguments = bundleOf(UID to uid) }
    }
}
