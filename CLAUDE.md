# CLAUDE.md — TecniApp (Android)

**TecniApp** — desarrollado por **Arasoft Solutions** para el **Instituto Costarricense de Electricidad (ICE)**.

> Documento "segundo cerebro" para este repositorio. Objetivo: que cualquier persona (o Claude) pueda entender el 100% del proyecto — qué hace cada capa, cada módulo y cada archivo relevante — sin tener que leer el código fuente completo. Para hallazgos de calidad, bugs y mejoras ver `AUDITORIA.md`. Para navegación rápida ver `INDEX.md`.

**Cambios 1.4.16 (publicada el 2026-12-31):**
- **Jornada:** de lunes a jueves 10 horas y el viernes 8, de 07:00 a 15:00 (`salidaViernes`, en Reglas de jornada). La salida de un día sale siempre de `salidaDe`, nunca de `salida`. `porRegistrar` dice lo que falta: con algo pendiente la planilla no se envía. «Completar jornada» pone una misma labor en cada rato vacío (`TramoSheet.completar` ↔ `ratos` en `EditarLabor.tsx`).
- **Orden SAP de todo trabajo:** `OrdenesSap.enTramos` ↔ `conOrdenes`/`useConOrdenes` en `datos/ordenes.ts`. Avería, por su consecutivo; lámpara, por el circuito del poste; programación, por su cuenta o su nombre; labor, por su trabajo. Se calcula al mostrar y no se guarda; solo se guarda la que pone una persona, y eso no desconecta el trabajo de su caso. Si falta se dice (`sinOrden`), pero no impide enviar.
- **Día de una lámpara:** se elige (`dia`); una hora que no ha llegado se rechaza en vez de pasarla al día anterior. Al cambiar de día sale de la planilla anterior (`armarDia` ↔ `quitarDelDia`). Prueba: `pruebas/jornada.mjs`.

**Cambios 1.4.15 (publicada el 2026-12-30):**
- **Letra de las hojas del ICE:** `tecni_corsiva.ttf` (app `res/font`, web `recursos`) en lugar de Monotype Corsiva; mide lo mismo. Es TeX Gyre Chorus modificada; licencia en `licencias/`.
- **Boleta de materiales:** lleva los nombres de quienes elaboraron y aprobaron el formato, como la oficial.

**Cambios 1.4.14 (publicada el 2026-12-30):**
- **Medidores en el mapa:** buscan pueblos `MARGEN_DE_MEDIDORES` fuera de lo que se ve (no desaparecen entre dos postes) y los que comparten punto se reparten alrededor (`repartirMedidores` ↔ `RedMapa.repartirMedidores`, propiedad `p`). Sus capas van encima de los nombres de postes y calles. El tríplex (`t = T`) tiene su propia capa `triplex`, punteada y del color de los medidores. Las capas salen de `herramientas/capas.mjs`.
- **Lo protege:** la ficha de una línea o un poste dice qué equipo la protege (`conProteccion` ↔ `Protecciones.conProteccion`).
- **Buscar reconectadores** por nombre, circuito o con la palabra «reconectador», «recerrador» o «recloser» (`reconectadores`; tipo de sugerencia `equipo`).
- **Reportar lámpara:** en una lámpara del mapa, en lugar de «Programar». La cuenta SAP es la orden de alumbrado correctivo del circuito del poste (`cuentaDeAlumbrado` ↔ `CatalogoLabores.cuentaDeAlumbrado`); se muestra en la tarjeta del poste, no se guarda.
- **Misma falla, qué revisar:** sectores distintos bajo el mismo equipo en menos de `EQUIPO_MS` → el equipo; mismo sector → el sector (`pistaDeFalla` ↔ `Protecciones.pista`).
- **Hojas del ICE:** guardia, horas extras y boleta de materiales salen iguales a los archivos oficiales. La plantilla es `res/raw/oficiales.json` ↔ `recursos/oficiales.json` (mismo archivo); qué va en cada celda, `formatos/Oficiales.kt` ↔ `logica/oficiales.ts` y `plantilla.ts`; quien las dibuja, `EscritorOficiales.kt` ↔ `libroOficial.ts` y `dibujarOficiales` en `pdf.ts`. El diseño de TecniApp se conserva (`Formatos.kt` ↔ `formato.ts`) y se elige antes de generar (`Diseno` ↔ `ui/Diseno.tsx`). Los dos usan los mismos datos (`datosDeHoras`, `datosDeGuardia`, `columnasDe`). La cuenta bancaria y la jornada semanal se llenan a mano. La boleta es solo papel: cuando SAP reciba el material, se quita sin tocar los registros.
- **Cuenta sin aprobar:** ve una pantalla de espera (`registro/EsperaActivity` ↔ `Entrada.tsx`) y no baja datos hasta que la sesión lleve su región. El registro consulta la cédula con la función `datosDeRegistro`.
- **Editar entre dos personas:** se sube solo lo que cambió y se une campo por campo (`ui/averias/BaseDeAveria.kt` ↔ `logica/union.ts`). Al agregar un campo a una avería, incluirlo ahí.
- **Inventario:** nunca se borra ni se escribe el total desde el teléfono; se suma o resta.
- **Fuente del ICE:** si deja de responder, se avisa a administración y se ve en Centro operativo (`fuenteIce` en `tecniapp-ice-planilla`).
- **Publicar la app** exige que pasen las pruebas y que la firma sea la de la versión anterior (`release.yml`).
- `AUDITORIA.md` y `log.md` ya no van al repositorio; quedan en esta computadora.

**Cambios 1.4.13 (publicada el 2026-12-29):**
- **Horas de un caso:** `ReglasDeCaso.horas` ↔ `horasDe`; el texto de cada rechazo sale de `HorasDeCaso.motivo` y el día de una hora que no es de hoy, de `nota` (↔ `horasDeCaso`). Al iniciar solo cuenta la salida. «Ahora» en la salida la pasa a hoy (`diaSalida`).
- **Avería ↔ orden SAP:** las une solo el consecutivo de Aranda (`casoSap`), en `ordenesAveria/{sub}/{consecutivo}`. La terminación en SAP es la agencia (`arandaCorto` con agencia: Guápiles 03, Guácimo 48…), no el 3 de `IM-…-3-…`. La orden se muestra en el caso, la hoja, los informes y las planillas (`OrdenesSap.kt` ↔ `datos/ordenes.ts`), sin escribirla en ellos. La lista sale de la hoja «Cuentas averías» y se actualiza en Reglas de jornada.
- **Excel de órdenes conectado (solo web):** `datos/excelOrdenes.ts` y `ui/VigilaOrdenes.tsx`. La jefatura escoge el archivo una vez en Reglas de jornada (Chrome o Edge); se revisa una vez al entrar y sube solo lo nuevo a las subregiones de su región. Prueba: `pruebas/excel.mjs`.
- **Firmas de la hoja de horas extras:** antes de generarla se elige quién revisa (supervisión) y quién aprueba (coordinación): `ui/Firmas.tsx` ↔ `FirmasDeHoja.kt`. Salen de `jefaturas`. En las horas propias nadie se elige a sí mismo.
- **Inicio por pueblos:** el técnico ve solo lo suyo y los pueblos de su zona en ese turno (`deSuZona`: `ReglasZona` ↔ `logica/zonas.ts`; `enInicio` en `HomeViewModel` ↔ `logica/filtros.ts`). Las de pueblos sin zona o sin localización las ve supervisión. Prueba: `pruebas/pueblos.mjs`.
- **Borrador de una avería:** solo sirve en el estado en que se escribió (`AveriaDraft.estado`).
- **Siempre 24 horas:** en la app, patrón `HH:mm` y nunca `DateFormat` del teléfono; en la web, `Entrada type="time"` usa un campo propio (`CajaHora`) y las fechas, `hourCycle: 'h23'`.

**Cambios 1.4.12 (publicada el 2026-12-28):**
- **Labor como cuestionario:** tipo, actividad, subactividad, lugar, circuito y orden (`pregunta` en `Piezas.kt` ↔ `Pregunta` en `EditarLabor.tsx`). Lo demás aparece al saber el trabajo; cambiar una respuesta borra las que dependían de ella.
- **Regiones:** comparar siempre con `mismaRegion`; el perfil puede decir «Región Huetar Atlántica» y el catálogo, `huetar`. Los datos de prueba usan el nombre completo.

