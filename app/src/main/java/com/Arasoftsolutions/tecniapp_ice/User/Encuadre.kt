package com.Arasoftsolutions.tecniapp_ice.User

/**
 * Cómo queda una foto dentro del círculo del perfil. La posición se mide en lados del círculo, así
 * vale igual para la pantalla y para la imagen que se guarda. Nunca deja un borde vacío.
 * Las mismas reglas están en la web (`src/logica/encuadre.ts`).
 */
class Encuadre(private val ancho: Int, private val alto: Int) {
    var zoom = 1f; private set
    var x = 0f; private set
    var y = 0f; private set
    /** Cuartos de vuelta hacia la derecha. */
    var giro = 0; private set

    /** Escala de la foto para un círculo de [lado] píxeles. */
    fun escala(lado: Float) = lado / minOf(ancho, alto) * zoom

    fun mover(dx: Float, dy: Float) = poner(zoom, x + dx, y + dy)

    /** Acerca o aleja sin mover el punto ([px], [py]), medido desde el centro. */
    fun acercar(nuevo: Float, px: Float = 0f, py: Float = 0f) {
        val z = nuevo.coerceIn(1f, ZOOM_MAXIMO)
        val f = z / zoom
        poner(z, px - (px - x) * f, py - (py - y) * f)
    }

    fun girar() {
        giro = (giro + 1) % 4
        poner(zoom, -y, x)
    }

    fun restaurar(zoom: Float, x: Float, y: Float, giro: Int) {
        this.giro = giro
        poner(zoom.coerceIn(1f, ZOOM_MAXIMO), x, y)
    }

    private fun poner(z: Float, nx: Float, ny: Float) {
        val menor = minOf(ancho, alto).toFloat()
        val (w, h) = if (giro % 2 == 0) ancho to alto else alto to ancho
        val limiteX = (w / menor * z - 1) / 2
        val limiteY = (h / menor * z - 1) / 2
        zoom = z
        x = nx.coerceIn(-limiteX, limiteX)
        y = ny.coerceIn(-limiteY, limiteY)
    }

    companion object {
        const val ZOOM_MAXIMO = 5f
    }
}
