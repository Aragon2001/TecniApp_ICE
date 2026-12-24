package com.Arasoftsolutions.tecniapp_ice

import com.Arasoftsolutions.tecniapp_ice.session.Rol
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.RegistroEtm
import com.Arasoftsolutions.tecniapp_ice.ui.vehiculo.VehiculoPlacaUtils
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReglasDeUsoTest {

    @Test
    fun laPlacaSeReconoceConCualquierFormato() {
        assertTrue(VehiculoPlacaUtils.mismaPlaca("829-227", "829227"))
        assertTrue(VehiculoPlacaUtils.mismaPlaca("ICE 829-227", "829227 "))
        assertFalse(VehiculoPlacaUtils.mismaPlaca("829-227", "829-228"))
        assertFalse(VehiculoPlacaUtils.mismaPlaca(null, null))
        assertFalse(VehiculoPlacaUtils.mismaPlaca("829-227", ""))
    }

    @Test
    fun losRolesSeInterpretanIgualEnTodaLaApp() {
        assertTrue(Rol.esJefatura("Supervisor"))
        assertTrue(Rol.esJefatura("administrador"))
        assertTrue(Rol.esJefatura("admin"))
        assertFalse(Rol.esAdministrador("supervisor"))
        assertFalse(Rol.esJefatura("tecnico"))
        assertFalse(Rol.esJefatura(null))
    }

    @Test
    fun elRegistroEtmSigueEnPausa() = assertFalse(RegistroEtm.activo)
}