**Cambios 1.4.11 (publicada el 2026-12-28):**
- **Orden SAP** se busca en su propio campo (`TramoSheet` ↔ `EditarLabor`); la ayuda sale de `ayudaDeOrden`. Al publicar otra lista en `tecniapp-ice-ordenes`, subir `pm_catalogos/version`: los equipos la bajan de nuevo.

**Cambios 1.4.10 (publicada el 2026-12-28):**
- **Room v36.** Labores con tipo, orden SAP, circuito, materiales y fotos; permisos de la persona; `unionJson` en averías. El esquema `app/schemas/…/36.json` se toma del resultado `esquema` de GitHub.
- **Seguridad por lugar:** la sesión lleva `{nivel, region, subr, agencia, placa, sin…}` y las reglas de las 12 bases (`firebase/rules/`) la comprueban. Casos en `firebase/pruebas/reglas.mjs`. **Para publicar: funciones, después las sesiones (`armarPersonal`), esperar una hora y al final las reglas**; al revés, la 1.4.9 recibe rechazos.
- **Rechazos:** toda subida que pueda chocar con una regla pasa por `session/Rechazos.kt`: renueva la sesión, repite una vez y avisa.
- **Personal:** la agencia, el vehículo y las cuentas nuevas los aprueba la jefatura (`solicitudes`). Departamento y permisos: `session/Permisos.kt` ↔ `logica/permisos.ts` ↔ `functions/equipo.js`.
- **Centro operativo** (solo administración): `ui/jefatura/CentroFragment` ↔ `supervision/Centro.tsx`; escribe con `administrarPersonal`, acción `configurar`. Quién supervisa cada lugar: `jefaturas` en `tecniapp-ice-datosgenerales` (`Jefaturas.kt` ↔ `jefaturas.ts`); sale en la hoja de avería.
- **Unión de averías:** transformador y sector se unen de un toque; lo demás pide motivo. `unionJson` guarda quién, cuándo y por qué (`Fallas.kt` ↔ `fallas.ts`).
- **Averías y vehículo por partes** (`grupoPartes` en la app, `Segmentos` en la web) y menú Más por grupos (`MasFragment` ↔ `Armazon.tsx`).
- **Días sin actividad:** `jornada/Ausencias.kt` ↔ `logica/ausencias.ts`.
- **Fusible instalado:** se descuenta solo (`materialesConFusibles`); no se escribe otra vez en materiales.
- **Actualización obligatoria** desde esta versión: no interrumpe un formulario abierto ni deja sin trabajar a quien no tiene señal.

**Cambios 1.4.9 (publicada el 2026-12-28):** detalle en `PLAN-1.5.md`; el pedido literal, en `PLAN-mensajes.md` (no va al repositorio).
- **Room v35.** La avería guarda causa, protección, daños, restablecido, reporte a la jefatura y a cuál está unida.
- **Trabajo de una avería:** catálogo en `res/raw/trabajo.json` ↔ `recursos/trabajo.json`; reglas en `ui/averias/Danos.kt` ↔ `logica/danos.ts`. La hoja al operador sale de `HojaDeAveria`/`DocumentoAveria` ↔ `hojaAveria.ts`/`pdf.ts` (`PdfGenerator` ya no existe).
- **Misma falla y recloser:** `Fallas.kt` ↔ `fallas.ts`, `Protecciones.kt` ↔ `protecciones.ts`. Los equipos de cada circuito están en `tecniapp-ice-averias/mapa/protecciones/{circuito}`; los genera `herramientas/red.py`.
- **Consulta directa al ICE** al refrescar, sin pasar por las funciones: `fuenteIce.ts` y su par en la app.
- **Mapa único:** `ui/mapa/MapaFragment` con MapLibre y OpenStreetMap ↔ `paginas/Mapa`. La red viene por cuadros en `mapa/{lineas,detalle,transformadores}`; los datos del mapa nunca van al repositorio.
- **Materiales:** descargo SAP y gasto en camión ajeno, `ui/inventario/ReglasDescargo.kt` ↔ `logica/descargo.ts` (nodos `gastos` y `descargos`).
- **Tablero:** rendimiento por técnico y cuadrilla y descuaje, `CalculoRendimiento.kt` ↔ `rendimiento.ts`; lee `tecniapp-ice-planilla/rendimiento/{REGION}/{AAAAMMDD}`.
- **Planilla 01 y 08:** la 01 paga al menos dos horas por salida; la 08, el tiempo efectivo y el traslado. Hojas oficiales en `formatos/` ↔ `formato.ts`.
- **Roles:** técnico, supervisión, coordinación (ve toda la región y no atiende) y administración. Personas y camiones mal asignados: `Asignaciones.kt` ↔ `asignaciones.ts`.
- **Guía:** recorrido de novedades y guía de funciones salen de `res/raw/guia.json` ↔ `recursos/guia.json` (mismo archivo; una prueba lo compara). En cada versión, cambiar `version` y `novedades`. `ui/guia/` ↔ `ui/Recorrido.tsx` y `paginas/Guia.tsx`.
- **Documentos oficiales:** `formatos/Membrete.kt` (y `Emisor`) ↔ `Membrete` en `pdf.ts` y `emisor.ts`: encabezado, pie, quién lo emitió y total de páginas en todos los PDF. En la app cada PDF se arma dos veces para saber el total.
- **Entrada:** `ui/bienvenida/ArranqueView` ↔ `Arranque` en `ui/Marca.tsx`. Los cables terminan en la punta de cada aislador; claro por defecto.
- **Portada del recorrido:** `portada` en `guia.json`; `PortadaView` ↔ `Portada` en `ui/Recorrido.tsx`. Crédito del mapa: ícono en el mapa y «Acerca de» (`about_overview.xml`).
- **Letra de la web:** la misma de la app (Barlow Medium y Bold; cifras Semi Condensed), en `src/index.css`.
- Pruebas web: `pruebas/documentos.mjs` dibuja todos los PDF con datos largos y falla si algo sale recortado o encimado; `pruebas/guia.mjs`, el recorrido. Las demás usan `pruebas/chrome.mjs`.

**Cambios 2026-12-26 (v1.4.8):**
- Averías por pueblo: ya no hay agencias favoritas. Lo que se ve y lo que avisa sale de los pueblos que atiende la agencia según la hora (zonas de atención); sin pueblos configurados, de la agencia que asigna el ICE. Reglas en `ui/averias/PueblosAverias.kt` ↔ web `logica/pueblos.ts`; las conserva también `functions/index.js`.
- Asignar: `AsignarSheet` ↔ `paginas/averias/Asignar.tsx`, con las cuadrillas de la agencia (`cuadrillas/{AGENCIA}/{uid}` en `tecniapp-ice-averias`, las llena `mantenimientoDiario`). Reglas en `CuadrillasAverias.kt` ↔ `logica/cuadrillas.ts`.
- Solicitud a otra cuadrilla: `invitarCuadrilla` envía de una vez y dice a cuántas personas llegó (`avisados`, lo escribe `notifyColaboracion`). La otra cuadrilla llena horas, kilometraje, materiales y compañeros; se puede cancelar (`CANCELADA`).
- `buscarCliente` busca servicios por nombre; sin teléfonos y con cada consulta anotada. Por ahora solo la usa la web.
- Medidor instalado (cambio con lectura): `registrarMedidorNuevo` actualiza `servidor/medidores` y `servidor/servicios`, y lo anota en `servidor/cambiosMedidor/{nise}` para volver a aplicarlo tras una carga del mapa.
- Técnicos agregados: `ViewGroup.persona` en `ui/common/Piezas.kt`.

**Cambios 2026-12-26 (v1.4.7):**
- Medidor ↔ mapa: la consulta acepta medidor o NISE y muestra NISE, localización, dirección y punto (`EnlaceMedidor` en `MedidorViewModel` ↔ web `useEnlace`). «Ver en el mapa» abre Localizaciones en ese medidor (`LocalizacionFragment.deMedidor` ↔ `state` de la ruta).
- `tecniapp-ice-averias/puntos/{pueblo}`: código y coordenada de cada medidor, sin datos del cliente. Lo leen `PostesRed.medidoresDe` ↔ `useMedidoresDe` (copia de 90 días) y se dibuja desde el acercamiento 18.
- Avería sin datos de la red: la ficha los pide por su NISE y completa localización y dirección arriba.
- Hora de restablecido (`cierreIceMillis`, del ICE): `AveriaUI.restablecido` ↔ `verRestablecido`, en el caso, la lista y el PDF.
- `CARGA_RED` en `functions/index.js`: actualizarla al cargar el mapa de otra región; así se vuelve a buscar lo que no se había hallado.

