package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.ui.localizacion.Coordenada
import com.Arasoftsolutions.tecniapp_ice.ui.averias.CasoDeRed
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Estado
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Protecciones
import com.Arasoftsolutions.tecniapp_ice.ui.averias.Reconectador
import com.Arasoftsolutions.tecniapp_ice.ui.mapa.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Los mismos datos que `redMapa.test.ts` en la web. */
class RedMapaTest {
    private val lineas = "A;RST;336 ACSR;1/0 ACSR;707-1;102;~A;R;6 cobre trenzado;2 ACSR;707-1;102;\n0,1021000,-8369300,100,-50|1,1021000,-8369300,0,-30\nF,1021000,-8369300,R,R,707-1,102,RIO JIMENEZ|C,1021100,-8369350,RST,,707-1,102,SN 0210 NC|R,1021200,-8369350,RST,,707-1,102,GUAPILES,Recerrador"
    private val detalle = "T;S;2 ACSR;707-1;102;\n0,1021577,-8369298,55,7\nP,1021577,-8369298,483081700100,C,10,S,1,2,S,,,707-1,102,,1|T,1021577,-8369297,483081700100,R,25,73627,A,,707-1,102|L,1021577,-8369297,483081700100,L91120|P,1021632,-8369291,483081700220,M,11"
    private val pueblos = mapOf("4830" to "Jiménez", "0163" to "Bananito", "0102" to "Guápiles")

    @Test
    fun cuadrosDeLoQueSeVe() {
        assertEquals(setOf("1021_8369", "1022_8369"), RedMapa.cuadrosEn(Limites(10.211, -83.699, 10.229, -83.691), Nivel.DETALLE).toSet())
        assertEquals(emptyList<String>(), RedMapa.cuadrosEn(Limites(8.0, -86.0, 11.0, -82.5), Nivel.DETALLE))
        assertEquals(30, RedMapa.cuadrosEn(Limites(9.0, -84.0, 11.0, -82.5), Nivel.LINEAS).size)
    }

    @Test
    fun unaLineaQueCruzaDosCuadrosSeDibujaUnaVez() {
        val r = RedMapa.primaria(listOf(lineas, lineas))
        assertEquals(2, r.lineas.size)
        assertEquals(listOf(Coordenada(10.21, -83.693), Coordenada(10.211, -83.6935)), r.lineas[0].puntos)
        assertEquals("RST · 336 ACSR", r.lineas[0]["e"])
        assertEquals("707-1 / 102", r.lineas[0]["g"])
        assertEquals(listOf("fusible-abierto", "cuchilla", "recerrador"), r.equipos.take(3).map { it["icono"] })
    }

    @Test
    fun elNumeroDelPosteCreceConElAcercamiento() {
        val r = RedMapa.detalle(listOf(detalle))
        assertEquals(listOf("001", "817-001", "4830-817-001-00"), listOf("corto", "medio", "largo").map { r.postes[0][it] })
        assertEquals("002-20", r.postes[1]["corto"])
        assertEquals("25 kVA\nN.° 73627", r.trafos[0]["largo"])
    }

    @Test
    fun cadaCosaDiceLoSuyo() {
        val d = RedMapa.detalle(listOf(detalle))
        val p = RedMapa.primaria(listOf(lineas))
        val poste = RedMapa.fichaDe(d.postes[0].datos)
        assertEquals("Poste 4830-817-001-00", poste.titulo)
        assertEquals(listOf("Estructura" to "Concreto, 10 m", "Uso" to "Secundario", "Circuito" to "707-1", "Sector de la red" to "102", "Anclas y retenidas" to "1 ancla, 2 retenidas", "Puesta a tierra" to "Sí", "Montaje secundario" to "1"), poste.renglones)
        assertEquals(listOf("Número" to "73627", "Localización" to "4830-817-001-00", "Fase" to "R"), RedMapa.fichaDe(d.trafos[0].datos).renglones.take(3))
        assertEquals(listOf("Nombre" to "RIO JIMENEZ", "Estado" to "Abierto", "Fases" to "R", "Circuito" to "707-1", "Sector de la red" to "102"), RedMapa.fichaDe(p.equipos[0].datos).renglones)
        assertEquals("19,9/34,5 kV", RedMapa.fichaDe(p.lineas[0].datos).renglones.toMap()["Voltaje"])
        assertEquals("Red secundaria tríplex", RedMapa.fichaDe(d.secundaria[0].datos).titulo)
        assertEquals(listOf("R", "R y T", "R, S y T (trifásica)", "R", "R y T", "R, S y T (trifásica)", ""), listOf("R", "RT", "RST", "A", "CA", "ABC", "").map(RedMapa::verFases))
        val cambiadas = RedMapa.conCambios(d.lamparas, mapOf("4830817001" to com.Arasoftsolutions.tecniapp_ice.ui.localizacion.CambioDeLampara(listOf("A100"), "55")))
        assertEquals(listOf("A100", "55", "100 W"), listOf("w", "n", "e").map { cambiadas[0][it] })
        assertEquals(listOf("Transformador de 25 kVA, n.° 73627, fase R", "LED de 91 a 120 W"), RedMapa.enElPoste(d.postes[0], d.trafos + d.lamparas))
        assertEquals(emptyList<String>(), RedMapa.enElPoste(d.postes[1], d.trafos))
    }

