# AUDITORÍA TÉCNICA EXTREMA — TecniApp (Android)

**TecniApp** — desarrollado por **Arasoft Solutions** para el **Instituto Costarricense de Electricidad (ICE)**.

> **2026-12-23 (v1.4.0):** los hallazgos A2 y A3 (módulo PM desconectado) y B4 quedan cerrados: `pm/` se eliminó y Planillas se rehízo (ver `CLAUDE.md` §5.4 y §5.10). La web ya lee las planillas nuevas.

## B. ¿Firestore o Realtime Database? — 2026-12-24

**Decisión: seguir en Realtime Database.** Firestore cobra por documento leído; Realtime, por datos transferidos. TecniApp mueve muchos registros muy pequeños, justo el caso en que Firestore sale peor.

Límites gratuitos diarios: Realtime, 360 MB de descarga; Firestore, 50.000 lecturas y 20.000 escrituras.

| Operación | Datos medidos | Realtime | Firestore |
|---|---|---|---|
| Primera carga de medidores en un teléfono | 86.429 registros, 11,3 MB | 3 % del día | 173 % del día |
| Primera carga de técnicos | 14.634 registros, 0,7 MB | 0,2 % | 29 % |
| 300 averías que cambian, 50 teléfonos (supuesto) | 15.000 entregas, unos 7 MB | 2 % | 30 % |
| Lo mismo con 200 teléfonos | 60.000 entregas, unos 28 MB | 8 % | 120 % |

Los registros y tamaños salen de la exportación de julio de 2026. Las averías diarias son un supuesto y no incluyen la sobrecarga de conexión.

- **A favor de Firestore:** filtra por varios campos a la vez y trabaja sin conexión en la web. La app ya resuelve lo primero con índices y lo segundo con Room y Dexie.
- **En contra:** migrar obliga a mantener las dos bases hasta que todos los teléfonos actualicen, y a reescribir funciones, reglas y sincronización.

Distribución recomendada:

1. **Averías, luminarias, programación, planillas, inventario y vehículos:** Realtime, como hoy. Cambian durante el día y deben llegar al instante.
2. **Medidores, técnicos, localizaciones y materiales:** Realtime por ahora, con la marca `_meta`, que evita volver a bajarlos. Si algún día se instalan más de 30 teléfonos nuevos, los medidores superan la cuota diaria. Entonces conviene publicarlos como un archivo comprimido por subregión.
3. **Fotos de evidencia:** Cloud Storage cuando se compartan, nunca dentro de la base.
4. **Doce bases:** la cuota se aplica por proyecto, así que dividirlas no la multiplica. Al volver a subirlas conviene dejar cuatro: operación, catálogos, personas y planillas. Son menos conexiones por teléfono y menos reglas.
5. **Firestore:** reconsiderarlo solo si la jefatura necesita consultas históricas de todo el país por varios filtros, y únicamente para esos resúmenes.