**Cambios 2026-12-25 (v1.4.6):**
- El ICE publica las averías nuevas cada 15 minutos (:00, :15, :30, :45); esa espera no depende de nosotros. En esos minutos `syncAveriasYNotificar` insiste cada 8 s, hasta unos 30 s.
- Antes de enviar un aviso no se espera a Planillas más de 3 s; los roles se copian después de avisar.
- Avisos: mismo texto en la app y en la web, y las dos muestran la hora de llegada. Con la web abierta suena `public/sonidos/aviso.mp3` (el `beep` de la app); cerrada, el sonido lo decide el teléfono. Ajustes tiene «Probar aviso».

- Todos los avisos de averías salen con prioridad alta, también las resueltas. Llevan ícono grande con su color (Samsung solo muestra el logo) y el texto completo en `EXTRA_BIG_TEXT` para el reloj.
- **Averías registradas por un técnico:** `ui/averias/NuevaAveria.kt` (reglas) y `NuevaAveriaSheet` ↔ web `src/logica/nuevaAveria.ts` y `paginas/averias/NuevaAveria.tsx`. Mismos campos, orden y textos: cambiar los dos a la vez.
  - La clave es un número provisional `TA-MMDD-XXXX` y nunca cambia. El oficial va en `numeroIce`; en pantalla se muestra siempre `numero`, no `caseId`.
  - Room v34: zonas, red y campos nuevos de luminarias. v33: `numeroIce`, `registradaPorUid`, `registradaPor`, `creadaEn` y `porCrear` (los datos del reporte solo viajan en la primera subida).
  - Funciones: `notifyAveriaManual` avisa al crearla (no a quien la registró ni si ya la tomó) y `enlazarNumeroIce` la une con la del ICE en `averias_numeros/{número}`. Con ese enlace, `syncAveriasYNotificar` actualiza la del técnico en vez de crear otra, y solo le agrega lo que confirma el ICE.
  - `limpiarAveriasAntiguas` no borra las registradas a mano, salvo las anuladas. Al devolverlas a pendiente conservan tipo, medidor y localización.

- Street View: el aviso de cambio de foto llega nulo cuando no hay fotos cerca, aunque Google lo declare no nulo. El parámetro de la lambda debe llevar `StreetViewPanoramaLocation?`; sin eso la app se cierra.
- Íconos de Street View y de navegar: `drawable/ic_street_view.xml` e `ic_navegar_maps.xml`; en la web, `public/mapas/street-view.svg` y `navegar.svg`. Mismo dibujo.
- La dirección no viene del ICE: la app la pide al teléfono y la web la toma del catálogo de calles (`src/logica/direccion.ts`, repetida en `avisos-sw.js`).
- `ErrorReporter` guarda también los cierres nativos (Android 11+) y se comparte desde Ajustes, «Compartir informe de fallos».
- Aviso ampliado: el mapa va antes del texto, porque Android recorta por abajo. Los avisos tienen su propio tope de mapas (20 al día por teléfono; el resto de la app, 8).

- **Red eléctrica:** datos del mapa del ICE en `tecniapp-ice-averias`: `red/{pueblo}` (postes, un texto por pueblo), `pueblos/{REGION}`, `abonados/{REGION}` y, solo para el servidor, `servidor/`. Reglas en `ui/localizacion/PostesRed.kt` y `ui/averias/FichaServicio.kt` ↔ web `src/logica/postes.ts` y `ficha.ts`. Solo hay datos de la Región Caribe.
- Datos personales: el nombre y el teléfono del cliente se piden caso por caso a `contactoDeAveria`, que anota cada consulta. Nunca se leen de la base ni se guardan en el teléfono. `consultarServicio` no los devuelve.
- **Leyendas del mapa:** `ui/mapa/Rotulos.kt` ↔ web `logica/rotulos.ts` (cambiar las dos). Averías: número y localización. Localizaciones: la calle y, desde el acercamiento 17, cada poste de `red/` con su código, lámpara y transformador. Solo salen las que caben sin encimarse.
- **Zonas de atención:** la jefatura elige qué pueblos ve cada agencia de día y de noche. Regla en `ReglasZona` ↔ `logica/zonas.ts` ↔ `functions/index.js`: cambiar las tres.
- **Tablero (DPIR):** `ui/tablero/CalculoTablero.kt` ↔ `logica/tablero.ts`. Lee solo `resumenes/{REGION}`, que escribe `mantenimientoDiario`. Norma AR-NT-SUCAL de la ARESEP, artículos 46, 47 y 62.
- **Luminarias rehecho:** reglas en `ui/luminarias/ReglasLuminaria.kt` ↔ `logica/luminarias.ts`. La jefatura lleva el reporte y el técnico la reparación. Se guarda con `RoomRepository.guardarLuminarias` (mueve el material de un camión a otro) en un solo envío. `vehiculoId` 0 = sin camión, la ve toda la agencia. El machote es una sola hoja y se revisa antes de cargar.
- Formularios que cambian según los datos: `ui/common/Piezas.kt`; no guardan estado, lo conserva quien las usa.
- Averías por región: el servidor escribe `regLU` (`REGION#fecha`) y la app baja solo los cambios de sus regiones.

**Cambios 2026-12-24 (v1.4.5):**
- Unión de averías (`mergeBloque`): si el teléfono no tiene nada sin subir, manda el servidor, también con estados anteriores y datos vacíos. Prueba: `UnionAveriasTest` (androidTest).
- El formulario de una avería se abre con todo lo del caso: lo que falte al guardar es porque se quitó, no se rellena. Los técnicos quitados viajan en `tecnicosQuitados`; los que sumó otra cuadrilla se conservan (web: `conLosQueSeSumaron`).
- Inventario: siempre se suma o resta (`sumarInventario` / `ajustesDe`), nunca se escribe el total. Al cambiar el vehículo de un caso, el material vuelve al anterior.
- Registro: el código se comprueba y la cuenta se crea en `registrarCuenta` (`comprobar: true` solo revisa el código).
- `syncAveriasYNotificar` no cierra por CLOR lo que ya resolvió un técnico (`resueltasPorTecnico`). Una persona suspendida no recibe avisos ni conserva su rol en Planillas.

**Cambios 2026-12-24 (v1.4.4):**
- Avisos: ícono y color salen de `notifications/TipoAviso.kt` (`ic_aviso_*`). La web usa los mismos: `public/avisos-sw.js` (datos) y `node herramientas/avisos.mjs` (imágenes). Cambiar los dos a la vez.
- Actualización: `update/Actualizador` lleva el avance (`Paso`) y lo muestran `ActualizacionSheet` y la barra de avisos; `UpdateDownloadManager` ya no existe. Sin pantallas abiertas pide instalar sin confirmar (Android 12+); aun así Play Protect detiene la primera instalación de cada versión que no conoce y ofrece analizarla (comprobado con Android 16). Eso solo se evita distribuyendo por Google.
- La web tiene las mismas pantallas de Perfil, Ajustes, Acerca de y Políticas. Los textos legales salen de `res/xml` con `node herramientas/textos.mjs`: al cambiarlos, volver a generarlos.
- Pruebas: `AvisosTest`, `InstalacionTest` (androidTest) y `DescargaActualizacionTest`.
- Reglas de `tecniapp-ice-programacion` en `firebase/rules/programacion.json`. Esa base no puede comprobar el rol: exige sesión, orden a nombre propio y que nadie la borre.
- Una orden que el servidor rechaza ya no queda `PENDING` en silencio: se deshace y se avisa (`ProgramacionRepository.subir`).
- Los PDF existen en los dos lados: `PdfGenerator`, `DocumentoPlanilla` y `EscritorInforme` ↔ `src/logica/pdf.ts` en la web. Cambiarlos a la vez. Igual las reglas de programación, medidor e inventario (`src/logica/programacion.ts`, `medidor.ts`, `inventario.ts`).