    @Test
    fun unTransformadorSeHallaPorSuNumero() {
        assertEquals(Coordenada(10.21577, -83.69297), RedMapa.transformadorEn("3627,1,2|73627,1021577,-8369297", "73627"))
        assertNull(RedMapa.transformadorEn("73627,1,2", "3627"))
    }

    @Test
    fun laLocalizacionSeEscribeDeCualquierForma() {
        fun loc(t: String) = (RedMapa.entender(t, pueblos.keys) as Busqueda.Localizacion).run { "$pueblo-$calle-$poste-$resto" }
        assertEquals("4830-817-001-", loc("4830-817-1"))
        assertEquals("4830-817--", loc("4830 817"))
        assertEquals("4830-817-001-00", loc("483081700100"))
        assertEquals("0163-799-001-", loc("163799001"))
        assertEquals("0163-799-001-00", loc("16379900100"))
        // Con un cero de más al inicio, como se dicta por radio.
        assertEquals("4830-817--", loc("0483-081-700"))
        assertEquals(Busqueda.Numero("453822"), RedMapa.entender("453822", pueblos.keys))
        assertEquals(Busqueda.Texto("Jiménez"), RedMapa.entender("Jiménez", pueblos.keys))
        assertNull(RedMapa.entender(" ", pueblos.keys))
    }

    @Test
    fun sugiereDeLoMasProbableALoMenos() {
        val d = DondeBuscar(pueblos, listOf(CalleDe(4830, 817, "Barrio San Luis"), CalleDe(4830, 820, "La Lucha")), listOf(AveriaDe("a", "453822-03", "4830-817-001-00", "453822-03 483081700100 Rosa")), "4830")
        fun titulos(t: String) = BuscarMapa.sugerir(t, d).map { it.titulo }
        assertEquals(listOf("Poste 4830-817-001", "Avería 453822-03", "Calle 4830-817", "Jiménez"), titulos("4830-817-1"))
        assertEquals(listOf("Calle 4830-817", "Calle 4830-820", "Calle 4830-008", "Jiménez"), titulos("4830-8"))
        assertEquals(listOf(QueSugiere.AVERIA, QueSugiere.TRANSFORMADOR, QueSugiere.MEDIDOR, QueSugiere.NISE), BuscarMapa.sugerir("453822", d).map { it.que })
        assertEquals(Sugerencia(QueSugiere.CALLE, "4830817", "Calle 4830-817", "Barrio San Luis, Jiménez"), BuscarMapa.sugerir("817", d)[0])
        assertEquals(listOf(QueSugiere.CALLE, QueSugiere.CLIENTE), BuscarMapa.sugerir("san luis", d).map { it.que })
        assertEquals("4830", BuscarMapa.sugerir("jimenez", d)[0].valor)
    }

    @Test
    fun laLocalizacionDeUnMedidorSeEncuentra() {
        fun titulos(t: String, m: List<String>?) = BuscarMapa.sugerir(t, DondeBuscar(pueblos, medidores = m)).map { it.titulo }
        val m = listOf("483081700150", "483081700132", "483081700232")
        assertEquals(listOf("Medidor 4830-817-001-32", "Poste 4830-817-001-00", "Medidor 4830-817-001-50", "Calle 4830-817", "Jiménez"), titulos("4830-817-1-32", m))
        assertEquals("Medidor 4830-817-001-50", titulos("483081700150", m)[0])
        // Sin conexión se ofrece igual; si se sabe que no existe, no.
        assertEquals("Medidor 4830-817-001-44", titulos("4830-817-1-44", null)[0])
        assertEquals("Poste 4830-817-001-00", titulos("4830-817-1-44", m)[0])
        assertEquals(listOf("Poste 4830-817-001", "Medidor 4830-817-001-32", "Medidor 4830-817-001-50"), titulos("4830-817-1", m).take(3))
        assertEquals(listOf("4830", "", ""), listOf("4830-817-1", "4830-8", "453822").map { BuscarMapa.puebloEscrito(it, pueblos.keys) })
    }

