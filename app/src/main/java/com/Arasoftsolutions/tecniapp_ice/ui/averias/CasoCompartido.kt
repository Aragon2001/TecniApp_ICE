package com.Arasoftsolutions.tecniapp_ice.ui.averias

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.Arasoftsolutions.tecniapp_ice.ActivityMain
import com.Arasoftsolutions.tecniapp_ice.SplashActivity
import com.google.firebase.auth.FirebaseAuth

data class DatosCompartidos(
    val numero: String = "", val medidor: String = "", val nise: String = "", val localizacion: String = "", val lat: Double? = null, val lng: Double? = null, val texto: String = ""
) : java.io.Serializable

/**
 * El texto de un caso que la persona comparte desde Aranda, el correo o un mensaje. Se registra de una vez, sin esperar
 * a que el ICE lo publique. Las mismas reglas están en la web (`logica/casoCompartido.ts`).
 */
object CasoCompartido {
    private const val MAXIMO = 4_000
    @Volatile private var pendiente: DatosCompartidos? = null

    private val NUMERO = Regex("\\bIM[-\\s]?\\d+-\\d{1,2}-\\d{5,7}\\b", RegexOption.IGNORE_CASE)
    private val NISE = Regex("\\bNISE\\D{0,12}(\\d{5,12})\\b", RegexOption.IGNORE_CASE)
    private val MEDIDOR = Regex("\\bmedidor\\D{0,16}(\\d{4,12})\\b", RegexOption.IGNORE_CASE)
    private val LOCALIZACION = Regex("\\b(?:localizaci[oó]n|ubicaci[oó]n|loc\\.?)[^\\d\\n]{0,16}(\\d[\\d\\s.-]{7,18}\\d)", RegexOption.IGNORE_CASE)
    private val PUNTO = Regex("\\b((?:8|9|10|11)\\.\\d{3,})\\s*[,; ]\\s*(-8[2-7]\\.\\d{3,})")

    fun leer(texto: String): DatosCompartidos {
        val t = texto.take(MAXIMO).trim()
        fun de(r: Regex) = r.find(t)?.groupValues?.get(1).orEmpty()
        val punto = PUNTO.find(t)?.groupValues
        return DatosCompartidos(
            numero = NUMERO.find(t)?.value?.uppercase()?.replace(Regex("\\s"), "-").orEmpty(), medidor = de(MEDIDOR), nise = de(NISE),
            localizacion = de(LOCALIZACION).filter(Char::isDigit).takeIf { it.length in setOf(9, 10, 12) }.orEmpty(),
            lat = punto?.get(1)?.toDoubleOrNull(), lng = punto?.get(2)?.toDoubleOrNull(),
            texto = t.replace(Regex("\\s*\\n\\s*"), ". ").replace(Regex("[ \\t]+"), " ").take(500)
        )
    }

    fun guardar(texto: String) = guardar(leer(texto))
    /** También los deja aquí un punto elegido en el mapa. */
    fun guardar(d: DatosCompartidos) { pendiente = d }
    fun hay() = pendiente != null
    fun tomar(): DatosCompartidos? = pendiente.also { pendiente = null }
}

/** Recibe lo compartido y abre la lista de averías; no tiene pantalla propia. */
class RecibirCasoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val texto = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()).joinToString("\n")
        if (intent.action == Intent.ACTION_SEND && texto.isNotBlank()) {
            CasoCompartido.guardar(texto)
            val conSesion = FirebaseAuth.getInstance().currentUser != null
            startActivity(
                Intent(this, if (conSesion) ActivityMain::class.java else SplashActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
        finish()
    }
}