**Mapas 2026-12-24 (v1.4.3):**
- Street View con el punto fijo: `ui/mapa/PuntoFijoView` (lo coloca `orientationToPoint`) y `VistaCalleActivity`, que sirve para cualquier coordenada. Una `StreetViewPanoramaView` destruida no se reutiliza: se crea otra.
- Abrir una coordenada: siempre con `AveriaMapLauncher` (web: `ui/ComoLlegar.tsx`), con las mismas opciones. Field Maps exige `itemID` junto con `center`; si el ICE cambia de mapa, cambiar `MAPA_FIELD_MAPS` en los dos.
- Reglas del mapa de localizaciones en `ui/localizacion/RedDeCalles.kt` y en la web (`src/logica/calles.ts`): cambiar las dos a la vez.
- Imagen de una avería: se espera el mapa antes de dibujarla.
- Google cobra Street View desde 5.000 al mes: 12 vistas por teléfono al día; las demás abren Google Maps.
- La web usa Google Maps con `VITE_GOOGLE_MAPS_KEY` (clave propia, restringida al dominio; no usar la de Android). Sin clave o si falla, OpenStreetMap.
- Prueba: `MapasTest` (androidTest, necesita internet).

**Cambios 2026-12-24 (v1.4.2):**
- Sincronización: los catálogos (personal, materiales, medidores, calles) bajan solo lo que falta o cambió, con `Database/sync/DescargaIncremental.kt`. Un catálogo nuevo se agrega ahí, no con una descarga completa.
- Cada `_meta` lleva `lastUpdated`, `desde` y `cambios/{AAAAMMDD}/{clave}`; los escribe `registrarCambio` en `functions/index.js`. **Desplegar las funciones antes que la app.**
- Reportes rehecho (§5.11). Las reglas están en `reportes/CalculoReportes.kt` y en la web (`src/logica/reportes.ts`): cambiar las dos a la vez.
- Foto de perfil: `User/FotoSheet` y `EncuadreView`; reglas en `User/Encuadre.kt` y en la web (`src/logica/encuadre.ts`), iguales en las dos.
- Funciones: 17 (nuevas `registrarCuenta` y `bumpMetaLocalizaciones`).
- La web en teléfono se ve como la app, se instala y recibe avisos; en computadora conserva su diseño. Sus íconos salen de los de la app con `herramientas/iconos.mjs`.

**Cambios 2026-12-24 (v1.4.1):**
- Versiones: subir solo el último número (1.4.2, 1.4.3…).
- Vehículo rehecho (§5.8). ETM en pausa.
- Roles: siempre con `session/Rol.kt`. Placas: comparar siempre con `mismaPlaca`.
- Planillas: al bajar se une tramo por tramo (`JornadaRepository.unirRemota`); no se pisa lo pendiente del teléfono.
- Los correos salen de `functions/correo.js`. El cambio de medidor lo avisa el trigger `avisarCambioMedidor`, no la app. `administrarEmpleado` crea, invita y desactiva cuentas.
- `syncAveriasYNotificar` corre cada minuto; conserva en memoria el último estado y solo lee la base si otra instancia escribió. Pruebas en `functions/pruebas/` (`npm test`).
- Al vaciar Room, usar `vaciarSalvoPendientes()` y no `clearAllTables()`. Una tabla nueva con filas por subir se agrega a `LimpiezaLocal.kt`.
- La web (`Tecniapp web/`) se rehízo y cubre lo mismo que la app, más el panel de jefatura.
- Bases de datos: se mantiene Realtime Database (`AUDITORIA.md` §B).

**Planillas 2026-12-23 (v1.4.0):** el módulo se rehízo desde cero; el paquete `pm/` y `PmDatabase` ya no existen. Ver §5.4 y §5.10.
- Room `AppDatabase` v32 (tablas `jornada_*`, y `horaInicio`/`tecnicosJson` en luminarias).
- La planilla se arma sola con averías, luminarias, programaciones y labores. Lo corregido a mano (`editado`) no se vuelve a pisar.
- Horas escritas en un caso: siempre con `HorasDeCaso` (conserva el día del caso y admite cruzar la medianoche).
- `enGuardia` existe en Kotlin (`Guardia`) y en `functions/index.js`: cambiar las dos a la vez.
- Reglas de `tecniapp-ice-planilla` versionadas en `firebase/rules/planilla.json`. Las demás bases siguen sin versionar.
- Pruebas: `CalculoJornadaTest` (cálculo) y `PlanillasTest` (androidTest, con datos locales; se salta si hay sesión iniciada).

**Rediseño 2026-12-23 (v1.3.0):** navegación y sistema visual nuevos.
- Navegación: `barra_navegacion` (Inicio, Averías, Mapa, Vehículo, Más) abajo en vertical y riel lateral en horizontal o tableta. **Ya no hay menú lateral.** `ui/mas/MasFragment` da acceso a los demás módulos.
- Averías en dos paneles (lista y caso) desde 720 dp de ancho: `values/dos_paneles.xml` y `values-w720dp/`.
- Colores solo por tokens (`values/colors.xml`, `values-night/colors.xml`): nada de hex en layouts ni en Kotlin. Amarillo (`siguiente`) solo para la próxima acción del técnico.
- Letra Barlow, mínimo 13sp; botones de 56dp; estilos `Tecni.*` en `values/styles_overlays.xml` y `values/type.xml`. Iconos de trazo de 2px, sin emojis.
- Estado de una avería: icono, texto y color desde `Estado.icono()/fondo()/sobreFondo()`.
- Movimiento: `ui/common/Movimiento.kt` (entrada de listas y vibración al guardar) y `LineaProgresoView`.
- Modales: título, campos a todo el ancho sin tarjetas anidadas, una sola acción principal y solo las acciones que el estado permite. Cantidades con `dialog_material_cantidad` / `Tecni.Button.Paso`; un campo suelto, con `campoDeDialogo()`.
- `colorSecondaryContainer` es azul suave: el amarillo no se usa como selección.
- PDF de avería (`PdfGenerator`): ficha compacta, colores de día fijos.
- Prueba de apertura de pantallas: `PantallasTest` (androidTest).

**Actualización 2026-12-23 (v1.2.0):** ver `AUDITORIA.md` §0. Reglas nuevas que hay que respetar:
- Nunca `.await()` directo sobre una escritura de RTDB: sin red no termina. Usar `awaitRtdb()` (`Database/sync/RtdbNodeResolver.kt`).
- Guardar primero en Room como pendiente y subir después.
- `lastUpdated` solo cambia con ediciones reales; tocarlo hace que todos los teléfonos vuelvan a descargar.
- Toda corrutina de UI lleva `ErrorReporter.handler`.
- Cloud Functions **desplegadas el 2026-12-23** (9 funciones) con topes: 256 MiB, concurrencia 1, `minInstances: 0`, `maxInstances: 3` (1 en las programadas, sin reintentos). No subir esos valores sin revisar el consumo.