    @Test
    fun losMedidoresDelMismoPuntoSeReparten() {
        val l = listOf("a" to (1.0 to 2.0), "b" to (1.0 to 2.0), "c" to (3.0 to 4.0), "d" to (1.0 to 2.0))
        assertEquals(listOf("1", "2", "", "3"), RedMapa.repartirMedidores(l) { it.second }.map { it.second })
        assertEquals(List(9) { "${it + 1}" }.take(8) + "", RedMapa.repartirMedidores(List(9) { 0.0 to 0.0 }) { it }.map { it.second })
    }

    @Test
    fun losReconectadoresSeBuscanPorNombreCircuitoOPalabra() {
        val l = listOf(Reconectador("707-1", "PLAZA CENTRAL", "Recloser Plaza Central", 10.2, -83.6), Reconectador("709-1", "LA LOMA", "Recloser La Loma", 10.0, -83.0))
        fun buscar(t: String) = BuscarMapa.sugerir(t, DondeBuscar(reconectadores = l)).filter { it.que == QueSugiere.EQUIPO }.map { it.titulo }
        assertEquals(listOf("Recloser Plaza Central"), buscar("plaza"))
        assertEquals(listOf("Recloser La Loma"), buscar("reconectador loma"))
        assertEquals(listOf("Recloser La Loma", "Recloser Plaza Central"), buscar("recloser"))
        assertEquals(emptyList<String>(), buscar("nada"))
    }

    @Test
    fun laLineaDiceQueEquipoLaProtege() {
        val p = Protecciones.leer("707-1", "SUBESTACION,S,1000000,-8300000,,|CENTRO,R,1000100,-8300100,,0\nS1,1")
        val r = listOf("Fases" to "A", "Circuito" to "707-1", "Sector de la red" to "S1", "Conductor" to "1/0")
        val con = Protecciones.conProteccion(r, p.recloser("S1"))
        assertEquals(listOf("Fases", "Circuito", "Sector de la red", "Lo protege", "Conductor"), con.map { it.first })
        assertEquals("Recloser Centro", con[3].second)
        assertEquals(r, Protecciones.conProteccion(r, null))
        assertEquals(listOf("CENTRO"), Protecciones.reconectadores(mapOf("707-1" to p)).map { it.nombre })
    }

    @Test
    fun variasDelMismoEquipoEnPocoTiempoApuntanAlEquipoYLasDelMismoSectorAlSector() {
        val p = Protecciones.leer("707-1", "SUBESTACION,S,1000000,-8300000,,|CENTRO,R,1000100,-8300100,0999-001-001-00,0\nS1,1|S2,1")
        fun caso(seccion: String, min: Long) = CasoDeRed("$seccion$min", "", Estado.PENDIENTE, min * 60_000, seccion = seccion, circuito = "707-1")
        val equipo = p.pista(caso("S1", 0), listOf(caso("S2", 5), caso("S2", 12)))!!
        assertEquals("equipo", equipo.tipo)
        assertEquals("Recloser Centro", equipo.titulo)
        assertEquals("3 averías de 2 sectores en 12 minutos: posiblemente abrió este equipo. Revísalo primero.", equipo.texto)
        assertEquals("0999-001-001-00", equipo.equipo?.poste)
        val sector = p.pista(caso("S1", 0), listOf(caso("S1", 30)))!!
        assertEquals("sector", sector.tipo)
        assertEquals("Esta avería y otra son del mismo sector: posiblemente la falla está en ese sector. Lo protege Recloser Centro.", sector.texto)
        assertEquals("Esta avería y otra dependen del mismo equipo. Revísalo primero.", p.pista(caso("S1", 0), listOf(caso("S2", Protecciones.EQUIPO_MS / 60_000 + 1)))?.texto)
        assertNull(p.pista(caso("S9", 0), listOf(caso("S8", 1))))
        // Una vieja del mismo equipo no oculta las que acaban de entrar.
        assertEquals("3 averías de 2 sectores en 12 minutos: posiblemente abrió este equipo. Revísalo primero.", p.pista(caso("S1", 200), listOf(caso("S2", 0), caso("S2", 205), caso("S2", 212)))?.texto)
    }
}