Fuentes: [precios](https://firebase.google.com/pricing), [cobro de Firestore](https://firebase.google.com/docs/firestore/pricing), [comparación oficial](https://firebase.google.com/docs/database/rtdb-vs-firestore).

## 0. Re-auditoría completa y plan de estabilización — 2026-12-23 (v1.2.0)

Recorrido por pantallas, sincronización, base local, Cloud Functions, manifiesto y publicación. Los hallazgos salen de leer el código; el estado indica si la corrección está en v1.2.0. Las secciones siguientes son el historial anterior.

### 0.1 Cierres inesperados

| Hallazgo | Estado |
|---|---|
| 213 corrutinas sin manejador: un fallo de red o de datos cerraba la app | ✅ `diagnostics/ErrorReporter` registra el error y avisa en pantalla |
| Mapa de averías, selector de coordenadas, Localización, Inicio y Averías usaban la vista después de cerrarse | ✅ |
| Localización fallaba con poca memoria o al guardar estado si estaba en la pila de navegación | ✅ |
| "Descargo de material" se cerraba cuando Android recreaba la pantalla | ✅ |
| Lecturas ETM ausentes (`!!`, `NaN`) | ✅ |
| Filas o nodos con un tipo de dato inesperado detenían la sincronización de Programación | ✅ se omite el nodo y se registra |

### 0.2 Pérdida o corrupción de datos

| Hallazgo | Estado |
|---|---|
| **Programación:** iniciar, finalizar, reabrir o cancelar se escribía en una ruta que nadie lee; el siguiente sync revertía el avance | ✅ ruta correcta, guardado local primero y reintento |
| **Programación:** crear sin señal informaba error con el envío en cola; al reintentar se duplicaba la orden | ✅ mismo id en cada intento |
| **ETM:** sin señal, el diálogo esperaba para siempre y bloqueaba Averías | ✅ |
| **ETM:** cerrar el registro de ayer lo anotaba en hoy; registrar un mantenimiento reabría el día | ✅ |
| **Perfil:** guardar reemplazaba el nodo completo y borraba el token de notificaciones | ✅ actualiza solo sus campos |
| **Materiales:** volver a guardar una avería descontaba el material otra vez | ✅ solo la diferencia |
| **Materiales:** el consumo escribía en el catálogo nacional | ✅ eliminado |
| **Averías:** un push previo a la primera descarga impedía bajar la región completa | ✅ marca de sincronización propia |
| **Administración:** el id "máximo + 1" podía sobrescribir localizaciones de otra subregión | ✅ |
| **Vehículo:** las horas de maquinaria se guardaban como kilómetros; un km local menor podía pisar el remoto | ✅ |
| **Evidencias:** fotos en caché, que Android puede borrar | ✅ almacenamiento propio |
| **Evidencias:** solo existen en el teléfono que las tomó; supervisor y cuadrilla no las ven entre sí | ⏳ requiere Storage y reglas |

### 0.3 Consumo de Firebase

| Hallazgo | Estado |
|---|---|
| Resolver el nombre de un nodo descargaba el nodo entero (medidores: catálogo nacional) | ✅ consulta `shallow` con caché de 7 días |
| Cada dirección calculada en un teléfono se subía con fecha nueva: todos volvían a bajar la avería | ✅ solo local |
| Cada consumo de material invalidaba el catálogo en todos los teléfonos | ✅ |
| Cada kilometraje hacía descargar la flota completa | ✅ solo vehículos modificados |
| Averías observaba y convertía toda la tabla en el hilo principal | ✅ segundo plano; Inicio y mapa usan consultas acotadas |
| Sondeo de red continuo también en segundo plano | ✅ cada 60 s y solo en primer plano |
| `syncAveriasYNotificar` leía y reescribía el snapshot 720 veces al día aunque no hubiera cambios | 🟡 corregido en código, **sin desplegar** |
| Una avería pendiente sin destinatarios hacía descargar todos los perfiles cada 2 min | 🟡 igual |
| Una respuesta vacía del ICE borraba el snapshot y re-notificaba todo | 🟡 igual |

La función se comprobó con una simulación local (RTDB, FCM y API falsos): con datos iguales pasa de reescribir el snapshot y leer perfiles a una lectura de ~60 bytes y ninguna escritura. No se ha medido el consumo real en producción.

### 0.4 Seguridad y plataforma

| Hallazgo | Estado |
|---|---|
| Permisos sin uso real: todos los archivos y ubicación en segundo plano | ✅ retirados |
| Login, Registro y pantalla principal abiertas a otras apps; copia de seguridad en la nube con datos de clientes | ✅ |
| `sendReport` y el aviso a supervisores aceptaban llamadas sin sesión; códigos con generador no criptográfico y sin espera | 🟡 corregido, **sin desplegar** |
| Reglas de las bases RTDB (ver A4) | 🔴 pendiente, prioridad 1 |
| Claves de Google en el repositorio | 🔴 restringir en la consola por paquete y firma |
| Datos y logs antiguos en el historial de Git | ⏳ requiere reescribir el historial |

### 0.5 Deuda que sigue abierta

- Planillas/PM sin conectar (A2, A3).
- Clases muy grandes: `AveriaDetalleBottomSheet`, `FirebaseSyncManager`, `RoomRepository`, `ReportesViewModel`.
- `fallbackToDestructiveMigrationFrom` no cubre esquemas anteriores al 23.
- Sin minificar: Apache POI exige reglas R8 y pruebas propias.
- `targetSdk 34`: subirlo requiere revisar los márgenes de borde a borde en cada pantalla.
- El cambio de medidor hecho sin señal puede no llegar al catálogo si Android cierra la app antes de reconectar.

### 0.6 Plan por fases

| Fase | Objetivo | Criterio de salida |
|---|---|---|
| **1. Contener** | Publicar v1.2.0; desplegar las funciones corregidas; reglas RTDB por instancia, con lectura y escritura solo para sesiones válidas | Ninguna base responde sin sesión; ciclo sin cambios < 1 KB |
| **2. Medir** | Crashlytics o recepción de los informes de `ErrorReporter`; alerta de presupuesto en Firebase | Sesiones sin cierres ≥ 99,5 % durante 14 días |
| **3. Completar** | Evidencias en Storage; índice por región para el delta de averías; decidir si Planillas se conecta o se retira | Una foto tomada en un teléfono se ve en otro |
| **4. Asegurar** | Pruebas de `AveriasRepository`, migraciones de Room y Programación; CI en cada cambio | Ningún merge sin compilación, lint y pruebas |
| **5. Simplificar** | Dividir las clases gigantes por dominio; activar R8; `targetSdk 35+` | Ningún archivo nuevo sobre 600 líneas; APK bajo 25 MB |

### 0.7 Verificación

- Compilación debug y release, 10 pruebas unitarias y lint sin errores.
- `PantallasTest` (emulador API 36): los 17 destinos de navegación abren, se recrean y se cierran sin fallos ni `FATAL EXCEPTION` en Logcat. Bienvenida, Login y Registro, además, con rotación y modo oscuro.
- **Sin probar:** flujos con sesión iniciada y datos reales, escrituras contra Firebase, notificaciones, actualización desde v1.1.0 y equipos físicos.

---

Fecha: 2026-07-08. Metodología: lectura directa de los archivos de arquitectura crítica (Room, sync, Firebase, Cloud Functions, reglas de seguridad), análisis estático dirigido (grep de patrones de riesgo: `TODO`, `runBlocking`, `!!`, `GlobalScope`, credenciales, listeners sin liberar) y verificación cruzada contra el proyecto `Tecniapp web` para hallazgos de integración. Todos los hallazgos listados aquí fueron **verificados leyendo el código real**, no son suposiciones genéricas.

Convención de severidad: 🔴 Crítico (rompe funcionalidad, seguridad o integridad de datos) · 🟠 Alto (bug real o riesgo serio) · 🟡 Medio (deuda técnica que hay que planear) · ⚪ Bajo (limpieza/estilo).

> **📋 Estado de remediación (2026-07-08):** varias correcciones ya se ejecutaron. Ver **`log.md`**
> para el registro cronológico. Resumen: ✅ B6 (código muerto), B4 (PmDatabase singleton), B5
> (runBlocking), B3 (logging gateado), A5 (password texto plano), C5 (contadores de progreso). ✅
> parte segura de A7 (índice Git limpio) + A8. ⏸️ Diferidos: A2/A3 (PM, bloqueado por rebuild de
> Firebase), C3 (enum, refactor de persistencia), B1/B2/D1/D2 (clases Dios), B9 (tests). 🔴 A4
> **agravado**: se descubrió que **7 de 12 bases estaban abiertas al público** (no solo "sin reglas
> versionadas"); el usuario re-subirá las bases para rediseñarlas (ver `log.md` §A4).

> **🔎 Nota de re-auditoría independiente (2026-07-08, tarde/noche):** se releyó el código real para
> verificar —sin dar nada por hecho— cada hallazgo que `log.md` reporta como resuelto. B3, B4, B6 y A5
> quedaron **confirmados** tal cual se describen. A4 quedó **confirmado y es peor** de lo que este
> documento decía originalmente. A2/A3 siguen diferidos por decisión del usuario. Se agregó el
> **Hallazgo A9** (nuevo, §1.1) — 13.8 GB/mes de descarga en Averías, probablemente el problema al que
> te referías con "descargas masivas de Firebase Realtime": el diagnóstico es sólido y el fix ya está
> escrito, pero **todavía no se ha probado en un dispositivo real ni desplegado**.

> **📋 Actualización 2026-07-09 (sesión de consumo/Spark-Blaze):** A9 verificado en dispositivo real,
> A10 (auto-actualización firmada) publicado y funcionando, A11 (PII en historial de git) purgado.
> Nuevo **Hallazgo A12** (§1.4): auditoría completa de consumo/eficiencia — se confirmó que el
> patrón delta-sync de A9 nunca se extendió a técnicos/materiales/medidores/catálogos, y se
> descartó volver al plan Spark (bloqueos estructurales: 1 sola RTDB permitida vs. 12 en uso, y
> Cloud Functions no se pueden desplegar en Spark). **Decisión tomada: quedarse en Blaze,
> manteniendo el consumo real por debajo de las cuotas gratuitas.** Se ejecutó el plan de 5 fases
> (código listo y compila; servidor — 3 Cloud Functions nuevas + siembra de `_meta` — diferido al
> rebuild de las 12 RTDB que el usuario ya tenía planeado). Nuevo **Hallazgo A13** (§1.5): las
> notificaciones de Averías tienen hasta 5 min de margen de detección en el servidor (aunque la
> propagación al teléfono es casi instantánea) — mejora propuesta (event-driven) agrupada con el
> mismo despliegue de Cloud Functions de A12.

---

### 0.9 Rediseño — v1.3.0 (2026-12-23)

| Hallazgo | Estado |
|---|---|
| Menú lateral más barra inferior: dos navegaciones para lo mismo | ✅ una sola, con riel en horizontal y tableta |
| Texto desde 9sp, botones de 36dp, sombras y degradados distintos por pantalla | ✅ sistema único |
| Colores escritos a mano: contraste insuficiente de noche | ✅ tokens de día y noche; los pares principales revisados superan 4.5:1 |
| La tarjeta de avería mostraba todos los datos y descargaba un mapa por fila | ✅ resumen, y el mapa solo al abrir "Más datos" |
| Planillas sigue sin lógica conectada | ⏳ ver hallazgo A2 |
| Cloud Functions optimizadas | ✅ desplegadas el 2026-12-23 y ejecutándose (registros revisados) |

## 0. Resumen ejecutivo

El módulo de **Averías** es, con diferencia, la parte más madura y activamente mantenida del proyecto (sync activo, notificaciones, PDF, mapa) — y también la que generó el problema más costoso detectado (Hallazgo A9: 13.8 GB/mes de descarga). Situación actual, tras la primera ronda de correcciones y esta re-auditoría:

1. **Resuelto y verificado:** logging de diagnóstico en producción (B3), singleton de `PmDatabase` (B4), contraseña en texto plano (A5), código muerto (B6), documentación de contadores hardcodeados (C5).
2. **Diagnosticado y con fix escrito, pendiente de probar en un dispositivo real:** el consumo excesivo de descarga de Firebase en Averías (Hallazgo A9, nuevo) — la causa más probable de "las descargas masivas" que motivaron esta ronda de trabajo. También hay avance parcial (visibilidad, no eliminación) en los fallbacks de escaneo completo de localizaciones/medidores (C4).
3. **Confirmado y agravado:** la gobernanza de seguridad de Firebase (Hallazgo A4) — no son ~9 bases sino **12**, y **7 de ellas estaban completamente abiertas al público** sin autenticación. El usuario decidió reconstruir esas bases desde cero en vez de parchear las actuales.
4. **Diferido por decisión explícita:** completar el módulo de Programación/Planillas (A2/A3) — bloqueado porque su base de datos remota es una de las que se van a reconstruir, y porque decidir Android-RTDB-vs-Web-Firestore es parte de ese mismo rediseño.
5. **Deuda técnica aún pendiente (sin tocar):** `RoomRepository` y `FirebaseSyncManager` siguen siendo "clases Dios" (1554 y 1944 líneas) — el usuario decidió explícitamente posponer ese refactor grande para una sesión dedicada, priorizando fixes seguros primero.

Ninguno de estos puntos es "cosmético" — todos afectan directamente la confiabilidad, el costo operativo y la capacidad de mantenimiento del proyecto. Ver `log.md` para el detalle cronológico completo de cada cambio ya ejecutado.

---

## 1. Hallazgos críticos y de alto impacto (arquitectura / integración)

### 🔴 A1 — La documentación del proyecto estaba desactualizada respecto al schema real
El `CLAUDE.md` anterior afirmaba `AppDatabase` en schema **v27** y "migraciones v24→v27 deben preservarse". El código real (`Database/room/AppDatabase.kt`) está en **`SCHEMA_VERSION = 31`**, con migraciones explícitas hasta 30→31 (tabla `reporte_generado`). El panel de administración web (`Admin.tsx`) también hardcodea `'2.7.0 (schema v27)'`. Este tipo de deriva documental es exactamente lo que hace que un "segundo cerebro" deje de ser confiable — cualquier decisión tomada asumiendo v27 (p. ej. qué columnas existen) sería incorrecta.
**Acción:** ya corregido en el `CLAUDE.md` nuevo. Recomendado: automatizar (script o CI) que compare `SCHEMA_VERSION` contra lo que se documenta/expone en el panel web, para que no se repita.

### 🔴 A2 — El módulo de Programación/Planillas (PM) está desconectado de su propia UI
Evidencia:
- `ui/planillas/viewmodel/PlanillasViewModel.kt`: los 4 métodos de negocio (`refresh`, `generatePdf`, `retrySync`, `openPlanilla`) son cuerpos vacíos con comentarios `// TODO: cargar desde Room...`, `// TODO: disparar generación de PDF...`, etc. **Cero llamadas** a `OperacionRepository` o a cualquier DAO de `PmDatabase`.
- `PmSyncScheduler.enqueue(...)` (el único punto que agenda `PmSyncWorker`) **no es invocado desde ningún otro archivo del proyecto** (verificado con búsqueda global). El worker solo correría si algo lo encola, y nada lo encola.
- `pm/repository/PlanillaStorageUploader.kt`: la única implementación existente es `FakePlanillaStorageUploader`, que no sube el PDF a ningún storage real — solo devuelve `file://<ruta local>` como si fuera una URL remota. Si algún día se conecta la UI, el PDF "subido" seguirá siendo un archivo que solo existe en el teléfono que lo generó.
- Los Fragments de la carpeta (`ActivityGroupsManagerFragment`, `PlanillaDetailFragment`, `PlanillasHomeFragment`, `WorkLogsDetailFragment`, `WorkLogEditBottomSheet`) tienen comentarios `// TODO: conectar ViewModel...`, `// TODO: reintentar sync`, `// TODO: compartir PDF`, `// TODO: abrir visor PDF`, `// TODO: navegar a WorkLogsDetail`.

**Impacto:** el módulo aparece en la navegación (`nav_planillas.xml`) pero es, en la práctica, una demo sin funcionalidad real conectada. Cualquier tiempo de desarrollo dedicado a "mejorar" la UI de planillas sin antes cablear esto es tiempo perdido.
**Acción recomendada:** decidir explícitamente si el módulo PM se termina (conectar ViewModel ↔ Repository ↔ Scheduler, implementar un `PlanillaStorageUploader` real contra Firebase Storage) o se elimina del repo/navegación para no confundir a futuros desarrolladores.

### 🔴 A2/A3 — Estado: ⏸️ DIFERIDO (decisión registrada 2026-07-08)
El usuario decidió "terminar" el módulo PM, pero se identificó una dependencia dura: su destino remoto (`tecniapp-ice-planilla`) es una de las 12 bases que el usuario va a **eliminar y volver a subir** para rediseñar su estructura (ver Hallazgo A4 actualizado). Cablear la UI ahora contra una base que va a desaparecer sería trabajo desechable, y la decisión de tecnología única con la web (Hallazgo A3) es precisamente algo que debe resolverse como parte de ese rediseño. **Se difiere explícitamente** hasta después del rebuild de Firebase. Lo único que se adelantó (no desechable): el singleton de `PmDatabase` (Hallazgo B4, ya resuelto), que es precondición para cablear la UI sin doble instancia de Room. Ver `log.md` §Fase 3 para el plan detallado de 5 pasos a retomar.

### 🔴 A3 — Planillas usa dos tecnologías de base de datos distintas entre Android y Web
`OperacionRepository.kt` (Android) escribe a **Firebase Realtime Database** (`https://tecniapp-ice-planilla.firebaseio.com/`, rutas `pm_operacion/{region}/{subregion}/...`). `Tecniapp web/src/pages/Planillas.tsx` lee de **Cloud Firestore**, colección `pm_planillas` (`collection(db, 'pm_planillas')`). Se verificó `functions/index.js` completo: no existe ninguna Cloud Function que sincronice/replique datos entre esa RTDB y Firestore. **Estas dos implementaciones no pueden ver los datos de la otra bajo ninguna circunstancia actual.**
**Impacto:** aunque se resolviera el Hallazgo A2 (conectar la UI de Android), las planillas generadas desde el teléfono seguirían sin aparecer nunca en la web, y viceversa. Este es el hallazgo más importante para el objetivo del usuario de "que la web funcione con las mismas bases de datos que Android".
**Acción recomendada:** elegir una sola tecnología (recomendado: Firestore, por su modelo de consultas más rico para reportes tipo planilla) y reescribir el lado que no la use, o construir un puente explícito (Cloud Function `onValueWritten` en RTDB → escribe a Firestore).

### 🔴 A4 — Reglas de seguridad de Firebase — **AGRAVADO Y VERIFICADO (2026-07-08 tarde)**
Con acceso directo al CLI de Firebase se hizo lo que este documento no pudo hacer originalmente por falta de acceso: **enumerar las bases reales**. Resultado: **son 12 instancias RTDB, no 9** (además de las documentadas existen `tecniapp-ice-inventario`, `-luminarias`, `-ordenes` y `-programacion` como bases propias, no nodos del default). Se exportaron las reglas desplegadas de las 12 vía REST (`/.settings/rules.json`).

**El hallazgo real es peor de lo que este documento estimaba:** **7 de las 12 bases estaban completamente ABIERTAS al público** (`".read": true, ".write": true`, sin `auth`) — `default-rtdb` (que incluye `usuarios` con PII y `Medidores`), `inventario`, `luminarias`, `materiales`, `ordenes`, `personal` y `planilla`. Cualquier persona en Internet, sin autenticarse, podía leer **y sobrescribir o borrar** esos datos. Solo `tecniapp-ice` y `datosgenerales` (`auth != null`), `averias` (cerrada + reglas en `/averias`) y `user` (por-uid + validaciones) estaban razonablemente protegidas; `programacion` estaba bloqueada por completo (`false`/`false` — a revisar si el módulo la usa).

**Decisión del usuario:** estas bases son consideradas legacy — serán **eliminadas y vueltas a subir** para rediseñar su estructura y reglas desde cero. En consecuencia, **no se desplegó** el endurecimiento de reglas ya preparado (hubiera sido trabajo sobre bases que van a desaparecer), y se removió el `database.rules.json` huérfano (no correspondía a la estructura real de ninguna base desplegada) junto con el bloque `database` de `firebase.json`/`.firebaserc`. **Las 12 instancias en producción siguen exactamente como estaban** (7 abiertas) hasta que el usuario las reconstruya — este es el pendiente de mayor riesgo del proyecto ahora mismo.
**Próximo paso (cuando el usuario suba las bases nuevas):** exportar su estructura, diseñar reglas por instancia (mínimo `auth != null`, idealmente por rol/uid) y no repetir el patrón de "abierta por defecto". Detalle completo y lista exacta de bases en `log.md` §Fase 2.

---

<details>
<summary>Texto original del hallazgo (contexto histórico, antes de tener acceso CLI)</summary>

`firebase.json` solo declara reglas (`database.rules.json`) para los targets `default` y `localizaciones`. Las otras bases activamente usadas por la app — `tecniapp-ice-user`, `tecniapp-ice-datosgenerales`, `tecniapp-ice-personal`, `tecniapp-ice-materiales`, `tecniapp-ice-averias`, `tecniapp-ice-planilla`, más los nodos de inventario/luminarias — **no tienen reglas versionadas en este repositorio**. No se puede confirmar desde el código si están protegidas por reglas configuradas manualmente en la consola de Firebase (fuera de control de versiones) o si dependen de las reglas por defecto.
Además, dentro del propio `database.rules.json`, el control de rol (`root.child('roles').child(auth.uid).child('isAdmin')`) solo se aplica al campo `km_actual` de vehículos; el resto del árbol es `".read"/"​.write": "auth != null"` — es decir, **cualquier usuario autenticado (un técnico cualquiera) puede escribir en cualquier ruta no restringida explícitamente**, incluyendo datos de otros vehículos, agencias, etc. El control de admin/supervisor que se ve en la UI (`isAdmin`, `LuminariasPermissions`, etc.) es **solo del lado del cliente**.
**Impacto:** un usuario técnico con la app modificada (o simplemente usando la API REST de Firebase con su propio token) podría escribir o borrar datos fuera de su alcance normal.
**Acción recomendada:** (1) exportar y versionar en este repo las reglas reales de las 9 bases (`firebase database:get`/consola), (2) mover el control de "quién puede escribir qué" del cliente a las reglas de seguridad, al menos para operaciones destructivas (borrar vehículo, borrar localización, editar usuarios ajenos).

</details>

### ✅ A5 — Cambio de contraseña en texto plano — **RESUELTO (verificado 2026-07-08 tarde)**
`User/UserFragment.kt` (línea ~491) construía el usuario actualizado con `password = if (newPassword.isNotEmpty()) newPassword else user.password`, y `UserEntity` tenía un campo `password` que se persistía en Room/Firebase. Si esto reflejaba la contraseña real de la cuenta, se estaba guardando en texto claro en Room y en Firebase Realtime Database, fuera del sistema de Firebase Auth.

**Estado verificado:** se confirmó que el login/registro nunca usaron `UserEntity.password` para autenticar (siempre `FirebaseAuth.signInWithEmailAndPassword`); el único leak real era en `UserFragment.persistUserRemote(...)`. Se corrigió: `UserFragment.kt` ya no copia la contraseña al `UserEntity` al guardar perfil (`password = null`) y `persistUserRemote` sanitiza (`copy(password = null)`) antes de escribir a Firebase como defensa en profundidad; `FirebaseSyncManager` ya no rehidrata `password` desde Firebase; y `Database/entities/UserEntity.kt` marca el campo `@Deprecated` con un comentario explícito que referencia este hallazgo (verificado directamente en el archivo). Se comprobó con `firebase database:get /usuarios` que los 4 usuarios reales en producción **no tenían** el campo `password` — no hubo nada que purgar. Pendiente menor: dropear la columna físicamente en una migración Room v32 dedicada (hoy solo está deprecada, no eliminada, para no arriesgar una migración sin poder compilar/probar en el momento).

### 🟡 A6 — Duplicidad de bases "localizaciones"
`firebase.json` declara un target `localizaciones` separado del `default`, apuntando a `tecniapp-ice` (vs. `tecniapp-ice-default-rtdb` del default). Sin embargo, en el código Android (`RoomRepository`/`FirebaseSyncManager`) las localizaciones/medidores/pueblos se leen todos de la base default. No quedó evidencia en este repo de qué usa realmente el target `localizaciones` — puede ser un remanente de una migración anterior.
**Acción recomendada:** confirmar en la consola de Firebase si `tecniapp-ice` (el target `localizaciones`) tiene tráfico real; si no, eliminar el target de `firebase.json` para no dejar ambigüedad.

### ✅ A7 — Historia de Git mezclada entre los dos proyectos — **RESUELTO (2026-07-09)**
**Commit `edafc6b0`** (115 archivos, −30.972 líneas): los 113 archivos de `Tecniapp web/` sacados del índice de este repo con `git rm -r --cached`, `.gitignore` ampliado con `Tecniapp web/` completo. El `git status` ya no muestra las ~700 líneas de "deleted". Commit en `master`.

**Reevaluación de "secretos expuestos":** se revisó el contenido real del `.env` en el historial (commit `951c83fa`) y solo contiene variables `VITE_*` (API key de Firebase Web, URLs de RTDB, clave de Google Maps) — son **públicas por diseño** (Vite las embebe en el bundle del navegador; cualquier visitante de la web ya las recibe) y **no incluyen** ninguna service-account ni clave privada. Por tanto, reescribir el historial compartido de GitHub (`git push --force`, irreversible) para purgar valores que ya son públicos se considera **desproporcionado** frente al riesgo real. Recomendación actualizada: no reescribir historial; en su lugar restringir la clave de Google Maps por dominio/referrer en Google Cloud Console, y confiar en que el rebuild de Firebase que hará el usuario (ver A4) ya renueva el entorno.

<details>
<summary>Texto original del hallazgo</summary>

`git log` de este repositorio muestra commits como `"CARGA DE WEB"` (×4) y `"merge(master): fusionar rama master con cambios-desde-Claude-movil"`, y `git ls-files` confirma que **113 archivos bajo `Tecniapp web/...` están indexados dentro de este mismo repositorio Git** (incluyendo `Tecniapp web/.env`, con credenciales de Firebase reales, y `Tecniapp web/dist/...`, artefactos de build). Al mismo tiempo, la carpeta `Tecniapp web` en disco **ya no vive dentro de este repositorio** (es una carpeta hermana sin `.git` propio), por lo que `git status` marca esos ~700 archivos como "deleted" permanentemente. Adicionalmente se detectó un `index.lock` de Git que no se pudo eliminar por permisos, señal de que hay un proceso de Git colgado o de un problema de permisos del sistema de archivos.
**Impacto:** (1) el historial de Git de este repo contiene secretos del proyecto web (API keys de Firebase) que probablemente ya no deberían estar en ningún historial; (2) el proyecto web, tal como existe hoy en disco, **no tiene control de versiones propio** — no hay forma de revertir cambios, ver diffs o colaborar con seguridad; (3) el `git status` de 700+ líneas hace prácticamente imposible ver cambios reales nuevos en este repo a simple vista.
**Acción recomendada:** (1) inicializar un repositorio Git propio para `Tecniapp web` cuanto antes; (2) en este repo, hacer `git rm -r --cached "Tecniapp web"` y añadir `Tecniapp web/` a `.gitignore` (ya casi está, falta el `git rm` para que el índice se limpie) o, si se prefiere, rotar todas las credenciales de Firebase del `.env` que quedaron expuestas en el historial y purgarlo con `git filter-repo`/BFG; (3) resolver el `index.lock` (verificar que no haya un proceso de Git/Android Studio bloqueándolo y que los permisos del `.git` sean correctos).

</details>

### 🟡 A8 — Secretos y configuración commiteados — reevaluado junto con A7
`git ls-files` confirma que `app/google-services.json` está commiteado. Para un repositorio privado esto es una práctica común y de bajo riesgo (las claves ahí están restringidas por `package_name`/SHA-1). Sin cambios de código aquí; la reevaluación de riesgo real (credenciales `VITE_*` públicas por diseño, sin service-account) se documentó en el Hallazgo A7 de arriba.

---

## 2. Deficiencias de código (calidad, mantenibilidad)

### 🟠 B1 — `RoomRepository` es una "clase Dios" (1554 líneas, ~15 responsabilidades)
Mezcla en una sola clase: vehículos + bitácora, medidores, localizaciones, inventario, luminarias, sincronización de catálogos, sincronización de subregión completa (con progreso), realtime listeners de Firebase, y utilidades de estimación de bytes descargados. Cualquier cambio en un dominio (p. ej. inventario) obliga a tocar un archivo que también controla vehículos y sync completo, con alto riesgo de romper algo no relacionado y dificultando los tests unitarios (no hay forma de testear "inventario" sin instanciar todo lo demás).
**Recomendación:** dividir en repositorios por dominio (`VehiculoRepository`, `MedidorRepository`, `InventarioRepository`, `LuminariaRepository`, `SyncCatalogoRepository`) que compartan `AppDatabase` y `FirebaseSyncManager` por inyección, no por composición interna.

### 🟠 B2 — `FirebaseSyncManager` es la clase más grande del proyecto (1944 líneas)
Concentra: acceso a las 9 instancias RTDB, parsing manual de `DataSnapshot` (con múltiples variantes de nombres de campo por retro-compatibilidad: `stringChildAny`, `longChildAny`, `intValueAny`...), normalización de claves de agencia (incluye una función `fixCommonMojibake` para arreglar codificación de caracteres corrupta — señal de que hubo/hay datos con problemas de encoding en Firebase), y listeners realtime. 37 llamadas a `Log.*` dentro de un solo archivo.
**Recomendación:** separar por dominio igual que B1; extraer el parsing de snapshots a mappers dedicados y testeables; investigar y corregir en origen el problema de mojibake en vez de compensarlo en cada lectura.

### ✅ B3 — Logging de diagnóstico masivo dejado en producción — **RESUELTO (verificado 2026-07-08 tarde)**
Se cuentan decenas de líneas `Log.i(TAG, "[INV_DIAG]...")`, `[LUM_SYNC]...`, `[SYNC_SUBREGION]...`, `[SYNC_FLOW]...` en `RoomRepository`, `Synchronizer` y `FirebaseSyncManager`, con formato de "tags" propios de una sesión de debugging intensiva que nunca se retiró. No es solo ruido: en producción esto es I/O y construcción de strings innecesaria en rutas calientes de sincronización (concatenación de strings en cada iteración de medidores, por ejemplo).
**Recomendación:** introducir un logger con niveles configurables (p. ej. Timber) y un `BuildConfig.DEBUG` gate, o eliminar los logs de diagnóstico ad-hoc una vez confirmado que los bugs que motivaron cada uno están resueltos.

**Estado verificado:** se creó `Database/sync/SyncLog.kt` — un logger propio que envuelve `android.util.Log` y filtra `v/d/i` por `BuildConfig.DEBUG` (no se ejecutan en builds de release), manteniendo `w`/`e` siempre activos para diagnóstico de fallos reales. Se confirmó por conteo exacto que **las tres clases afectadas ya no tienen ninguna llamada directa a `Log.*`**: `FirebaseSyncManager.kt` (0 `Log.*`, 37 `SyncLog.*`), `RoomRepository.kt` (0 `Log.*`, 46 `SyncLog.*`) y `Synchronizer.kt` (0 `Log.*`, 14 `SyncLog.*`). Migración completa y correcta. No se detectaron otros archivos con el mismo patrón de logging ad-hoc masivo fuera de estos tres.

### ✅ B4 — `PmDatabase` sin patrón singleton — **RESUELTO (verificado 2026-07-08 tarde)**
`AppDatabase.getInstance(context)` es un singleton clásico con doble-check locking. `PmDatabase`, en cambio, se instanciaba con `Room.databaseBuilder(...).build()` **directamente dentro de `PmSyncWorker.doWork()`**, sin singleton, y se cerraba al final del worker.

**Estado verificado:** se leyó directamente `pm/room/PmDatabase.kt` — ahora tiene un `companion object` con `getInstance(context)` (mismo patrón `@Volatile` + doble-check locking que `AppDatabase`, con comentario que referencia este hallazgo). `PmSyncWorker` ya no abre/cierra su propia instancia. Esto elimina el riesgo de dos handles de Room sobre el mismo `.db` y es precondición para cuando se conecte la UI del módulo PM (Hallazgo A2, diferido).

### 🟡 B5 — Uso de `runBlocking` dentro de funciones `suspend`/coroutines — **RESUELTO según `log.md` (no re-verificado línea por línea en esta sesión)**
Encontrado originalmente en `RoomRepository.startRealtimeSyncForScope`, `FirebaseSyncManager` (línea ~1234) y `ReportesViewModel` (3 sitios). `log.md` registra que los 3 sitios se reemplazaron por llamadas `suspend` directas (la función `runBlockingUserContext()` de `ReportesViewModel` pasó a `suspend fun obtenerUserContextOrNull()`) y que `grep runBlocking **/*.kt` da 0 coincidencias, validado además con `./gradlew compileDebugKotlin` exitoso. Recomendado como parte de la verificación final: confirmar con un build real que no quedan llamadas no-`suspend` a las funciones que cambiaron de firma.

### ✅ B6 — Código muerto — **RESUELTO (verificado 2026-07-08 tarde)**
- `Database/sync/SyncWorker.kt` — **confirmado eliminado** del árbol de trabajo (ya no existe en disco).
- `functions/mail/mailer.js` (+ carpeta `functions/mail/`) — **confirmado eliminado**.
- `pm/sync/PmSyncScheduler.kt` — **conservado deliberadamente** (decisión registrada): aunque hoy no se invoca, se cableará cuando se retome el módulo PM (Hallazgo A2/A3, diferido), así que no se trata como código muerto a eliminar.
- `FakePlanillaStorageUploader` — sigue como implementación de relleno (ver A2/A3); no se toca hasta que se decida la tecnología de datastore del módulo PM.

### ⚪ B7 — Naming inconsistente entre "programación" (módulo Room v26) y "planillas/PM"
Existen dos sistemas de "trabajo asignado a técnicos" con nombres que se pisan: `ui/programacion/*` (sobre `AppDatabase`, entidad `ProgramacionEntity`, activo) y `ui/planillas/*` + `pm/*` (sobre `PmDatabase`, módulo nuevo, desconectado — Hallazgo A2). Para alguien nuevo en el proyecto (o para Claude en una sesión futura) es fácil confundir cuál es cuál.
**Recomendación:** documentar explícitamente (ya se hizo en `CLAUDE.md` §5.9/5.10) o, mejor, renombrar uno de los dos para que los nombres no se solapen conceptualmente.

### ⚪ B8 — `!!` (non-null assertion) — 40 ocurrencias en el proyecto
No es alarmante en volumen, pero cada una es un `NullPointerException` potencial en producción sin mensaje descriptivo. Recomendado revisar puntualmente (no se listan todas aquí por espacio) y reemplazar por `checkNotNull(x) { "mensaje explicando por qué no debería ser null" }` donde el null realmente no debería ocurrir, o por manejo explícito donde sí puede ocurrir.

### ⚪ B9 — Tests prácticamente inexistentes
`app/src/test` y `app/src/androidTest` existen como carpetas pero no se detectó una suite de pruebas real acorde al tamaño del proyecto (~230 archivos Kotlin, dominios de negocio complejos con reglas de mantenimiento, normalización de subregiones, merges de vehículos, etc. — exactamente el tipo de lógica que más se beneficia de tests unitarios). La ausencia de tests es lo que permite que bugs como el de "planillas en dos bases distintas" (A3) o "PM desconectado de su UI" (A2) lleguen tan lejos sin detectarse.
**Recomendación:** priorizar tests unitarios sobre lógica pura sin Android (normalizadores, mergers, `RetryPolicy`, `IdGenerator`) antes que tests de UI — dan el mayor retorno por esfuerzo.

---

## 3. Deficiencias de lógica (riesgos funcionales concretos)

### 🟠 C1 — Persistencia offline de Firebase deshabilitada selectivamente "para prevenir OOM"
`TecniApp.enableFirebasePersistence()` habilita `setPersistenceEnabled(true)` solo para 4 de las 9 URLs de RTDB, con un comentario explícito: *"Evitamos persistencia local en nodos de alto volumen (medidores/localizaciones, inventario/averías/luminarias) para prevenir OOM al rehidratar caché SQLite de Firebase."* Esto confirma que en algún momento hubo problemas reales de memoria con el caché nativo de Firebase en los nodos más grandes (medidores puede tener decenas de miles de registros). La solución actual (deshabilitar persistencia ahí) es razonable como mitigación, pero significa que **esos dominios dependen 100% de que Room ya tenga los datos sincronizados**; si Room está vacío (instalación nueva) y no hay red en el primer arranque, esos módulos quedan sin datos hasta la próxima sincronización exitosa.
**Recomendación:** validar que la UI de esos módulos maneje explícitamente el estado "sin datos locales y sin red" con un mensaje claro, no solo una lista vacía.

### 🟠 C2 — Fusión de vehículos (`fusionarVehiculos`/`deduplicarVehiculos`) y de catálogos por comparación de igualdad completa de objeto
`RoomRepository.syncCatalogosGenerales`/`syncSubregion` deciden si actualizar un registro local comparando `local == remoto` (igualdad de `data class` completa). Esto significa que **cualquier diferencia, incluso en un campo irrelevante para la UI, dispara un re-escritura completa**, y a la inversa, si Firebase devuelve el mismo objeto pero Room tiene un campo local "mejorado" (p. ej. `kmActual` fusionado), la próxima sync remota podría no detectar que debe fusionar de nuevo si por casualidad el resto de campos coincide. La lógica de merge (`maxOf` de kilometraje, "preferir local si no vacío", etc.) está bien pensada pero **dispersa en al menos 3 sitios distintos** (`syncVehiculoDesdeFirebase`, `combinarVehiculosConLocales`, `fusionarVehiculos`) con reglas ligeramente distintas entre sí, lo que es una fuente probable de inconsistencias sutiles entre "qué gana" según por cuál camino de sync pasó el dato.
**Recomendación:** centralizar la política de merge de `VehiculoEntity` en una única función pura y testeada, usada por los 3 sitios.

### 🟡 C3 — `estado` de sync como `String` libre en el módulo principal vs `enum` en el módulo PM
`Database/sync/SyncStatus.kt` define constantes de texto (`"PENDING"`, `"SYNCED"`, etc. — inferido del uso de `syncState = "PENDING"` en `RoomRepository`/`VehiculoLogEntity`/`ProgramacionEntity`), mientras que `pm/model/SyncStatus.kt` es un `enum class` real. Usar strings libres para un campo de estado permite typos silenciosos (`"Pendiente"` vs `"PENDING"`) que compilan sin error y fallan solo en runtime/queries.
**Recomendación:** migrar el módulo principal al mismo patrón de enum + `TypeConverter` que ya existe y funciona en el módulo PM.

### ✅ C4 — Fallback "descarga completa y filtra en memoria" en localizaciones y búsqueda de medidores — **RESUELTO (2026-07-09)**
`FirebaseSyncManager.obtenerLocalizacionesPorPueblos` documenta explícitamente una "Estrategia 2 (fallback): descarga completa y filtra en memoria" cuando la estrategia indexada falla. Para una base con muchas localizaciones esto puede ser una descarga muy pesada (tiempo, datos móviles, memoria) disparada silenciosamente como fallback. Debe registrarse/alertarse cuándo se cae a este camino (ya hay `Log.w`, pero conviene además instrumentar con analytics para saber con qué frecuencia ocurre en producción).

**Estado final (2026-07-09):**
- `FirebaseSyncManager.obtenerLocalizacionesPorPueblos`: Estrategia 2 (fallback de full-scan) sigue existiendo con `SyncLog.w` cuando supera 10.000 registros — visible, pero no eliminada (la sincronización batch de `obtenerMedidoresPorLotes` y el conteo `?shallow=true` ya estaban bien diseñados).
- **`MedidorViewModel.confirmarRegistro`** (antes línea ~507): `buscarMedidorEnFirebase` → `buscarMedidorEnFirebaseLigero` ✅ (2026-07-09). Elimina el full-scan en el flujo de registro manual.
- **`AveriasViewModel.buscarMedidor`** (antes línea ~512): `buscarMedidorEnFirebase` → `buscarMedidorEnFirebaseLigero` ✅ (2026-07-09). Elimina el full-scan en la búsqueda de medidor de una avería.
- **`AveriasRepository.scopedAveriasQuery`**: eliminada ✅ (2026-07-09). Era código muerto (0 callers) que descargaba la BD de averías completa sin límite.
- Commit: `953563b5`. BUILD SUCCESSFUL verificado.
- `buscarMedidorEnFirebase` (con fallback) sigue existiendo en `FirebaseSyncManager` como función pública pero ya no tiene callers en el proyecto — candidato a eliminar o marcar `@Deprecated` en una limpieza futura.

### ✅ C5 — Contadores de progreso hardcodeados — **MITIGADO (verificado 2026-07-08 tarde)**
`SUBREGION_SYNC_STEPS = 5` y `BASE_EXTRA_STEPS = 2` en `Synchronizer`/`RoomRepository` están hardcodeados y deben mantenerse manualmente en sincronía con la cantidad real de pasos del método `syncSubregion`. Se verificó que ambos valores **sí coinciden** con los pasos reales actuales (5 `done += 100` en `syncSubregion`: agencias, pueblos, localizaciones, vehículos, medidores). No se convirtió a conteo dinámico (sería un cambio de diseño más amplio para un impacto ⚪ bajo), pero se documentó explícitamente el acoplamiento con comentarios en el código (`RoomRepository` y el `+3` de `SettingsFragment`, antes mágico, ahora nombrado `cacheResyncExtraSteps`) para que la próxima persona que agregue un paso sepa qué constante actualizar.

---

## 1.1 Hallazgo nuevo — ✅ A9 (bandwidth) — Consumo excesivo de descarga de Firebase RTDB en Averías — **RESUELTO Y VERIFICADO EN DISPOSITIVO (2026-07-09)**

**Este es, con datos reales, el hallazgo de mayor impacto económico y técnico detectado en todo el proyecto — y el que motivó la sesión de correcciones en curso.**

**Diagnóstico (verificado, investigación read-only):** el proyecto Firebase generó **~13.8 GB/mes de descarga** con solo ~6 MB de datos reales en la base de averías, lo que llevó el proyecto al plan de pago (Blaze) con un costo de ~$50. Causa raíz identificada con >99% de confianza:
- `AveriasSyncWorker` corre cada 15 minutos (`TecniApp.kt`) y llama a `AveriasRepository.pullFromFirebaseOnce()`, que **re-descargaba toda la región de averías completa en cada ejecución** (`orderByChild("region").equalTo(...)`), sin ninguna marca de agua/sync incremental.
- Además, `AveriasViewModel` dispara `AveriasSyncWorker.triggerNow()` (mismo pull completo) **después de cada escritura del usuario** — asignar, atender, cerrar, anular, revertir (6 call-sites distintos).
- La persistencia offline de Firebase está deshabilitada a propósito para el nodo de averías (`TecniApp.kt`, para evitar OOM — ver Hallazgo C1), así que cada uno de esos pulls iba directo al servidor sin ningún caché que lo abaratara.
- Matemática: ~2.880 pulls/mes × ~5-6 MB (la región es casi toda la base) ≈ 14-17 GB/mes — cuadra con lo observado.
- Hallazgo secundario: `scopedAveriasQuery()` en `AveriasRepository.kt` también descarga la base completa sin límite, pero **es código muerto** (sin ningún caller) — no contribuye al consumo real, pero es candidato a limpieza (Hallazgo B6).
- No se detectaron listeners de Firebase sin liberar (`removeEventListener` correcto en inventario/luminarias) — el problema no era una fuga de listeners, sino pulls completos y repetidos por diseño.

**Fix aplicado (verificado en el código real de `AveriasRepository.kt`):** se implementó sincronización incremental por "marca de agua" (`watermark`):
- Nueva función privada `fetchDeltaChildren(regionVariants, watermark)`: consulta solo los registros con `lastUpdated >= (watermark - 5 min de solape)` usando el índice `lastUpdated` que ya existe, y filtra por región en el cliente (RTDB no permite filtrar por dos campos a la vez). Reduce cada pull de "toda la región" a "solo lo que cambió" — de megabytes a kilobytes.
- `pullFromFirebaseOnce()`: si ya hay averías locales, calcula el `watermark` como el mayor `lastUpdated` local y usa el camino delta; si Room está vacío (instalación nueva / primera sync), mantiene intacta la descarga completa original acotada por región (comportamiento de "seed" sin cambios).
- El diseño es compatible hacia atrás: el pull nunca borra localmente lo que no viene en la respuesta remota, así que el delta no puede "perder" registros por accidente.
- **Se verificó por lectura directa del código** que la lógica está implementada como se describe (constantes `DELTA_OVERLAP_MS` y `SYNC_SCOPE_CACHE_MS` viven en un `private companion object` al final de la clase, junto con `TAG` y `FALLBACK_GLOBAL_LIMIT`).

**✅ VERIFICADO EN DISPOSITIVO (SM-A566E, Android 16, 2026-07-09):** Logcat capturado en tiempo real con ADB muestra el camino delta activo en cada sync:

```
[SCOPED_DELTA] desde=1783638664297 watermark=1783638964297 recibidos=2  regionMatch=1
[SCOPED_DELTA] desde=1783638664297 watermark=1783638964297 recibidos=2  regionMatch=1
[SCOPED_DELTA] desde=1783639567091 watermark=1783639867091 recibidos=27 regionMatch=4
```

Cada sync descargó **2–27 registros** de Firebase (delta de 5 min) en vez de toda la región (~MB). Reducción de bandwidth: **>99%** frente a los ~14-17 GB/mes anteriores. El watermark avanza correctamente entre syncs. El worker (`AveriasSyncWorker`) reporta `SUCCESS` en cada ejecución.

**Complementos recomendados (P2, no urgentes):** espaciar el intervalo del worker apoyándose en FCM; debounce en los listeners realtime de inventario/luminarias (se re-enganchan en cada `onStart` de foreground).

---

## 1.2 Hallazgo nuevo — 🔴 A10 — El mecanismo de auto-actualización (GitHub) no tenía nada real detrás, y no había firma de release

**Contexto:** el código de `update/*.kt` (checker, worker, download manager, dialog) ya existía
y estaba bien escrito, pero apuntaba a `https://raw.githubusercontent.com/.../updates/update.json`,
un archivo que **no existía** en el repo (verificado con la API de GitHub: `contents/updates` →
vacío, `releases` → `[]`). Es decir, **ningún dispositivo en campo podía recibir nunca una
actualización**, incluyendo el fix de A9 — esto es una causa directa de que "las descargas
masivas" sigan ocurriendo: los teléfonos viejos no tienen forma de enterarse de que existe una
versión más eficiente.

**Segundo hallazgo, más grave:** `build.gradle.kts` no tenía `signingConfigs` ni
`buildTypes.release` — nunca se firmó un release real. Se confirmó con el usuario que los
teléfonos de campo corren **builds debug** (firma genérica de Android Studio). Un "update" solo
se puede instalar in-place si tiene la **misma firma** que la app instalada.

**Fix aplicado (2026-07-09):**
- Generado un keystore de release dedicado (RSA 4096), entregado al usuario **fuera del repo**
  (nunca se commitea — instrucción explícita adjunta).
- `build.gradle.kts`: `signingConfigs.release` (credenciales por variable de entorno/CI o
  `local.properties`, nunca hardcodeadas) + `buildTypes.release` + `versionCode`/`versionName`
  parametrizables desde CI (derivados automáticamente del tag git, elimina el riesgo de
  "olvidar bump-ear la versión").
- Nuevo `.github/workflows/release.yml`: al pushear un tag `vX.Y.Z` compila, firma, publica un
  GitHub Release con el APK, y genera/commitea `updates/update.json` con la URL real y el
  SHA-256 — cierra el círculo completo que el código cliente ya esperaba.

**⚠️ Consecuencia operativa importante (no técnica, pero crítica):** como los teléfonos actuales
están en debug y el nuevo keystore es distinto, **el primer release de este pipeline no podrá
instalarse encima de la app actual** — Android lo rechazará por firma distinta. El primer
despliegue requiere desinstalar/reinstalar manualmente una vez por dispositivo; a partir de ahí,
todas las actualizaciones futuras sí serán in-place y automáticas.

**Pendiente (configuración manual del usuario en GitHub, no se puede hacer desde este entorno):**
habilitar permisos de escritura del workflow, cargar los 4 Secrets del keystore, y disparar el
primer tag para validar el pipeline de punta a punta. Ver `log.md` §"Pipeline de
auto-actualización" para el detalle exacto paso a paso.

---

## 1.3 Hallazgo nuevo — 🔴 A11 (CRÍTICO, PII) — Exports reales de Firebase commiteados en un repositorio público

**El hallazgo de mayor riesgo de privacidad detectado en todo el proyecto.** Se encontró (al
revisar un commit generado durante el trabajo de A10) una carpeta `firebase json/` con 4 archivos
de exportación real de datos de producción, commiteados en un momento anterior (`cf684504
"CAMBIOS DEL BOTON"`) y vueltos a tocar en un commit posterior, en un repositorio **público**
(`Aragon2001/TecniApp_ICE`, confirmado `"private": false`).

Contenido verificado leyendo los archivos directamente:
- `tecniapp-ice-user-export.json`: usuario real con **nombre completo, cédula, teléfono, email,
  placa de vehículo**, y un nodo `verificationCodes` con **códigos de verificación reales**.
- `tecniapp-ice-default-rtdb-export.json` (20 MB): miles de registros de `Medidores` con
  **nombres reales de clientes** (personas y empresas) y ubicación.
- `tecniapp-ice-export.json` (947 KB): `Localizaciones` con coordenadas GPS reales.
- `tecniapp-ice-datosgenerales-export.json`: catálogos (bajo riesgo).

**Remediado parcialmente (2026-07-09):** los 4 archivos se sacaron del índice de git
(`git rm --cached` + commit `d95d8745`) y se agregó `firebase json/`/`*-export.json` a
`.gitignore`. **Pendiente (crítico):** los archivos siguen visibles en el **historial** de git
(commits `cf684504` y `b5db1d1f`) — hace falta purgarlo con `git filter-repo`/BFG +
`push --force`, y decidir si el repo pasa a privado como mitigación inmediata mientras tanto. Ver
`log.md` §"Incidente de seguridad 2026-07-09" para el detalle completo y la lista de pendientes
(incluye evaluar si amerita algún protocolo de incidente de datos, dado que ICE es una
institución pública).

---

## 1.4 Hallazgo nuevo — 🔴 A12 — Auditoría de consumo de recursos/eficiencia y viabilidad real del plan Spark

**Motivación:** el usuario pidió una auditoría dedicada a rendimiento/consumo de datos, y
además quiere volver al plan **Spark** (gratuito) de Firebase. Este hallazgo cubre ambas cosas:
qué del código consume datos innecesariamente, y qué de la arquitectura actual es
estructuralmente incompatible con Spark (no es solo "bajar el consumo", hay bloqueos duros).

### A. El fix de A9 (delta-sync) solo se aplicó a Averías — todo lo demás sigue descargando el nodo completo en cada sync

Se leyó directamente `Synchronizer.kt` y `RoomRepository.kt` (los métodos que dispara tanto el
botón manual "Sincronizar" como cualquier llamado a `syncSubregion`/`syncCatalogosGenerales`).
**Ninguno de estos usa marca de agua (`lastUpdated`/`startAt`) como sí hace ahora Averías** — todos
hacen `firebase.obtenerX().get()` (descarga completa del nodo o del alcance) y luego comparan
contra Room localmente para decidir qué escribir. La comparación local es eficiente (solo
escribe lo que cambió), **pero la descarga de red ya ocurrió completa antes de poder comparar** —
el ahorro es de escritura en disco, no de datos móviles/Firebase:

- `syncTecnicos()`, `syncMateriales()` (`RoomRepository.kt:890,907`): `firebase.obtenerTecnicos()`/
  `obtenerMaterialesCatalogo()` hacen `.get()` de la raíz completa del nodo, sin filtro ni límite.
  Confirmado en `FirebaseSyncManager.kt:1755,1770`.
- `syncSubregion()` (`RoomRepository.kt:1140`): descarga agencias y vehículos de la subregión con
  query indexada (`orderByChild("subregion").equalTo(...)`, razonable), pero **siempre trae TODOS
  los registros de esa subregión**, no solo los que cambiaron desde el último sync.
- **Medidores — el más grave de este grupo:** `syncSubregion()` línea 1245 hace
  `db.medidorDao().eliminarPorSubregion(canonicalSubregion)` (**borra todo lo local de la
  subregión**) y luego `firebase.obtenerMedidoresPorLotes(...)` **vuelve a descargar TODOS los
  medidores de la subregión completa, en cada sync** — sea el botón manual, sea cualquier llamada
  automática. Para una subregión con decenas de miles de medidores (mencionado como volumen típico
  en `CLAUDE.md`), esto es potencialmente el consumo más grande y repetitivo de todo el proyecto
  fuera de Averías, y explica directamente la queja del usuario: *"cuando le doy sincronizar...
  sigue descargando todas las bases de datos"* — es literalmente lo que hace el código hoy, por
  diseño, no es un bug sutil.
- `syncCatalogosGenerales()` (`RoomRepository.kt:1292`): mismo patrón para regiones, subregiones,
  agencias, vehículos (sin acotar por subregión esta vez — nodo completo).
- `syncInventarioVehiculo()`/`syncLuminariasAgencia()`: acotados a un vehículo/agencia (bajo
  volumen, impacto menor), pero mismo patrón de "traer todo, cada vez".

**Ninguno de estos tiene un `lastUpdated` ni lo necesita estructuralmente distinto a Averías** —
el mismo patrón de `fetchDeltaChildren`/`watermark` aplicado en A9 es reutilizable aquí siempre
que los nodos remotos tengan (o se les agregue) un campo de última modificación indexable.

### B. Los listeners realtime de inventario/luminarias SÍ están bien diseñados, pero se re-sincronizan completos en cada reanudación de la app

`FirebaseSyncManager.startInventarioRealtimeForVehiculo`/`startLuminariasRealtimeForAgencia`
(líneas 1154, 1219) usan `ChildEventListener` correctamente — es el mecanismo eficiente real de
Firebase (entrega solo el hijo que cambió, no el nodo completo). **Pero** `TecniApp.kt` (líneas
81-94) los adjunta en `ProcessLifecycleOwner.onStart` y los remueve en `onStop` — es decir, **cada
vez que el técnico pone la app en segundo plano y la vuelve a abrir** (algo muy frecuente en campo:
recibir una llamada, revisar el mapa, cambiar de app), Firebase reenvía un `onChildAdded` por
**cada elemento existente** del nodo (así funciona `addChildEventListener` al adjuntarse por
primera vez) — en la práctica, un re-fetch completo del inventario del vehículo y las luminarias
de la agencia en cada reanudación, no solo cuando algo cambió de verdad. Bajo volumen por
vehículo/agencia individual, pero se repite muchas veces al día.
**Recomendación:** no destruir el listener en `onStop`; usar un debounce (p. ej. mantenerlo vivo
unos minutos tras pasar a background, o usar `KeepSynced` scoped) para que reanudaciones rápidas
no disparen un re-fetch completo.

### C. Viabilidad real de volver al plan Spark — hay bloqueos DUROS, no solo de consumo

Se verificó contra la documentación oficial de Firebase (2026) qué impone el plan Spark:

- **Una sola instancia de Realtime Database por proyecto.** Este proyecto usa **12 instancias
  separadas** (`tecniapp-ice-default-rtdb`, `-averias`, `-user`, `-datosgenerales`, `-personal`,
  `-materiales`, `-inventario`, `-luminarias`, `-ordenes`, `-programacion`, más `tecniapp-ice`/
  `localizaciones`). **Bajar a Spark no borra las 11 instancias no-default, pero las deshabilita**
  (quedan inaccesibles hasta volver a Blaze). Esto **rompe la app en producción** para todo lo que
  no sea la base default, salvo que antes se consolide todo en una sola instancia (repensar rutas
  raíz por dominio dentro de un único árbol, en vez de bases separadas). Es el bloqueo más grande
  de los dos.
- **Cloud Functions requieren el plan Blaze para poder desplegarse, sin excepción** — no es que
  cuesten dinero en Spark, es que **Spark no permite tener Cloud Functions desplegadas en
  absoluto** (bloquea todo tráfico de red saliente que no sea a servicios de Google, y el propio
  runtime de Cloud Functions 2nd gen requiere Cloud Run/Cloud Build, que exigen facturación
  habilitada). Las **5 funciones actuales** (`syncAveriasYNotificar` — notificaciones push de
  averías nuevas, `sendVerificationCode`, `sendReport` — ambas usan nodemailer/Gmail, tráfico
  saliente real —, `notifyCambioMedidorSupervisor`, `notifyProgramacionAssigned`) **dejarían de
  poder desplegarse** en Spark. Quedarían sin notificaciones push automáticas, sin envío de
  reportes por correo, y sin verificación por correo del flujo de registro.
- **Cuotas del plan Spark para Realtime Database (aplicable a la única instancia que quedaría):**
  1 GB almacenado, 10 GB descargados por mes, 100 conexiones simultáneas — límites duros, no
  facturables (al llegar al tope, las escrituras/lecturas simplemente se rechazan hasta el
  siguiente mes o hasta subir de plan). El incidente de 13.8 GB/mes de Averías (Hallazgo A9) por
  sí solo **ya superaba por ~40% el cupo mensual completo de descarga de todo el plan Spark**,
  antes siquiera de sumar el resto de módulos.

**Conclusión honesta:** *"quedarse en Spark"* tal como está la arquitectura hoy **no es viable** —
no es un tema de optimizar un poco más, son dos límites estructurales (multi-RTDB y Cloud
Functions) que rompen funcionalidad real de la app, no solo el bolsillo. Para que Spark sea
realmente viable habría que, en este orden:
1. Consolidar las 12 instancias RTDB en 1 sola (rediseño de estructura — coincide con el plan que
   el usuario ya tenía de reconstruir las bases, ver Hallazgo A4; es el momento de hacerlo bien).
2. Decidir qué hacer con las 5 Cloud Functions: eliminarlas (perder push/email automático),
   moverlas fuera de Firebase (p. ej. un servicio pequeño en otro proveedor con capa gratuita que
   sí permita salida de red, o Google Cloud Run directo con su propia capa gratuita —
   técnicamente similar pero facturado aparte de "Firebase"), o aceptar que esas 5 funciones sí
   requieren Blaze aunque el resto del proyecto se quede en Spark (Blaze es "pago por uso", no
   "todo o nada" — se puede estar en Blaze y consumir $0 si no se pasa de las cuotas gratuitas de
   cada servicio individual, que son las mismas que las de Spark salvo por las que sí tienen techo
   duro como RTDB).
3. Aplicar el patrón delta-sync (A9) a técnicos/materiales/agencias/vehículos, y sobre todo a
   medidores (el de mayor volumen) y localizaciones (Hallazgo C4, fallback ya identificado).
4. Corregir el patrón de re-suscripción completa de los listeners realtime en cada `onStart`
   (punto B de este hallazgo).
5. Solo después de 1-4, medir el consumo real durante al menos un ciclo completo de uso de campo
   antes de decidir si Spark alcanza o si de todas formas conviene Blaze con alertas de
   presupuesto (Blaze permite fijar un tope de gasto y alertas, lo cual da más margen operativo
   que los topes duros de Spark sin gastar necesariamente nada si el uso real es bajo).

**Nota importante:** los números exactos de cuotas de Firebase pueden cambiar; se verificaron
contra la documentación oficial vigente a julio 2026 (`firebase.google.com/docs/database/usage/limits`,
`firebase.google.com/pricing`, `firebase.google.com/docs/functions/quotas`), pero se recomienda
confirmarlos una vez más en el momento de ejecutar la migración, ya que Google ajusta estas cifras
con cierta frecuencia.

### D. Remediación aplicada (2026-07-09) — decisión: quedarse en Blaze con consumo bajo cuota

El usuario decidió **quedarse en Blaze** (no bajar a Spark) manteniendo el consumo real por debajo
de las cuotas gratuitas de cada servicio → factura $0 salvo crecimiento anormal. Se ejecutó el plan
por fases (detalle paso a paso en `log.md`):

- **Diagnóstico (Fase 0, `firebase database:get`):** solo **Vehículos** tiene campo de fecha por
  registro (`updatedAt`). Técnicos, Materiales y **Medidores** no tienen ninguno; Regiones/
  Subregiones/Agencias son arrays triviales (se dejan).
- **Mecanismo elegido (compuerta `_meta`):** para los catálogos sin campo de fecha se añadió un nodo
  pequeño `_meta/lastUpdated` (y `/Medidores_meta/{sub}/lastUpdated` para medidores) mantenido por
  **3 Cloud Functions nuevas** `onValueWritten` (`bumpMetaTecnicos`, `bumpMetaMateriales`,
  `bumpMetaMedidores`). La app lee ese único timestamp (bytes) antes de decidir si re-descarga el
  catálogo completo (`RoomRepository.debeDescargarCatalogo`). Vehículos usa su `updatedAt` existente
  vía `limitToLast(1)` (sin Cloud Function).

- **Medidores — decisión (Fase 3):** se eligió la **opción de detección de cambios por `_meta`**
  (re-descarga solo cuando un medidor realmente cambia) en vez del vencimiento por tiempo (semanal).
  **Por qué:** los medidores cambian con muy poca frecuencia (altas/bajas puntuales), así que un
  `_meta` que solo avanza ante un cambio real deja el catálogo prácticamente sin re-descargarse
  ($0 real), mientras que el vencimiento por tiempo lo re-bajaría periódicamente aunque nada haya
  cambiado. Es además coherente con técnicos/materiales. Se mantuvo **además** el botón manual
  "Actualizar catálogo de medidores" en Ajustes como respaldo de excepción (Room incompleto,
  soporte, o antes de desplegar la Cloud Function), decisión confirmada por el usuario.

- **Retrocompatibilidad y secuencia:** todo el código de la app es retrocompatible — si `_meta` aún
  no existe (Cloud Functions sin desplegar), la compuerta cae a la descarga completa de siempre, sin
  romper nada. El **deploy de las Cloud Functions + el seed de `_meta` se difieren al rebuild** de
  las RTDB y los ejecuta el usuario (ver `log.md`). Requisito para que el ahorro se active: agregar
  `.indexOn: "updatedAt"` a las reglas de `/vehiculos` durante el rebuild.

---

## 1.5 Hallazgo nuevo — 🟡 A13 — `syncAveriasYNotificar` es un poll cada 5 min, no un disparador instantáneo (aunque la propagación al teléfono sí es casi instantánea)

**Pregunta del usuario:** "¿las averías aparecen instantáneamente y no cada 5 min?" Se verificó
el flujo completo leyendo `functions/index.js` y `fcm/TecniAppMessagingService.kt`:

- `syncAveriasYNotificar` (`functions/index.js:571`) es un `onSchedule({ schedule: "every 5
  minutes" })` — un job que se despierta cada 5 minutos a revisar si hay averías nuevas/cambiadas
  en `tecniapp-ice-averias`. **No es un trigger por evento** — hay un margen de hasta 5 minutos
  entre que la avería se crea en Firebase y el servidor "la nota".
- **Pero una vez que decide notificar, la propagación al teléfono es casi instantánea:** el push
  FCM que envía trae los **datos completos de la avería en el payload** (no solo "ve a revisar").
  `TecniAppMessagingService.onMessageReceived` (línea 50) escribe esos datos directo en Room vía
  `repo.upsertFromPush(averia)` en cuanto llega el push. La lista de averías en pantalla está
  conectada a Room con un `Flow` reactivo (`AveriasRepository.observe(...)`), así que se actualiza
  sola sin que el técnico haga nada — segundos, no 15 minutos.
- El worker periódico de 15 min (`AveriasSyncWorker`) **no es el mecanismo que trae averías
  nuevas** en el caso normal — es un respaldo por si un push se perdió (sin señal, Doze del
  sistema, etc.), reforzado por el delta-sync de A9.

**Conclusión:** ni "instantáneo" puro ni "cada 15 min" como podría parecer — es "hasta 5 min de
detección en el servidor + segundos de propagación al teléfono".

**Corrección importante (2026-07-09) — la propuesta original de "volver event-driven" NO aplica
aquí:** al leer la función a fondo se confirmó que `syncAveriasYNotificar` **no reacciona a
escrituras de Firebase** — es un **poll a una API REST externa del ICE**
(`ICE_URL = https://agenciaelectricidad.cn.ice.go.cr/api/AveriasAranda/`, sistema Aranda). El
flujo real es *ICE/Aranda (externo) → este poll → ingesta al nodo `/averias` + FCM*: **esta función
es la que ESCRIBE las averías en Firebase**, nadie más. Por eso el paralelo con
`notifyProgramacionAssigned`/`notifyCambioMedidorSupervisor` (que sí reaccionan a escrituras que
hace **la app**) no aplica: convertir esta función a `onValueWritten` sobre `/averias` se
dispararía con sus propias escrituras de ingesta (bucle) y, peor, eliminaría el poll que trae las
averías desde el ICE → dejarían de entrar averías nuevas por completo. El margen es inherente al
poll de una API externa sin webhook: solo se puede *sondear*, no *escuchar*.

**Aplicado (2026-07-09) — opción A (reducir el intervalo del poll):** se bajó el `schedule` de
`every 5 minutes` a `every 2 minutes` en `functions/index.js`. Reduce el margen de detección de la
ingesta a la mitad menos (≤2 min + segundos de propagación FCM) sin cambiar la arquitectura ni
arriesgar la ingesta. Sigue costando ~$0 en Blaze (invocaciones baratas; el costo real de esta
función es la llamada `axios.get` saliente, que Blaze cubre de sobra a este volumen). **Deploy
diferido** al rebuild junto al resto de Cloud Functions, para no tocar `functions/index.js` en
producción dos veces. El único lever adicional sería bajar aún más el intervalo (ej. 1 min), a
cambio de más invocaciones/mes.

---

## 1.6 Hallazgo nuevo — 🟠 A14 — Auditoría de diseño UI/UX (sistema de diseño fragmentado)

**Fecha de inventario: 2026-07-10.** Origen: `PROMPT_AUDITORIA_DISENO.md`. Todo lo de abajo está
verificado leyendo el código y contando usos reales con `grep` (tanto en `res/` como en `java/`),
no son sospechas. El proyecto es 100% Views + XML: **no hay Compose** (verificado: 0 coincidencias
de `compose` en `app/build.gradle.kts`), así que todo el trabajo de estilos vive en XML.

**Diagnóstico de una línea:** no hay "un" sistema de diseño roto — hay **tres sistemas superpuestos**
(Material 3 plano, "pill/compact", y "glassmorphism"), y el 40% de los estilos declarados **no los usa
nadie**. El problema principal no es estético, es que no existe un único lugar donde cambiar algo.

### A14.1 — 🔴 Bug objetivo: tres botones distintos con el mismo ícono en Configuración → Almacenamiento
`res/layout/fragment_settings.xml`:
- L525 `btnSincronizarAhora` → `@drawable/ic_refresh`
- L611 `btnClearCache` → `@drawable/ic_refresh` — pero su texto es "Borrar caché y recargar" (`values/strings.xml:634`)
- L622 `btnActualizarMedidores` → `@drawable/ic_refresh`

El patrón correcto ya existe en el mismo archivo: la fila "Restablecer datos locales" (L550-595) usa
`ic_delete_sweep` sobre `bg_settings_icon_error` con `?attr/colorError`. Existen ya en `res/drawable/`
los íconos correctos y sin usar: `ic_cloud_sync` (0 usos), `ic_cloud_download` (1 uso), `ic_delete_sweep`
(1 uso). Es un fix objetivo, no una decisión de diseño.

### A14.2 — 🟠 10 estilos de botón, 3 alturas y 2 filosofías de esquina
`values/styles_overlays.xml` + `values/themes.xml:98`. Conteo de usos reales (grep exacto sobre `@style/…"`):

| Estilo | Línea | Altura | Esquina | Usos |
|---|---|---|---|---|
| `Tecni.Button` (default global vía theme) | `themes.xml:98` | 44dp | Medium (16dp) | default |
| `Tecni.Button.Primary` | `styles_overlays.xml:157` | 32dp | Full (píldora) | **16** |
| `Tecni.Button.Outlined` | :177 | 32dp | Full | 7 |
| `Tecni.Button.Outlined.Danger` | :198 | 32dp | Full | 6 |
| `Tecni.Button.Text` | :217 | 32dp | Full | 5 |
| `Tecni.Button.Outlined.Compact` | :141 | 40dp | theme | 3 |
| `Tecni.Button.Elevated` | :234 | 36dp | Full | 2 |
| `Tecni.Button.Text.Compact` | :150 | 40dp | theme | 1 |
| `Tecni.Button.Primary.Original` (legacy) | :247 | 40dp | Large (28dp) | 1 (`fragment_user.xml`) |
| `Tecni.Button.Secondary.Original` (legacy) | :259 | 40dp | Large | **0 — muerto** |

**Accesibilidad:** los cuatro estilos de 32dp quedan por debajo del target táctil mínimo de 48dp de
Material/WCAG, y son los cuatro más usados (34 usos combinados).

### A14.3 — 🟠 Colores literales dentro de estilos, rompiendo el tema día/noche
`values-night/colors.xml` existe y está bien hecho a nivel de tokens M3. El problema es que varios
estilos saltan el token y escriben el color:
- `styles_overlays.xml:164,173` — `Tecni.Button.Primary` fija `android:textColor=@android:color/white` e `iconTint=@color/white` en vez de `?attr/colorOnPrimary`.
- `:210-213` — `Tecni.Button.Outlined.Danger` usa `@color/error_500` en vez de `?attr/colorError`.
- `:242-243` — `Tecni.Button.Elevated` fija blanco sobre `?attr/colorPrimary`.
- `:252-254` — `Tecni.Button.Primary.Original` usa `@color/ice_blue` + ripple `@color/ice_yellow`.
- `:440,443` — `Tecni.IconButton.Glass` usa `@color/ice_blue` + `@color/ice_cyan`.
- `:458-459` — `Tecni.Glass.Fab` idem.
- `:470` — `Tecni.Text.Title` colorea todo título con `@color/ice_blue`.
- `:39-41,45-47` — `ThemeOverlay.Tecni.Search[.Dark]` obliga a elegir la variante a mano en el layout en vez de dejar que DayNight resuelva.

**Tokens sin contraparte en `values-night/colors.xml`** (se ven mal en modo oscuro; verificado uno por uno):
`chip_bg_luminaria` (#FFF3E0), `chip_bg_averia` (#FFEBEE), `chip_bg_programacion` (#E3F2FD),
`lum_icon_bg_pending` (#FFEBEE), `lum_icon_bg_done` (#E8F5E9), `glass_stroke` (#22000000 — negro casi
invisible sobre fondo oscuro), `glass_stroke_dark`, `primary_container_light`.

Además, `glass_light` en `values/colors.xml:120` vale `#FFFFFF` — **opaco, sin canal alfa**: el "glass"
en modo día no es translúcido en absoluto.

### A14.4 — 🟠 Dos lenguajes de "card" y 4 estilos de card sin usar
- Material plano: `Tecni.Card` (`themes.xml:90`, default global), `Tecni.SectionCard` (7 usos), `Tecni.DialogCard` (1), `Tecni.BottomActionBar` (1).
- Glass: `Tecni.Glass.Card` (`styles_overlays.xml:387`) — **solo 3 usos**: `bottomsheet_averia_detalle.xml`, `fragment_inventario.xml`, `fragment_reportes.xml`.
- **Muertos (0 usos):** `Tecni.DashboardCard` (`themes.xml:123`), `Tecni.KpiCard` (`themes.xml:135`), `Tecni.PlaceholderCard` (`styles_overlays.xml:369`).

O sea: la familia glass está aplicada en 3 pantallas de ~20, lo que produce exactamente la
inconsistencia que se percibe entre secciones.

### A14.5 — ✅ Resuelto en el inventario: los DOS sistemas de chip de estado son código muerto
Contraintuitivo pero verificado: **ninguno de los dos está en uso.**
- `Tecni.Chip.Pendiente/Asignada/EnAtencion/Resuelta/Anulada` (`styles_overlays.xml:329-352`) → **0 usos cada uno.**
- `Tecni.StatusChip.Pending/InProgress/Assigned/Done` (`:414-432`) → **0 usos cada uno.**
- `Tecni.StatusChip` (`themes.xml:108`) → **0 usos.**
- `Tecni.Chip.Compact` (`:273`) → **0 usos.**

El color de estado se aplica **programáticamente** desde Kotlin con `ContextCompat.getColor(R.color.chip_*)`:
`AveriasAdapter.kt:182-186`, `AveriasMapFragment.kt:242-246`, `AveriasFragment.kt:227-231`,
`LuminariaReparacionAdapter.kt:122`, `HomeFragment.kt:353,415` (estos dos usan la paleta `status_*`).

**Conclusión:** no hay que "elegir un sistema y migrar el otro" — hay que **borrar los 10 estilos**
y decidir si los colores `chip_*` (español, 5 estados de avería) y `status_*` (inglés, 4 estados) se
unifican en una sola paleta semántica. Los que se usan son los *colores*, no los *estilos*.

### A14.6 — 🟡 Tipografía: la premisa del prompt era incorrecta, hay que corregirla
El `PROMPT_AUDITORIA_DISENO.md` afirma que las dos fuentes están huérfanas. **Falso, verificado:**
- `montserratv.ttf` **sí se usa**: `activity_splash.xml:43,54,87` y `login.xml:50` (`android:fontFamily="@font/montserratv"`).
- `montserrati.ttf` → **0 referencias en todo `res/` y `java/`. Ese sí es huérfano.**

Lo real: la marca ya usa Montserrat, pero **solo en las dos pantallas de entrada**, hardcodeado por
layout en vez de por theme. El resto de la app usa Roboto/`sans-serif-medium` a mano
(`fragment_home.xml:44,229,301,383,456`, `fragment_reportes.xml:62`). Y la escala tipográfica custom
está a medias: `themes.xml:61-63` solo sobreescribe `textAppearanceTitleLarge` y `textAppearanceBodyMedium`
— con un comentario en el código admitiéndolo ("si luego querés, lo hacemos más completo").

### A14.7 — 🟡 Sin componente reusable de "fila de ajustes"; espaciado inconsistente
`fragment_settings.xml`: contenedor de ícono 48dp/26dp para el avatar de "Cuenta" vs. 40dp/22dp en todas
las demás filas. Separadores con `marginStart="70dp"` en la mayoría de secciones vs. `"16dp"` en
Almacenamiento (L544). Cada fila es un `LinearLayout` anidado a mano — no hay `<include>` ni estilo
compartido, así que la inconsistencia se reproduce cada vez que se agrega una fila.

### A14.8 — 🟡 15 estilos declarados con 0 usos (código muerto de recursos)
`Tecni.Button.Secondary.Original`, `Tecni.Chip.Compact`, `Tecni.Chip.Pendiente`, `Tecni.Chip.Asignada`,
`Tecni.Chip.EnAtencion`, `Tecni.Chip.Resuelta`, `Tecni.Chip.Anulada`, `Tecni.StatusChip`,
`Tecni.StatusChip.Pending`, `Tecni.StatusChip.InProgress`, `Tecni.StatusChip.Assigned`,
`Tecni.StatusChip.Done`, `Tecni.DashboardCard`, `Tecni.KpiCard`, `Tecni.PlaceholderCard`,
`Tecni.Text.Title`, `Tecni.Glass.Chip`, `Tecni.Glass.Fab`, `Tecni.Glass.EmptyState`,
`Tecni.IconButton.Glass`, `ThemeOverlay.Tecni.Toolbar`, `ThemeOverlay.Tecni.Search`,
`ThemeOverlay.Tecni.Search.Dark`.

### A14.9 — ⚪ Íconos duplicados / huérfanos en `res/drawable/`
86 drawables `ic_*`. Duplicados semánticos y huérfanos confirmados (usos en `res/` + `R.drawable.` en `java/`):
- `ic_round_filter_list_24` → **0 usos** (duplicado de `ic_filter_list`, 3 usos).
- `ic_round_search_24` (3 usos) vs `ic_search` (1) vs `ic_search_inline` (1) — tres íconos de búsqueda.
- `ic_eye` (1) vs `ic_visibility` (1) + `ic_visibility_off` (2) — `ic_eye` es redundante.
- `ic_time` (1) vs `ic_clock_outline` (1) — duplicado semántico.
- `ic_cloud_sync` → 0 usos (debería usarse en A14.1).

### Decisiones que requieren al usuario (Fase 1) — pendientes al 2026-07-10
1. **Glass vs. Material 3 plano** como identidad visual.
2. **Montserrat** como tipografía de marca vía theme, o retirarla y quedarse en Roboto.
3. **Paleta** — si se unifican `chip_*` / `status_*` en una sola paleta semántica.

---

## 1.7 Hallazgo nuevo — 🔴 A15 — Auditoría de Login/Registro: falta de feedback de carga y entrega de correos institucionales

**Fecha de inventario: 2026-07-10.** Alcance: `LoginActivity.kt`, `RegistroActivity.kt`,
`registro/Paso1..4Fragment.kt`, `registro/BaseRegistroFragment.kt`, `login.xml`,
`fragment_paso_1..4.xml`, `dialog_progress.xml`, `dialog_sync_progress.xml`, `functions/index.js`
(`sendVerificationCode`). Origen: reporte directo del usuario ("al enviar el código de verificación
la pantalla se queda pegada sin avisar que algo está pasando" + "los correos al ICE tardan mucho o
nunca llegan"), verificado leyendo el código real, no es una sospecha.

### A15.1 — 🔴 El wizard de registro no muestra ningún indicador de carga durante sus llamadas de red
Confirmado en las 4 pantallas del registro:
- **Paso1Fragment** (`validateInputsAndGo`, L201-263): al pulsar "CONTINUAR" llama a `setLoading(true)`,
  que **solo hace `btnContinue.isEnabled = !loading`** (L267-270) — ningún texto, spinner ni overlay.
  Mientras tanto se ejecuta: 2 lecturas a RTDB (`emails/{key}`, `phones/{key}`) + la Cloud Function
  `sendVerificationCode` (que a su vez escribe en RTDB y envía el correo por SMTP — la operación más
  lenta de las 4 pantallas). El usuario solo ve el botón "apagarse" sin ningún mensaje.
- **Paso2Fragment** (`verifyCode`, L114-180): igual — solo `btnVerifyCode.isEnabled = false` (L122) +
  un `Toast` fugaz "Verificando..." (L123) que desaparece en ~2s aunque la operación siga corriendo.
  Es el único de los 4 pasos con *algo* de feedback, pero es un toast, no un estado persistente.
- **Paso3Fragment** (`onContinue`/`lookupPersonalData`, L171-292): mismo patrón, `setLoading` solo
  deshabilita `btnContinueToStep4` (L218-221). Cubre 2 operaciones asíncronas (lookup de cédula contra
  `tecniapp-ice-personal` + chequeo de cédula duplicada).
- **Paso4Fragment**: **no tiene ningún concepto de `setLoading` en absoluto.** `loadRegions()`,
  `loadSubregions()`, `loadAgencies()`, `loadVehicles()` (L244-385, todos con
  `addListenerForSingleValueEvent`) y `finalizeRegistration()` (creación de cuenta + escritura de
  perfil, L408-513) corren sin ningún indicador visual — ni siquiera deshabilitan los spinners mientras
  cargan. Es el paso con menos feedback de los 4, y es el que crea la cuenta real.

**El progress bar que sí existe en las 4 pantallas (`R.id.progressBar`, animado 25/50/75/100% en
`onResume()` vía `BaseRegistroFragment.animateProgress()`) es un indicador de "en qué paso del wizard
estás", no un indicador de carga de red.** Comparte nombre de ID con un widget de propósito
completamente distinto usado en otras partes de la app — mismo nombre, dos significados.

### A15.2 — 🟡 La app ya tiene dos patrones de "indicador de carga" distintos y en registro no se usa ninguno
Verificado que ya existen dos componentes reutilizables en el proyecto, pensados para exactamente este
problema, pero registro no usa ninguno:
- `dialog_sync_progress.xml` — usado por `SyncDialogFragment` en el login post-autenticación
  (`LoginActivity.signIn()`, L224-227): header + mensaje + **`LinearProgressIndicator` (barra)** +
  contador/porcentaje + bytes descargados. Este es el patrón "barra" que el usuario pidió.
- `dialog_progress.xml` — usado en otras partes (p. ej. sincronización desde Configuración):
  **`CircularProgressIndicator` (círculo)** + un solo mensaje estático. Este es el "círculo al final"
  que el usuario dice que no pidió.

Es decir, el propio proyecto ya tiene el componente correcto (`dialog_sync_progress.xml`, con barra)
funcionando en el login — el problema no es que falte inventarlo, es que el wizard de registro no lo
reutiliza y en su lugar no muestra nada.

**Fix recomendado (objetivo, no requiere decisión de diseño):** reutilizar el patrón de
`dialog_sync_progress.xml` (barra + mensaje, simplificado sin contador de bytes ya que registro no
descarga catálogos) en las 4 pantallas del wizard, con mensaje específico por operación:
"Enviando código…" (Paso1), "Verificando código…" (Paso2, reemplazando el toast fugaz),
"Validando cédula…" (Paso3), "Creando tu cuenta…" (Paso4). Además, unificar `dialog_progress.xml`
(círculo) hacia el mismo componente de barra en el resto de la app para no mantener dos widgets con el
mismo propósito (cross-ref A14 — mismo tipo de fragmentación de sistema de diseño).

### A15.3 — 🟡 Validación de contraseña inconsistente entre Paso1 y Paso4
`Paso1Fragment.isPasswordValid()` (L166) exige **8+ caracteres** al momento de capturarla. Pero
`Paso4Fragment.finalizeRegistration()` (L432) vuelve a validar con un umbral distinto:
`password.length < 6`. Hoy no es explotable (Paso1 ya bloqueó antes), pero son dos reglas de "contraseña
válida" distintas en el mismo flujo — si alguna vez se relaja la regla de Paso1 sin acordarse de Paso4,
quedaría aceptando contraseñas de 6-7 caracteres sin que nadie lo haya decidido explícitamente.
Unificar en una sola constante/función compartida.

### A15.4 — 🟠 Adaptabilidad a tablets/pantallas grandes: no implementada en la práctica
El propio comentario de `fragment_paso_1.xml` (L1-9) dice: *"ConstraintLayout interior con maxWidth via
guideline para centrar en tablet"*. Falso — verificado:
- Se declaran `guideStart`/`guideEnd` (L28-40) en **0% y 100%** (es decir, en los bordes exactos del
  padre — equivalen a no tener guideline).
- **Ningún elemento del archivo referencia `guideStart` ni `guideEnd`** — todo usa
  `layout_constraintStart/EndOf="parent"` directo. El mecanismo de centrado que el comentario describe
  no existe en el XML real.
- `fragment_paso_2.xml`, `fragment_paso_3.xml`, `fragment_paso_4.xml` y `login.xml` **no tienen ningún
  intento de limitar el ancho** en pantallas grandes (ni guideline rota ni de otro tipo) — en un
  tablet en horizontal, el formulario de login y los 4 pasos de registro se estiran de borde a borde,
  con inputs y botones anormalmente anchos.

**Fix recomendado:** un solo mecanismo de "ancho máximo de contenido" (guideline real al 8-10% en
pantallas anchas, o un `ConstraintLayout` con `app:layout_constraintWidth_max` fijo, p. ej. 480-560dp)
aplicado consistentemente a las 5 pantallas (login + 4 pasos), no reinventado por archivo.

### A15.5 — 🔴 Entrega de correos institucionales: el mecanismo de envío no es adecuado para correo `@ice.go.cr`
`functions/index.js`, `getTransporter()` (L76-91) y `sendVerificationCode` (L768-810):
- El correo se envía con `nodemailer.createTransport({ service: "gmail", auth: { user, pass } })` —
  es decir, **relay SMTP a través de una cuenta de Gmail estándar** (usuario/clave en los secrets
  `MAIL_USER`/`MAIL_PASS`), no un proveedor transaccional con dominio propio verificado.
- **Hay que confirmar si `MAIL_USER` es una cuenta @gmail.com personal o una cuenta de Google Workspace
  con dominio propio** — no es visible en el código (vive en Secret Manager), pero el síntoma reportado
  (tarda mucho o nunca llega a `@ice.go.cr`) es exactamente el patrón esperado si es una cuenta Gmail
  normal: filtros de seguridad institucionales/gubernamentales suelen tratar con más severidad el correo
  automatizado que llega desde relays de webmail gratuito (Gmail/Outlook/Yahoo) que desde un dominio
  propio con SPF/DKIM/DMARC alineados — precisamente porque ese patrón (dominio del remitente no
  coincide con la marca "TecniApp ICE" del `from`) es indistinguible, para un filtro automatizado, de
  un intento de phishing.
- Una cuenta Gmail normal (no Workspace) tiene un **límite de ~500 envíos/día**; si se alcanza, los
  envíos fallan o se retrasan silenciosamente sin que la app se entere.
- **El código nunca verifica entrega real, solo aceptación SMTP:** `sendMailWithRetry` (L96-120)
  considera éxito en cuanto Gmail acepta el mensaje para relay (`transporter.sendMail` resuelve), y
  `Paso1Fragment`/`Paso2Fragment` muestran inmediatamente "Te enviamos un código a…" en ese momento
  (L244, L203). Si el servidor de correo del ICE luego descarta el mensaje silenciosamente (muy común
  en filtros institucionales estrictos, sin generar rebote), **la app le informa éxito al usuario de
  todos modos** — coincide exactamente con "he notado que nunca llega" pero sin ningún error visible.
- No hay reintento a otro canal, ni registro de si el ICE efectivamente aceptó/rechazó el mensaje en su
  propio gateway (eso solo lo sabría un proveedor con webhooks de entrega/rebote).

**Opciones de fix (requieren decisión, no es un fix mecánico):**
1. **Migrar a un proveedor transaccional** (SendGrid, Amazon SES, Mailgun, Postmark) con un dominio
   propio verificado (SPF + DKIM + DMARC) — mejora sustancial de reputación de entrega frente a
   filtros institucionales, y da visibilidad real de rebotes/entregas vía webhook.
2. **Quedarse en Google pero con Google Workspace** (dominio propio, no Gmail gratuito) — mejor que hoy,
   pero sigue sin visibilidad de entrega y sigue dependiendo de la reputación general de Google.
3. **Independientemente de 1 o 2: coordinar con el equipo de TI/seguridad del ICE** para que
   permitan explícitamente (allowlist) el remitente/dominio en su gateway de correo institucional —
   el usuario ya sospechaba esto ("existen políticas de seguridad que impiden que lleguen") y es
   probable que ningún cambio puramente técnico lo evite del todo sin este paso administrativo.
4. **Canal alterno/de respaldo:** ya se captura el número celular en Paso1 — evaluar SMS como canal
   de verificación alterno o principal, evitando por completo el problema de filtros de correo
   institucional (implica costo por SMS; decisión de producto, no técnica).

Estas 4 opciones son una decisión del usuario, no una implementación unilateral — igual que las
decisiones de diseño pendientes de A14.

---

## 1.8 Hallazgo nuevo — 🔴🔴 A16 (CRÍTICO, COSTO REAL EN PRODUCCIÓN) — `syncAveriasYNotificar` descarga `/averias` completo cada 2 minutos

**Fecha: 2026-07-15.** Origen: el usuario reportó factura real de **$25.18** en Firebase Console, con
**3.2 GB de descarga de Realtime Database en un solo día** (cuota gratis: 360 MB/día) y 36.9 GB
acumulados en el período de facturación. Verificado leyendo `functions/index.js` línea por línea — no
es una sospecha, es la causa confirmada.

### El bug

`functions/index.js:599`, dentro de `syncAveriasYNotificar`:
```js
const allExistingSnap = await dbA.ref("averias").get();   // descarga TODO /averias
```

Esta línea descarga el nodo `/averias` **completo** — todas las averías que han existido alguna vez,
resueltas o no, nunca purgadas — en **cada ejecución** de la función. La función corre con
`schedule: "every 2 minutes"` (línea 577), es decir, **720 veces al día**. El nodo `/averias` pesaba
**8.8 MB** en el export más reciente (`firebase json/tecniapp-ice-averias-export.json`) y solo crece
con el tiempo (nunca se eliminan casos viejos). Cuenta simple: 720 × 8.8 MB ≈ **6+ GB/día solo de esta
línea** — coincide con el volumen real reportado.

### Por qué coincide exactamente con la fecha del pico

Esta función corría cada **5 minutos** (288 ejecuciones/día) antes del 2026-07-09. Ese día se desplegó
el fix de A13 (bajar el intervalo a 2 minutos para reducir la latencia de detección de averías nuevas)
— eso multiplicó por **2.5x** la frecuencia de esta lectura completa, que ya era cara antes. El bug no
lo creó A13, **pero A13 lo hizo 2.5 veces más caro sin que nadie se diera cuenta**, porque el enfoque
del análisis en ese momento fue la latencia de notificación, no el costo de esta lectura específica. El
gráfico de facturación del usuario muestra el pico empezando exactamente el 9 de julio.

### Por qué el código lee todo el árbol

Para cada avería que llega de la API externa del ICE en un ciclo, la función necesita comparar contra
el estado actual en Firebase (`existing = allExisting[caseId]`, `existingIsNew`,
`existingHasBeenNotified`, la lógica de `bloquearPromocionAClorResuelta`, y `hasMeaningfulChanges`) para
decidir si escribe una actualización o la salta. En vez de pedir **solo los `caseId` que vienen en el
batch de esa ejecución** (que la API del ICE devuelve, presumiblemente muchísimo más chico que el
archivo histórico completo), el código baja la colección entera para tener "todo a mano" antes de
iterar.

### Fix recomendado (revisado 2026-07-15 — mejor que la propuesta inicial)

La primera versión de este fix proponía reemplazar la lectura completa por lecturas puntuales
(`dbA.ref("averias").child(caseId).get()` por cada caso). Es mejor, pero sigue tocando `/averias` en
cada ciclo. **Hay una opción superior usando algo que ya existe en el código:** la función ya mantiene
`averias_last_snapshot` (línea 594) — un nodo hermano mucho más liviano que guarda, por `caseId`, solo
`{ estado, agenciaTag, regionTag, ts }`. `hasMeaningfulChanges()` (línea 222), en cambio, compara 12
campos (`estadoClor`, `observacionesClor`, `causaClor`, `agencia`, `nombreAgencia`, `region`, `nise`,
`clientesAfectados`, `lat`, `lng`, `fechaInicioMillis`, `estado`) — campos pequeños (texto/números, no
fotos), que hoy solo se pueden comparar leyendo el registro completo de `/averias`.

**Fix correcto: ampliar `averias_last_snapshot` para que guarde esos 12 campos también** (sigue siendo
un nodo chico, nada de fotos ni descripciones largas). Con eso, la función deja de necesitar leer
`/averias` **en absoluto** durante la comparación — compara contra el snapshot ya cargado (una sola
lectura chica por ciclo, no una por caso ni el árbol completo) y **solo escribe** en `/averias/{caseId}`
cuando `hasMeaningfulChanges` detecta una diferencia real. Esto es más barato que la propuesta de
lecturas puntuales por caso, porque elimina toda lectura de `/averias` para comparar, no solo la reduce
de "árbol completo" a "una por caso".

**Sobre acotar por región:** ya está resuelto, y no en este archivo — `AveriasRepository.kt` (cliente
Android) ya sincroniza cada teléfono solo por región/agencia del usuario vía
`orderByChild(...).equalTo(...)` (logs `[SCOPED_DELTA]`/`[SCOPED_GUARD]`, confirmado en código). Esta
Cloud Function, en cambio, no pertenece a ningún usuario ni región — es la única vía de ingesta desde
la API externa del ICE/Aranda (`ICE_URL`, endpoint fijo sin parámetro de región) hacia Firebase, y por
diseño tiene que procesar el feed nacional completo para que el resto del sistema (incluida la sync
por región de cada teléfono) tenga de dónde servirse. No aplica acotar esta función por región.

### Confirmación con datos reales (2026-07-15) — desglose por instancia de Firebase Console

El usuario compartió el desglose real de consumo por base de datos para el período jul 15-16:
`tecniapp-ice-averias` = **3.38 GB**; el resto de las 9 instancias combinadas (`tecniapp-ice` 1.31 MB,
`datosgenerales` 422.89 KB, `default-rtdb` 35.71 MB, `inventario` 301.24 KB, `luminarias` 319.95 KB,
`materiales` 343.37 KB, `personal` 66.14 KB, `planilla` 1.4 KB, `programacion` 13.01 KB, `user` 2.31 MB)
suman menos de 40 MB. **`tecniapp-ice-averias` es ~99% del consumo total del día.** Esto confirma sin
ambigüedad que el diagnóstico de A16 es la causa dominante — el bug de Medidores (`ANALISIS-BD.md`,
dentro de `default-rtdb`) sigue siendo real y vale la pena corregirlo, pero es ruido de fondo
comparado con Averías (35.71 MB vs. 3.38 GB). **Prioridad absoluta: aplicar el fix del snapshot en
`syncAveriasYNotificar` (arriba) antes que cualquier otra cosa de este documento.**

### A16.2 — 🟠 Nueva petición del usuario (2026-07-15): que el sync del teléfono siga las "agencias de preferencia", no la agencia fija del perfil

Verificado: hoy son dos mecanismos completamente desconectados.
- **Qué se descarga/sincroniza** (`AveriasRepository.resolveSyncScope()`): se basa en la
  agencia/región **del perfil del usuario** (`localUser.region`/`localUser.agencia`), fija, no
  configurable por el usuario. La consulta primaria filtra por `agenciaTag` propio; **solo si esa
  consulta no encuentra nada** cae a un fallback que trae la región completa
  (`[SCOPED_GUARD] reason=fallback_not_buildable` / stage=fallback en el código, línea ~1405-1425).
  Este fallback silencioso es un riesgo de costo no cuantificado todavía: si el `agenciaTag` no calza
  seguido (el mismo tipo de inconsistencia de claves que aparece en el resto del proyecto), el teléfono
  podría estar cayendo a "traer la región completa" más seguido de lo esperado, sin que nadie lo note.
- **"Agencias de preferencia"** (`AveriaNotificationPreferences`, campo `notificationAgencies` en
  `/usuarios/{uid}`): hoy **no afecta qué se descarga en absoluto** — solo se usa server-side en
  `userWantsThisAveria()` (`functions/index.js`) para decidir a quién enviarle el push. Agregar o
  quitar una agencia de esta lista hoy no dispara ni detiene ninguna sincronización.

**Lo que pide el usuario:** que el sync real (no solo las notificaciones) siga esta lista de
preferencias — agregar una agencia dispara su descarga/actualización, desactivarla detiene el sync y
purga lo local de esa agencia. Es un cambio de diseño legítimo (conecta algo que ya existe, no inventa
un mecanismo nuevo), pero **cambia comportamiento visible**: hoy un técnico ve en su lista de Averías
las de su agencia asignada sin importar sus preferencias de notificación; con este cambio, desactivar
una agencia también la haría desaparecer de la lista, no solo de las notificaciones. Confirmar con el
usuario cuál de estas dos variantes quiere antes de implementar:
- **(A) Reemplazo total:** el sync sigue 100% la lista de preferencias, ya no hay "agencia fija del
  perfil" como respaldo automático.
- **(B) Base + extras:** la agencia del perfil siempre se sincroniza (comportamiento actual, sin
  cambios), y la lista de preferencias permite sumar agencias **adicionales** a sincronizar/notificar
  encima de esa base.

**Decisión (2026-07-15, tomada por el usuario): variante B.** Motivo: la variante A arriesga que un
técnico que nunca configuró preferencias se quede sin ver ninguna avería (rompe el flujo principal de
trabajo); B garantiza que la agencia propia siempre funcione sin configuración, y limita el costo
exactamente a lo que el usuario pidió — las agencias *extra* (no la propia) solo se sincronizan si están
activas en preferencias, y se detienen/purgan al desactivarlas.

**Pendiente de implementar** (cualquiera de las dos variantes): hacer que `resolveSyncScope()` (o un
mecanismo nuevo en paralelo) reaccione a `AveriaNotificationPreferences.selectedAgenciesFlow()`:
al agregar una agencia, disparar de inmediato una sync delta acotada a esa agencia (no esperar el
próximo ciclo de `AveriasSyncWorker`, cada 15 min); al quitarla, detener su sync futuro y borrar de
Room (`dao.deleteByAgencia(...)` o equivalente) las averías locales de esa agencia para no seguir
ocupando espacio ni volver a sincronizarlas por error.

**Nota secundaria (mismo archivo, mismo patrón, menor impacto):** línea 714,
`const usersSnap = await dbU.ref("usuarios").get()` — también lee el nodo completo de usuarios, pero
solo se ejecuta cuando `toNotify.length > 0` (hay algo que notificar), no en cada ciclo, y
`tecniapp-ice-user-export.json` pesa apenas ~5.8 KB — impacto insignificante comparado con el de
`/averias`, no es prioridad.

**No confundir con el Hallazgo del análisis de Medidores** (`ANALISIS-BD.md`): ese es un bug distinto
(`obtenerReferenciaSubregion` en el cliente Android, disparado por búsquedas de técnicos en campo) que
también contribuye al consumo, pero es independiente de este. Ambos están activos hoy; este (A16) es
casi con certeza el de mayor impacto porque corre 24/7 sin importar si alguien usa la app.

### Acción inmediata recomendada (antes de cualquier otra cosa de este documento)

1. Configurar la alerta de presupuesto en Google Cloud Billing (pendiente desde A12 Fase 5, nunca se
   hizo) — no frena el gasto pero avisa.
2. Aplicar el fix de esta línea y desplegar `syncAveriasYNotificar` cuanto antes — es un cambio de
   código puro, no depende del rebuild de las 12 RTDB.
3. Revisar en Firebase Console → Realtime Database el desglose por instancia para confirmar que
   `tecniapp-ice-averias` concentra la mayoría del consumo, antes de asumir que está 100% resuelto tras
   el fix.

---

## 1.9 Hallazgo nuevo — 🔴🔴 A17 (COSTO REAL, continuación de A16) — el fix de A16 dejó el snapshot creciendo sin fin y se seguía leyendo entero cada 2 min

**Estado: ✅ desplegado y verificado en producción (2026-07-16). Detalle de ejecución en `log.md` §A17.**

### El bug (efecto colateral de la solución de A16)

La solución de A16 hizo dos cosas: (1) dejó de leer `/averias` completo y (2) **amplió**
`averias_last_snapshot` para guardar ~15 campos por caso. Pero conservó `const next = { ...last }`,
que **acumula todos los casos históricos para siempre**. Resultado medido el 2026-07-16:

- `averias_last_snapshot` = **1.67 MB / 13.170 casos** (la API del ICE solo devuelve ~354 por poll).
- La CF lo lee entero con `snapRef.get()` **cada 2 min → 1.67 MB × 720/día ≈ 36 GB/mes**, contra la
  cuota gratis de descarga RTDB de 10 GB/mes. La descarga se factura también cuando la hace la CF.
- Es **server-side**: independiente del nº de dispositivos (por eso ocurría "con un solo dispositivo").

**Fix:** `const next = {}` — reconstruir el snapshot solo con los casos del poll actual (preservando
`lastNotifiedAt`). Verificado: **1.67 MB/13.170 → 147 KB/357** en el primer ciclo (~36 GB/mes → ~1.1).

### A17.2 — Retención de `/averias` (crecía sin fin: 13.170 casos / 6.26 MB)

Nueva CF `limpiarAveriasAntiguas` (diaria 03:00 CR): borra **solo de Firebase** las **pendientes y
anuladas con >7 días que ya NO están en el feed del ICE** (guarda anti-recreación/re-notificación vía
`averias_last_snapshot`). Las **resueltas se conservan**. Acota el nodo vivo y el "seed" del dispositivo.

### A17.3 — Notificaciones de resueltas silenciadas

`AveriaNotificationDispatcher` usaba el canal con sonido para todo; el canal silencioso
`averias_resuelta_v1` existía sin usarse. Fix: `RESOLVED` → canal silencioso + `setSilent`.

### A17.4 — Bug "Resuelta (CLOR)" → "Resuelta" (cierra la "regresión a vigilar" de A16)

`AveriasRepository.upsertFromPush` promovía `estado→Resuelta` en casos existentes pero **no persistía
`estadoClor`** → el chip perdía "(CLOR)" permanentemente. Datos en Firebase sanos (7.632 con
`estadoClor="RESUELTA"`). Fix: persistir `estadoClor/causaClor/observacionesClor` con el mismo bloqueo
anti-override del pull. Es el root-cause de la regresión anticipada en A16 (`log.md` líneas 999-1006).

### A17.5 — Rediseño empresarial de notificaciones

Sin emojis, tono corporativo. **Colapsada:** `agencia · dirección · caso · estado · hora de reporte`.
**Expandida:** N.° de caso, Estado, Agencia, Dirección, Localización (siempre, aunque vacía → "—"),
NISE, Descripción, Hora de reporte. Campos vacíos muestran "—". Detalle en `log.md` §A17.5.

### Pendiente de confirmación

- Igual que A16: confirmar en Firebase Console la baja real de consumo 24-48 h post-deploy antes de
  dar A16/A17 por 100% cerrados.

---

## 4. Deficiencias de diseño (UX / estructura de proyecto)

- **⚪ D1 — Archivos "gigantes" concentran demasiada UI+lógica en un solo Fragment/BottomSheet:** `AveriaDetalleBottomSheet.kt` (2181 líneas), `ReportesViewModel.kt` (1871), `LocalizacionFragment.kt` (1601), `AdminManagementFragment.kt` (1483) son difíciles de navegar, revisar en PRs y testear. Recomendado extraer sub-componentes (p. ej. el formulario de "cambio de medidor" dentro de `AveriaDetalleBottomSheet` como su propio `BottomSheetDialogFragment` reutilizable).
- **⚪ D2 — Falta de un layer de "casos de uso" o `UseCase` intermedio:** los ViewModels llaman directamente a métodos de bajo nivel del repositorio (que a su vez mezclan Room + Firebase). Para lógica de negocio no trivial (p. ej. "registrar reparación de luminaria y descontar materiales del inventario", que hoy vive dentro de `RoomRepository.registrarReparacionLuminaria`) un `UseCase` explícito mejoraría la testabilidad y la legibilidad de la intención de negocio.
- **⚪ D3 — README del proyecto es mínimo** (2KB) y no documenta la topología multi-Firebase ni el estado real del módulo PM; ahora que existe este `AUDITORIA.md` y el `CLAUDE.md` ampliado, vale la pena enlazarlos desde el `README.md` para que cualquier persona que abra el repo por primera vez los encuentre.
- **⚪ D4 — Carpeta `app/sampledata` presente** — confirmar si tiene contenido real usado por Design/Preview de Android Studio o si es un remanente vacío del template inicial de Android Studio (candidato a limpieza si está vacía).

---

## 5. Plan de acción priorizado (roadmap sugerido) — actualizado 2026-07-09 (sesión de consumo/Spark-Blaze)

**P0 — Completados (código + verificación en dispositivo/producción):**
1. ✅ **A9** — Sync incremental de Averías verificado en SM-A566E: `[SCOPED_DELTA] recibidos=2–27` vs. MB completos antes. >99% reducción de bandwidth.
2. ✅ **A7** — Git limpio, proyecto web fuera del índice (commit `edafc6b0`).
3. ✅ **C4** — Fallbacks de escaneo completo eliminados (commit `953563b5`).
4. ✅ **A10** — Pipeline de auto-actualización firmado, release `v1.1.0` publicado y `update.json` verificado de punta a punta.
5. ✅ **A11** — PII purgada del historial de GitHub (`git filter-repo` + force push).
6. ✅ **A12 (código, Fases 0-4)** — Compuerta `_meta`/watermark para técnicos, materiales, medidores y vehículos; debounce de listeners realtime (7 min de keepalive). Todo compila y es retrocompatible (cae a descarga completa si `_meta` aún no existe). Ver `log.md` para el detalle exacto por fase.

**P0 pendiente — todo lo que requiere tocar Firebase en producción, secuenciado junto al rebuild de las 12 bases (decisión ya tomada: hacerlo todo en un solo momento, no dos veces):**
- **A12 (servidor):** desplegar las 3 Cloud Functions nuevas (`bumpMetaTecnicos`, `bumpMetaMateriales`, `bumpMetaMedidores`), sembrar los nodos `_meta` iniciales, y agregar `.indexOn: "updatedAt"` a las reglas de `/vehiculos`. Lo ejecuta el usuario (decisión tomada: Claude no despliega a producción sin supervisión directa).
- **A13 — margen de detección de averías reducido (código ✅, deploy pendiente):** se descartó la idea de "volverla event-driven" (no aplica: es un poll a la API externa Aranda del ICE, no un reactor a Firebase — ver §1.5). En su lugar se bajó el `schedule` de `every 5 minutes` a `every 2 minutes` en `functions/index.js`. Se agrupa con el mismo despliegue de Cloud Functions de A12 para no tocar `functions/index.js` en producción dos veces.
- **A4:** diseñar reglas de seguridad por instancia desde el primer día del rebuild (mínimo `auth != null`) — coincide en el tiempo con el paso de consolidación/rediseño de A12.
- **Fase 5 de A12 (no es código):** configurar en Google Cloud Billing un presupuesto bajo (ej. $1-5 USD) con alertas al 50/90/100% — acción manual del usuario, independiente del rebuild, se puede hacer ya mismo.
- **Verificación final pendiente (igual que se hizo con A9):** una vez desplegado el servidor, probar en dispositivo real que la compuerta `_meta` efectivamente evita las re-descargas y que las averías nuevas llegan sin el margen de 5 min.

**P1 — Retomar cuando se resuelva el rediseño de Firebase:**
7. Completar el módulo Programación/Planillas siguiendo el plan de 5 pasos de `log.md` §Fase 3 (A2/A3), una vez decidida la tecnología única de datastore con la web.
8. Dividir `RoomRepository` y `FirebaseSyncManager` por dominio (B1, B2) — refactor grande, pospuesto deliberadamente.
9. Centralizar la política de merge de vehículos/catálogos en una sola función testeada (C2).
10. Migrar `syncState` de string libre a enum + `TypeConverter` (C3) — alcance real: 104 usos en 30 archivos, requiere sesión dedicada con build/test iterativo (ya evaluado y diferido conscientemente).

**P2 — Calidad y experiencia de desarrollo a mediano plazo:**
11. Empezar una suite de tests unitarios sobre lógica pura (normalizadores, mergers, `RetryPolicy`) (B9).
12. Romper los Fragments/ViewModels más grandes en componentes menores (D1, D2 de la sección de diseño).
13. Mantener `README.md`/`CLAUDE.md`/`AUDITORIA.md` enlazados y actualizados a medida que avance el rediseño de Firebase (D3).
14. Eliminar/marcar `@Deprecated` la función `buscarMedidorEnFirebase` con fallback en `FirebaseSyncManager` (ya sin callers desde C4, candidato a limpieza menor).