Última sincronización de este documento con el código: 2026-07-16. Room `AppDatabase` en `SCHEMA_VERSION = 36`. Trabajo activo actual: eficiencia de sync y consumo de Firebase (ver `AUDITORIA.md` §A9/A12/A13/A16/**A17**) — decisión tomada de quedarse en el plan **Blaze** manteniendo el consumo dentro de las cuotas gratuitas, no migrar a Spark (bloqueado estructuralmente por las 12 instancias RTDB y las Cloud Functions). Último fix de consumo (A17, 2026-07-16, ✅ desplegado): `averias_last_snapshot` crecía sin fin y se leía entero cada 2 min (~36 GB/mes) → se poda al set del poll actual (~1.1 GB/mes); + retención de `/averias`, notificaciones de resueltas silenciosas, fix del label "Resuelta (CLOR)" y rediseño empresarial de notificaciones.

---

## 1. Qué es este proyecto

TecniApp ICE es la app Android de campo para cuadrillas técnicas del ICE (Instituto Costarricense de Electricidad). Cubre seis dominios de negocio:

1. **Averías** — reporte, atención y cierre de casos de daños eléctricos (con evidencias, PDF, notificaciones push).
2. **Medidores** — catálogo/consulta de medidores por subregión/pueblo/localización.
3. **Luminarias** — reparación de alumbrado público (registro, materiales consumidos, machote de reporte).
4. **Inventario** — stock de materiales por vehículo, con ajustes por consumo.
5. **Vehículos** — bitácora (kilometraje, mantenimientos, registros diarios ETM).
6. **Programación y Planillas** — asignación de trabajo diario, y planilla de horas con guardias, colaboración entre cuadrillas y revisión de la jefatura.

Es un proyecto **single-module** (`:app`), Kotlin, `compileSdk 34`, `minSdk 26`, JDK 17, sin arquitectura multi-módulo ni Hilt/Dagger (DI manual por singletons).

---

## 2. Stack tecnológico

| Capa | Tecnología |
|---|---|
| Lenguaje | Kotlin (con algo de Java heredado en tests) |
| UI | Android Views + ViewBinding + DataBinding, Fragments + Jetpack Navigation (no Compose) |
| Persistencia local | Room (una base, ver §3) |
| Backend | Firebase: **12 instancias separadas de Realtime Database** (¡no 9! ver `log.md` §A4) + 1 Firestore + Cloud Functions (Node.js) + FCM + Auth. **Nota:** al 2026-07-08 el usuario planea eliminar y re-subir todas las RTDB para rediseñar reglas/estructura. |
| Concurrencia | Coroutines (`viewModelScope`, `applicationScope`, `Dispatchers.IO`), `StateFlow`/`LiveData` |
| Background work | WorkManager (`AveriasSyncWorker`, `JornadaWorker`, `UpdateWorker`, `VehiculoReminderWorker`) |
| Mapas/ubicación | Google Play Services Maps + Location |
| Documentos | Apache POI (Excel), PdfBox-Android / `PdfDocument` nativo (PDF) |
| Red HTTP | OkHttp + Moshi, solo para `update.json` y la descarga del APK. La API del ICE la consulta la Cloud Function, no la app. |
| Actualizaciones OTA | Chequeo contra `update.json` en GitHub raw (`UPDATE_JSON_URL`); **auto-descarga en background + auto-instalación vía `PackageInstaller`** (best-effort, un solo prompt del OS — el cero-toques real solo es posible con Play Store o Device Owner) |

---

## 3. Arquitectura de datos — el punto más importante de todo el proyecto

### 3.1 Patrón general

```
UI (Fragment/Activity, ViewBinding)
   ↕ StateFlow / LiveData
ViewModel (viewModelScope)
   ↕ suspend fun
Repository (RoomRepository / AveriasRepository / ProgramacionRepository / JornadaRepository)
   ↕                                  ↕
Room (SQLite local)          FirebaseSyncManager (Realtime DB, por dominio)
```

Es "offline-first" **en la lectura** (Room siempre es la fuente de UI) pero la escritura es mayormente **online-first en el mismo hilo de la operación**: cada `RoomRepository.guardarX(...)` escribe primero a Firebase y luego a Room (o viceversa según el método), sin una cola de reintentos centralizada para el módulo principal (Planillas marca cada fila con `sincronizado` y `JornadaWorker` reintenta).

### 3.2 Base de datos Room

- **`AppDatabase`** (`Database/room/AppDatabase.kt`) — `SCHEMA_VERSION = 36`. Contiene: usuarios, regiones, agencias, subregiones, localizaciones, medidores, pueblos, vehículos + bitácora (`vehiculo_log`), materiales, técnicos, averías, inventario, luminarias, programaciones (+ fotos), reportes generados. Además `jornada_*` (tramos, planillas, colaboraciones, labores, configuración). Migraciones explícitas 24→36; `fallbackToDestructiveMigrationFrom(true, 23)` para instalaciones muy antiguas. Singleton vía `getInstance(context)`.

### 3.3 Topología multi-base de datos de Firebase (CRÍTICO para el proyecto web)

La app **no usa una sola Realtime Database**: usa una instancia separada por dominio (sharding manual, probablemente para evitar límites de tamaño/rendimiento de un único RTDB). Esto es la pieza de arquitectura más importante para portar a la web, y debe replicarse 1:1:

| Firebase RTDB (URL) | Dominio | Usado por (Android) |
|---|---|---|
| `tecniapp-ice-default-rtdb` (default) | Medidores, Localizaciones, Pueblos | `RoomRepository`, `FirebaseSyncManager` |
| `tecniapp-ice` (target `localizaciones` en `firebase.json`) | Localizaciones (posible duplicado del anterior) | Ver `AUDITORIA.md` §Hallazgo A6 |
| `tecniapp-ice-user` | Usuarios, tokens FCM | `RoomRepository.obtenerUsuario`, Cloud Functions |
| `tecniapp-ice-datosgenerales` | Agencias, Subregiones, Vehículos (catálogo) | `FirebaseSyncManager.obtenerAgencias/obtenerVehiculos` |
| `tecniapp-ice-personal` | Técnicos | `FirebaseSyncManager.obtenerTecnicos` |
| `tecniapp-ice-materiales` | Catálogo de materiales | `FirebaseSyncManager.obtenerMaterialesCatalogo` |
| `tecniapp-ice-averias` | Casos de avería | `AveriasRepository`/`AveriasSyncWorker`, Cloud Functions `syncAveriasYNotificar` |
| (nodo `/luminarias` en RTDB, ruta específica por agencia) | Reparaciones de luminarias | `FirebaseSyncManager.guardarReparacionLuminaria` |
| (nodo `/inventario`) | Inventario por vehículo | `FirebaseSyncManager` realtime listeners |
| `tecniapp-ice-planilla` | Planillas: `planillas/{sub}/{dia}/{uid}/{datos,revision}`, `cuadrillas/{placa}/{dia}`, `colaboraciones/{placa}/{id}`, `guardias/{placa}`, `parametros/{sub}`, `labores/{sub}`, `avisos/{uid}`, `roles/{uid}` (espejo que escriben las funciones) | `JornadaRepository`, Cloud Functions |
| `tecniapp-ice-ordenes` | Catálogo de órdenes SAP y actividades (solo lectura, una descarga al mes) | `JornadaRepository.actualizarCatalogo` |

Cloud Firestore ya no lo usa nadie: la web lee las planillas de `tecniapp-ice-planilla`.

**Reglas de seguridad:** solo hay UN archivo `database.rules.json` en el repo, aplicado a 2 de los ~9 targets (`default` y `localizaciones`) según `firebase.json`. Las reglas de las otras ~7 bases (`user`, `datosgenerales`, `personal`, `materiales`, `averias`, `planilla`, y los nodos de inventario/luminarias si viven en bases propias) **no están versionadas en este repositorio**. Ver `AUDITORIA.md` §Hallazgo A4 (seguridad).

### 3.4 Sincronización

- **Descarga por diferencias:** `DescargaIncremental` lee la hora del último cambio; si es nueva, pide solo las claves cambiadas. Sin registro en el servidor compara claves, como mucho una vez por semana. Baja completo solo si el teléfono no tiene nada.
- **Módulo principal:** `Synchronizer.syncSubregion(...)` orquesta: técnicos → materiales → `RoomRepository.syncSubregion` (agencias/pueblos/localizaciones/vehículos/medidores por lotes) → inventario del vehículo del usuario → luminarias de la agencia del usuario. Usa `AppSyncCoordinator.runExclusive` para evitar sincronizaciones concurrentes. Push periódico independiente vía `AveriasSyncWorker` (`PeriodicWorkRequestBuilder`, cada 15 min, más disparo manual `triggerNow`).
- **Realtime listeners:** `RoomRepository.startRealtimeSyncForScope/stopRealtimeSync` — escuchan cambios en vivo de inventario y luminarias del vehículo/agencia del usuario mientras la app está en foreground (`ProcessLifecycleOwner`, registrado en `TecniApp.onCreate`).
- **Planillas:** `JornadaRepository.sincronizar()` sube lo pendiente y baja lo del trabajador; lo llaman `JornadaWorker.ahora` (al guardar) y `AveriasSyncWorker`.
- Existe también `Database/sync/SyncWorker.kt`, una clase de Worker que **no se usa en ningún lugar del código** (código muerto, reemplazado por `AveriasSyncWorker`).

### 3.5 Repositorios — mapa de responsabilidades

| Repositorio | Archivo | Responsabilidad | Observación |
|---|---|---|---|
| `RoomRepository` | `Database/room/RoomRepository.kt` (1554 líneas) | Repositorio "Dios": vehículos, bitácora, medidores, localizaciones, inventario, luminarias, sincronización de catálogos y de subregión, realtime listeners | Mezcla ~15 dominios en una sola clase. Ver `AUDITORIA.md` §Hallazgo B1 |
| `FirebaseSyncManager` | `Database/sync/FirebaseSyncManager.kt` (1944 líneas) | Toda la I/O contra Firebase Realtime Database (multi-instancia) | Clase más grande del proyecto; mezcla parsing de snapshots, normalización de claves y lógica de negocio |
| `AveriasRepository` | `ui/averias/AveriasRepository.kt` (1535 líneas) | CRUD y consultas de averías sobre Room | Independiente de `RoomRepository` |
| `ProgramacionRepository` | `ui/programacion/ProgramacionRepository.kt` | CRUD de programaciones sobre Room | |
| `JornadaRepository` | `jornada/JornadaRepository.kt` | Planillas, guardias, colaboraciones, catálogo de labores y revisión de la jefatura | Room primero, luego RTDB |

---

## 4. Entry points y ciclo de vida de la app

- **`TecniApp.kt`** (Application) — habilita canal de notificaciones, `NetworkAlertManager`, `NetworkHealthMonitor`, persistencia offline de Firebase (solo para 4 de las 9 bases, ver comentario en código: se evita en medidores/localizaciones/inventario/averías/luminarias "para prevenir OOM"), tema oscuro desde `DataStoreManager`, agenda `AveriasSyncWorker` y `VehiculoReminderWorker` si hay sesión, agenda `UpdateWorker`, y registra un observer de ciclo de vida de proceso que arranca/detiene los realtime listeners de `RoomRepository`.
- **`SplashActivity.kt`** → decide ir a `LoginActivity` o `ActivityMain` según sesión (`SessionManager`).
- **`LoginActivity.kt`** (424 líneas) — login con Firebase Auth, dispara `AveriasSyncWorker.triggerNow` tras autenticar.
- **`RegistroActivity.kt`** + **`registro/Paso1..4Fragment.kt`** + `RegistroViewModel` — wizard de registro de nuevo usuario en 4 pasos.
- **`ActivityMain.kt`** (517 líneas) — host principal: `NavigationBarView` (barra inferior o riel) + `NavController` sobre `mobile_navigation.xml`; observa el estado del `WorkManager` para reflejar progreso de sincronización manual.
- **`permissions/PermissionsActivity.kt`** + `PermissionInitializer` — pantalla/flujo de permisos runtime (ubicación, notificaciones, etc.) antes de entrar a la app.
- **`ui/onboarding/OnboardingActivity.kt`** — carrusel de bienvenida (`OnboardingAdapter`, `OnboardingPage`).

---

## 5. Inventario de módulos (package por package)

> Cada fila resume el propósito de un archivo. Para el detalle línea a línea de los archivos más grandes/críticos, ver §3 y `AUDITORIA.md`.

### 5.1 `Database/entities/` — modelos de Room (AppDatabase)
`AgenciaEntity`, `AveriaEntity`, `InventarioEntities.kt` (contiene `InventarioItemEntity` + proyección `InventarioConVehiculo`), `LocalizacionesEntity`, `LuminariaEntities.kt` (`LuminariaReparacionEntity` + enum `LuminariaEstado`), `MaterialEntity`, `MedidorEntity`, `ProgramacionEntity` (+ `ProgramacionFotoEntity`), `PueblosEntity`, `RegionEntity`, `ReporteGeneradoEntity`, `SubregionesEntity`, `TecnicoEntity`, `UserEntity`, `VehiculoEntity` (tabla `vehiculos`, clase de dominio real `VehiculosEntity`), `VehiculoLogEntity` (bitácora unificada: KM, DIARIO, MANTENIMIENTO, todo serializado como `payloadJson`).

### 5.2 `Database/room/` — DAOs + AppDatabase + RoomRepository
Un DAO por entidad (`AgenciaDao`, `AveriaDao`, `InventarioDao`, `LocalizacionDao`, `LuminariaReparacionDao`, `MaterialDao`, `MedidorDao`, `ProgramacionDao`, `PuebloDao`, `RegionDao`, `ReporteGeneradoDao`, `SubregionDao`, `TecnicoDao`, `UsuarioDao`, `VehiculoDao`, `VehiculoLogDao`) — CRUD + queries `Flow` reactivas. `AppDatabase.kt` y `RoomRepository.kt` descritos en §3.2/§3.5.

### 5.3 `Database/sync/`
- `FirebaseSyncManager.kt` — ver §3.5.
- `Synchronizer.kt` — orquestador de sync de subregión, ver §3.4.
- `AppSyncCoordinator.kt` — mutex/exclusión mutua para que solo corra un sync a la vez.
- `SubregionNormalizer.kt` — normaliza IDs/nombres de subregión (mapea variantes de escritura a un ID canónico).
- `SyncStatus.kt` — constantes de estado de sync usadas por el módulo principal (`"PENDING"`, `"SYNCED"`, etc. como strings, no enum — inconsistente con el enum `SyncStatus` del módulo `pm`).
- `SyncWorker.kt` — **código muerto** (ver §3.4).

### 5.4 `jornada/` — lógica de Planillas
- `CalculoJornada.kt` — sin dependencias de Android: `ParametrosJornada`, `CalculoJornada` (clasifica en ordinarias, extras y feriado, cuenta los cruces una sola vez y detecta huecos), `Feriados`, `Guardia` (rotación) y `HorasDeCaso`.
- `JornadaEntities.kt`, `JornadaDao.kt`, `JornadaMapeo.kt` — tablas y conversión a RTDB; `Firma` guarda los trazos como texto.
- `JornadaRepository.kt` — ver §3.5. Estados: ABIERTA → ENVIADA → APROBADA o DEVUELTA. Editar una enviada la reabre y borra la firma; una revisión solo vale para la versión que se revisó (`version == updatedAt`).
- `JornadaWorker.kt` — sincroniza al guardar, con red.

### 5.5 `ui/averias/` — módulo de averías (el más grande y más maduro)
- `AveriasFragment.kt` (957) / `AveriasViewModel.kt` (1458) / `AveriasRepository.kt` (1535) — listado, filtros por fecha/estado, StateFlow de UI.
- `AveriaDetalleBottomSheet.kt` (2181 líneas — **el archivo más grande de todo el proyecto**) — formulario de detalle/atención de una avería (lecturas de medidor, evidencias, cambio de medidor, etc.).
- `AveriasMapFragment.kt` — mapa de averías (Google Maps).
- `AveriasAdapter.kt`, `AveriaActionData.kt`, `AveriaDraft.kt`, `AveriaUI.kt` — modelos/adaptadores de lista.
- `AveriasSyncWorker.kt` — Worker periódico (15 min) + `triggerNow` manual; único mecanismo de sync real y activo del proyecto.
- `AveriaNotificationDispatcher.kt`, `AveriaNotifications.kt`, `AveriaNotificationPreferences.kt`, `AveriaNotificationFilters.kt` — notificaciones locales de nuevas averías/cambios, con preferencias de usuario.
- `AveriaDeepLink.kt` — deep links a un caso específico (desde notificación).
- `AveriaMapLauncher.kt`, `AveriaMapPreviewRenderer.kt`, `AveriaStaticMapProvider.kt` — utilidades de mapas estáticos/preview.
- `HojaDeAveria.kt` y `DocumentoAveria.kt` — contenido y dibujo del PDF de avería.
- `AveriaTextUtils.kt`, `AveriasForegroundTracker.kt` — utilidades varias y tracking de si la pantalla de averías está en foreground (para decidir si mostrar notificación).

### 5.6 `ui/luminarias/`
`LuminariasFragment` (lista y acciones), `LuminariaSheet` (ver, crear, atender y corregir), `LuminariaAdapter`, `LuminariasViewModel`, `ReglasLuminaria` (reglas sin pantalla), `ArchivosLuminarias` (machote y reportes), `LuminariaMaterialSerializer`, `LuminariaDeepLink`.

### 5.7 `ui/medidor/`, `ui/inventario/`, `ui/localizacion/`, `ui/materiales/`
- `MedidorFragment/ViewModel` — búsqueda/alta de medidores.
- `InventarioFragment/ViewModel/Adapter` — inventario por vehículo, `InventarioMensaje` (sealed class de eventos UI).
- `LocalizacionFragment.kt` (1601 líneas) — el segundo Fragment más grande del proyecto; combina mapa, sensores (`SensorEventListener`, probablemente brújula/orientación) y selección de localización.
- `MaterialMetadataRules.kt` — reglas de negocio sobre metadatos de materiales.

### 5.8 `ui/vehiculo/`
- `vehiculo/CalculoVehiculo.kt` — reglas sin Android: ritmo diario, vencimientos (por uso o por fecha, lo primero que llegue) y detección de lecturas dudosas. **Las mismas reglas están en la web (`src/logica/vehiculo.ts`): cambiar las dos a la vez.**
- `vehiculo/VehiculoRepository.kt` — lecturas, servicios y daños; Room primero y subida con `VehiculoWorker`. Contrato remoto en `tecniapp-ice-datosgenerales`: `vehiculo_mantenimiento/{vehículo}/{día}/{tipo | Lectura | Dano-xxxxxx}` y, en `vehiculos/{id}`, `lecturaEn` y `resumen`.
- La última lectura en el tiempo manda, aunque sea menor: así se corrige un dedazo. El cierre de una avería también deja lectura (`lecturaDeCaso`), pero nunca la baja.
- `ui/vehiculo/MiVehiculoFragment/ViewModel`, `HojasVehiculo.kt` (lectura, servicio, daño) y `TextoVehiculo.kt`. `worker/VehiculoReminderWorker.kt` avisa solo cuando cambia el estado, o cada 7 días si sigue vencido.
- **ETM en pausa:** `RegistroEtm.activo = false`. El código se conserva (`EtmRegistroRules`, `RegistroDiarioVehiculo`, `FirebaseVehicleDataSource`).

### 5.9 `ui/programacion/`
`ProgramacionFragment/ViewModel/Repository/Adapter`, `NuevaProgramacionFragment.kt`, `ProgramacionDetalleBottomSheet.kt`, `LocalizacionUtils.kt`, `SimpleItemSelectedListener.kt`. No confundir con Planillas (§5.10): aquí se asigna el trabajo; allá se registran las horas.

### 5.10 `ui/planillas/` — Planillas
- `PlanillasHomeFragment` con tres partes: `MiDiaFragment`, `GuardiaFragment` y `EquipoFragment` (solo jefatura). `PlanillasViewModel` compartido.
- Hojas (heredan de `HojaPlanilla`): `TramoSheet`, `ColaboracionSheet`, `FirmaSheet`, `GuardiaSheet`, `ParametrosSheet` (reglas y carga del catálogo desde Excel o CSV), `RevisionSheet`.
- `ColaboracionesDeCaso` — sección "otra cuadrilla" que usa el formulario de averías.
- `DocumentoPlanilla.kt` — PDF y Excel, y guardado en Descargas. `AvisosPlanilla.kt` — avisos y cronómetro de la labor en curso.

### 5.11 `reportes/` y `ui/reportes/`
- `reportes/CalculoReportes.kt` — reglas sin Android: resumen, materiales y `Revision` (qué falta o no cuadra). Un trabajo es un tramo de la planilla y cuenta el día en que empezó, así que las horas de los dos coinciden.
- `reportes/ReportesRepository.kt` — arma el `Reporte` de un período solo con Room. Nunca escribe ni reabre planillas.
- `reportes/Informe.kt` y `EscritorInforme.kt` — siete informes en PDF y Excel. `Periodo.kt` — día, semana, mes, año o fechas.
- `ReportesFragment` (Resumen, Trabajos, Materiales, Por corregir) con `ReporteAdapter`; `InformeSheet` genera y guarda el historial. Tocar un trabajo abre su registro (`AveriaDeepLink`, `LuminariaDeepLink`, `ProgramacionDeepLink`, `PlanillaDeepLink`) para corregirlo allí.
- `ReportDownloadNotifier.kt` — aviso de descarga del PDF de averías.

### 5.12 `ui/admin/`
`AdminManagementFragment.kt` (1483) / `AdminManagementViewModel.kt` (580) — panel de administración (gestión de usuarios/catálogos). `MapCoordinatePickerBottomSheet.kt` — selector de coordenadas en mapa para altas administrativas.

### 5.13 `ui/home/`, `ui/settings/`, `ui/help/`, `ui/legal/`, `ui/policies/`, `ui/onboarding/`, `ui/modal/`, `ui/common/`
`HomeFragment/ViewModel` — dashboard inicial. `SettingsFragment.kt` — ajustes (tema oscuro vía `DataStoreManager`, notificaciones). `HelpFragment.kt`, `PoliciesFragment.kt`, `StructuredText.kt` (parser de texto estructurado para mostrar políticas/ayuda con formato). `OnboardingActivity/Adapter/Page`. `SyncDialogFragment.kt` — modal de progreso de sincronización manual. `NetworkAlertManager.kt` — banner/alerta de conectividad.

### 5.14 `User/`
`UserFragment.kt` (780) / `UserViewModel.kt` — perfil de usuario (incluye cambio de contraseña en texto claro comparando contra `user.password`, ver `AUDITORIA.md` §Hallazgo A5).

### 5.15 Infraestructura transversal
- `session/SessionManager.kt` — `object` singleton, sesión vía Firebase Auth + SharedPreferences.
- `preferences/DataStoreManager.kt` — Jetpack DataStore (tema oscuro, preferencias simples).
- `network/NetworkHealth.kt` (enum) + `NetworkHealthMonitor.kt` — monitor de conectividad real (no solo `ConnectivityManager`, valida alcance real).
- `notifications/SyncStatusNotifications.kt`, `notifications/VehiculoNotifications.kt` — notificaciones de sistema.
- `fcm/TecniAppMessagingService.kt` — `FirebaseMessagingService`, recibe push de Cloud Functions.
- `permissions/PermissionInitializer.kt`, `permissions/PermissionsActivity.kt`.
- `update/` — actualización automática best-effort vía GitHub raw JSON (sin Play Store):
  - `GithubUpdateChecker.kt` (sealed `UpdateCheckResult`) + `UpdateInfo.kt` — chequeo de versión contra `update.json`.
  - `UpdateWorker.kt` — worker diario: si hay versión nueva, **descarga el APK en background** (`UpdateDownloader`) y **dispara la instalación** (`UpdateInstaller`) sin abrir la app.
  - `UpdateDownloader.kt` — descarga silenciosa (OkHttp) a `getExternalFilesDir("updates")` + verificación SHA-256; no re-descarga si el APK ya está y su hash coincide.
  - `UpdateInstaller.kt` — instalación vía `PackageInstaller` (permite instalar desde background sin `Activity`); el resultado llega a `UpdateInstallReceiver`.
  - `UpdateInstallReceiver.kt` (registrado en manifest) — en `STATUS_PENDING_USER_ACTION` ofrece el único prompt del OS como notificación de un toque; en `STATUS_SUCCESS` limpia notif + APK.
  - `UpdateNotifications.kt` — canal `app_updates_v1` + notificaciones "listo para instalar" / "falta permiso de instalar apps desconocidas".
  - `UpdateDownloadManager.kt` — ruta en primer plano (apertura de app en `ActivityMain` + botón "Buscar actualizaciones" en Settings): usa el mismo motor `UpdateDownloader` + `UpdateInstaller`.
  - **Límite del OS:** en apps sideload el sistema SIEMPRE exige un toque de confirmación en la instalación (protección no evitable). El cero-toques (estilo apps de Play Store) solo se logra publicando en Play Store o enrolando los equipos como Device Owner/MDM. El antiguo `UpdateDialog.kt` (diálogo de confirmación previo) fue **eliminado** — la descarga ahora es automática.

---

## 6. Firebase Cloud Functions (`functions/`)

Node.js, Firebase Functions **v2** (`onSchedule`, `onCall`, `onValueCreated`, `onValueWritten`, `defineSecret`). Un solo archivo `index.js` (~1280 líneas) con **24 funciones exportadas** (las 3 de Planillas: `notifyColaboracion`, `notifyPlanillaRevisada`, `copiarRolAPlanillas`): las 5 "core" de abajo, + 4 mantenedores de `_meta` (A12) + `limpiarAveriasAntiguas` (retención A17). Las 5 core:

| Función | Trigger | Propósito |
|---|---|---|
| `syncAveriasYNotificar` | `onSchedule` (cada **minuto**) | Poll a la **API REST externa del ICE** (Aranda, `ICE_URL`): ingesta las averías al nodo `tecniapp-ice-averias` y dispara notificaciones FCM. **Ver `AUDITORIA.md` §A13**: NO es convertible a event-driven (el origen es externo sin webhook; esta función es la que *escribe* las averías, nadie más). El margen de detección es el intervalo del poll (2 min, desplegado). La propagación al teléfono vía FCM sí es casi instantánea una vez disparada. **Fix consumo 2026-07-16 (ver §A17):** el snapshot `averias_last_snapshot` acumulaba TODOS los casos históricos (`next = {...last}`) y se leía completo cada ciclo (~1.67 MB × 720/día ≈ **36 GB/mes**, sobre la cuota de 10 GB). Ahora `next` se reconstruye SOLO con los casos del poll actual (~354) → ~147 KB/ciclo ≈ **1.1 GB/mes**. Era consumo **server-side** (independiente del número de dispositivos). |
| `sendVerificationCode` | `onCall` | Envío de código de verificación (probablemente para registro/recuperación) vía `nodemailer` |
| `sendReport` | `onCall` | Envío de reportes generados por correo (adjuntos) |
| `notifyCambioMedidorSupervisor` | `onCall` | Notifica a supervisor cuando se registra un cambio de medidor |
| `notifyProgramacionAssigned` | `onValueCreated` | Notifica al técnico cuando se le asigna una programación |

Detalles de implementación: `admin.initializeApp()` + 2 apps secundarias (`averiasApp`, `usersApp`) apuntando a sus URLs de RTDB específicas; transporter de `nodemailer` (Gmail) cacheado con reintento (`sendMailWithRetry`, hasta 2 reintentos, descarta conexión muerta); secretos de correo vía `defineSecret` (v2 params, correcto). `functions/mail/mailer.js` es un **archivo huérfano** (implementación anterior con `functions.config()`, API v1 deprecada) que ya no se usa — la lógica real vive duplicada dentro de `index.js`.

**Cloud Functions nuevas de `AUDITORIA.md` §A12 (compuerta de consumo) — ✅ DESPLEGADAS en producción (2026-07-09):**

| Función | Trigger | Propósito |
|---|---|---|
| `bumpMetaTecnicos` | `onValueWritten` sobre `tecniapp-ice-personal/{cedula}` | Actualiza `/_meta/lastUpdated` para que la app sepa si el catálogo de técnicos cambió sin descargarlo completo |
| `bumpMetaMateriales` | `onValueWritten` sobre `tecniapp-ice-materiales/{codigo}` | Igual que arriba, para el catálogo de materiales |
| `bumpMetaMedidores` | `onValueWritten` sobre `default-rtdb/Medidores/{sub}/{medidorId}` | Actualiza `/Medidores_meta/{normalizarClave(sub)}/lastUpdated` por subregión |

La app (`RoomRepository`/`DataStoreManager`) tiene la "compuerta" que lee estos `_meta` antes de re-descargar cada catálogo — retrocompatible (si `_meta` no existe, cae a la descarga completa). Los `_meta` ya se sembraron y `/vehiculos` ya tiene `.indexOn: ["subregion","updatedAt"]` en `tecniapp-ice-datosgenerales`.

> ⚠️ **DEPENDENCIA DE INFRAESTRUCTURA (no vive en este repo).** Estas 3 Cloud Functions, los nodos `_meta` sembrados y el `.indexOn` de vehículos **no se re-crean solos**. Si se reconstruyen/renombran/resetean las RTDB o sus reglas, hay que **redeploy de las CF + re-seed de `_meta` + re-aplicar el `.indexOn`**. Checklist exacto en el comentario `"//"` de `firebase.json` y en `log.md` §"Server-side" / §"Estado del plan A12".

**Cloud Function de retención (§A17, desplegada 2026-07-16):**

| Función | Trigger | Propósito |
|---|---|---|
| `limpiarAveriasAntiguas` | `onSchedule` (**diario 03:00 CR**) | Elimina de `/averias` (tecniapp-ice-averias) las averías **PENDIENTES y ANULADAS** con `lastUpdated` > `RETENTION_DAYS` (**7 días**) **y que ya NO están en el feed del ICE** (`averias_last_snapshot` = set del último poll). Esa guarda evita borrar una pendiente que el ICE aún devuelve (la CF la recrearía y re-notificaría en 2 min). Las **RESUELTAS se conservan** (historial/reportes), igual que Asignada/En atención (trabajo activo). Borra solo de Firebase; los dispositivos ya sincronizados conservan su copia local (Room no borra por ausencia remota). |

> **Delta regional del dispositivo — DIFERIDO al rebuild de RTDB (decisión 2026-07-16, §A17).** El dispositivo YA baja incrementalmente (delta por `lastUpdated`, `AveriasRepository.fetchDeltaChildren`), pero ese delta trae los cambios **nacionales** y filtra por región en el cliente (RTDB no permite `orderBy region + lastUpdated` a la vez). Para acotarlo por región hace falta una **clave compuesta indexada** `regLU = normTag(canonicalRegion(region)) + "#" + pad(lastUpdated)` con `.indexOn:["regLU"]` en las reglas de averías. Se **difirió a propósito** porque: (1) el índice hay que re-aplicarlo tras el rebuild igual (vive fuera del repo); (2) depende de que el `regionTag` del perfil calce con el de la avería, hoy inconsistente (por eso existe `buildRegionVariants`); (3) obliga a reactivar el bloque `database` de `firebase.json` que está vacío a propósito. Con la retención activa, el nodo vivo queda chico y el delta nacional actual (la CF solo toca `lastUpdated` en cambios reales) es minúsculo, así que el índice compuesto es una optimización, no un bloqueante de escala.

---

## 7. Build, configuración y convenciones

- **Gradle:** Version Catalog (`libs.versions.toml`) + Kotlin DSL. `viewBinding`, `dataBinding` y `buildConfig` habilitados. `buildConfigField` expone `UPDATE_JSON_URL` (hardcodeado en `build.gradle.kts`, no en `local.properties`).
- **Setup local no versionado:** `local.properties` (con `sdk.dir` y `MAPS_API_KEY`), `app/google-services.json` (Firebase) — **este último SÍ está commiteado en git** (`git ls-files` lo confirma), ver `AUDITORIA.md`.
- **Room:** migraciones explícitas 24→36 en `AppDatabase`; `exportSchema = true` (los JSON de esquema viven en `app/schemas/`).
- **Navegación:** Jetpack Navigation, grafo principal `res/navigation/mobile_navigation.xml`.
- **Layouts:** `layout/` (default) + `layout-sw600dp/` (tablets); `values`, `values-land`, `values-night`, `values-w600dp`, `values-w1240dp` para variantes de tamaño/tema.
- **ViewBinding:** patrón `_binding` nullable + limpieza en `onDestroyView` (estándar en todos los Fragments).
- **Serialización:** Moshi + KSP para `update.json`; JSON manual (`org.json.JSONObject`) para los payloads embebidos en Room (`payloadJson` de `VehiculoLogEntity`, `materialesJson` de luminarias, etc.) y para los nodos de Firebase.
- **Exportación de documentos:** Apache POI (`.xlsx`), `PdfDocument` nativo de Android + posiblemente PdfBox-Android para lectura.
- **Testing:** carpetas `app/src/test` y `app/src/androidTest` existen pero están prácticamente vacías (ver `AUDITORIA.md`).

---

## 8. Cómo se relaciona con `Tecniapp web`

Ambos proyectos deben leer/escribir **las mismas instancias de Firebase Realtime Database** descritas en §3.3 (son **12**, no 9 — ver `log.md` §A4), más el mismo proyecto de Firebase Auth. Puntos de fricción detectados (detalle completo en `AUDITORIA.md`):

- La web cumple el mismo contrato de datos que la app; las reglas de jornada y vehículo existen en los dos lados.
- El árbol de directorios `Tecniapp web/` estuvo históricamente commiteado **dentro de este mismo repositorio Git** (ver historial `git log` y `git status`), y solo después se separó a una carpeta hermana en disco — pero sin repositorio Git propio hoy. Ver `AUDITORIA.md` §Hallazgo A7.

---

## 9. Dónde mirar primero para cada tarea

| Quiero... | Empezar por |
|---|---|
| Entender el modelo de datos completo | `Database/entities/*`, `jornada/JornadaEntities.kt`, `app/schemas/*.json` |
| Tocar sync de averías | `ui/averias/AveriasSyncWorker.kt` → `AveriasRepository.kt` → `Database/sync/FirebaseSyncManager.kt` |
| Tocar sync general (medidores/vehículos/etc.) | `Database/sync/Synchronizer.kt` → `Database/room/RoomRepository.kt` |
| Tocar Planillas | `jornada/CalculoJornada.kt` (reglas) → `jornada/JornadaRepository.kt` → `ui/planillas/` |
| Cambiar reglas de seguridad de Firebase | Pendiente de rediseño tras el rebuild de RTDB (ver `log.md` §A4). `database.rules.json` fue **eliminado** (era huérfano). Las reglas se re-versionarán por instancia en `firebase.json`/`.firebaserc`. |
| Cambiar Cloud Functions | `functions/index.js` (`functions/mail/mailer.js` fue **eliminado**, era código muerto) |
| Entender el sistema de notificaciones push | `fcm/TecniAppMessagingService.kt` + `ui/averias/AveriaNotification*.kt` + `functions/index.js` |

---

Para la lista priorizada de bugs, deuda técnica y mejoras recomendadas, ver **`AUDITORIA.md`**. Para navegación general del repositorio, ver **`INDEX.md`**.
