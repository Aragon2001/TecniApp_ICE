# INDEX — TecniApp (Android)

**TecniApp** — desarrollado por **Arasoft Solutions** para el **Instituto Costarricense de Electricidad (ICE)**.

Punto de entrada rápido a la documentación de este proyecto. Este proyecto es la app **Android** de campo del ICE. Su contraparte web vive en la carpeta hermana `Tecniapp web/` (documentación propia: `Tecniapp web/INDEX.md`).

## Documentos de este repositorio

| Documento | Para qué sirve |
|---|---|
| [`CLAUDE.md`](./CLAUDE.md) | Referencia completa de arquitectura: stack, las 12 bases de Firebase, las 2 bases Room, mapa de todos los módulos/paquetes y qué hace cada archivo relevante. Léelo primero si vas a tocar código. |
| [`log.md`](./log.md) | Registro cronológico de las correcciones ejecutadas sobre la auditoría (qué se cambió, riesgos y pendientes). |
| [`AUDITORIA.md`](./AUDITORIA.md) | Auditoría técnica: bugs confirmados, deuda técnica, riesgos de seguridad y un plan de acción priorizado (P0/P1/P2). Léelo antes de decidir en qué trabajar. |
| [`README.md`](./README.md) | Introducción original del proyecto (breve). |

## Mapa mental rápido del proyecto

- **6 dominios de negocio:** Averías · Medidores · Luminarias · Inventario · Vehículos · Programación/Planillas (este último incompleto, ver `AUDITORIA.md` §A2).
- **Arquitectura:** MVVM + Repository, offline-first en lectura, single-module, sin DI framework.
- **Persistencia:** 2 bases Room (`AppDatabase` v31, `PmDatabase` v1) + **12 instancias separadas de Firebase Realtime Database** + 1 Firestore (solo consumida desde la web hoy). *(Las RTDB están en proceso de rediseño — ver `log.md` §A4.)*
- **Sync:** `AveriasSyncWorker` (activo, cada 15 min) es un respaldo — las averías nuevas llegan casi al instante vía push FCM con datos embebidos (ver `AUDITORIA.md` §A13). `Synchronizer` orquesta la sync manual/al iniciar sesión; desde A12, técnicos/materiales/medidores/vehículos usan una compuerta `_meta`/`updatedAt` para no re-descargar el catálogo completo si no cambió (código listo, servidor pendiente de desplegar). La cola de sync del módulo PM (`PmSyncManager`/`PmSyncWorker`) existe pero nunca se dispara.

## Por dónde empezar según tu objetivo

- **Voy a arreglar un bug de averías** → `CLAUDE.md` §5.5, luego `ui/averias/AveriasViewModel.kt` / `AveriasRepository.kt`.
- **Voy a revisar seguridad de Firebase** → `AUDITORIA.md` §1 (Hallazgo A4) y `database.rules.json`.
- **Voy a decidir el futuro del módulo Planillas/PM** → `AUDITORIA.md` §1 (Hallazgos A2 y A3) — leer completo antes de escribir código nuevo ahí.
- **Voy a entender cómo se relaciona esto con la web** → `CLAUDE.md` §8 y `AUDITORIA.md` Hallazgos A3 y A7.
- **🔴 Costo real de Firebase (averías)** → `AUDITORIA.md` §1.8/§1.9 (Hallazgos A16 y A17). A16 (descarga de `/averias` completo cada 2 min) y A17 (el snapshot `averias_last_snapshot` crecía sin fin y se leía entero cada 2 min → ~36 GB/mes) están **✅ desplegados y verificados** (2026-07-16: snapshot 1.67 MB → 147 KB). Pendiente: confirmar la baja de consumo en Firebase Console 24-48 h. Detalle de ejecución en `log.md` §A17.
- **Voy a tocar consumo de datos/Firebase o el plan de facturación** → `AUDITORIA.md` §1.4/§1.5/§1.8/§1.9 (Hallazgos A12, A13, A16, A17) + `ANALISIS-BD.md` (diagnóstico de por qué consultar un medidor es lento) y `log.md` §"Ejecución del plan A12" / §A17 — parte de A12 desplegado (2026-07-09) y A16/A17 desplegados (2026-07-16). Nota: la retención de `/averias` (`limpiarAveriasAntiguas`) y las CF de A12 son infra que debe re-aplicarse tras el rebuild de RTDB (checklist en `firebase.json`).
- **Voy a tocar diseño/UI (botones, íconos, colores, tipografía)** → `AUDITORIA.md` §1.6 (Hallazgo A14) y `PROMPT_AUDITORIA_DISENO.md` — hay 3 decisiones de diseño pendientes del usuario antes de migrar pantallas.
- **Voy a tocar Login/Registro (UX de carga o entrega de correos)** → `AUDITORIA.md` §1.7 (Hallazgo A15) — feedback de carga ausente en el wizard de registro (fix objetivo, sin decisiones pendientes) y mecanismo de envío de correo institucional vía Gmail/nodemailer (requiere decisión del usuario entre 4 opciones, ver A15.5).
- **Soy nuevo en el proyecto y quiero el panorama completo** → `CLAUDE.md` de arriba a abajo (~15 min de lectura), luego el resumen ejecutivo de `AUDITORIA.md` §0.
