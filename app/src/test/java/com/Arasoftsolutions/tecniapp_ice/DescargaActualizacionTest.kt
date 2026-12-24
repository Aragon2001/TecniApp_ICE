package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.update.Descarga
import com.Arasoftsolutions.tecniapp_ice.update.UpdateDownloader
import com.Arasoftsolutions.tecniapp_ice.update.UpdateInfo
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class DescargaActualizacionTest {
    @get:Rule val carpeta = TemporaryFolder()
    private val apk = ByteArray(700_000) { (it * 31).toByte() }
    private val rangos = mutableListOf<String?>()
    private val cliente = OkHttpClient.Builder().addInterceptor { cadena ->
        val rango = cadena.request().header("Range")
        rangos += rango
        val desde = rango?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
        Response.Builder().request(cadena.request()).protocol(Protocol.HTTP_1_1)
            .code(if (rango == null) 200 else 206).message("")
            .body(apk.copyOfRange(desde, apk.size).toResponseBody()).build()
    }.build()

    private fun info(suma: String = sha(apk)) =
        UpdateInfo(2, "2.0.0", "http://ejemplo/a.apk", suma, "")

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun bajar(i: UpdateInfo, avance: (Long, Long) -> Unit = { _, _ -> }) =
        runBlocking { UpdateDownloader.descargar(carpeta.root, i, cliente, {}, avance) }

    @Test fun `informa el avance y no descarga dos veces`() {
        val pasos = mutableListOf<Pair<Long, Long>>()
        val r = bajar(info()) { a, b -> pasos += a to b } as Descarga.Lista
        assertArrayEquals(apk, r.apk.readBytes())
        assertEquals(0L to apk.size.toLong(), pasos.first())
        assertEquals(apk.size.toLong() to apk.size.toLong(), pasos.last())
        bajar(info())
        assertEquals(1, rangos.size)
    }

    @Test fun `una descarga cortada sigue donde quedo`() {
        File(carpeta.root, "tecniapp-ice-2.0.0.apk.part").writeBytes(apk.copyOf(300_000))
        val anterior = File(carpeta.root, "tecniapp-ice-1.0.0.apk").apply { writeText("vieja") }
        val pasos = mutableListOf<Pair<Long, Long>>()
        val r = bajar(info()) { a, b -> pasos += a to b } as Descarga.Lista
        assertEquals(listOf<String?>("bytes=300000-"), rangos)
        assertEquals(300_000L to apk.size.toLong(), pasos.first())
        assertArrayEquals(apk, r.apk.readBytes())
        assertFalse(anterior.exists())
    }

    @Test fun `un archivo que no es el publicado se descarta`() {
        val r = bajar(info(sha(byteArrayOf(1))))
        assertEquals(Descarga.Fallo(R.string.update_falla_archivo), r)
        assertTrue(carpeta.root.listFiles().isNullOrEmpty())
    }
}
