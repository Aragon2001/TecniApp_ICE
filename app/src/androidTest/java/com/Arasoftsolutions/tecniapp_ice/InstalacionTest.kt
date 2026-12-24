package com.Arasoftsolutions.tecniapp_ice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.Arasoftsolutions.tecniapp_ice.update.Actualizador
import com.Arasoftsolutions.tecniapp_ice.update.UpdateInfo
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Se actualiza a sí misma con el APK dejado en files/updates/tecniapp-ice-9.9.9.apk. El sistema cierra
 * el proceso al instalar, así que la prueba termina cortada: el resultado se ve en la versión instalada.
 */
@RunWith(AndroidJUnit4::class)
class InstalacionTest {
    @Test
    fun seActualizaSinPreguntar() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        assumeTrue(File(app.getExternalFilesDir("updates"), "tecniapp-ice-9.9.9.apk").exists())
        Actualizador.instalar(app, UpdateInfo(99999, "9.9.9", "http://ejemplo/no", null, ""))
        repeat(30) {
            android.util.Log.i("InstalacionTest", "${Actualizador.paso.value}")
            Thread.sleep(1_000)
        }
    }
}
