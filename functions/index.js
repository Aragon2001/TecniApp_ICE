/* eslint-disable */

const { onSchedule } = require("firebase-functions/v2/scheduler");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { onValueCreated, onValueWritten } = require("firebase-functions/v2/database");
const { defineSecret } = require("firebase-functions/params");
const { setGlobalOptions } = require("firebase-functions/v2");

const { initializeApp } = require("firebase-admin/app");
const { getDatabase, ServerValue } = require("firebase-admin/database");
const { getAuth } = require("firebase-admin/auth");
const { getMessaging } = require("firebase-admin/messaging");
const axios = require("axios");
const correo = require("./correo");
const equipo = require("./equipo");
const crypto = require("crypto");

const MAIL_USER = defineSecret("MAIL_USER");
const MAIL_PASS = defineSecret("MAIL_PASS");

const DB_AVERIAS_URL = "https://tecniapp-ice-averias.firebaseio.com";
const DB_USERS_URL = "https://tecniapp-ice-user.firebaseio.com";

// Topes para no salir de la capa gratuita: 1/6 de CPU, sin instancias en espera y pocas a la vez.
// Si algo entra en bucle, se frena en lugar de escalar.
setGlobalOptions({
  memory: "256MiB",
  cpu: "gcf_gen1",
  concurrency: 1,
  minInstances: 0,
  maxInstances: 3,
  timeoutSeconds: 60,
});

initializeApp();

const averiasApp = initializeApp(
  { databaseURL: DB_AVERIAS_URL },
  "averias"
);

const usersApp = initializeApp(
  { databaseURL: DB_USERS_URL },
  "users"
);

const dbAverias = getDatabase(averiasApp);
const dbUsers = getDatabase(usersApp);

// ─── CATÁLOGOS ──
// No tienen fecha por registro: sus cambios se anotan aparte (ver `registrarCambio`).
const DB_PERSONAL_URL = "https://tecniapp-ice-personal.firebaseio.com";
const DB_MATERIALES_URL = "https://tecniapp-ice-materiales.firebaseio.com";
const DB_LOCALIZACIONES_URL = "https://tecniapp-ice.firebaseio.com";
const DB_MEDIDORES_URL = "https://tecniapp-ice-default-rtdb.firebaseio.com";

const personalApp = initializeApp({ databaseURL: DB_PERSONAL_URL }, "personal");
const materialesApp = initializeApp({ databaseURL: DB_MATERIALES_URL }, "materiales");
const medidoresApp = initializeApp({ databaseURL: DB_MEDIDORES_URL }, "medidores");
const localizacionesApp = initializeApp({ databaseURL: DB_LOCALIZACIONES_URL }, "localizaciones");

// Planillas, guardias y colaboraciones entre cuadrillas.
const DB_PLANILLA_URL = "https://tecniapp-ice-planilla.firebaseio.com";
const planillaApp = initializeApp({ databaseURL: DB_PLANILLA_URL }, "planilla");
const dbPlanilla = getDatabase(planillaApp);

// Inventario de los camiones y su catálogo.
const DB_INVENTARIO_URL = "https://tecniapp-ice-inventario.firebaseio.com";
const DB_GENERALES_URL = "https://tecniapp-ice-datosgenerales.firebaseio.com";
const dbInventario = getDatabase(initializeApp({ databaseURL: DB_INVENTARIO_URL }, "inventario"));
const dbGenerales = getDatabase(initializeApp({ databaseURL: DB_GENERALES_URL }, "generales"));

const dbPersonal = getDatabase(personalApp);
const dbMateriales = getDatabase(materialesApp);
const dbLuminarias = getDatabase(initializeApp({ databaseURL: "https://tecniapp-ice-luminarias.firebaseio.com" }, "luminarias"));
const dbProgramacion = getDatabase(initializeApp({ databaseURL: "https://tecniapp-ice-programacion.firebaseio.com" }, "programacion"));
const dbMedidores = getDatabase(medidoresApp);
const dbLocalizaciones = getDatabase(localizacionesApp);

// Réplica EXACTA de FirebaseSyncManager.normalizarClave (Kotlin): NFD → quita diacríticos
// (\p{Mn}) → minúsculas → quita todo lo que no sea [a-z0-9]. Debe coincidir carácter por carácter
// con el cliente para que la clave de `/Medidores_meta/{sub}` que escribe la CF sea la misma que
// la app intenta leer.
function normalizarClave(valor) {
  if (!valor) return null;
  const limpio = String(valor)
    .normalize("NFD")
    .replace(/\p{Mn}+/gu, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "");
  return limpio || null;
}

// ─── CORREOS ────────────────────────────────────────────────────────────────
const enviarCorreo = (mensaje) => correo.enviarCorreo({ user: MAIL_USER.value(), pass: MAIL_PASS.value(), ...mensaje });

/* =========================================================
   HELPERS
   ========================================================= */

function toNumberOrNull(v) {
  if (v === null || v === undefined) return null;
  const s = String(v).trim().replace(",", ".");
  if (!s) return null;
  const n = Number(s);
  return Number.isFinite(n) ? n : null;
}

function emailKey(email) {
  return String(email || "")
    .trim()
    .toLowerCase()
    .replace(/\./g, ",")
    .replace(/#/g, "_")
    .replace(/\$/g, "_")
    .replace(/\[/g, "_")
    .replace(/\]/g, "_");
}

function norm(v) {
  return String(v || "").trim().toUpperCase();
}

function normTag(x) {
  return String(x || "")
    .trim()
    .toUpperCase()
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .replace(/[^A-Z0-9]+/g, "_")
    .replace(/^_+|_+$/g, "");
}

function toBooleanOrDefault(v, fallback = true) {
  if (v === null || v === undefined) return fallback;
  if (typeof v === "boolean") return v;
  const s = String(v).trim().toLowerCase();
  if (!s) return fallback;
  if (["true", "1", "yes", "si", "sí", "on"].includes(s)) return true;
  if (["false", "0", "no", "off"].includes(s)) return false;
  return fallback;
}

function extractUserTokens(user) {
  const set = new Set();
  // A quien se le suspendió el acceso no le llega nada, aunque su teléfono siga registrado.
  if (user?.activo === false) return [];
  const add = (v) => {
    const t = String(v || "").trim();
    if (t) set.add(t);
  };
  add(user?.fcmToken);
  add(user?.fcm?.currentToken);
  if (Array.isArray(user?.fcmTokens)) user.fcmTokens.forEach(add);
  if (user?.fcm?.tokens && typeof user.fcm.tokens === "object") {
    Object.values(user.fcm.tokens).forEach(add);
  }
  return Array.from(set);
}

function envelopePayload(respData) {
  if (!respData) return [];
  return (
    respData.respuesta ||
    respData.data ||
    respData.items ||
    respData.averias ||
    respData.Averias ||
    []
  );
}

/** Huella del contenido usado, sin depender del orden en que lo devuelva el origen. */
function hashFeed(averias) {
  const filas = averias
    .map((a) =>
      JSON.stringify([
        a.noCaso, a.estado, a.agencia, a.nombreAgencia, a.region, a.nise, a.clientesAfectados,
        a.latitud, a.longitud, a.fechaInicio, a.observaciones, a.causa, a.manualSalidaVehiculo, a.horaCierreInterrupcion,
      ])
    )
    .sort();
  return crypto.createHash("sha1").update(filas.join("\n")).digest("base64");
}

function normalizeEstado(estado) {
  if (!estado) return "";
  const e = estado.toString().trim().toUpperCase();
  if (e === "RESUELTO" || e === "RESUELTA" || e === "SOLUCIONADO") return "RESUELTA";
  if (
    e === "NUEVO" ||
    e === "PENDIENTE" ||
    e === "ACEPTADO" ||
    e === "EN DESPLAZAMIENTO" ||
    e === "EN ATENCION" ||
    e === "EN ATENCIÓN"
  ) return "PENDIENTE";
  return "PENDIENTE";
}

function isEstadoAppResuelta(estado) {
  if (!estado) return false;
  return estado.toString().trim().toUpperCase().includes("RESUEL");
}

function hasMeaningfulChanges(existing, payload) {
  const fields = [
    "estadoClor",
    "observacionesClor",
    "causaClor",
    "agencia",
    "nombreAgencia",
    "region",
    "nise",
    "clientesAfectados",
    "lat",
    "lng",
    "fechaInicioMillis",
    "estadoIce",
    "salidaIceMillis",
    "cierreIceMillis",
  ];

  if ("estado" in payload) {
    fields.push("estado");
  }

  return fields.some((field) => {
    const prev = existing?.[field];
    const next = payload?.[field];
    if (prev === next) return false;
    if (
      (prev === null || prev === undefined) &&
      (next === null || next === undefined)
    ) return false;
    return String(prev ?? "") !== String(next ?? "");
  });
}

/**
 * `agencias`: las que atienden la avería en este momento (ver `agenciasQueAtienden`). A cada persona le
 * llegan los pueblos que atiende su agencia; quien no tiene agencia recibe los de su región.
 */
function userWantsThisAveria(user, agencias, averiaRegionTag) {
  // Un perfil puede decir "Puerto Viejo de Sarapiquí" y el ICE "PUERTO_VIEJO": misma holgura que `laAtiende` en la app.
  const compacta = (v) => normTag(v).replace(/_/g, "");
  const suya = compacta(user?.agencia || user?.agenciaId);
  if (suya) return agencias.map(compacta).some((g) => g && (g.includes(suya) || suya.includes(g)));

  const userRegionTag = normTag(user?.region || user?.regionId || "");
  if (userRegionTag) {
    return (REGION_DE_PERFIL[userRegionTag] || userRegionTag) === averiaRegionTag;
  }

  return true;
}

/* =========================================================
   ZONAS DE ATENCIÓN
   La jefatura dice qué pueblos atiende cada agencia de día y de noche. Misma regla en `ZonasAtencion.kt`
   y en `src/logica/zonas.ts` de la web: si cambia una, cambiar las tres.
   ========================================================= */
/** Los cuatro primeros dígitos de la localización: pueblo-calle-poste-distancia. */
function puebloDe(localizacion) {
  const d = String(localizacion || "").replace(/\D/g, "");
  return d.length < 9 || d.length > 12 ? "" : d.padStart(d.length > 10 ? 12 : 10, "0").slice(0, 4);
}

function turnoDe(zona, ahora) {
  const minuto = Math.floor((ahora - 6 * 3600000) / 60000) % 1440, dia = Number(zona.diaDesde ?? 360), noche = Number(zona.nocheDesde ?? 1080);
  const esDia = dia <= noche ? minuto >= dia && minuto < noche : minuto >= dia || minuto < noche;
  return esDia ? "D" : "N";
}

/**
 * Las agencias con ese pueblo en el turno. Si ninguna lo tiene, la que puso el ICE: un pueblo sin
 * configurar nunca se queda sin quien lo vea.
 */
function agenciasDeSiempre(agenciaTag, pueblo, zonas, ahora) {
  const atienden = pueblo ? Object.keys(zonas || {}).filter((tag) => {
    const t = zonas[tag]?.pueblos?.[pueblo];
    return t === "A" || t === turnoDe(zonas[tag], ahora);
  }) : [];
  if (!atienden.length) return [agenciaTag];
  // La del ICE, si aún no configuró su zona, sigue viendo lo suyo.
  return zonas[agenciaTag]?.pueblos ? atienden : [...new Set([agenciaTag, ...atienden])];
}
/** Permiso temporal de la jefatura para atender fuera de la zona. */
const enEmergencia = (zona, ahora) => (zona?.emergencia && ahora >= Number(zona.emergencia.desde || 0) && ahora < Number(zona.emergencia.hasta || 0) ? zona.emergencia : null);
/** Las de siempre y las que tienen un permiso de emergencia vigente. */
function agenciasQueAtienden(agenciaTag, pueblo, zonas, ahora) {
  const ayudan = Object.keys(zonas || {}).filter((tag) => { const e = enEmergencia(zonas[tag], ahora); return e && (e.agencias?.[agenciaTag] || (pueblo && e.pueblos?.[pueblo])); });
  return [...new Set([...agenciasDeSiempre(agenciaTag, pueblo, zonas, ahora), ...ayudan])];
}
const leerZonas = () => conLimite(dbAverias.ref("zonas").get(), 3000).then((x) => x.val() || {}).catch(() => ({}));

/* =========================================================
   GUARDIAS
   Misma cuenta que `Guardia` en CalculoJornada.kt: si cambia una, cambiar la otra.
   ========================================================= */
const DIA_MS = 86400000;

function enGuardia(guardia, ahora) {
  if (!guardia) return false;
  // Costa Rica es UTC-6 todo el año.
  const inicio = Date.parse(`${guardia.inicio}T00:00:00-06:00`);
  if (!Number.isFinite(inicio)) return false;
  const relevo = Number(guardia.relevo ?? 420) * 60000;
  const ciclo = Math.max(Number(guardia.cadaSemanas) || 1, 1) * 7;
  const dias = Math.min(Math.max(Number(guardia.dias) || 7, 1), ciclo);
  const transcurridos = Math.floor((ahora - inicio - relevo) / DIA_MS);
  return ((transcurridos % ciclo) + ciclo) % ciclo < dias;
}

/** De guardia se avisa siempre; fuera de ella manda la preferencia de cada persona. */
function debeAvisar(uid, user, guardias, avisos, ahora) {
  if (enGuardia(guardias[normalizarPlacaCuadrilla(user.placaVehiculo)], ahora)) return true;
  if (avisos[uid]?.soloGuardia === true) return false;
  return toBooleanOrDefault(user.notificationEnabled, true);
}

/**
 * Planillas acompaña, no manda: con esa base desactivada las lecturas no fallan, se quedan esperando
 * para siempre, y la función se cortaba antes de enviar los avisos de averías.
 */
function conLimite(promesa, ms = 5000) {
  let reloj;
  const limite = new Promise((_, no) => { reloj = setTimeout(() => no(new Error(`sin respuesta en ${ms} ms`)), ms); });
  return Promise.race([promesa, limite]).finally(() => clearTimeout(reloj));
}

/** Pendiente de hace horas que nunca se avisó por una falla nuestra: avisarla ahora solo haría ruido. */
const AVISO_VENCE_MS = 2 * 60 * 60 * 1000;

function shouldNotify(prevEstado, newEstado, existingIsNew, existingHasBeenNotified) {
  const prev = normalizeEstado(prevEstado);
  const curr = normalizeEstado(newEstado);

  if (existingIsNew && curr === "PENDIENTE") return true;
  if (!existingIsNew && !existingHasBeenNotified && curr === "PENDIENTE") return true;
  if (!existingIsNew && prev !== curr && curr === "RESUELTA") return true;

  return false;
}

function generateCode() {
  return crypto.randomInt(100000, 1000000).toString();
}

function extractEmail(data) {
  if (typeof data === "string") return data;
  if (typeof data?.data === "string") return data.data;
  if (typeof data?.data?.data === "string") return data.data.data;
  const direct = data?.email || data?.correo || data?.mail || data?.userEmail;
  if (direct) return direct;
  const nested =
    data?.data?.email ||
    data?.data?.correo ||
    data?.data?.mail ||
    data?.data?.userEmail;
  return nested || "";
}

/* =========================================================
   FECHAS ICE -> MILLIS
   ========================================================= */

function isNoRegistra(v) {
  const s = String(v ?? "").trim().toLowerCase();
  return !s || s === "no registra" || s === "pendiente de verificar";
}

function toMillisCR(v) {
  if (v === null || v === undefined) return null;
  // La salida del vehículo viene con espacio («2026-12-24 08:40»): también es hora de Costa Rica.
  const s = String(v).trim().replace(/^(\d{4}-\d{2}-\d{2}) (?=\d{2}:)/, "$1T");
  if (isNoRegistra(s)) return null;
  // Algunos casos traen el día primero («27/12/2026 23:32:00»).
  const d = /^(\d{1,2})\/(\d{1,2})\/(\d{4})[ T](\d{1,2}):(\d{2})/.exec(s);
  if (d) {
    const ms = Date.parse(`${d[3]}-${d[2].padStart(2, "0")}-${d[1].padStart(2, "0")}T${d[4].padStart(2, "0")}:${d[5]}:00-06:00`);
    return Number.isFinite(ms) ? ms : null;
  }
  if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(s)) {
    const ms = Date.parse(`${s}:00-06:00`);
    return Number.isFinite(ms) ? ms : null;
  }
  if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$/.test(s)) {
    const ms = Date.parse(`${s}-06:00`);
    return Number.isFinite(ms) ? ms : null;
  }
  const ms = Date.parse(s);
  return Number.isFinite(ms) ? ms : null;
}

/* =========================================================
   FCM CHUNKED
   ========================================================= */

/** Los avisos admiten 4 KB en total: un detalle largo no debe impedir que salgan. */
const corto = (v) => String(v ?? "").trim().slice(0, 300);

/**
 * Siempre urgente: con prioridad normal, Android retiene el mensaje mientras el teléfono está en
 * reposo. Pasado `horas` ya no se entrega: avisar de madrugada una avería de ayer solo confunde.
 */
async function sendFcmChunked(tokens, data, tokenToUid, dbU, { horas = 12 } = {}) {
  const CHUNK = 500;
  let totalOk = 0;
  let totalFail = 0;

  for (let i = 0; i < tokens.length; i += CHUNK) {
    const chunk = tokens.slice(i, i + CHUNK);

    const res = await getMessaging().sendEachForMulticast({
      tokens: chunk,
      data,
      android: { priority: "high", ttl: horas * 3600 * 1000 },
      webpush: { headers: { Urgency: "high", TTL: String(horas * 3600) } },
    });
    totalOk += res.successCount;
    totalFail += res.failureCount;

    const tokensToDelete = [];
    res.responses.forEach((r, idx) => {
      if (r.success) return;
      const code = r.error?.code || "";
      if (
        code === "messaging/registration-token-not-registered" ||
        code === "messaging/invalid-registration-token"
      ) {
        tokensToDelete.push(chunk[idx]);
      }
    });

    for (const badToken of tokensToDelete) {
      const uid = tokenToUid.get(badToken);
      if (!uid) continue;
      const userRef = dbU.ref("usuarios").child(uid);
      const key = badToken
        .replace(/\./g, "_").replace(/#/g, "_").replace(/\$/g, "_")
        .replace(/\[/g, "_").replace(/\]/g, "_").replace(/\//g, "_");
      const usuario = (await userRef.get()).val() || {};
      // Un token viejo inválido no debe borrar el que está en uso.
      const bajas = { [`fcm/tokens/${key}`]: null };
      if (usuario.fcmToken === badToken) bajas.fcmToken = null;
      if (usuario.fcm?.currentToken === badToken) bajas["fcm/currentToken"] = null;
      await userRef.update(bajas);
    }
  }

  return { totalOk, totalFail };
}

/* =========================================================
   CRECER A TODO EL PAÍS
   Los técnicos trabajan en la región completa: los cambios y los avisos se reparten por región. Lo de
   `servidor/` solo lo leen las funciones.
   ========================================================= */
const { getStorage } = require("firebase-admin/storage");
const { gzipSync, gunzipSync } = require("node:zlib");
const servidor = (ruta) => dbAverias.ref(ruta ? `servidor/${ruta}` : "servidor");
const BUCKET = "tecniapp-ice.firebasestorage.app";

/** Orden por región y hora del cambio en un solo índice. La misma clave arma `claveRegion` en la app y la web. */
const claveRegion = (region, ms) => `${normTag(region)}#${String(ms).padStart(13, "0")}`;

/** Lo único del perfil que hace falta para decidir un aviso. */
function perfilDeAviso(u) {
  // Quien solo consulta averías, o no las ve, tampoco recibe sus avisos.
  const tokens = u && !u.porConfirmar && equipo.permisosDe(u).averias === "atender" ? extractUserTokens(u) : [];
  if (!tokens.length) return null;
  return sinNulos({
    fcmTokens: tokens, region: u.region || u.regionId || null, agencia: u.agencia || u.agenciaId || null, placaVehiculo: u.placaVehiculo || null,
    notificationEnabled: toBooleanOrDefault(u.notificationEnabled, true),
  });
}

/** El perfil dice «HUETAR» y la avería «Huetar Atlántica»: se comparan con el nombre de la avería. */
const REGION_DE_PERFIL = { HUETAR: "HUETAR_ATLANTICA", CARIBE: "HUETAR_ATLANTICA", ATLANTICA: "HUETAR_ATLANTICA", ATLANTICO: "HUETAR_ATLANTICA", HUETAR_ATLANTICO: "HUETAR_ATLANTICA", NORTE: "HUETAR_NORTE" };
/** Sin región va al grupo que se lee siempre. */
function gruposDe(perfil) {
  if (!perfil) return [];
  if (!perfil.region) return ["VARIAS"];
  const tag = normTag(perfil.region);
  return [REGION_DE_PERFIL[tag] || tag];
}

function cambiosDeIndice(uid, antes, ahora) {
  const cambios = {}, rutas = (p) => [...gruposDe(p).map((g) => `regiones/${g}/${uid}`), ...(p?.placaVehiculo && normalizarPlacaCuadrilla(p.placaVehiculo) ? [`placas/${normalizarPlacaCuadrilla(p.placaVehiculo)}/${uid}`] : [])];
  // «VARIAS» también: ahí quedaron quienes elegían agencias favoritas en versiones anteriores.
  [`regiones/VARIAS/${uid}`, ...rutas(antes)].forEach((r) => { cambios[r] = null; });
  rutas(ahora).forEach((r) => { cambios[r] = ahora; });
  return cambios;
}

/** Quién va en cada vehículo de una agencia, para que la jefatura asigne sin descargar todos los perfiles. */
function integranteDe(u) {
  const placa = normalizarPlacaCuadrilla(u?.placaVehiculo), agencia = normTag(u?.agencia || u?.agenciaId);
  if (!placa || !agencia || u.activo === false || u.porConfirmar) return null;
  return { agencia, datos: { nombre: [u.nombre, u.apellidos].filter(Boolean).join(" ").trim() || "Sin nombre", placa } };
}

function cambiosDeCuadrilla(uid, antes, ahora) {
  const a = integranteDe(antes), b = integranteDe(ahora);
  if (JSON.stringify(a) === JSON.stringify(b)) return {};
  return { ...(a && { [`${a.agencia}/${uid}`]: null }), ...(b && { [`${b.agencia}/${uid}`]: b.datos }) };
}

/** El índice vale desde que `mantenimientoDiario` lo arma completo; antes se leen los perfiles como siempre. */
const hayIndice = async () => Boolean((await servidor("indiceEn").get()).val());
const todas = async () => (await dbUsers.ref("usuarios").get()).val() || {};

async function personasPorRegion(regiones) {
  if (!(await hayIndice())) { const users = await todas(); return () => users; }
  const grupos = [...new Set([...regiones, "VARIAS"])].filter(Boolean);
  const leidos = new Map(await Promise.all(grupos.map(async (g) => [g, (await servidor(`regiones/${g}`).get()).val() || {}])));
  return (region) => ({ ...leidos.get(region), ...leidos.get("VARIAS") });
}

async function personasDePlaca(placa) {
  if (!placa) return {};
  return (await hayIndice()) ? (await servidor(`placas/${placa}`).get()).val() || {} : todas();
}

/** Las reglas de las bases leen de aquí a qué agencia y camión pertenece cada quien. */
async function ponerLugarEnSesion(uid, u) {
  const lugar = equipo.lugarDeSesion(u);
  try { await getAuth().setCustomUserClaims(uid, lugar); } catch (e) { if (e?.code !== "auth/user-not-found") throw e; return; }
  // Con esto la app y la web saben que deben pedir una sesión nueva.
  if (u) await dbPlanilla.ref(`lugarEn/${uid}`).set(Date.now()).catch((e) => console.error("lugarEn", e?.message));
}

/**
 * Quien se registra por su cuenta queda por confirmar hasta que la jefatura la apruebe. Si ya le habían asignado un
 * lugar por su cédula, la solicitud lo trae puesto.
 */
async function recibirCuentaNueva(uid, u) {
  const cedula = String(u.cedula || "").replace(/\D/g, ""), asignada = cedula && (await dbUsers.ref(`asignaciones/${cedula}`).get()).val();
  // La cédula la escribe la propia persona: el lugar asignado se propone, pero siempre lo confirma la jefatura.
  const queda = asignada ? { ...u, ...Object.fromEntries(equipo.DE_LUGAR.map((k) => [k, (k === "placaVehiculo" ? asignada.placa : asignada[k]) || ""])) } : u;
  await dbUsers.ref(`usuarios/${uid}/porConfirmar`).set(true);
  await guardarSolicitud(uid, queda, queda, asignada ? "Cuenta nueva. Su cédula ya tenía este lugar asignado." : "Cuenta nueva", true);
}

/** Lo que se le había dejado puesto a quien aún no tenía cuenta. */
async function quitarAsignacion(cedula) {
  const x = cedula && (await dbUsers.ref(`asignaciones/${cedula}`).get()).val();
  if (!x) return;
  await dbUsers.ref(`asignaciones/${cedula}`).set(null);
  await dbAverias.ref(`cuadrillas/${normTag(x.agencia)}/C${cedula}`).set(null);
  await dbPlanilla.ref(equipo.rutaDeFicha(`C${cedula}`, x)).set(null);
}

async function guardarSolicitud(uid, antes, queda, motivo, cuentaNueva = false) {
  const ver = (x) => ({ region: x.region_nombre || x.region || "", subregion: x.subregion_nombre || x.subregion || "", agencia: x.agencia || "", placa: x.placaVehiculo || "" });
  const ruta = equipo.rutaDeSolicitud(uid, antes, queda, cuentaNueva), previa = (await dbPlanilla.ref(`misSolicitudes/${uid}`).get()).val();
  const datos = Object.fromEntries(equipo.DE_LUGAR.map((k) => [k, String(queda[k] ?? "")]));
  await dbPlanilla.ref().update({
    ...(previa?.ruta && previa.ruta !== ruta && { [`solicitudes/${previa.ruta}`]: null }),
    [`solicitudes/${ruta}`]: { uid, nombre: nombreCompleto(antes), cedula: String(antes.cedula || ""), antes: ver(antes), queda: ver(queda), datos, motivo, cuentaNueva, en: Date.now() },
    [`misSolicitudes/${uid}`]: { estado: "PENDIENTE", ruta, queda: ver(queda), en: Date.now() },
  });
  // Solo a quien puede resolverla.
  const alcances = (await dbPlanilla.ref("alcances").get()).val() || {};
  const [region, sub] = ruta.split("/"), quienes = Object.keys(alcances).filter((k) => k !== uid && (region === "VARIAS" ? alcances[k].rol === "administrador"
    : sub === "otra" ? alcances[k].rol === "coordinador" && alcances[k].region === region : alcances[k].rol === "supervisor" && alcances[k].subregion === sub));
  const personas = await Promise.all(quienes.slice(0, 20).map(async (k) => ({ uid: k, user: (await dbUsers.ref(`usuarios/${k}`).get()).val() || {} })));
  await avisarPlanilla(personas, `sol_${uid}`, "SOLICITUD", cuentaNueva ? "Una cuenta nueva espera tu aprobación" : "Solicitud de cambio de lugar", `${nombreCompleto(antes)}: ${[ver(queda).agencia, ver(queda).placa && `vehículo ${ver(queda).placa}`].filter(Boolean).join(", ")}`)
    .catch((e) => console.error("solicitud aviso", e?.message));
}

exports.indexarPersona = onValueWritten(
  { region: "us-central1", ref: "/usuarios/{uid}", instance: "tecniapp-ice-user" },
  async (event) => {
    const eran = event.data.before.val(), es = event.data.after.val();
    // Solo la que hizo la propia persona: a la que creó una jefatura ya le pusieron el lugar.
    if (es?.nombre && !eran?.nombre && !es.creadaPor && !es.porConfirmar) { await recibirCuentaNueva(event.params.uid, es); if (!(await dbUsers.ref(`usuarios/${event.params.uid}/porConfirmar`).get()).val()) return null; }
    if (JSON.stringify(equipo.lugarDeSesion(eran)) !== JSON.stringify(equipo.lugarDeSesion(es))) await ponerLugarEnSesion(event.params.uid, es?.nombre && !eran?.nombre && !es.creadaPor ? { ...es, porConfirmar: true } : es);
    const cuadrillas = cambiosDeCuadrilla(event.params.uid, event.data.before.val(), event.data.after.val());
    if (Object.keys(cuadrillas).length) await dbAverias.ref("cuadrillas").update(cuadrillas);
    const uid = event.params.uid, viejo = event.data.before.val(), nuevo = event.data.after.val(), fichas = {};
    const f1 = equipo.fichaDe(viejo), f2 = equipo.fichaDe(nuevo);
    if (JSON.stringify(f1) !== JSON.stringify(f2)) {
      if (f1) fichas[equipo.rutaDeFicha(uid, viejo)] = null;
      if (f2) fichas[equipo.rutaDeFicha(uid, nuevo)] = f2;
    }
    // Cambiar de lugar cambia qué personal puede ver una jefatura.
    if (JSON.stringify(equipo.alcanceDe(viejo)) !== JSON.stringify(equipo.alcanceDe(nuevo))) fichas[`alcances/${uid}`] = equipo.alcanceDe(nuevo);
    if (Object.keys(fichas).length) await conLimite(dbPlanilla.ref().update(fichas)).catch((e) => console.error("personal", e?.message));
    const antes = perfilDeAviso(event.data.before.val()), ahora = perfilDeAviso(event.data.after.val());
    if (JSON.stringify(antes) === JSON.stringify(ahora)) return null;
    await servidor("").update(cambiosDeIndice(event.params.uid, antes, ahora));
    return null;
  }
);

// Los cambios que hace un técnico llegan sin la clave por región, también desde versiones anteriores.
exports.ordenarPorRegion = onValueWritten(
  { region: "us-central1", ref: "/averias/{caseId}/lastUpdated", instance: "tecniapp-ice-averias", maxInstances: 10 },
  async (event) => {
    const ms = Number(event.data.after.val());
    if (!ms) return null;
    const caso = dbAverias.ref(`averias/${event.params.caseId}`), a = (await caso.get()).val() || {}, { region, regLU: puesta } = a;
    const clave = claveRegion(region, ms);
    // Si ya hay una más nueva, este evento llegó tarde. Sin región, el caso se borró entre tanto.
    if (region && !(puesta && String(puesta).startsWith(`${normTag(region)}#`) && puesta >= clave)) await caso.child("regLU").set(clave);
    if (region) await anotarEnIndice([[event.params.caseId, a]], await zonasRecientes(), Date.now());
    return null;
  }
);

/* =========================================================
   ÍNDICE POR AGENCIA
   Un técnico baja solo lo que atiende su agencia, su vehículo y su persona: `indice/{AGENCIA | P_placa | U_uid}/{caso}`
   guarda cuándo se anotó. La jefatura sigue bajando su región. Lo que sobra no estorba: el teléfono filtra igual.
   ========================================================= */
const DIAS_INDICE = 45;
let zonasEnMemoria = null;
const zonasRecientes = async () => {
  if (!zonasEnMemoria || Date.now() - zonasEnMemoria.en > 60000) zonasEnMemoria = { en: Date.now(), zonas: await leerZonas() };
  return zonasEnMemoria.zonas;
};
const puebloDeCaso = (a) => puebloDe(a?.localizacion || a?.red?.l) || String(a?.cerca?.p || "");
/** Las agencias que la ven en cualquier turno. La del ICE no, si otras cubren ese pueblo todo el día. */
function agenciasDelCaso(a, zonas, ahora) {
  const suya = normTag(a.nombreAgencia || a.agencia), pueblo = puebloDeCaso(a), con = pueblo ? Object.keys(zonas).filter((t) => zonas[t]?.pueblos?.[pueblo]) : [];
  const turnos = con.map((t) => zonas[t].pueblos[pueblo]), cubierto = turnos.includes("A") || (turnos.includes("D") && turnos.includes("N"));
  const ayudan = Object.keys(zonas).filter((t) => { const e = zonas[t]?.emergencia; return e && Number(e.hasta) > ahora && (e.agencias?.[suya] || (pueblo && e.pueblos?.[pueblo])); });
  return [...new Set([...(cubierto && zonas[suya]?.pueblos ? [] : [suya]), ...con, ...ayudan])].filter(Boolean);
}
function rutasDeIndice(caseId, a, zonas, ahora) {
  const placa = normalizarPlacaCuadrilla(a.vehiculoAsignado), personas = [a.tecnicoAsignadoUid, a.atendidoPorUid, a.registradaPorUid].map(claveSegura).filter(Boolean);
  return [...agenciasDelCaso(a, zonas, ahora), ...(placa ? [`P_${placa}`] : []), ...new Set(personas.map((u) => `U_${u}`))].map((g) => `indice/${g}/${caseId}`);
}
async function anotarEnIndice(casos, zonas, ahora) {
  const cambios = {};
  for (const [id, a] of casos) for (const r of rutasDeIndice(id, a, zonas, ahora)) {
    cambios[r] = ahora;
    // Los nombres de las agencias, para que cada perfil halle la suya aunque la escriba distinto.
    const g = r.split("/")[1];
    if (!/^[PU]_/.test(g)) cambios[`indiceAgencias/${g}`] = true;
  }
  if (Object.keys(cambios).length) await dbAverias.ref().update(cambios);
}
/** La primera vez se arma completo; después solo se quita lo viejo. */
async function cuidarIndice(ahora) {
  zonasEnMemoria = null;
  const limite = ahora - DIAS_INDICE * DIA_MS;
  if (!(await dbAverias.ref("indiceListo").get()).val()) {
    const casos = Object.entries((await dbAverias.ref("averias").orderByChild("lastUpdated").startAt(limite).get()).val() || {});
    await anotarEnIndice(casos, await leerZonas(), ahora);
    await dbAverias.ref("indiceListo").set(true);
    return;
  }
  const viejos = {};
  for (const [g, casos] of Object.entries((await dbAverias.ref("indice").get()).val() || {})) for (const [id, en] of Object.entries(casos)) if (en < limite) viejos[`indice/${g}/${id}`] = null;
  if (Object.keys(viejos).length) await dbAverias.ref().update(viejos);
}

// ─── LUGAR MÁS CERCANO ──
// Muchas averías llegan solo con el punto. Del catálogo de calles sale el pueblo, la calle y las señas más cercanas.

const CELDA = 50, CERCA_MAX_M = 2000; // celdas de 0,02 grados: unos 2 km
const celdaDe = (lat, lng) => [Math.floor(lat * CELDA), Math.floor(lng * CELDA)];
const enCostaRica = (lat, lng) => lat > 5 && lat < 11.5 && lng > -88 && lng < -82;
/** `{celda: [[lat, lng, pueblo, calle, señas]]}` */
function cuadriculaDe(calles, pueblos) {
  const celdas = {};
  for (const c of Object.values(calles)) {
    const lat = Number(c?.Latitud ?? c?.latitud), lng = Number(c?.Longitud ?? c?.longitud), pueblo = Number(c?.Pueblo), calle = Number(c?.Calle);
    if (!pueblo || !calle || !enCostaRica(lat, lng)) continue;
    const nombre = String(pueblos[pueblo]?.nombre || "").trim(), senas = String(c["Dirección"] || "").trim().replace(/\s+/g, " ");
    (celdas[celdaDe(lat, lng).join("_")] ??= []).push([Number(lat.toFixed(5)), Number(lng.toFixed(5)), String(pueblo).padStart(4, "0"), String(calle).padStart(3, "0"), senas && nombre && !norm(senas).includes(norm(nombre)) ? `${senas}, ${nombre}` : senas]);
  }
  return celdas;
}
/** `{p: pueblo, c: calle, d: señas, m: metros}` o nulo. `leidas` evita bajar dos veces la misma celda. */
async function cercaDe(lat, lng, leidas = new Map()) {
  if (!enCostaRica(Number(lat), Number(lng))) return null;
  const [y, x] = celdaDe(lat, lng), rad = Math.PI / 180, pedir = [];
  for (let i = -1; i <= 1; i++) for (let j = -1; j <= 1; j++) {
    const k = `${y + i}_${x + j}`;
    if (!leidas.has(k)) leidas.set(k, servidor(`cuadricula/${k}`).get().then((s) => Object.values(s.val() || {})));
    pedir.push(leidas.get(k));
  }
  let mejor = null, menor = CERCA_MAX_M;
  for (const c of (await Promise.all(pedir)).flat()) {
    const m = Math.hypot((c[1] - lng) * rad * Math.cos(((c[0] + Number(lat)) / 2) * rad), (c[0] - lat) * rad) * 6371000;
    if (m <= menor) { menor = m; mejor = c; }
  }
  return mejor && sinNulos({ p: mejor[2], c: mejor[3], d: mejor[4] || null, m: Math.round(menor) });
}
/** La de cada avería sin localización y con punto. Es un complemento: si tarda, la avería entra igual. */
async function cercanasDe(averias) {
  const hallados = new Map(), leidas = new Map();
  await conLimite((async () => {
    for (let i = 0; i < averias.length; i += 50) await Promise.all(averias.slice(i, i + 50).map(async (a) => { const c = await cercaDe(toNumberOrNull(a.latitud), toNumberOrNull(a.longitud), leidas); if (c) hallados.set(String(a.noCaso || "").trim(), c); }));
  })(), 4000).catch((e) => console.error("No se pudo buscar la calle cercana", e?.message));
  return hallados;
}
const nombresDePueblo = new Map();
/** «Jiménez» para el título del aviso; vacío si no se conoce. */
async function nombreDePueblo(codigo) {
  if (!codigo) return "";
  if (!nombresDePueblo.has(codigo)) {
    const n = await conLimite(dbLocalizaciones.ref(`pueblos/${Number(codigo)}/nombre`).get(), 2000).then((s) => String(s.val() || "").trim()).catch(() => null);
    if (n === null) return "";
    nombresDePueblo.set(codigo, n);
  }
  return nombresDePueblo.get(codigo);
}
/** Lo que el aviso dice del lugar. Una calle cercana nunca se presenta como la localización reportada. */
const lugarDeAviso = async (pueblo, cerca, direccion) => ({
  pueblo: await nombreDePueblo(pueblo), ...(!direccion && cerca && { direccion: corto(cerca.m <= 150 ? cerca.d : cerca.d && `Cerca de ${cerca.d}`), cerca: `${cerca.p}-${cerca.c}` }),
});

// ─── RED ELÉCTRICA ──

/** Última carga del mapa del ICE. Lo que se buscó antes y no se halló se vuelve a buscar: actualizarla al cargar otra región. */
const CARGA_RED = Date.parse("2026-12-26T06:00:00Z");
const faltaRed = (en, now) => !en || (en > 0 && (now - en > DIA_MS || (en < CARGA_RED && now >= CARGA_RED)));
const redPedida = (en, now) => (faltaRed(en, now) ? now : en);
const niseDe = (v) => { const n = String(v ?? "").trim().replace(/^0+/, ""); return /^\d{3,10}$/.test(n) ? n : ""; };

/**
 * Señas de una localización según el catálogo de calles del ICE: calle y tramo de postes. Vacío antes que un
 * nombre aproximado. Misma regla que `Senas.kt` en la app y `logica/direccion.ts` en la web.
 */
async function senasDe(localizacion) {
  const l = String(localizacion || "").replace(/\D/g, "");
  if (l.length !== 10 && l.length !== 12) return "";
  const tramos = (await servidor(`calles/${l.slice(0, 4)}/${l.slice(4, 7)}`).get()).val();
  if (!Array.isArray(tramos)) return "";
  const poste = Number(l.slice(7, 10)), tramo = tramos.find(([de, a]) => de <= poste && poste <= a);
  return String((tramo || tramos[0])[2] || "");
}

/** Localización, señas, medidor y circuito de cada NISE. Es un complemento: si tarda, la avería entra igual. */
async function serviciosDe(averias) {
  const hallados = new Map(), pedir = averias.map((a) => [String(a.noCaso || "").trim(), niseDe(a.nise)]).filter(([, n]) => n).slice(0, 600);
  const leer = async () => {
    for (let i = 0; i < pedir.length; i += 50) {
      await Promise.all(pedir.slice(i, i + 50).map(async ([id, nise]) => {
        const s = (await servidor(`servicios/${nise}`).get()).val();
        if (!s) return;
        const d = await senasDe(s.l);
        hallados.set(id, d ? { ...s, d } : s);
      }));
    }
  };
  await conLimite(leer(), 4000).catch((e) => console.error("No se pudo leer la red", e?.message));
  return hallados;
}

async function personaActiva(request) {
  const uid = request.auth?.uid;
  const yo = uid ? (await dbUsers.ref(`usuarios/${uid}`).get()).val() : null;
  if (!yo || yo.activo === false) throw new HttpsError("permission-denied", "Inicia sesión otra vez.");
  // El lugar en la sesión lo pone el servidor al aprobar la cuenta. Si la sesión es anterior, se mira el actual.
  const lugar = request.auth.token?.region ?? (await getAuth().getUser(uid)).customClaims?.region;
  if (!yo.nombre || yo.porConfirmar || !lugar) throw new HttpsError("permission-denied", "Tu cuenta espera la aprobación de tu jefatura.");
  return { uid, yo };
}

/** Una operación a la vez por clave. Si la función se cortó, el cerrojo vence solo: ninguna dura más de 60 segundos. */
const CERROJO_MS = 90000;
async function conCerrojo(clave, tarea) {
  const ref = servidor(`cerrojos/${clave}`), en = Date.now();
  const { committed } = await ref.transaction((v) => (v && en - v < CERROJO_MS ? undefined : en));
  if (!committed) throw new HttpsError("aborted", "Otra persona lo está haciendo en este momento. Inténtalo de nuevo en un minuto.");
  try { return await tarea(); } finally { await ref.set(null).catch(() => {}); }
}

/** Si un camión está a cargo de la jefatura `yo`. Con el lugar que publica el servidor, no con lo que diga la llamada. */
async function mandaEnCamion(yo, placa) {
  if (!rolPlanilla(yo)) return false;
  if (equipo.rolDe(yo.rol) === "administrador") return true;
  const l = (await dbPlanilla.ref(`lugares/placas/${claveSegura(placa) || "0"}`).get()).val();
  return Boolean(l) && (equipo.rolDe(yo.rol) === "coordinador" ? Boolean(l.r) && l.r === equipo.claveDeRegion(yo) : Boolean(l.s) && l.s === equipo.claveDeSubregion(yo));
}

/** Cada consulta queda anotada y tiene tope diario: son datos de clientes. */
async function anotarConsulta(uid, tipo, referencia, tope) {
  const dia = new Date(Date.now() - 6 * 3600000).toISOString().slice(0, 10), cuenta = servidor(`consultas/${dia}/${uid}`);
  let van = 0;
  await cuenta.child(`n/${tipo}`).transaction((n) => { van = (Number(n) || 0) + 1; return van; });
  if (van > tope) throw new HttpsError("resource-exhausted", "Llegaste al límite de consultas de hoy.");
  await cuenta.child(`${tipo}/${van}`).set({ ref: referencia, ts: Date.now() });
}

/** Nombre y teléfonos del cliente, solo para atender una avería abierta de la región de quien pregunta. */
exports.contactoDeAveria = onCall({ region: "us-central1", maxInstances: 10 }, async (request) => {
  const { uid, yo } = await personaActiva(request), caseId = String(request.data?.caseId || "");
  if (!caseId || caseId.length > 60 || /[.#$[\]/]/.test(caseId)) throw new HttpsError("invalid-argument", "Falta la avería.");
  const a = (await dbAverias.ref(`averias/${caseId}`).get()).val();
  if (!a) throw new HttpsError("not-found", "La avería ya no existe.");
  const tag = normTag(yo.region || yo.regionId), mia = REGION_DE_PERFIL[tag] || tag;
  if (mia !== normTag(a.region)) throw new HttpsError("permission-denied", "La avería es de otra región.");
  if (isEstadoAppResuelta(a.estado) || norm(a.estado).includes("ANUL") || normalizeEstado(a.estadoClor) === "RESUELTA") {
    throw new HttpsError("failed-precondition", "La avería ya está cerrada.");
  }
  await anotarConsulta(uid, "contacto", caseId, 60);
  // Sin NISE, por la localización: solo si en ese punto hay un único servicio se sabe de quién es.
  const corregido = await niseCorregido(a), suyo = corregido || niseDe(a.nise);
  const deLugar = suyo ? [] : await nisesEn(a.localizacion), nise = suyo || (deLugar.length === 1 ? deLugar[0] : "");
  const c = nise ? (await servidor(`clientes/${nise}`).get()).val() : null;
  return { cliente: String(c?.n || ""), telefonos: c?.t ? String(c.t).split(",") : [] };
});

/** Si el técnico corrigió el medidor del reporte, el servicio es el de ese medidor y no el del NISE reportado. */
async function niseCorregido(a) {
  const medidor = niseDe(a.numeroMedidor);
  return medidor && medidor !== niseDe(a.red?.m) ? niseDe((await servidor(`medidores/${medidor}`).get()).val()) : "";
}

/** Los servicios conectados en un poste. */
async function nisesEn(localizacion) {
  const l = String(localizacion || "").replace(/\D/g, "");
  return l.length === 10 || l.length === 12 ? String((await servidor(`lugares/${l.slice(0, 10)}`).get()).val() || "").split(",").filter(Boolean) : [];
}

/** Busca servicios por NISE, medidor o localización en toda la red cargada, sin bajar el catálogo. Sin datos personales. */
exports.consultarServicio = onCall({ region: "us-central1", maxInstances: 10 }, async (request) => {
  const { uid } = await personaActiva(request), medidor = niseDe(request.data?.medidor), lugar = String(request.data?.localizacion || "").replace(/\D/g, "");
  let nise = niseDe(request.data?.nise);
  if (!nise && !medidor && lugar) {
    await anotarConsulta(uid, "servicio", `L${lugar}`.slice(0, 20), 300);
    const nises = await nisesEn(lugar);
    const [d, ...l] = await Promise.all([senasDe(lugar), ...nises.slice(0, 20).map(async (n) => ({ ...(await servidor(`servicios/${n}`).get()).val(), nise: n }))]);
    return { servicio: l.length === 1 ? { ...l[0], ...(d && { d }) } : null, servicios: l, n: nises.length, d };
  }
  if (!nise && !medidor) throw new HttpsError("invalid-argument", "Escribe el NISE o el medidor.");
  await anotarConsulta(uid, "servicio", nise || `M${medidor}`, 300);
  if (!nise) nise = String((await servidor(`medidores/${medidor}`).get()).val() || "");
  const s = nise ? (await servidor(`servicios/${nise}`).get()).val() : null;
  const d = await senasDe(s?.l);
  return { servicio: s ? { ...s, ...(d && { d }), nise } : null };
});

/**
 * Nombres de los clientes en un solo archivo, una línea por servicio: se lee una vez por instancia y se busca
 * en memoria. Buscar en la base obligaría a bajarla completa en cada consulta.
 */
let nombres = null;
function leerNombres() {
  nombres ??= (async () => {
    const archivo = getStorage().bucket(BUCKET).file(`servidor/nombres/${CARGA_RED}.gz`);
    if ((await archivo.exists())[0]) return gunzipSync((await archivo.download())[0]).toString();
    const clientes = (await servidor("clientes").get()).val() || {};
    const texto = Object.entries(clientes).filter(([, c]) => c?.n).map(([nise, c]) => `${normTag(c.n).replace(/_/g, " ")}\t${nise}`).sort().join("\n");
    if (texto) await archivo.save(gzipSync(texto), { resumable: false, contentType: "application/gzip" });
    return texto;
  })().catch((e) => { nombres = null; throw e; });
  return nombres;
}

const MAX_CLIENTES = 20;
/** Servicios de quien tenga todas esas palabras en el nombre o, con [nise], de quién es ese servicio. Sin teléfonos; cada consulta queda anotada. */
exports.buscarCliente = onCall({ region: "us-central1", maxInstances: 3, memory: "512MiB" }, async (request) => {
  const { uid } = await personaActiva(request), deNise = niseDe(request.data?.nise);
  const conNombre = async (nise) => {
    const [c, s] = await Promise.all([servidor(`clientes/${nise}/n`).get(), servidor(`servicios/${nise}`).get()]).then((l) => l.map((x) => x.val()));
    return { nise, cliente: String(c || ""), medidor: String(s?.m || ""), localizacion: String(s?.l || "") };
  };
  if (deNise) {
    await anotarConsulta(uid, "cliente", `N${deNise}`, 100);
    return { clientes: [await conNombre(deNise)], n: 1 };
  }
  const palabras = normTag(request.data?.nombre).split("_").filter(Boolean).slice(0, 6);
  if (palabras.join("").length < 4) throw new HttpsError("invalid-argument", "Escribe al menos cuatro letras del nombre.");
  await anotarConsulta(uid, "cliente", palabras.join(" ").slice(0, 60), 100);
  const texto = `\n${await leerNombres()}\n`, hallados = [], larga = [...palabras].sort((a, b) => b.length - a.length)[0];
  let n = 0;
  for (let i = texto.indexOf(larga); i >= 0;) {
    const inicio = texto.lastIndexOf("\n", i) + 1, fin = texto.indexOf("\n", i), [nombre, nise] = texto.slice(inicio, fin).split("\t");
    // Cada palabra desde su comienzo: «ANA» no trae a todas las «SUSANA».
    if (palabras.every((p) => ` ${nombre}`.includes(` ${p}`))) { n += 1; if (hallados.length < MAX_CLIENTES) hallados.push(nise); }
    i = texto.indexOf(larga, fin);
  }
  return { clientes: await Promise.all(hallados.map(conNombre)), n };
});

// ─── HISTORIAL Y RESÚMENES ──

/** Una línea por avería, comprimido y por día: lo abren BigQuery, SQL Server o Excel sin convertirlo. */
async function archivar(clase, averias, ahora = Date.now()) {
  if (!averias.length) return;
  const dia = new Date(ahora - 6 * 3600000).toISOString().slice(0, 10).replace(/-/g, "/");
  const lineas = averias.map((a) => JSON.stringify({ ...a, archivadaEn: ahora })).join("\n");
  await getStorage().bucket(BUCKET).file(`historial/averias/${clase}/${dia}.jsonl.gz`)
    .save(gzipSync(lineas), { resumable: false, contentType: "application/gzip" });
}

/** Hasta cuántas horas se tardó en devolver el servicio. */
const PLAZOS = [["h1", 60], ["h2", 120], ["h4", 240], ["h8", 480], ["mas", Infinity]];
/** El artículo 44 de la AR-NT-SUCAL cuenta solo las interrupciones de más de 5 minutos. */
const PROLONGADA_MIN = 5;

/** Totales de un día por región. Las reglas de los tiempos: `logica/tablero.ts` en la web solo los suma. */
function resumirDia(averias) {
  const regiones = {};
  for (const a of averias) {
    const r = (regiones[normTag(a.region) || "SIN_REGION"] ??= { n: 0, resueltas: 0, agencias: {}, causas: {}, circuitos: {}, plazos: {}, ab: 0, am: 0, sinDato: 0, salida: { n: 0, min: 0 }, servicio: { n: 0, min: 0 } });
    const cerrada = isEstadoAppResuelta(a.estado) || normalizeEstado(a.estadoClor) === "RESUELTA", ag = normTag(a.nombreAgencia || a.agencia) || "SIN_AGENCIA";
    r.n += 1;
    const g = (r.agencias[ag] ??= { nombre: String(a.nombreAgencia || a.agencia || "Sin agencia"), n: 0, resueltas: 0, ab: 0, am: 0 });
    g.n += 1;
    if (cerrada) { r.resueltas += 1; g.resueltas += 1; }
    const causa = conDato(a.causaClor) ? String(a.causaClor) : "", inicio = Number(a.fechaInicioMillis) || 0;
    if (causa) { const c = (r.causas[normTag(causa)] ??= { nombre: causa, n: 0 }); c.n += 1; }
    const sumar = (t, fin) => { const min = Math.round((Number(fin) - inicio) / 60000); if (inicio && fin && min >= 0 && min <= 7 * 1440) { t.n += 1; t.min += min; } };
    sumar(r.salida, a.salidaIceMillis);
    const fin = a.cierreIceMillis || (cerrada ? a.atencionHoraFinalMillis : null), min = Math.round((Number(fin) - inicio) / 60000);
    sumar(r.servicio, fin);
    if (!inicio || !fin || min <= PROLONGADA_MIN || min > 7 * 1440) continue;
    // Para el DPIR y el FPI: abonados afectados y abonados por minutos. Sin dato, al menos quien reportó.
    const dicho = Math.trunc(Number(String(a.clientesAfectados ?? "").replace(/[^\d.]/g, ""))) || 0, abonados = Math.min(Math.max(dicho, 1), 100000);
    if (!dicho) r.sinDato += 1;
    const circuito = normTag(a.red?.c), donde = [r, g, ...(circuito ? [(r.circuitos[circuito] ??= { nombre: String(a.red.c), ab: 0, am: 0 })] : [])];
    for (const x of donde) { x.ab += abonados; x.am += abonados * min; }
    const plazo = PLAZOS.find(([, tope]) => min <= tope)[0];
    r.plazos[plazo] = (r.plazos[plazo] || 0) + 1;
  }
  return regiones;
}

const DE_FLORA = /rama|arbol|flora|bejuco|vegetaci|palma|bambu/;
/** La causa elegida manda; sin ella, lo escrito por el técnico y después lo que puso el ICE. */
const esFlora = (a) => (a.causaTipo ? a.causaTipo === "FLORA" : [a.causa, a.causaClor].some((c) => DE_FLORA.test(norm(c).normalize("NFD").replace(/\p{M}/gu, "").toLowerCase())));
const listaDe = (json) => { try { const l = JSON.parse(json || "[]"); return Array.isArray(l) ? l : []; } catch { return []; } };
/** Quienes atendieron, una vez cada quien. Unos vienen con cédula y otros con su cuenta: el nombre completo es lo que comparten. */
function atendieron(a) {
  const nombres = [...listaDe(a.tecnicosAtendieronJson || a.tecnicosJson).map((t) => t?.nombre), a.atendidoPorNombre, a.ejecutorNombre];
  return new Map(nombres.map((n) => String(n || "").trim()).filter(Boolean).map((n) => [normTag(n), n]));
}

/**
 * Lo que rindió cada técnico y cada cuadrilla en un día, y las fallas de cada línea. Lo lee solo la jefatura.
 * `ab` y `am` son los mismos del DPIR: abonados afectados y abonados por minutos.
 */
function rendimientoDia(averias, luminarias) {
  const regiones = {}, en = (r) => (regiones[r || "SIN_REGION"] ??= { personas: {}, cuadrillas: {}, lineas: {} });
  const sumar = (t, desde, fin) => { const min = Math.round((Number(fin) - Number(desde)) / 60000); if (desde && fin && min >= 0 && min <= 2 * 1440) { t.n += 1; t.min += min; } };
  const nuevo = (nombre) => ({ nombre, n: 0, ab: 0, am: 0, llegar: { n: 0, min: 0 }, reparar: { n: 0, min: 0 }, lum: 0, lumMin: { n: 0, min: 0 } });
  const quienes = (r, x, placa) => [...[...atendieron(x)].map(([k, n]) => (r.personas[k] ??= nuevo(n))), ...(placa ? [(r.cuadrillas[placa] ??= nuevo(placa))] : [])];
  for (const a of averias) {
    const r = en(normTag(a.region)), inicio = Number(a.fechaInicioMillis) || 0, cerrada = isEstadoAppResuelta(a.estado) || normalizeEstado(a.estadoClor) === "RESUELTA";
    const fin = a.restablecidoMillis || a.cierreIceMillis || (cerrada ? a.atencionHoraFinalMillis : null), min = Math.round((Number(fin) - inicio) / 60000);
    const abonados = Math.min(Math.max(Math.trunc(Number(String(a.clientesAfectados ?? "").replace(/[^\d.]/g, ""))) || 0, 1), 100000), cuenta = inicio && fin && min > PROLONGADA_MIN && min <= 7 * 1440;
    const corte = (x) => { x.n += 1; if (cuenta) { x.ab += abonados; x.am += abonados * min; } };
    if (cerrada) for (const x of quienes(r, a, normalizarPlacaCuadrilla(a.vehiculoAsignado))) {
      corte(x); sumar(x.llegar, a.atencionHoraInicioMillis, a.horaLlegadaMillis); sumar(x.reparar, a.horaLlegadaMillis || a.atencionHoraInicioMillis, a.restablecidoMillis || a.atencionHoraFinalMillis);
    }
    const c = String(a.red?.c || "").trim(), s = String(a.red?.s || "").trim();
    if (!c) continue;
    const l = (r.lineas[normTag(`${c} ${s || "SIN SECCION"}`)] ??= { c, ...(s && { s }), n: 0, ab: 0, am: 0, flora: 0, floraAm: 0 });
    corte(l);
    if (esFlora(a)) { l.flora += 1; if (cuenta) l.floraAm += abonados * min; }
  }
  for (const { region, ...l } of luminarias) for (const x of quienes(en(region), l, l.placa)) { x.lum += 1; sumar(x.lumMin, l.horaInicio, l.fechaReparacion); }
  return regiones;
}

/** `{pueblo: {calle: [[del poste, al poste, señas]]}}`, con el nombre del pueblo al final si las señas no lo dicen. */
function indiceDeCalles(calles, pueblos) {
  const indice = {};
  for (const c of Object.values(calles)) {
    const pueblo = Number(c?.Pueblo), calle = Number(c?.Calle), senas = String(c?.["Dirección"] || "").trim().replace(/\s+/g, " ");
    if (!pueblo || !calle || !senas) continue;
    const nombre = String(pueblos[pueblo]?.nombre || "").trim();
    const de = Number(c["del poste "] ?? c["del poste"]) || 0, a = Number(c["al poste"]) || 0;
    ((indice[String(pueblo).padStart(4, "0")] ??= {})[String(calle).padStart(3, "0")] ??= [])
      .push([de, Math.max(de, a), nombre && !norm(senas).includes(norm(nombre)) ? `${senas}, ${nombre}` : senas]);
  }
  for (const p of Object.values(indice)) for (const t of Object.values(p)) t.sort((x, y) => x[0] - y[0]);
  return indice;
}

const ORIGENES = ["https://tecniapp-ice.web.app", "https://tecniapp-ice.firebaseapp.com"];
const DIAS_RESUMEN = 8;
const lista = (snap) => Object.entries(snap.val() || {}).map(([caseId, a]) => ({ ...a, caseId }));

const fichaDeAsignado = (cedula, x) => sinNulos({ activo: true, rol: "tecnico", sinCuenta: true, cedula, nombre: x.nombre, agencia: x.agencia, agencia_id: x.agencia_id, region: x.region, region_nombre: x.region_nombre, subregion: x.subregion, subregion_nombre: x.subregion_nombre, placaVehiculo: x.placa });
/** Índices de personas: avisos, cuadrillas, permisos y personal por lugar. */
async function armarPersonal() {
  const users = await todas(), indice = { regiones: {}, placas: {} }, roles = {}, cuadrillas = {}, personal = {}, alcances = {};
  for (const [uid, u] of Object.entries(users)) {
    for (const [ruta, p] of Object.entries(cambiosDeIndice(uid, null, perfilDeAviso(u)))) {
      if (!p) continue;
      const [clase, grupo] = ruta.split("/");
      (indice[clase][grupo] ??= {})[uid] = p;
    }
    const en = integranteDe(u);
    if (en) (cuadrillas[en.agencia] ??= {})[uid] = en.datos;
    const rol = u?.activo === false ? null : rolPlanilla(u);
    if (rol) { roles[uid] = rol; alcances[uid] = equipo.alcanceDe(u); }
    const f = equipo.fichaDe(u);
    if (f) ((personal[equipo.claveDeRegion(u)] ??= {})[equipo.claveDeSubregion(u)] ??= {})[uid] = f;
  }
  // Quienes ya tienen camión y todavía no han hecho su cuenta.
  for (const [cedula, x] of Object.entries((await dbUsers.ref("asignaciones").get()).val() || {})) {
    const en = integranteDe({ nombre: x.nombre, agencia: x.agencia, placaVehiculo: x.placa });
    if (en) (cuadrillas[en.agencia] ??= {})[`C${cedula}`] = en.datos;
    const f = fichaDeAsignado(cedula, x);
    ((personal[equipo.claveDeRegion(f)] ??= {})[equipo.claveDeSubregion(f)] ??= {})[`C${cedula}`] = f;
  }
  await publicarLugares(users);
  // Una sola vez: las cuentas que ya existían reciben su lugar en la sesión.
  if (!(await servidor("sesionesConLugar").get()).val()) {
    const cola = Object.entries(users).filter(([, u]) => u?.nombre);
    while (cola.length) await Promise.all(cola.splice(0, 20).map(([uid, u]) => ponerLugarEnSesion(uid, u)));
    await servidor("sesionesConLugar").set(true);
  }
  await servidor("").update({ ...indice, indiceEn: Date.now() });
  await dbAverias.ref("roles").set(roles);
  await dbAverias.ref("cuadrillas").set(cuadrillas);
  await conLimite(dbPlanilla.ref().update({ roles, alcances, personal }), 20000);
  // Las agencias con personal y la región de cada una, para buscar sus luminarias.
  return new Map(Object.values(users).filter((u) => u?.agencia && u.region).map((u) => [claveLuminarias(u.agencia), REGION_DE_PERFIL[normTag(u.region)] || normTag(u.region)]));
}
/**
 * A qué lugar pertenece cada camión, agencia y subregión. Las reglas de una base no leen otra: cada una lleva su copia,
 * y solo la escribe el servidor.
 */
async function publicarLugares(users) {
  const [vehiculos, agencias, subs] = (await Promise.all(["vehiculos", "agencias", "subregiones"].map((n) => dbGenerales.ref(n).get()))).map((s) => s.val() || {});
  const l = { placas: {}, agencias: {}, subs: {} };
  for (const x of Object.values(subs)) if (x?.id) l.subs[equipo.claveDeSubregion({ subregion: x.id })] = equipo.claveDeRegion({ region: x.region_id });
  for (const x of Object.values(agencias)) if (x?.nombre) l.agencias[normTag(x.nombre)] = { r: equipo.claveDeRegion({ region: x.region_id }), ...(x.subregion && { s: equipo.claveDeSubregion({ subregion: x.subregion }) }) };
  const completar = (filas) => { for (const x of filas) { const a = l.agencias[normTag(x?.agencia)]; if (a && !a.s && x.subregion) a.s = equipo.claveDeSubregion({ subregion: x.subregion }); } };
  completar(Object.values(vehiculos));
  // Los perfiles solo hacen falta si alguna agencia sigue sin subregión: son miles.
  if (Object.values(l.agencias).some((a) => !a.s)) completar(Object.values(users || (await todas())).map((u) => ({ agencia: u?.agencia, subregion: u?.subregion_nombre || u?.subregion })));
  for (const [k, v] of Object.entries(vehiculos)) {
    const s = equipo.claveDeSubregion({ subregion: v?.subregion }), lugar = { a: normTag(v?.agencia), s, r: l.subs[s] || l.agencias[normTag(v?.agencia)]?.r || "" };
    for (const p of new Set([k, String(v?.placa || k), normalizarPlacaCuadrilla(v?.placa || k)])) if (claveSegura(p)) l.placas[p] = lugar;
  }
  await Promise.all([dbInventario, dbGenerales, dbLuminarias, dbPlanilla, dbAverias, dbProgramacion, dbMedidores, dbLocalizaciones].map((b) => conLimite(b.ref("lugares").set(l)).catch((e) => console.error("lugares", e?.message))));
}
// Un camión nuevo o que cambia de agencia debe poder usarse de inmediato.
exports.copiarLugares = onValueWritten({ region: "us-central1", ref: "/vehiculos/{id}/agencia", instance: "tecniapp-ice-datosgenerales", maxInstances: 2 }, async () => { await publicarLugares(); return null; });

/** Como la app nombra el nodo de cada agencia en `luminarias/`. */
const claveLuminarias = (agencia) => normTag(agencia).replace(/_/g, "").toLowerCase();

/** Las reparadas desde [desde], con su región y la placa del camión. */
async function luminariasDesde(desde, agencias) {
  const vehiculos = (await dbGenerales.ref("vehiculos").get()).val() || {}, placas = new Map(Object.entries(vehiculos).map(([k, v]) => [hashJava(String(v?.placa || k)), normalizarPlacaCuadrilla(v?.placa || k)]));
  const l = await Promise.all([...agencias].map(async ([agencia, region]) => {
    const snap = await dbLuminarias.ref(`luminarias/${agencia}/reparadas`).orderByChild("fechaReparacion").startAt(desde).get();
    return Object.values(snap.val() || {}).filter((x) => x?.resultado !== "FUNCIONABA").map((x) => ({ ...x, region, placa: placas.get(Number(x.vehiculoId)) }));
  }));
  return l.flat();
}
const hashJava = (t) => [...t].reduce((h, c) => (Math.imul(31, h) + c.charCodeAt(0)) | 0, 0);

exports.mantenimientoDiario = onSchedule(
  { schedule: "every day 02:00", timeZone: "America/Costa_Rica", maxInstances: 1, retryCount: 0, timeoutSeconds: 300, memory: "512MiB" },
  async () => {
    const ahora = Date.now(), medianoche = Math.floor((ahora - 6 * 3600000) / DIA_MS) * DIA_MS + 6 * 3600000;
    // Cada parte por separado: que falle una no detiene las demás.
    const parte = async (nombre, tarea) => { try { await tarea(); } catch (e) { console.error(`mantenimiento ${nombre}`, e?.message); } };

    let agencias = new Map();
    await parte("personas", async () => { agencias = await armarPersonal(); });

    // Lo que cambió ayer: juntando los archivos y quedándose con la última versión de cada caso sale todo el historial.
    await parte("historial", async () => {
      const snap = await dbAverias.ref("averias").orderByChild("lastUpdated").startAt(medianoche - DIA_MS).endAt(medianoche - 1).get();
      await archivar("cambios", lista(snap), medianoche - 1);
    });

    await parte("resúmenes", async () => {
      const desde = medianoche - DIAS_RESUMEN * DIA_MS, cambios = {}, dias = {};
      const snap = await dbAverias.ref("averias").orderByChild("fechaInicioMillis").startAt(desde).endAt(medianoche - 1).get();
      for (const a of lista(snap)) {
        if (norm(a.estado).includes("ANUL")) continue;
        (dias[new Date(a.fechaInicioMillis - 6 * 3600000).toISOString().slice(0, 10).replace(/-/g, "")] ??= []).push(a);
      }
      // Los más viejos ya perdieron las pendientes que borra la limpieza: no se recalculan.
      const firmes = new Date(ahora - (RETENTION_DAYS * 24 + 6) * 3600000).toISOString().slice(0, 10).replace(/-/g, "");
      for (const [dia, l] of Object.entries(dias)) if (dia >= firmes) for (const [region, r] of Object.entries(resumirDia(l))) cambios[`resumenes/${region}/${dia}`] = r;
      if (Object.keys(cambios).length) await dbAverias.ref().update(cambios);

      const deLuminarias = {}, dia = (ms) => new Date(ms - 6 * 3600000).toISOString().slice(0, 10).replace(/-/g, ""), rinde = {};
      for (const l of await luminariasDesde(desde, agencias).catch((e) => { console.error("rendimiento luminarias", e?.message); return []; })) if (l.fechaReparacion < medianoche) (deLuminarias[dia(l.fechaReparacion)] ??= []).push(l);
      for (const d of new Set([...Object.keys(dias), ...Object.keys(deLuminarias)])) {
        if (d >= firmes) for (const [region, r] of Object.entries(rendimientoDia(dias[d] || [], deLuminarias[d] || []))) rinde[`rendimiento/${region}/${d}`] = r;
      }
      if (Object.keys(rinde).length) await conLimite(dbPlanilla.ref().update(rinde), 20000);
    });

    await parte("calles", async () => {
      const marca = (await dbLocalizaciones.ref("Localizaciones_meta/lastUpdated").get()).val() || 1;
      if ((await servidor("cuadriculaDe").get()).val() === marca) return;
      const [calles, pueblos] = await Promise.all(["Localizaciones", "pueblos"].map((r) => dbLocalizaciones.ref(r).get().then((s) => s.val() || {})));
      const indice = indiceDeCalles(calles, pueblos);
      if (Object.keys(indice).length) await servidor("").update({ calles: indice, callesDe: marca, cuadricula: cuadriculaDe(calles, pueblos), cuadriculaDe: marca });
    });

    await parte("índice", () => cuidarIndice(ahora));

    // Para que la web ponga las evidencias en sus documentos.
    await parte("evidencias", async () => {
      if ((await servidor("origenes").get()).val() === ORIGENES.join()) return;
      await getStorage().bucket(BUCKET).setCorsConfiguration([{ origin: ORIGENES, method: ["GET"], maxAgeSeconds: 3600 }]);
      await servidor("origenes").set(ORIGENES.join());
    });

    // Las consultas de clientes se guardan 90 días.
    await parte("consultas", async () => {
      const limite = new Date(ahora - 90 * DIA_MS).toISOString().slice(0, 10), viejas = await servidor("consultas").orderByKey().endAt(limite).get();
      const quitar = Object.fromEntries(Object.keys(viejas.val() || {}).map((d) => [d, null]));
      if (Object.keys(quitar).length) await servidor("consultas").update(quitar);
    });
  }
);

/* =========================================================
   CRON: AVERÍAS + FCM
   ========================================================= */

/** Lo que el ICE puede agregar a una avería registrada a mano. */
/** Un número mal escrito no debe unir dos averías distintas: han de ser de la misma región y estar cerca. */
const MISMA_AVERIA_KM = 10;
const regionDeAveria = (r) => { const t = normTag(r); return REGION_DE_PERFIL[t] || t; };
function puedenSerLaMisma(a, b) {
  const ra = regionDeAveria(a.region), rb = regionDeAveria(b.region);
  if (conDato(ra) && conDato(rb) && ra !== rb) return false;
  const p = [a.lat, a.lng, b.lat, b.lng].map(Number);
  if (p.some((x) => !Number.isFinite(x) || !x)) return true;
  return Math.hypot((p[1] - p[3]) * 111.32 * Math.cos((p[0] * Math.PI) / 180), (p[0] - p[2]) * 111.32) <= MISMA_AVERIA_KM;
}
const DEL_ICE = ["regLU", "estadoIce", "salidaIceMillis", "cierreIceMillis", "estado", "estadoClor", "observacionesClor", "causaClor", "lastUpdated"];
const conDato = (v) => { const t = normTag(v); return Boolean(t) && t !== "NO_REGISTRA" && t !== "PENDIENTE_DE_VERIFICAR"; };
const AUSENTE_MS = 3 * 60 * 60 * 1000;
const PAUSA_ICE_MS = Number(process.env.PAUSA_ICE_MS) || 8000;
const ICE_URL = "https://agenciaelectricidad.cn.ice.go.cr/api/AveriasAranda/";

// Último snapshot guardado por esta instancia. Con un ciclo por minuto suele seguir viva, y así no
// se vuelve a bajar (~150 KB). Solo vale si su hash es el que quedó confirmado en la base.
let snapshotEnMemoria = null;
const sinNulos = (o) => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== null && v !== undefined));

const REVISAR_EN_APP_MS = 6 * 60 * 60 * 1000;

/**
 * Casos que el ICE acaba de cerrar y que un técnico ya había resuelto en la app, con la hora en que se
 * comprobó. El estado de la app no está en el snapshot: se lee solo el de esos pocos casos.
 */
async function resueltasPorTecnico(dbA, averias, last, now, destino) {
  const hallados = new Map(), porLeer = [];
  for (const a of averias) {
    const id = String(a.noCaso || "").trim(), previo = last[id];
    if (!previo || normalizeEstado(a.estado) !== "RESUELTA" || normalizeEstado(previo.estadoClor) === "RESUELTA") continue;
    if (previo.enApp && now - previo.enApp < REVISAR_EN_APP_MS) hallados.set(id, previo.enApp);
    else porLeer.push(id);
  }
  for (let i = 0; i < porLeer.length; i += 25) {
    await Promise.all(porLeer.slice(i, i + 25).map(async (id) => {
      if (isEstadoAppResuelta((await dbA.ref(`averias/${destino(id)}/estado`).get()).val())) hallados.set(id, now);
    }));
  }
  return hallados;
}

/**
 * Si el ICE deja de responder, administración recibe un aviso a los 10 minutos y otro cuando vuelve. `fuenteIce` lo
 * muestra el Centro operativo. Solo se escribe al cambiar: con todo bien no gasta nada.
 */
const AVISO_CAIDA_MS = 10 * 60 * 1000;
let fuenteEnMemoria = null;
async function anotarFuente(ok, ahora = Date.now()) {
  try {
    const ref = dbPlanilla.ref("fuenteIce");
    fuenteEnMemoria ??= (await conLimite(ref.get(), 3000)).val() || { ok: true, desde: ahora };
    const antes = fuenteEnMemoria, queda = ok === antes.ok ? { ...antes } : { ok, desde: ahora };
    const avisar = !ok && !antes.ok && !antes.avisado && ahora - antes.desde >= AVISO_CAIDA_MS, volvio = ok && !antes.ok && antes.avisado;
    if (avisar) queda.avisado = true;
    if (JSON.stringify(queda) === JSON.stringify(antes)) return;
    await conLimite(ref.set(queda), 3000);
    fuenteEnMemoria = queda;
    if (!avisar && !volvio) return;
    const alcances = (await conLimite(dbPlanilla.ref("alcances").get(), 3000)).val() || {};
    const quienes = await Promise.all(Object.keys(alcances).filter((k) => alcances[k]?.rol === "administrador").slice(0, 20).map(async (uid) => ({ uid, user: (await dbUsers.ref(`usuarios/${uid}`).get()).val() || {} })));
    await avisarPlanilla(quienes, "fuente_ice", "SOLICITUD", volvio ? "El servicio de averías del ICE volvió" : "El servicio de averías del ICE no responde", volvio ? "Las averías nuevas entran otra vez." : "Lleva 10 minutos sin responder. Las averías nuevas no están entrando.");
  } catch (e) { fuenteEnMemoria = null; console.error("fuenteIce", e?.message); }
}

exports.syncAveriasYNotificar = onSchedule(
  {
    // la ingesta de averías es un POLL a una API REST externa del ICE
    // (Aranda, ICE_URL) que no tiene webhook — no se puede volver event-driven. El margen de
    // detección es el intervalo de este poll. Cada minuto son ~43.000 ejecuciones al mes, de 2 millones
    // gratuitas, y si nada cambió solo se leen ~40 bytes de la base.
    schedule: "every 1 minutes",
    maxInstances: 1,
    retryCount: 0,
    timeoutSeconds: 120,
    timeZone: "America/Costa_Rica",
  },
  async (evento) => {
    const executionStartedAt = Date.now();
    let totalCasesRead = 0;
    let totalCasesUpdated = 0;
    let totalCasesSkipped = 0;

    try {
      const dbA = dbAverias;
      const dbU = dbUsers;

      let averias = envelopePayload((await axios.get(ICE_URL, { timeout: 20000 }).catch(async (e) => { await anotarFuente(false); throw e; })).data);
      console.log("Averías recibidas:", averias.length);

      // averias_last_snapshot ahora guarda, por caseId, todos los campos que
      // compara hasMeaningfulChanges (no solo estado/agenciaTag/regionTag/ts). Eso
      // permite decidir si /averias/{caseId} cambió SIN leer el árbol completo de
      // /averias en cada ciclo (antes: dbA.ref("averias").get(), ~8.8 MB × 720/día).
      const snapRef = dbA.ref("averias_last_snapshot");

      // Respuesta vacía = fallo del origen. Guardarla borraría el snapshot y, al volver los
      // datos, todas las averías se verían nuevas y se notificarían de golpe.
      if (!Array.isArray(averias) || !averias.length) {
        console.warn("El origen no devolvió averías; se conserva el snapshot.");
        await anotarFuente(false);
        return;
      }
      await anotarFuente(true);

      // La mayoría de los ciclos traen lo mismo: comparar ~40 bytes evita leer y reescribir el
      // snapshot completo 720 veces al día. Vencida la hora se procesa igual, como reparación.
      const hashRef = dbA.ref("averias_last_feed");
      let feedHash = hashFeed(averias);
      const previo = (await hashRef.get()).val() || {};
      // El ICE publica en los minutos 0, 15, 30 y 45, unos segundos después de la hora en punto.
      // Ahí se insiste: esperar al próximo ciclo sumaba un minuto a la avería.
      const publicaAhora = evento?.scheduleTime && new Date(evento.scheduleTime).getUTCMinutes() % 15 === 0;
      while (publicaAhora && feedHash === previo.hash && Date.now() - executionStartedAt < 30000) {
        await new Promise((r) => setTimeout(r, PAUSA_ICE_MS));
        const otra = await axios.get(ICE_URL, { timeout: 10000 }).then((r) => envelopePayload(r.data)).catch(() => []);
        if (!Array.isArray(otra) || !otra.length) break;
        averias = otra;
        feedHash = hashFeed(otra);
      }
      if (previo.hash === feedHash && Date.now() - (previo.ts || 0) < 60 * 60 * 1000) {
        totalCasesSkipped = averias.length;
        return;
      }

      const last = snapshotEnMemoria && snapshotEnMemoria.hash === previo.hash
        ? snapshotEnMemoria.casos
        : (await snapRef.get()).val() || {};
      // `next` se RECONSTRUYE solo con los casos del poll actual (~354),
      // NO se arrastra `{ ...last }` (que acumulaba TODOS los casos históricos para
      // siempre: 13.170 casos ≈ 1.67 MB leídos cada 2 min = ~36 GB/mes, muy por
      // encima de la cuota gratis de 10 GB/mes de descarga RTDB). Cada avería del
      // poll vuelve a insertar su entrada en `next` dentro del loop preservando su
      // `lastNotifiedAt` desde `last`, así que las activas se conservan intactas y
      // solo se podan las que la API del ICE ya no devuelve (resueltas/cerradas).
      // Efecto: el snapshot queda acotado al set activo (~50 KB) → ~1.1 GB/mes.
      const next = {};

      const toNotify = [];
      const cambios = {};
      const now = Date.now();
      // Casos del ICE que un técnico ya había registrado a mano: se actualiza el del técnico.
      const enlazadas = (await dbA.ref("averias_numeros").get()).val() || {};
      for (const a of averias) { const id = String(a.noCaso || "").trim(), e = enlazadas[id]; if (e && !puedenSerLaMisma(e, { region: a.region, lat: toNumberOrNull(a.latitud), lng: toNumberOrNull(a.longitud) })) delete enlazadas[id]; }
      const destino = (id) => enlazadas[id]?.caso || id;
      const previoDe = (a) => last[String(a.noCaso || "").trim()] || {}, puntoDe = (a) => `${toNumberOrNull(a.latitud)},${toNumberOrNull(a.longitud)}`;
      const [resueltasEnApp, redDe, cercaDeCaso] = await Promise.all([
        resueltasPorTecnico(dbA, averias, last, now, destino),
        serviciosDe(averias.filter((a) => faltaRed(last[String(a.noCaso || "").trim()]?.redEn, now))),
        cercanasDe(averias.filter((a) => previoDe(a).redEn !== -1 && previoDe(a).punto !== puntoDe(a)).slice(0, 600)),
      ]);

      for (const a of averias) {
        totalCasesRead += 1;

        const caseId = String(a.noCaso || "").trim();
        // Un id con caracteres no admitidos por RTDB haría fallar la escritura conjunta.
        if (!caseId || /[.#$\[\]\/]/.test(caseId)) continue;

        const estadoRaw = String(a.estado || "").trim();
        const estado = normalizeEstado(estadoRaw) || "PENDIENTE";

        const agencia = String(a.agencia || "").trim();
        const nombreAgencia = String(a.nombreAgencia || agencia || "").trim();
        const region = String(a.region || "").trim();

        const agenciaTag = normTag(nombreAgencia || agencia);
        const regionTag = normTag(region);

        // la comparación de estado se hace contra el snapshot ampliado
        // (last[caseId]), no contra el registro completo de /averias.
        const existing = last[caseId] || {};
        const prevEstado = existing.estado ? existing.estado : "";

        const existingIsNew = !last[caseId];
        const existingHasBeenNotified = Boolean(existing.lastNotifiedAt);

        // Lo que resolvió el técnico sigue siendo suyo aunque el ICE cierre después: puede corregirlo.
        const bloquearPromocionAClorResuelta = estado === "RESUELTA" && resueltasEnApp.has(caseId);

        const estadoClorEfectivo = bloquearPromocionAClorResuelta
          ? normalizeEstado(existing.estadoClor) || "PENDIENTE"
          : estado;

        const payload = {
          caseId,
          agencia,
          nombreAgencia,
          region,
          nise: String(a.nise || ""),
          clientesAfectados: String(a.clientesAfectados || ""),
          lat: toNumberOrNull(a.latitud),
          lng: toNumberOrNull(a.longitud),
          agenciaTag,
          regionTag,
          fechaInicioMillis: toMillisCR(a.fechaInicio) ?? 0,
          lastUpdated: now,
          estadoClor: bloquearPromocionAClorResuelta
            ? existing.estadoClor ?? ""
            : estadoClorEfectivo,
          observacionesClor: bloquearPromocionAClorResuelta
            ? existing.observacionesClor ?? ""
            : String(a.observaciones || ""),
          causaClor: bloquearPromocionAClorResuelta
            ? existing.causaClor ?? ""
            : String(a.causa || ""),
          estadoIce: estadoRaw,
          salidaIceMillis: toMillisCR(a.manualSalidaVehiculo),
          cierreIceMillis: toMillisCR(a.horaCierreInterrupcion),
          regLU: claveRegion(region, now),
          source: "clor_sync",
        };

        if (estadoClorEfectivo === "RESUELTA" && !bloquearPromocionAClorResuelta) {
          payload.estado = "Resuelta";
        }

        const red = redDe.get(caseId), cerca = red ? null : cercaDeCaso.get(caseId);
        if (cerca && destino(caseId) === caseId) cambios[`averias/${caseId}/cerca`] = cerca;
        if (red || cerca || hasMeaningfulChanges(existing, payload)) {
          const manual = destino(caseId) !== caseId;
          if (red) for (const [campo, valor] of Object.entries(red)) cambios[`averias/${destino(caseId)}/red/${campo}`] = valor;
          for (const [campo, valor] of Object.entries(payload)) {
            // Al del técnico solo se le agrega lo que confirma el ICE; lo que escribió se conserva.
            if (manual && !(DEL_ICE.includes(campo) && conDato(valor))) continue;
            cambios[`averias/${destino(caseId)}/${campo}`] = valor;
          }
          totalCasesUpdated += 1;
        } else {
          totalCasesSkipped += 1;
        }

        // el snapshot refleja exactamente lo que quedó en /averias/{caseId}
        // (los mismos campos que compara hasMeaningfulChanges), para no volver a
        // leer el árbol completo en el próximo ciclo. Se preserva lastNotifiedAt
        // (la señal real se actualiza más abajo, junto con la escritura a /averias).
        next[caseId] = {
          estado: payload.estado ?? estadoClorEfectivo,
          estadoClor: payload.estadoClor,
          observacionesClor: payload.observacionesClor,
          causaClor: payload.causaClor,
          agencia: payload.agencia,
          nombreAgencia: payload.nombreAgencia,
          region: payload.region,
          nise: payload.nise,
          clientesAfectados: payload.clientesAfectados,
          lat: payload.lat,
          lng: payload.lng,
          fechaInicioMillis: payload.fechaInicioMillis,
          estadoIce: payload.estadoIce,
          salidaIceMillis: payload.salidaIceMillis,
          cierreIceMillis: payload.cierreIceMillis,
          // -1: ya tiene los datos de la red. Si no se hallaron, se vuelve a buscar en un día.
          pueblo: red ? puebloDe(red.l) : cerca?.p ?? existing.pueblo ?? null,
          punto: cerca ? puntoDe(a) : existing.punto ?? null,
          redEn: red ? -1 : redPedida(existing.redEn, now),
          agenciaTag,
          regionTag,
          ts: now,
          lastNotifiedAt: existing.lastNotifiedAt ?? null,
          enApp: bloquearPromocionAClorResuelta ? resueltasEnApp.get(caseId) : null,
        };

        if (!shouldNotify(prevEstado, estadoClorEfectivo, existingIsNew, existingHasBeenNotified)) {
          continue;
        }
        // De esta ya se avisó cuando el técnico la registró.
        if (destino(caseId) !== caseId && estadoClorEfectivo === "PENDIENTE") {
          next[caseId].lastNotifiedAt = now;
          continue;
        }

        const inicio = payload.fechaInicioMillis;
        if (!existingIsNew && estadoClorEfectivo === "PENDIENTE" && inicio > 0 && now - inicio > AVISO_VENCE_MS) {
          next[caseId].lastNotifiedAt = now;
          continue;
        }

        const pueblo = next[caseId].pueblo || "";
        const data = {
          caseId: String(destino(caseId)),
          numeroIce: destino(caseId) === caseId ? "" : String(caseId),
          estadoClor: String(estadoClorEfectivo),
          estado: String(estadoClorEfectivo),
          agencia: String(agencia || ""),
          nombreAgencia: String(nombreAgencia || ""),
          region: String(region || ""),
          descripcion: corto(a.observaciones),
          localizacion: corto(redDe.get(caseId)?.l),
          direccion: corto(redDe.get(caseId)?.d),
          nise: String(a.nise || ""),
          causa: corto(a.causa),
          clientesAfectados: corto(a.clientesAfectados),
          lat: String(a.latitud || ""),
          lng: String(a.longitud || ""),
          agenciaTag: String(agenciaTag),
          regionTag: String(regionTag),
          fechaInicioMillis: String(toMillisCR(a.fechaInicio) ?? 0),
          lastUpdated: String(now),
        };

        Object.assign(data, await lugarDeAviso(pueblo, cerca, data.direccion));
        toNotify.push({ caseId, agenciaTag, regionTag, pueblo, data });
      }

      // El ICE a veces devuelve la lista incompleta: un caso ausente se recuerda unas horas para no avisarlo otra vez.
      for (const [id, x] of Object.entries(last)) if (!next[id] && now - (x?.ts || 0) < AUSENTE_MS) next[id] = x;

      // Averías y snapshot en una sola escritura: si falla, no queda uno sin el otro.
      // La copia en memoria deja de valer hasta confirmar el ciclo completo.
      snapshotEnMemoria = null;
      await dbA.ref().update({ ...cambios, averias_last_snapshot: next });
      const confirmar = async () => {
        await hashRef.set({ hash: feedHash, ts: now });
        snapshotEnMemoria = {
          hash: feedHash,
          casos: Object.fromEntries(Object.entries(next).map(([id, caso]) => [id, sinNulos(caso)])),
        };
      };

      if (!toNotify.length) {
        await confirmar();
        console.log("Sin averías nuevas/cambio a resuelta para notificar");
        return;
      }

      // Si no se pueden leer las guardias, los avisos salen igual con la preferencia de cada quien.
      // A la vez que los perfiles y con poco margen: Planillas caída no debe demorar una avería.
      const [porRegion, zonas, guardias, avisos] = await Promise.all([
        personasPorRegion(toNotify.map((x) => x.regionTag)),
        leerZonas(),
        ...["guardias", "avisos"].map((nodo) =>
          conLimite(dbPlanilla.ref(nodo).get(), 3000).then((s) => s.val() || {}).catch((e) => {
            console.error(`No se pudo leer ${nodo}`, e?.message);
            return {};
          })
        ),
      ]);

      const avisar = async (item) => {
        // Por token: un teléfono registrado en dos perfiles recibía el aviso repetido.
        const tokenToUid = new Map();
        const atienden = agenciasQueAtienden(item.agenciaTag, item.pueblo, zonas, now);
        item.data.atiende = atienden.join(",");
        for (const [uid, u] of Object.entries(porRegion(item.regionTag))) {
          if (!u || !debeAvisar(uid, u, guardias, avisos, now)) continue;
          if (!userWantsThisAveria(u, atienden, item.regionTag)) continue;
          extractUserTokens(u).forEach((token) => tokenToUid.set(token, uid));
        }

        if (tokenToUid.size) {
          // Las resueltas también urgentes: no suenan, pero con prioridad normal llegaban mucho después.
          const { totalOk, totalFail } = await sendFcmChunked([...tokenToUid.keys()], item.data, tokenToUid, dbU);
          console.log(`FCM enviado caseId=${item.caseId} ok=${totalOk} fail=${totalFail}`);
          await dbA.ref("averias").child(destino(item.caseId)).update({ lastNotifiedAt: now });
        } else {
          console.log(`Sin tokens para caseId=${item.caseId}`);
        }
        // También sin destinatarios: ya se evaluó. Sin esta marca, una agencia sin usuarios hacía
        // descargar todos los perfiles en cada ciclo mientras la avería siguiera pendiente.
        await snapRef.child(item.caseId).update({ lastNotifiedAt: now });
        next[item.caseId].lastNotifiedAt = now;
      };
      // En grupos: en una tormenta entran decenas de casos y de uno en uno el último esperaba a todos.
      for (let i = 0; i < toNotify.length; i += 10) {
        await Promise.all(toNotify.slice(i, i + 10).map(avisar));
      }

      // Al final: si algo falló antes, el próximo ciclo vuelve a procesar.
      await confirmar();
    } catch (e) {
      console.error("syncAveriasYNotificar ERROR:", e);
    } finally {
      console.log({
        totalCasesRead,
        totalCasesUpdated,
        totalCasesSkipped,
        executionDurationMs: Date.now() - executionStartedAt,
      });
    }
  }
);

/* =========================================================
   RETENCIÓN: PODA DE AVERÍAS PENDIENTES/ANULADAS ANTIGUAS EN /averias
   ---------------------------------------------------------
   Regla (definida por el usuario 2026-07-16): borrar de Firebase (SOLO de
   /averias, nunca del Room local del dispositivo) las averías PENDIENTES y
   ANULADAS con lastUpdated de más de RETENTION_DAYS (1 semana). Las RESUELTAS
   se CONSERVAN (historial/reportes). Las Asignada/En atención tampoco se tocan
   (trabajo activo del técnico).

   ⚠️ Guarda anti-recreación/anti-re-notificación: una PENDIENTE que el ICE
   TODAVÍA devuelve en su feed no debe borrarse, porque `syncAveriasYNotificar`
   la recrearía en el siguiente ciclo (2 min) y volvería a notificar. Por eso
   solo se borran los casos que YA NO están en `averias_last_snapshot` (que tras
   el fix de consumo = exactamente el set del último poll del ICE). Es decir:
   pendiente/anulada + vieja (>1 semana) + fuera del feed actual = huérfana → se
   borra. La lectura es 1×/día (query acotada por índice lastUpdated) → trivial.
   ========================================================= */
const RETENTION_DAYS = 7;

exports.limpiarAveriasAntiguas = onSchedule(
  {
    schedule: "every day 03:00",
    maxInstances: 1,
    retryCount: 0,
    timeZone: "America/Costa_Rica",
  },
  async () => {
    const startedAt = Date.now();
    let scanned = 0;
    let deleted = 0;
    try {
      const dbA = dbAverias;
      const cutoff = Date.now() - RETENTION_DAYS * 24 * 60 * 60 * 1000;

      // Set de casos actualmente en el feed del ICE (último poll). No se borra
      // nada que siga aquí para no recrear/re-notificar.
      const snapNode = await dbA.ref("averias_last_snapshot").get();
      const enFeed = snapNode.exists() ? snapNode.val() : {};

      // Escaneo acotado por el índice 'estado' (ya existe en las reglas):
      // endAt("Pendiente") trae SOLO los casos NO resueltos — ordenación
      // lexicográfica: null (sin campo estado) < "Anulada" < "Asignada" <
      // "En atención" < "Pendiente" < "Resuelta". Así se EXCLUYE "Resuelta"
      // (que se conserva y crecería sin límite) y se incluyen los casos sin
      // campo estado (pendientes creados por la CF). Antes se escaneaba por
      // 'lastUpdated' <= cutoff, que re-bajaba TODAS las resueltas viejas cada
      // día (~3 MB y creciendo) para no borrar ninguna — puro desperdicio.
      const candSnap = await dbA
        .ref("averias")
        .orderByChild("estado")
        .endAt("Pendiente")
        .get();

      const updates = {};
      const snapUpdates = {};
      const porBorrar = [];
      candSnap.forEach((child) => {
        scanned += 1;
        const caseId = child.key;
        if (enFeed[caseId]) return; // sigue en el feed del ICE → no tocar

        const v = child.val() || {};
        v.caseId ??= caseId;
        const lu = Number(v.lastUpdated) || 0;
        if (lu > cutoff) return; // solo con más de RETENTION_DAYS

        const esResuelta =
          normalizeEstado(v.estado) === "RESUELTA" ||
          normalizeEstado(v.estadoClor) === "RESUELTA" ||
          isEstadoAppResuelta(v.estado);
        // Lo que registró un técnico no vuelve a llegar del ICE: solo se borra si se anuló.
        if (v.registradaPorUid && !norm(v.estado).includes("ANUL")) return;
        if (esResuelta) return; // seguridad: p.ej. estado="Pendiente" ya cerrado por CLOR

        const esAnulada =
          norm(v.estado).includes("ANUL") || norm(v.estadoClor).includes("ANUL");
        const esAsignadaOEnAtencion =
          norm(v.estado).includes("ASIGN") ||
          norm(v.estado).includes("ATEN") ||
          norm(v.estado).includes("DESPLAZ");
        // Pendiente = todo lo no-resuelto, no-anulado, no-en-proceso-por-técnico.
        const esPendiente = !esAnulada && !esAsignadaOEnAtencion;

        if (esPendiente || esAnulada) {
          porBorrar.push(v);
          updates[caseId] = null; // borra /averias/{caseId}
          snapUpdates[caseId] = null;
          deleted += 1;
        }
      });

      if (deleted > 0) {
        // Primero la copia: si falla, no se borra nada y se intenta mañana.
        await archivar("borradas", porBorrar);
        await dbA.ref("averias").update(updates);
        await dbA.ref("averias_last_snapshot").update(snapUpdates);
      }

      const numeros = (await dbA.ref("averias_numeros").get()).val() || {};
      const viejos = Object.entries(numeros).filter(([n, x]) => !enFeed[n] && !((x?.ts || 0) > cutoff));
      if (viejos.length) await dbA.ref("averias_numeros").update(Object.fromEntries(viejos.map(([n]) => [n, null])));
    } catch (e) {
      console.error("limpiarAveriasAntiguas ERROR:", e);
    } finally {
      console.log({
        retentionDays: RETENTION_DAYS,
        scanned,
        deleted,
        executionDurationMs: Date.now() - startedAt,
      });
    }
  }
);

/* =========================================================
   CORREOS
   ========================================================= */

const MINUTOS_CODIGO = 10;
const CODIGOS_POR_HORA = 6;
/** Entre todas las personas. El correo admite unos 500 envíos al día. */
const CODIGOS_POR_DIA = 400;

// Es pública (aún no hay cuenta): los límites por dirección evitan que se use para enviar en masa.
exports.sendVerificationCode = onCall({ region: "us-central1", secrets: [MAIL_USER, MAIL_PASS] }, async (request) => {
  const email = String(extractEmail(request.data)).trim().toLowerCase();
  if (!correo.correoValido(email) || !email.endsWith("@ice.go.cr")) throw new HttpsError("invalid-argument", "Usa tu correo institucional @ice.go.cr.");
  const ref = dbUsers.ref("verificationCodes").child(emailKey(email));
  const ahora = Date.now();
  const previo = (await ref.get()).val();
  const vigente = previo?.code && previo.expiresAt > ahora + 60 * 1000;
  // Volver un paso atrás y continuar no debe dar error: el código recién enviado sigue sirviendo.
  if (vigente && ahora - previo.createdAt < 30 * 1000) return { success: true, yaEnviado: true };
  const mismaHora = previo?.desde && ahora - previo.desde < 3600 * 1000;
  const envios = mismaHora ? previo.envios || 0 : 0;
  if (envios >= CODIGOS_POR_HORA) throw new HttpsError("resource-exhausted", "Pediste muchos códigos. Inténtalo de nuevo en una hora.");

  let hoy = 0;
  await servidor(`codigos/${new Date(ahora - 6 * 3600000).toISOString().slice(0, 10)}`).transaction((n) => { hoy = (Number(n) || 0) + 1; return hoy; });
  if (hoy > CODIGOS_POR_DIA) throw new HttpsError("resource-exhausted", "Hoy se enviaron muchos códigos. Inténtalo mañana.");

  // Al reenviar se repite el código vigente: si el primer correo llega tarde, también sirve.
  const code = vigente ? previo.code : generateCode();
  await ref.set({ code, createdAt: ahora, expiresAt: ahora + MINUTOS_CODIGO * 60 * 1000, desde: mismaHora ? previo.desde : ahora, envios: envios + 1 });
  try {
    await enviarCorreo({ to: email, ...correo.correoCodigo(code, MINUTOS_CODIGO) });
  } catch (e) {
    console.error("sendVerificationCode", e?.code || e);
    // Sin esto, el siguiente intento respondería que ya se envió.
    await ref.update({ createdAt: 0 }).catch(() => {});
    throw new HttpsError("unavailable", "No se pudo enviar el correo. Inténtalo de nuevo.");
  }
  return { success: true };
});

const INTENTOS_CODIGO = 5;

const PLAZO_REGISTRO_MS = 60 * 60 * 1000;

async function codigoValido(direccion, codigo, comprobar) {
  const ref = dbUsers.ref("verificationCodes").child(emailKey(direccion));
  let bien = false;
  // En una transacción: probar muchos códigos a la vez no debe saltarse el límite.
  await ref.transaction((v) => {
    bien = false;
    if (!v) return v;
    if (!v.code || v.expiresAt < Date.now() || (v.intentos || 0) >= INTENTOS_CODIGO) return v;
    bien = String(v.code) === String(codigo || "").trim();
    // Acertar no gasta intentos: el mismo código se usa otra vez al crear la cuenta.
    if (!bien) return { ...v, intentos: (v.intentos || 0) + 1 };
    return comprobar ? { ...v, expiresAt: Math.max(v.expiresAt, Date.now() + PLAZO_REGISTRO_MS) } : v;
  });
  return bien;
}

/**
 * Lo que necesita quien se registra: si su cédula, teléfono o correo ya tienen cuenta, y su nombre según el personal.
 * Con el código de su correo o ya con la cuenta creada; con tope diario, para que no sirva para recorrer cédulas.
 */
exports.datosDeRegistro = onCall({ region: "us-central1" }, async (request) => {
  const d = request.data || {}, uid = request.auth?.uid, email = String(d.email || request.auth?.token?.email || "").trim().toLowerCase();
  if (!uid && !(correo.correoValido(email) && await codigoValido(email, d.codigo, true))) throw new HttpsError("permission-denied", "El código no coincide o ya venció. Revisa el último correo o pide otro.");
  const cedula = String(d.cedula || "").replace(/\D/g, ""), telefono = String(d.telefono || "").replace(/\D/g, "");
  if (cedula && !/^\d{9,12}$/.test(cedula)) throw new HttpsError("invalid-argument", "Revisa la cédula.");
  await anotarConsulta(uid || `R_${emailKey(email)}`, "registro", cedula.slice(-4) || "-", 30);
  const ocupado = async (ruta) => { const x = (await dbUsers.ref(ruta).get()).val(); return Boolean(x) && x.uid !== uid; };
  const [cedulaOcupada, telefonoOcupado, correoOcupado] = await Promise.all([cedula && ocupado(`idcards/${cedula}`), telefono && ocupado(`phones/${telefono}`), email && ocupado(`emails/${emailKey(email)}`)].map(async (x) => Boolean(await x)));
  let ficha = null;
  if (cedula && !cedulaOcupada) {
    const n = (await dbPersonal.ref(cedula).get()).val() || (await dbPersonal.ref(`personal/${cedula}`).get()).val();
    if (n) ficha = Object.fromEntries(Object.entries(n).filter(([k, v]) => /nombre|apellido/i.test(k) && typeof v === "string").map(([k, v]) => [k, v.trim().slice(0, 120)]));
  }
  return { cedulaOcupada, telefonoOcupado, correoOcupado, ficha };
});

/**
 * Cuenta nueva, desde la app o la web: solo con el código que llegó al correo. Queda sin rol; el perfil
 * lo completa la propia persona y los permisos los da la jefatura. Con `comprobar` solo revisa el código
 * y amplía su plazo, para que la app siga pidiendo datos antes de crear la cuenta.
 */
exports.registrarCuenta = onCall({ region: "us-central1" }, async (request) => {
  const { email, clave, codigo, comprobar } = request.data || {};
  const direccion = String(email || "").trim().toLowerCase();
  if (!correo.correoValido(direccion) || !direccion.endsWith("@ice.go.cr")) throw new HttpsError("invalid-argument", "Usa tu correo institucional @ice.go.cr.");
  if (!comprobar && (typeof clave !== "string" || clave.length < 8 || clave.length > 200)) throw new HttpsError("invalid-argument", "La contraseña debe tener al menos 8 caracteres.");
  const bien = await codigoValido(direccion, codigo, comprobar);
  if (!bien) throw new HttpsError("permission-denied", "El código no coincide o ya venció. Revisa el último correo o pide otro.");
  if (comprobar) return { ok: true };
  try {
    const user = await getAuth().createUser({ email: direccion, password: clave, emailVerified: true });
    await dbUsers.ref("verificationCodes").child(emailKey(direccion)).remove().catch(() => {});
    return { uid: user.uid };
  } catch (e) {
    if (e?.code === "auth/email-already-exists") throw new HttpsError("already-exists", "Ese correo ya tiene cuenta. Inicia sesión o recupera tu contraseña.");
    if (e?.code === "auth/invalid-password" || e?.code === "auth/password-does-not-meet-requirements") throw new HttpsError("invalid-argument", "Esa contraseña no es válida. Prueba con otra más larga.");
    console.error("registrarCuenta", e?.code || e);
    throw new HttpsError("internal", "No se pudo crear la cuenta. Inténtalo de nuevo.");
  }
});

// Solo al correo de quien lo pide: con destinatario libre, una cuenta podría enviar a cualquiera.
exports.sendReport = onCall({ region: "us-central1", secrets: [MAIL_USER, MAIL_PASS] }, async (request) => {
  const to = request.auth?.token?.email;
  if (!to) throw new HttpsError("unauthenticated", "Vuelve a iniciar sesión.");
  const { uid } = await personaActiva(request);
  const { reportName, subtitle, fileBase64, fileName } = request.data || {};
  const archivo = Buffer.from(String(fileBase64 || ""), "base64");
  if (!archivo.length) throw new HttpsError("invalid-argument", "Falta el archivo.");
  const filename = String(fileName || "").replace(/[\\/:*?"<>|\r\n]+/g, " ").trim().slice(0, 120);
  if (!/\.(pdf|xlsx|csv)$/i.test(filename)) throw new HttpsError("invalid-argument", "Ese tipo de archivo no se puede enviar.");
  const nombre = String(reportName || filename).replace(/[\r\n]+/g, " ").slice(0, 120);
  await anotarConsulta(uid, "correo", filename.slice(0, 60), 30);
  try {
    await enviarCorreo({ to, ...correo.correoReporte(nombre, String(subtitle || "").slice(0, 300), filename), attachments: [{ filename, content: archivo }] });
  } catch (e) {
    console.error("sendReport", e?.code || e);
    throw new HttpsError("unavailable", "No se pudo enviar el correo. Inténtalo de nuevo.");
  }
  return { success: true };
});

/** Los perfiles de supervisión y administración, y el de esa persona: no hace falta bajar los de todo el país. */
async function jefaturasY(uid) {
  const alcances = (await dbPlanilla.ref("alcances").get()).val();
  if (!alcances) return todas();
  const uids = new Set([...Object.keys(alcances).filter((k) => ["supervisor", "administrador"].includes(alcances[k]?.rol)), ...(claveSegura(uid) ? [claveSegura(uid)] : [])]);
  return Object.fromEntries(await Promise.all([...uids].map(async (k) => [k, (await dbUsers.ref(`usuarios/${k}`).get()).val()])));
}

/**
 * Avisa a la jefatura una sola vez por medidor instalado. La marca vive fuera de la avería para que
 * guardar el caso otra vez no repita el correo.
 */
async function avisarCambioMedidor(caseId, cambio) {
  const medidor = String(cambio?.medidorInstalado || "").trim();
  if (!medidor) return "sin_medidor";
  const marca = dbAverias.ref("avisosCorreo").child(caseId);
  const ahora = Date.now();
  const { committed } = await marca.transaction((v) =>
    v?.medidor === medidor && (v.estado === "enviado" || (v.estado === "enviando" && ahora - v.en < 2 * 60 * 1000)) ? undefined : { medidor, estado: "enviando", en: ahora });
  if (!committed) return "ya_enviado";
  try {
    const a = (await dbAverias.ref("averias").child(caseId).get()).val() || {};
    const agencia = a.nombreAgencia || a.agencia || "";
    const to = correo.destinatariosDeJefatura(await jefaturasY(cambio.tecnicoUid), agencia, cambio.tecnicoUid || "", normalizarClave);
    if (to.length) await enviarCorreo({ to, ...correo.correoCambioMedidor({ ...cambio, numeroCaso: caseId, agencia, cliente: a.cliente, localizacion: a.localizacion }) });
    else console.warn(`cambio de medidor sin jefatura a quien avisar, caso=${caseId}`);
    await marca.update({ estado: to.length ? "enviado" : "sin_destinatario" });
    return to.length ? "enviado" : "sin_destinatario";
  } catch (e) {
    await marca.update({ estado: "fallido" }).catch(() => {});
    throw e;
  }
}

/**
 * El medidor nuevo queda unido al mismo servicio, para que las próximas búsquedas lo encuentren. Se anota aparte
 * porque una carga nueva del mapa del ICE traería otra vez el número viejo.
 */
async function registrarMedidorNuevo(caseId, cambio) {
  const nuevo = niseDe(cambio?.medidorInstalado), anterior = niseDe(cambio?.medidorAnterior);
  // Sin lectura no se instaló nada: solo se corrigió un número mal reportado.
  if (!nuevo || nuevo === anterior || !cambio.lecturaNueva) return;
  const a = (await dbAverias.ref(`averias/${caseId}`).get()).val() || {};
  const nise = niseDe(anterior && (await servidor(`medidores/${anterior}`).get()).val()) || niseDe(a.nise);
  const servicio = nise ? (await servidor(`servicios/${nise}`).get()).val() : null;
  const actual = niseDe(servicio?.m);
  // Solo si el retirado es el que ese servicio tenía, y el nuevo no está ya en otro.
  if (!servicio || (actual && actual !== anterior && actual !== nuevo)) return;
  const dueno = niseDe((await servidor(`medidores/${nuevo}`).get()).val());
  if (dueno && dueno !== nise) { console.warn(`medidor ya registrado en otro servicio, caso=${caseId}`); return; }
  await servidor("").update({
    [`medidores/${nuevo}`]: nise, ...(anterior && { [`medidores/${anterior}`]: null }), [`servicios/${nise}/m`]: nuevo,
    [`cambiosMedidor/${nise}`]: { de: anterior || null, a: nuevo, caso: caseId, en: Date.now() },
  });
  if (a.red) await dbAverias.ref(`averias/${caseId}/red/m`).set(nuevo);
}

// Sale cuando el dato llega al servidor, aunque el técnico lo haya guardado sin señal horas antes.
exports.avisarCambioMedidor = onValueWritten(
  { region: "us-central1", ref: "/averias/{caseId}/cambioMedidorJson", instance: "tecniapp-ice-averias", secrets: [MAIL_USER, MAIL_PASS], retry: true },
  async (event) => {
    const texto = event.data.after.val();
    if (!texto) return;
    let cambio;
    try { cambio = JSON.parse(texto); } catch { return; }
    try {
      await registrarMedidorNuevo(event.params.caseId, cambio);
      await avisarCambioMedidor(event.params.caseId, cambio);
    } catch (e) {
      console.error(`avisarCambioMedidor caso=${event.params.caseId}`, e?.code || e);
      // Se reintenta como mucho una hora, y nunca lo que no tiene arreglo.
      if (!correo.esDefinitivo(e) && Date.now() - Date.parse(event.time) < 3600 * 1000) throw e;
    }
  }
);

// La llaman los teléfonos con la versión 1.4.0 o anterior; comparte la marca, así que no duplica.
exports.notifyCambioMedidorSupervisor = onCall({ region: "us-central1", secrets: [MAIL_USER, MAIL_PASS] }, async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Inicia sesión para continuar.");
  const caseId = String(request.data?.caseId || "").trim();
  if (!caseId || /[.#$[\]/]/.test(caseId)) throw new HttpsError("invalid-argument", "Falta el caso.");
  // Se usa lo guardado en el caso, no lo que diga la llamada.
  const cambio = (await dbAverias.ref("averias").child(caseId).child("cambioMedidor").get()).val();
  try {
    const r = await avisarCambioMedidor(caseId, cambio);
    return { success: r === "enviado" || r === "ya_enviado", reason: r };
  } catch (e) {
    console.error("notifyCambioMedidorSupervisor", e?.code || e);
    return { success: false, reason: "mail_error" };
  }
});

/* =========================================================
   TRIGGER: NOTIFICAR PROGRAMACIÓN ASIGNADA
   ========================================================= */

// Notifica a TODA la cuadrilla del camión (no solo a un tecnicoId): la cuadrilla son
// los usuarios cuyo `placaVehiculo` coincide con la placa de la programación — mismo
// criterio que usa la app para asignar averías a cuadrilla. Envío data-only con
// sendFcmChunked (igual que syncAveriasYNotificar); la app construye la notificación
// local en TecniAppMessagingService → ProgramacionNotifications.
function normalizarPlacaCuadrilla(v) {
  return String(v || "")
    .toUpperCase()
    .replace(/[^A-Z0-9]/g, "")
    .replace(/^0+/, "");
}

exports.notifyProgramacionAssigned = onValueCreated(
  {
    region: "us-central1",
    ref: "/programaciones/{subregion}/{vehiculoId}/{programacionId}",
    instance: "tecniapp-ice-programacion",
  },
  async (event) => {
    const data = event.data?.val();
    if (!data) return;

    const programacionId = String(data.programacionId || event.params.programacionId || "");
    const actividad = String(data.actividad || "Nueva tarea");
    const placaLabel = String(data.placa || data.cuadrillaAsignada || data.vehiculoId || "");
    const placaCuadrilla = normalizarPlacaCuadrilla(
      data.cuadrillaAsignada || data.placa || data.vehiculoId || event.params.vehiculoId
    );

    try {
      const recipients = [];

      if (placaCuadrilla) {
        const users = await personasDePlaca(placaCuadrilla);
        for (const uid of Object.keys(users)) {
          const u = users[uid];
          if (!u) continue;
          if (normalizarPlacaCuadrilla(u.placaVehiculo) !== placaCuadrilla) continue;
          extractUserTokens(u).forEach((token) => recipients.push({ uid, token }));
        }
      }

      // Fallback legacy: si nadie tiene esa placa, intenta el tecnicoId singular
      if (!recipients.length) {
        const tecnicoId = String(data.tecnicoId || "").trim();
        if (tecnicoId) {
          const userSnap = await dbUsers.ref("usuarios").child(tecnicoId).get();
          extractUserTokens(userSnap.val() || {}).forEach((token) =>
            recipients.push({ uid: tecnicoId, token })
          );
        }
      }

      if (!recipients.length) {
        console.log(`notifyProgramacionAssigned: sin destinatarios placa=${placaCuadrilla} id=${programacionId}`);
        return;
      }

      const tokens = [...new Set(recipients.map((r) => r.token))];
      const tokenToUid = new Map(recipients.map((r) => [r.token, r.uid]));

      const payload = {
        type: "PROGRAMACION_ASSIGNED",
        destination: "nav_programacion",
        programacionId,
        actividad,
        placa: placaLabel,
        descripcion: corto(data.descripcion),
        localizacion: corto(data.localizacionNormalizada || data.localizacion),
        cuenta: corto(data.cuenta),
        supervisor: corto(data.supervisorNombre),
        lat: corto(data.lat),
        lng: corto(data.lng),
        ts: corto(data.fechaAsignacion),
      };

      const { totalOk, totalFail } = await sendFcmChunked(tokens, payload, tokenToUid, dbUsers);
      console.log(
        `notifyProgramacionAssigned id=${programacionId} placa=${placaCuadrilla} ok=${totalOk} fail=${totalFail} destinatarios=${recipients.length}`
      );
    } catch (e) {
      console.error("notifyProgramacionAssigned error", e);
    }
  }
);

// ─── AVERÍAS REGISTRADAS A MANO ──────────────────────────────────

// Avisa de inmediato, sin esperar al ICE. Si quien la registró la atiende de una vez, no hace falta.
exports.notifyAveriaManual = onValueCreated(
  { region: "us-central1", ref: "/averias/{caseId}/registradaPorUid", instance: "tecniapp-ice-averias" },
  async (event) => {
    try {
      const { caseId } = event.params, autor = String(event.data.val() || "");
      const [a, users, guardias, avisos] = await Promise.all([
        dbAverias.ref(`averias/${caseId}`).get().then((s) => s.val()),
        dbAverias.ref(`averias/${caseId}/region`).get().then((s) => { const r = normTag(s.val()); return personasPorRegion([r]).then((f) => f(r)); }),
        ...["guardias", "avisos"].map((nodo) => conLimite(dbPlanilla.ref(nodo).get(), 3000).then((s) => s.val() || {}).catch(() => ({}))),
      ]);
      if (!a || normalizeEstado(a.estado) !== "PENDIENTE" || Date.now() - (a.creadaEn || 0) > AVISO_VENCE_MS) return null;
      const agenciaTag = normTag(a.nombreAgencia || a.agencia), regionTag = normTag(a.region);
      if (!puebloDeCaso(a)) {
        a.cerca = await conLimite(cercaDe(a.lat, a.lng), 3000).catch(() => null);
        if (a.cerca) await dbAverias.ref(`averias/${caseId}/cerca`).set(a.cerca);
      }
      const atienden = agenciasQueAtienden(agenciaTag, puebloDeCaso(a), await leerZonas(), Date.now());
      const tokenToUid = new Map();
      for (const [uid, u] of Object.entries(users)) {
        if (!u || uid === autor || !debeAvisar(uid, u, guardias, avisos, Date.now())) continue;
        if (userWantsThisAveria(u, atienden, regionTag)) extractUserTokens(u).forEach((token) => tokenToUid.set(token, uid));
      }
      // Un teléfono con dos perfiles no debe avisarle a quien la registró.
      extractUserTokens(users[autor]).forEach((token) => tokenToUid.delete(token));
      if (!tokenToUid.size) return null;
      const data = { caseId, agenciaTag, regionTag, atiende: atienden.join(",") };
      for (const campo of [
        "estado", "agencia", "nombreAgencia", "region", "localizacion", "direccion", "nise", "clientesAfectados", "lat", "lng",
        "fechaInicioMillis", "lastUpdated", "numeroIce", "registradaPorUid", "registradaPor",
      ]) data[campo] = corto(a[campo]);
      data.descripcion = corto(a.observacionesClor);
      Object.assign(data, await lugarDeAviso(puebloDeCaso(a), a.cerca, data.direccion));
      await sendFcmChunked([...tokenToUid.keys()], data, tokenToUid, dbUsers);
    } catch (e) {
      console.error("notifyAveriaManual error", e);
    }
    return null;
  }
);

// El técnico puso (o corrigió) el número del ICE: desde aquí los dos casos son uno solo.
exports.enlazarNumeroIce = onValueWritten(
  { region: "us-central1", ref: "/averias/{caseId}/numeroIce", instance: "tecniapp-ice-averias" },
  async (event) => {
    const valido = (v) => { const n = String(v || "").trim(); return n && n.length <= 60 && !/[.#$[\]/]/.test(n) ? n : ""; };
    const { caseId } = event.params, antes = valido(event.data.before.val()), numero = valido(event.data.after.val());
    if (antes === numero || numero === caseId) return null;
    try {
      const numeros = dbAverias.ref("averias_numeros"), now = Date.now();
      const previo = antes ? (await numeros.child(antes).get()).val() : null;
      if (previo?.caso === caseId) {
        await numeros.child(antes).remove();
        // La que se había anulado por ese número vuelve a estar pendiente.
        if (previo.anulo && normTag((await dbAverias.ref(`averias/${antes}/estado`).get()).val()) === "ANULADA") await dbAverias.ref("averias").update({ [`${antes}/estado`]: "Pendiente", [`${antes}/lastUpdated`]: now });
      }
      if (!numero) return null;
      const otro = (await numeros.child(numero).get()).val();
      if (otro?.caso && otro.caso !== caseId) return null; // ya lo tiene otra avería registrada a mano
      const [mia, delIce] = await Promise.all([caseId, numero].map((id) => dbAverias.ref(`averias/${id}`).get().then((x) => x.val())));
      if (delIce && !puedenSerLaMisma(mia || {}, delIce)) {
        const autor = String(mia?.atendidoPorUid || mia?.registradaPorUid || ""), user = autor ? (await dbUsers.ref(`usuarios/${autor}`).get()).val() : null;
        if (user) await avisarPlanilla([{ uid: autor, user }], `num_${caseId}`, "TRABAJO", "Revisa el número de Aranda", `El caso ${numero} es de otro lugar${delIce.nombreAgencia ? ` (${delIce.nombreAgencia})` : ""}. No se unió con tu avería.`, "", caseId);
        return null;
      }
      const pendiente = delIce && normalizeEstado(delIce.estado || delIce.estadoClor) === "PENDIENTE" && !norm(delIce.estado).includes("ANUL");
      await numeros.child(numero).set(sinNulos({ caso: caseId, ts: now, region: mia?.region, lat: mia?.lat, lng: mia?.lng, anulo: pendiente || null }));

      // El ICE ya lo había publicado: se pasa lo suyo y, si nadie lo tomó, deja de estar pendiente.
      if (!delIce) return null;
      const cambios = {};
      for (const campo of DEL_ICE) if (!["regLU", "lastUpdated", "estado"].includes(campo) && conDato(delIce[campo])) cambios[`${caseId}/${campo}`] = delIce[campo];
      if (normalizeEstado(delIce.estadoClor) === "RESUELTA" && normalizeEstado(mia?.estado) !== "RESUELTA") cambios[`${caseId}/estado`] = "Resuelta";
      if (Object.keys(cambios).length) cambios[`${caseId}/lastUpdated`] = now;
      if (pendiente) Object.assign(cambios, { [`${numero}/estado`]: "Anulada", [`${numero}/lastUpdated`]: now });
      if (Object.keys(cambios).length) await dbAverias.ref("averias").update(cambios);
    } catch (e) {
      console.error("enlazarNumeroIce error", e);
    }
    return null;
  }
);

// Un supervisor asignó una avería a una cuadrilla. Quien se la asigna a sí mismo no recibe aviso.
exports.notifyAveriaAsignada = onValueWritten(
  { region: "us-central1", ref: "/averias/{caseId}/vehiculoAsignado", instance: "tecniapp-ice-averias" },
  async (event) => {
    const placa = normalizarPlacaCuadrilla(event.data.after.val());
    if (!placa || placa === normalizarPlacaCuadrilla(event.data.before.val())) return null;
    try {
      const { caseId } = event.params;
      const a = (await dbAverias.ref(`averias/${caseId}`).get()).val();
      if (!a || String(a.tecnicoAsignadoUid || "").trim()) return null;

      const users = await personasDePlaca(placa);
      const tokenToUid = new Map();
      for (const [uid, u] of Object.entries(users)) {
        if (!u || normalizarPlacaCuadrilla(u.placaVehiculo) !== placa) continue;
        extractUserTokens(u).forEach((token) => tokenToUid.set(token, uid));
      }
      if (!tokenToUid.size) return null;

      const data = { evento: "averia_asignada", caseId };
      for (const campo of [
        "estado", "estadoClor", "agencia", "nombreAgencia", "region", "localizacion", "direccion", "nise",
        "clientesAfectados", "lat", "lng", "agenciaTag", "fechaInicioMillis", "lastUpdated",
        "vehiculoAsignado", "tecnicoAsignadoNombre", "numeroIce", "registradaPorUid", "registradaPor",
      ]) data[campo] = String(a[campo] ?? "");
      data.descripcion = corto(a.observacionesClor || a.observaciones);
      data.causa = String(a.causaClor || "");
      Object.assign(data, await lugarDeAviso(puebloDeCaso(a), a.cerca, data.direccion));
      await sendFcmChunked([...tokenToUid.keys()], data, tokenToUid, dbUsers);
    } catch (e) {
      console.error("notifyAveriaAsignada error", e);
    }
    return null;
  }
);

// ─── PLANILLAS ──────────────────────────────────

/** Envía un aviso de planillas; la app lo muestra y sincroniza. */
async function avisarPlanilla(destinatarios, id, clase, titulo, texto, dia = "", caso = "") {
  const recipients = destinatarios.flatMap(({ uid, user }) =>
    extractUserTokens(user).map((token) => ({ uid, token }))
  );
  if (!recipients.length) return;
  await sendFcmChunked(
    [...new Set(recipients.map((r) => r.token))],
    { type: "PLANILLA", id: String(id), clase, titulo, texto, dia, caso },
    new Map(recipients.map((r) => [r.token, r.uid])),
    dbUsers
  );
}

// Una cuadrilla enlazó a otra (se avisa a la invitada) o la invitada respondió (se avisa a quien enlazó).
exports.notifyColaboracion = onValueWritten(
  { region: "us-central1", ref: "/colaboraciones/{placa}/{id}/estado", instance: "tecniapp-ice-planilla" },
  async (event) => {
    const estado = event.data.after.val();
    // Al cancelar no se avisa: la solicitud desaparece de la lista de la otra cuadrilla.
    if (!estado || estado === "CANCELADA" || estado === event.data.before.val()) return null;
    try {
      const { placa, id } = event.params;
      const c = (await dbPlanilla.ref(`colaboraciones/${placa}/${id}`).get()).val();
      if (!c) return null;
      if (estado === "PENDIENTE") {
        const cuadrilla = Object.entries(await personasDePlaca(placa))
          .filter(([uid, u]) => u && uid !== c.origenUid && normalizarPlacaCuadrilla(u.placaVehiculo) === placa)
          .map(([uid, user]) => ({ uid, user }));
        // Quien envió la solicitud espera este dato para saber si hay alguien del otro lado.
        await dbPlanilla.ref(`colaboraciones/${placa}/${id}/avisados`).set(cuadrilla.filter(({ user }) => extractUserTokens(user).length).length);
        await avisarPlanilla(
          cuadrilla, id, "COLABORACION", `La cuadrilla ${c.placaOrigen} trabajó contigo`,
          `${c.titulo || "Trabajo compartido"}. Completa tus horas, kilometraje, materiales y compañeros.`
        );
      } else {
        const user = (await dbUsers.ref(`usuarios/${c.origenUid}`).get()).val();
        await avisarPlanilla(
          [{ uid: c.origenUid, user: user || {} }], id, "COLABORACION",
          estado === "COMPLETADA" ? `La cuadrilla ${placa} completó sus datos` : `La cuadrilla ${placa} indicó que no participó`,
          String(c.titulo || "Trabajo compartido"), "", c.tipo === "AVERIA" ? String(c.referencia || "") : ""
        );
      }
    } catch (e) {
      console.error("notifyColaboracion error", e);
    }
    return null;
  }
);

// Un técnico reportó que la línea necesita otro trabajo: se avisa a la jefatura de esa subregión.
exports.notifyTrabajoSugerido = onValueWritten(
  { region: "us-central1", ref: "/sugeridos/{sub}/{caso}/en", instance: "tecniapp-ice-planilla" },
  async (event) => {
    if (!event.data.after.val()) return null;
    try {
      const { sub, caso } = event.params, r = (await dbPlanilla.ref(`sugeridos/${sub}/${caso}`).get()).val();
      if (!r || r.estado !== "PENDIENTE") return null;
      const alcances = (await dbPlanilla.ref("alcances").get()).val() || {}, uids = Object.keys(alcances).filter((u) => alcances[u]?.rol === "supervisor" && alcances[u].subregion === sub && u !== r.uid);
      const jefes = await Promise.all(uids.map(async (uid) => ({ uid, user: (await dbUsers.ref(`usuarios/${uid}`).get()).val() || {} })));
      await avisarPlanilla(jefes.filter(({ user }) => user.activo !== false), caso, "TRABAJO", "Trabajo pedido por un técnico", [r.detalle, r.direccion || r.localizacion, `Lo pide ${r.nombre || "un técnico"}`].filter(Boolean).map((x) => corto(x)).join(". "));
    } catch (e) {
      console.error("notifyTrabajoSugerido error", e);
    }
    return null;
  }
);

// ─── MATERIAL ENTRE CAMIONES ──

const claveSegura = (v) => { const t = String(v ?? "").trim(); return t && t.length <= 60 && !/[.#$[\]/\x00-\x1f]/.test(t) ? t : ""; };
/** El número con que la app y la web identifican un vehículo: el `hashCode` de Java de su placa. */
const numeroDeVehiculo = (placa) => { let h = 0; for (const c of String(placa)) h = (Math.imul(31, h) + c.charCodeAt(0)) | 0; return h; };
const MAX_MATERIALES_ENTREGA = 40;

async function camion(clave) {
  const k = claveSegura(clave), v = k ? (await dbGenerales.ref(`vehiculos/${k}`).get()).val() : null;
  if (!v) throw new HttpsError("not-found", "No se encontró ese camión.");
  const placa = String(v.placa || k);
  return { clave: k, placa, cuadrilla: normalizarPlacaCuadrilla(placa), agencia: String(v.agencia || ""), subregion: String(v.subregion || "") };
}

/** Lo que sale de un camión y entra en otro, en una sola escritura. Repetirlo no lo mueve dos veces. */
async function moverMaterial(e) {
  if ((await dbInventario.ref(`entregas/${e.id}`).get()).exists()) return false;
  const [desde, hacia] = (await Promise.all([dbInventario.ref(`inventario/${e.de}`).get(), dbInventario.ref(`inventario/${e.a}`).get()])).map((s) => s.val() || {});
  const cambios = { [`entregas/${e.id}`]: ServerValue.TIMESTAMP };
  for (const m of e.materiales) {
    const hay = Number(desde[m.codigo]?.cantidadDisponible) || 0;
    if (hay < m.cantidad) throw new HttpsError("failed-precondition", `Ya no alcanza ${m.descripcion}: en el camión ${e.placaDe} ${hay > 0 ? `quedan ${hay}` : "no queda"}.`);
    const origen = `inventario/${e.de}/${m.codigo}`, destino = `inventario/${e.a}/${m.codigo}`;
    if (hay === m.cantidad) cambios[origen] = null;
    else cambios[`${origen}/cantidadDisponible`] = ServerValue.increment(-m.cantidad);
    cambios[`${destino}/cantidadDisponible`] = ServerValue.increment(m.cantidad);
    if (!hacia[m.codigo]) Object.assign(cambios, { [`${destino}/vehiculoId`]: numeroDeVehiculo(e.placaA), [`${destino}/codigoMaterial`]: m.codigo, [`${destino}/descripcionMaterial`]: m.descripcion });
  }
  await dbInventario.ref().update(cambios);
  return true;
}

/**
 * Entregar material a otro camión: quien lo lleva lo ofrece, el otro camión aprueba y solo entonces cambia de
 * inventario. La entrega queda en la lista de los dos; nadie la escribe directamente.
 */
exports.entregarMaterial = onCall({ region: "us-central1", maxInstances: 5 }, async (request) => {
  const { uid, yo: persona } = await personaActiva(request), d = request.data || {}, accion = String(d.accion || "");
  const mia = normalizarPlacaCuadrilla(persona.placaVehiculo);
  const nombre = `${persona.nombre || ""} ${persona.apellidos || ""}`.trim() || "Sin nombre";
  const id = claveSegura(d.id);
  if (id.length < 8) throw new HttpsError("invalid-argument", "Falta el número de la entrega.");

  if (accion === "ENVIAR") {
    const [de, a] = await Promise.all([camion(d.de), camion(d.a)]);
    if (de.clave === a.clave) throw new HttpsError("invalid-argument", "Elige otro camión.");
    if (mia !== de.cuadrilla && !(await mandaEnCamion(persona, de.cuadrilla))) throw new HttpsError("permission-denied", "Solo puedes entregar material de tu camión.");
    // Reintentar con la misma clave no crea otra.
    if ((await dbPlanilla.ref(`entregas/${a.cuadrilla}/${id}`).get()).exists()) return { ok: true, avisados: null };
    const pedidos = Array.isArray(d.materiales) ? d.materiales.slice(0, MAX_MATERIALES_ENTREGA) : [], hay = (await dbInventario.ref(`inventario/${de.clave}`).get()).val() || {};
    const total = new Map();
    for (const m of pedidos) {
      const codigo = claveSegura(m?.codigo), cantidad = Math.round(Number(m?.cantidad) * 100) / 100;
      if (!codigo || !Number.isFinite(cantidad) || cantidad <= 0) throw new HttpsError("invalid-argument", "Revisa las cantidades.");
      total.set(codigo, (total.get(codigo) || 0) + cantidad);
    }
    if (!total.size) throw new HttpsError("invalid-argument", "Agrega al menos un material.");
    const materiales = [...total].map(([codigo, cantidad]) => {
      const x = hay[codigo], descripcion = String(x?.descripcionMaterial || codigo);
      if (!x || Number(x.cantidadDisponible) < cantidad) throw new HttpsError("failed-precondition", `En el camión ${de.placa} no hay suficiente ${descripcion}.`);
      return { codigo, descripcion, cantidad };
    });
    const e = {
      id, de: de.clave, a: a.clave, placaDe: de.placa, placaA: a.placa, cuadrillaDe: de.cuadrilla, cuadrillaA: a.cuadrilla, materiales, estado: "PENDIENTE",
      origenUid: uid, origenNombre: nombre, creada: Date.now(), updatedAt: Date.now(),
    };
    await dbPlanilla.ref().update({ [`entregas/${a.cuadrilla}/${id}`]: e, [`entregas/${de.cuadrilla}/${id}`]: e });
    const reciben = Object.entries(await personasDePlaca(a.cuadrilla))
      .filter(([u, x]) => x && u !== uid && x.activo !== false && normalizarPlacaCuadrilla(x.placaVehiculo) === a.cuadrilla).map(([u, user]) => ({ uid: u, user }));
    await avisarPlanilla(reciben, id, "ENTREGA", `El camión ${de.placa} te entrega material`, `${resumenEntrega(e)}. Apruébalo para cargarlo a tu inventario.`).catch((x) => console.error("entrega aviso", x));
    return { ok: true, avisados: reciben.length };
  }

  const nuevo = { APROBAR: "APROBADA", RECHAZAR: "RECHAZADA", CANCELAR: "CANCELADA" }[accion];
  if (!nuevo) throw new HttpsError("invalid-argument", "Acción desconocida.");
  const ruta = `entregas/${normalizarPlacaCuadrilla(d.cuadrilla) || "0"}/${id}`, e = (await dbPlanilla.ref(ruta).get()).val();
  if (!e) throw new HttpsError("not-found", "Esa entrega ya no existe.");
  const lado = accion === "CANCELAR" ? e.cuadrillaDe : e.cuadrillaA;
  if (mia !== lado && !(await mandaEnCamion(persona, lado))) throw new HttpsError("permission-denied", accion === "CANCELAR" ? "Solo puede cancelarla el camión que entrega." : "Solo puede responder el camión que recibe.");
  if (accion === "APROBAR" && e.origenUid === uid) throw new HttpsError("permission-denied", "La aprueba otra persona del camión que recibe.");
  // Dos personas pueden responder a la vez: manda la primera.
  const estado = dbPlanilla.ref(`entregas/${e.cuadrillaA}/${id}/estado`);
  let previo = null;
  await estado.transaction((v) => { previo = v; return v === null ? v : v === "PENDIENTE" ? nuevo : undefined; });
  // Si se cortó después de aprobarla, falta mover el material: repetirlo no lo mueve dos veces.
  const retoma = accion === "APROBAR" && previo === "APROBADA";
  if (previo !== "PENDIENTE" && !retoma) {
    if (previo === nuevo) return { ok: true };
    throw new HttpsError("failed-precondition", previo === "APROBADA" ? "Ya estaba aprobada." : previo === "CANCELADA" ? "El otro camión la canceló." : "Ya estaba rechazada.");
  }
  if (accion === "APROBAR") {
    let movio;
    try {
      movio = await conCerrojo(`entrega_${id}`, () => moverMaterial(e));
    } catch (x) {
      if (x?.code !== "aborted") await estado.set("PENDIENTE");
      throw x;
    }
    if (retoma && !movio && e.respondioUid) return { ok: true };
  }
  const cierre = { estado: nuevo, respondioUid: uid, respondioNombre: nombre, updatedAt: Date.now() };
  await dbPlanilla.ref().update(Object.fromEntries([e.cuadrillaA, e.cuadrillaDe].flatMap((c) => Object.entries(cierre).map(([k, v]) => [`entregas/${c}/${id}/${k}`, v]))));
  await anotar({ uid, yo: persona, lugar: persona, tipo: "MATERIAL", sobre: `Entrega del camión ${e.placaDe} al ${e.placaA}`, texto: `${{ APROBAR: "Aprobó", RECHAZAR: "Rechazó", CANCELAR: "Canceló" }[accion]}: ${resumenEntrega(e)}` });
  if (accion !== "CANCELAR" && e.origenUid !== uid) {
    const user = (await dbUsers.ref(`usuarios/${e.origenUid}`).get()).val() || {};
    await avisarPlanilla([{ uid: e.origenUid, user }], id, "ENTREGA", `El camión ${e.placaA} ${accion === "APROBAR" ? "aprobó" : "rechazó"} la entrega`, resumenEntrega(e)).catch((x) => console.error("entrega aviso", x));
  }
  return { ok: true };
});

const resumenEntrega = (e) => e.materiales.slice(0, 3).map((m) => `${m.cantidad} ${m.descripcion}`).join(", ") + (e.materiales.length > 3 ? ` y ${e.materiales.length - 3} más` : "");

// ─── DESCARGO DE MATERIAL ──
// Lo gastado se arma en la app y en la web con los trabajos de cada camión. Aquí queda lo que necesita firma:
// `gastos/{cuadrilla}/{trabajo}` (material de un camión que usó otra cuadrilla) y `descargos/{cuadrilla}/{id}`.

/** Quien aprueba por un camión: su encargado; si no tiene, cualquiera de la cuadrilla. */
async function encargadosDe(cuadrilla, sin) {
  const encargado = String((await dbPlanilla.ref(`guardias/${cuadrilla}/encargado`).get()).val() || "");
  const suyos = Object.entries(await personasDePlaca(cuadrilla)).filter(([u, x]) => x && u !== sin && x.activo !== false && normalizarPlacaCuadrilla(x.placaVehiculo) === cuadrilla).map(([uid, user]) => ({ uid, user }));
  const el = suyos.filter((x) => x.uid === encargado);
  return el.length ? el : suyos;
}

exports.notifyGastoAjeno = onValueWritten(
  { region: "us-central1", ref: "/gastos/{cuadrilla}/{trabajo}/en", instance: "tecniapp-ice-planilla" },
  async (event) => {
    if (!event.data.after.val()) return null;
    try {
      const { cuadrilla, trabajo } = event.params, g = (await dbPlanilla.ref(`gastos/${cuadrilla}/${trabajo}`).get()).val();
      if (!g || g.estado !== "POR_APROBAR") return null;
      await avisarPlanilla(await encargadosDe(cuadrilla, g.uid), trabajo, "GASTO", `${corto(g.nombre || "Otra cuadrilla")} gastó material de tu camión`, `${resumenEntrega({ materiales: Object.values(g.materiales || {}) })}. Apruébalo para poder descargarlo.`);
    } catch (e) {
      console.error("notifyGastoAjeno error", e);
    }
    return null;
  }
);

const usados = (json) => { const m = new Map(); for (const x of listaDe(typeof json === "string" ? json : JSON.stringify(Object.values(json || {})))) { const c = String(x?.codigo ?? "").trim(), n = Number(x?.cantidad) || 0; if (c && n > 0) m.set(c, (m.get(c) || 0) + n); } return m; };
/** Lo que ese trabajo gastó del camión, según el propio trabajo. Nulo si aquí no se puede saber. */
async function gastadoEn(clave, cuadrilla, firmas, camionDe) {
  const [tipo, id] = [clave.slice(0, 2), clave.slice(3)], cifras = (x) => String(x || "").replace(/\D/g, "").replace(/^0+/, ""), suya = (placa) => normalizarPlacaCuadrilla(placa) === cuadrilla || (cifras(cuadrilla) !== "" && cifras(placa) === cifras(cuadrilla));
  if (tipo === "AV") { const a = (await dbAverias.ref(`averias/${id}`).get()).val(); return usados(a && suya(a.vehiculoAsignado) ? a.materialesDetalleJson : "[]"); }
  if (tipo === "CO") { const c = (await dbPlanilla.ref(`colaboraciones/${cuadrilla}/${id}`).get()).val(); return usados(c?.respMaterialesJson); }
  if (tipo === "LA") return usados(firmas[clave]?.materiales);
  const v = await camionDe();
  if (!v) return null;
  if (tipo === "LU") { const l = (await dbLuminarias.ref(`luminarias/${claveLuminarias(v.agencia)}/reparadas/${id}`).get()).val(); return l ? usados(Number(l.vehiculoId) === numeroDeVehiculo(v.placa) ? l.materialesJson : "[]") : null; }
  if (tipo === "PR") {
    for (const sub of new Set([v.subregion, v.subregion.replace(/[.#$[\]/\s]+/g, "_")])) for (const k of new Set([v.clave, v.placa])) {
      const o = claveSegura(sub) && (await dbProgramacion.ref(`programaciones/${sub}/${k}/${id}`).get()).val();
      if (o) return usados(o.materialesJson);
    }
  }
  return null;
}
/** Nadie descarga más de lo que se gastó, ni dos veces lo mismo. */
async function revisarGastos(cuadrilla, placa, gastos, firmas) {
  const pedido = new Map(), previos = (await dbPlanilla.ref(`descargos/${cuadrilla}`).get()).val() || {};
  for (const d of Object.values(previos)) if (d?.estado !== "ANULADO") for (const [k, g] of Object.entries(d?.gastos || {})) for (const [c, n] of usados(g.materiales)) pedido.set(`${k}|${c}`, (pedido.get(`${k}|${c}`) || 0) + n);
  let camionLeido;
  const camionDe = () => (camionLeido ??= camion(placa).then((v) => (v.cuadrilla === cuadrilla ? v : null)).catch(() => null));
  await Promise.all(Object.entries(gastos).map(async ([clave, g]) => {
    const gastado = await gastadoEn(clave, cuadrilla, firmas, camionDe);
    for (const [codigo, n] of usados(g.materiales)) {
      const ya = pedido.get(`${clave}|${codigo}`) || 0, que = g.materiales.find((m) => m.codigo === codigo)?.descripcion || codigo;
      if (gastado ? ya + n > (gastado.get(codigo) || 0) + 0.005 : ya > 0) throw new HttpsError("failed-precondition", ya > 0 ? `${que} de ${g.referencia || clave} ya está en otra solicitud de descargo.` : `En ${g.referencia || clave} no consta ese gasto de ${que}. Sincroniza el trabajo e inténtalo de nuevo.`);
    }
  }));
}

const MAX_GASTOS = 200;
exports.descargarMaterial = onCall({ region: "us-central1", maxInstances: 5 }, async (request) => {
  const { uid, yo } = await personaActiva(request), d = request.data || {}, accion = String(d.accion || "");
  const cuadrilla = normalizarPlacaCuadrilla(d.cuadrilla), nombre = nombreCompleto(yo) || "Sin nombre", ahora = Date.now();
  if (!cuadrilla) throw new HttpsError("invalid-argument", "Falta el camión.");
  const jefatura = await mandaEnCamion(yo, cuadrilla);
  if (!jefatura && normalizarPlacaCuadrilla(yo.placaVehiculo) !== cuadrilla) throw new HttpsError("permission-denied", "Solo puedes hacerlo con el material de tu camión.");
  const nota = String(d.nota || "").trim().slice(0, 300), bitacora = (texto) => anotar({ uid, yo, lugar: yo, tipo: "MATERIAL", sobre: `Camión ${d.placa ? String(d.placa).slice(0, 20) : cuadrilla}`, texto });

  if (accion === "APROBAR" || accion === "RECHAZAR") {
    const clave = claveSegura(d.trabajo), ref = dbPlanilla.ref(`gastos/${cuadrilla}/${clave || "0"}`), g = clave ? (await ref.get()).val() : null;
    if (!g) throw new HttpsError("not-found", "Ese gasto ya no existe.");
    if (g.uid === uid) throw new HttpsError("permission-denied", "Lo aprueba otra persona de ese camión.");
    if (!jefatura && !(await encargadosDe(cuadrilla, g.uid)).some((x) => x.uid === uid)) throw new HttpsError("permission-denied", "Lo aprueba quien está a cargo del camión.");
    if (accion === "RECHAZAR" && !nota) throw new HttpsError("invalid-argument", "Escribe por qué.");
    const nuevo = accion === "APROBAR" ? "APROBADO" : "RECHAZADO";
    // Si quien lo gastó lo corrigió mientras tanto, se revisa de nuevo.
    const r = await ref.transaction((v) => (v === null ? v : v.estado !== "POR_APROBAR" || v.en !== Number(d.en) ? undefined : { ...v, estado: nuevo, respondioUid: uid, respondioNombre: nombre, respondio: ahora, nota: nota || null }));
    if (!r.committed) throw new HttpsError("failed-precondition", "Cambió mientras lo revisabas. Míralo de nuevo.");
    const user = (await dbUsers.ref(`usuarios/${g.uid}`).get()).val() || {}, lista = resumenEntrega({ materiales: Object.values(g.materiales || {}) });
    await Promise.all([
      bitacora(`${nuevo === "APROBADO" ? "Aprobó" : "Rechazó"} el material que gastó ${g.nombre} en ${g.referencia}: ${lista}${nota && `. ${nota}`}`),
      avisarPlanilla([{ uid: g.uid, user }], clave, "GASTO", nuevo === "APROBADO" ? "Aprobaron el material que gastaste" : "Rechazaron el material que gastaste", nuevo === "APROBADO" ? `${lista}. Ya se puede descargar.` : `${nota}. Corrige el camión o el material en ${g.referencia}.`).catch((x) => console.error("gasto aviso", x)),
    ]);
    return { ok: true };
  }

  const id = claveSegura(d.id), ref = dbPlanilla.ref(`descargos/${cuadrilla}/${id || "0"}`);
  if (id.length < 8) throw new HttpsError("invalid-argument", "Falta el número de la solicitud.");
  if (accion === "SOLICITAR") {
    if ((await ref.get()).exists()) return { ok: true };
    const firmas = (await dbPlanilla.ref(`gastos/${cuadrilla}`).get()).val() || {}, gastos = {};
    for (const g of Array.isArray(d.gastos) ? d.gastos.slice(0, MAX_GASTOS) : []) {
      const clave = claveSegura(g?.trabajo), materiales = (Array.isArray(g?.materiales) ? g.materiales.slice(0, 60) : []).map((m) => ({ codigo: claveSegura(m?.codigo), descripcion: String(m?.descripcion || "").slice(0, 120), cantidad: Math.round(Number(m?.cantidad) * 100) / 100 }));
      if (!clave || !materiales.length || materiales.some((m) => !m.codigo || !(m.cantidad > 0))) throw new HttpsError("invalid-argument", "Revisa las cantidades.");
      if (firmas[clave] && !["APROBADO", "RETIRADO"].includes(firmas[clave].estado)) throw new HttpsError("failed-precondition", `Falta aprobar el material de ${firmas[clave].referencia}.`);
      gastos[clave] = { tipo: String(g.tipo || "").slice(0, 20), referencia: String(g.referencia || "").slice(0, 80), lugar: String(g.lugar || "").slice(0, 120), cuando: Number(g.cuando) || ahora, orden: String(g.orden || "").replace(/\D/g, "").slice(0, 14), materiales };
    }
    if (!Object.keys(gastos).length) throw new HttpsError("invalid-argument", "Elige al menos un trabajo.");
    const hecha = await conCerrojo(`descargo_${cuadrilla}`, async () => {
      if ((await ref.get()).exists()) return false;
      await revisarGastos(cuadrilla, String(d.placa || cuadrilla), gastos, firmas);
      await ref.set({ id, placa: String(d.placa || cuadrilla).slice(0, 20), estado: "SOLICITADO", gastos, uid, nombre, creada: ahora, updatedAt: ahora });
      return true;
    });
    if (!hecha) return { ok: true };
    await bitacora(`Solicitó el descargo del material de ${Object.keys(gastos).length} trabajos`);
    return { ok: true };
  }

  const s = (await ref.get()).val();
  if (!s) throw new HttpsError("not-found", "Esa solicitud ya no existe.");
  if (accion !== "DESCARGAR" && accion !== "ANULAR") throw new HttpsError("invalid-argument", "Acción desconocida.");
  if (!jefatura && (accion === "DESCARGAR" || s.uid !== uid)) throw new HttpsError("permission-denied", accion === "DESCARGAR" ? "Lo marca la jefatura, con el número que da SAP." : "La anula quien la hizo o la jefatura.");
  const dato = (v) => String(v || "").trim().slice(0, 30), nuevo = accion === "DESCARGAR" ? "DESCARGADO" : "ANULADO";
  if (accion === "DESCARGAR" && !dato(d.reserva) && !dato(d.migo)) throw new HttpsError("invalid-argument", "Escribe el número de reserva o de MIGO.");
  if (accion === "ANULAR" && !nota) throw new HttpsError("invalid-argument", "Escribe por qué.");
  const r = await ref.transaction((v) => (v === null ? v : v.estado !== "SOLICITADO" ? undefined : { ...v, estado: nuevo, reserva: dato(d.reserva) || null, migo: dato(d.migo) || null, nota: nota || null, respondioUid: uid, respondioNombre: nombre, updatedAt: ahora }));
  if (!r.committed) throw new HttpsError("failed-precondition", s.estado === "DESCARGADO" ? "Ya estaba descargada." : "Ya estaba anulada.");
  await bitacora(accion === "DESCARGAR" ? `Descargó en SAP. ${[dato(d.reserva) && `Reserva ${dato(d.reserva)}`, dato(d.migo) && `MIGO ${dato(d.migo)}`].filter(Boolean).join(", ")}` : `Anuló una solicitud de descargo. ${nota}`);
  if (s.uid !== uid) {
    const user = (await dbUsers.ref(`usuarios/${s.uid}`).get()).val() || {};
    await avisarPlanilla([{ uid: s.uid, user }], id, "DESCARGO", accion === "DESCARGAR" ? "Tu descargo ya está en SAP" : "Anularon tu solicitud de descargo", accion === "DESCARGAR" ? `Camión ${s.placa}. ${[dato(d.reserva) && `Reserva ${dato(d.reserva)}`, dato(d.migo) && `MIGO ${dato(d.migo)}`].filter(Boolean).join(", ")}` : `${nota}. El material vuelve a la lista por descargar.`).catch((x) => console.error("descargo aviso", x));
  }
  return { ok: true };
});

exports.notifyPlanillaRevisada = onValueWritten(
  { region: "us-central1", ref: "/planillas/{sub}/{dia}/{uid}/revision", instance: "tecniapp-ice-planilla" },
  async (event) => {
    const r = event.data.after.val();
    if (!r) return null;
    try {
      const { uid, dia } = event.params;
      const user = (await dbUsers.ref(`usuarios/${uid}`).get()).val();
      const fecha = dia.split("-").reverse().join("/");
      const quien = claveSegura(r.porUid) && (await dbUsers.ref(`usuarios/${claveSegura(r.porUid)}`).get()).val();
      if (quien) await anotar({ uid: r.porUid, yo: quien, lugar: user || quien, tipo: "PLANILLA", sobre: nombreCompleto(user), texto: `${r.estado === "APROBADA" ? "Aprobó" : "Devolvió"} la planilla del ${fecha}${r.comentario ? `. ${r.comentario}` : ""}` });
      await avisarPlanilla(
        [{ uid, user: user || {} }], `rev_${dia}`, r.estado === "APROBADA" ? "PLANILLA_APROBADA" : "PLANILLA_DEVUELTA",
        r.estado === "APROBADA" ? `Planilla del ${fecha} aprobada` : `Planilla del ${fecha} devuelta`,
        String(r.comentario || (r.estado === "APROBADA" ? `Revisada por ${r.por || "la jefatura"}.` : "Ábrela para corregirla.")),
        dia
      );
    } catch (e) {
      console.error("notifyPlanillaRevisada error", e);
    }
    return null;
  }
);

async function enviarBienvenida(email, nombre) {
  try {
    const enlace = new URL(await getAuth().generatePasswordResetLink(email));
    enlace.searchParams.set("lang", "es");
    await enviarCorreo({ to: email, ...correo.correoBienvenida(String(nombre || "").trim().split(/\s+/)[0].slice(0, 40), email, enlace.toString()) });
    return true;
  } catch (e) {
    console.error("enviarBienvenida", e?.code || e);
    return false;
  }
}

/** Guarda la ficha, mueve los índices de cédula y teléfono y lo deja en la bitácora. */
async function guardarFicha(yoUid, yo, uid, antes, datos, tipo) {
  const mio = uid === yoUid, queda = { ...(antes || {}), ...datos };
  if (!mio && ((antes && !equipo.administra(yo, antes)) || !equipo.administra(yo, queda))) throw new HttpsError("permission-denied", "No puedes hacer ese cambio: revisa el rol y el lugar de la persona.");
  if (mio && (equipo.rolDe(queda.rol) !== equipo.rolDe(antes?.rol) || !equipo.alcanza(yo, queda))) throw new HttpsError("permission-denied", "No puedes cambiar tu propio rol ni salir de tu lugar.");
  const cambios = {};
  for (const [k, v] of Object.entries(datos)) cambios[`usuarios/${uid}/${k}`] = v || null;
  if (datos.primer_apellido !== undefined || datos.segundo_apellido !== undefined) {
    cambios[`usuarios/${uid}/apellidos`] = [queda.primer_apellido, queda.segundo_apellido].filter(Boolean).join(" ") || null;
  }
  // La cédula y el teléfono viejos quedarían ocupados.
  for (const [campo, indice] of [["cedula", "idcards"], ["telefono", "phones"]]) {
    if (datos[campo] === undefined) continue;
    const viejo = String(antes?.[campo] || "").replace(/\D/g, ""), nuevo = datos[campo].replace(/\D/g, "");
    if (nuevo && nuevo !== viejo) {
      const dueno = (await dbUsers.ref(`${indice}/${nuevo}`).get()).val()?.uid;
      if (dueno && dueno !== uid && campo === "cedula") throw new HttpsError("already-exists", "Ya hay una persona con esa cédula.");
    }
    if (viejo && viejo !== nuevo) cambios[`${indice}/${viejo}`] = null;
    if (nuevo) cambios[`${indice}/${nuevo}`] = { uid };
  }
  await dbUsers.ref().update(cambios);
  const dif = equipo.diferencias(antes, datos);
  if (dif.length || !antes) await anotar({ uid: yoUid, yo, lugar: queda, tipo, sobre: nombreCompleto(queda), texto: antes ? `Cambió ${dif.map((x) => x.campo.toLowerCase()).join(", ")}` : "Se agregó al sistema", cambios: antes ? dif : [] });
  return { cambios: dif.length };
}

// Crear cuentas, corregir fichas, suspender accesos y resolver cambios de lugar. Necesita permisos de servidor.
const administrar = async (request) => {
  const yoUid = request.auth?.uid;
  if (!yoUid) throw new HttpsError("unauthenticated", "Vuelve a iniciar sesión.");
  const yo = (await dbUsers.ref(`usuarios/${yoUid}`).get()).val();
  const { accion, uid, email, nombre } = request.data || {};
  if (accion === "solicitar" && yo?.nombre && yo.activo !== false) {
    const { datos: todo, error } = equipo.revisarFicha(request.data.datos);
    if (error) throw new HttpsError("invalid-argument", error);
    const datos = Object.fromEntries(equipo.DE_LUGAR.filter((k) => todo[k] !== undefined).map((k) => [k, todo[k]])), queda = { ...yo, ...datos };
    if (!queda.region || !queda.subregion || !queda.agencia) throw new HttpsError("invalid-argument", "Faltan la región, la subregión o la agencia.");
    const igual = equipo.DE_LUGAR.every((k) => String(yo[k] ?? "") === String(queda[k] ?? ""));
    if (igual && !yo.porConfirmar) return { uid: yoUid, estado: "IGUAL" };
    // La jefatura se mueve sola dentro de lo que tiene a cargo.
    if (equipo.esJefatura(yo) && !yo.porConfirmar && equipo.alcanza(yo, queda)) { await guardarFicha(yoUid, yo, yoUid, yo, datos, "EMPLEADO"); return { uid: yoUid, estado: "APROBADA" }; }
    await guardarSolicitud(yoUid, yo.porConfirmar ? queda : yo, queda, String(request.data.motivo || "").trim().slice(0, 200), Boolean(yo.porConfirmar));
    return { uid: yoUid, estado: "PENDIENTE" };
  }
  if (!rolPlanilla(yo) || yo.activo === false || yo.porConfirmar) throw new HttpsError("permission-denied", "Solo la jefatura puede administrar empleados.");

  if (accion === "resolver") {
    const mia = (await dbPlanilla.ref(`misSolicitudes/${claveSegura(uid) || "0"}`).get()).val(), s = mia?.estado === "PENDIENTE" && (await dbPlanilla.ref(`solicitudes/${mia.ruta}`).get()).val();
    if (!s) throw new HttpsError("not-found", "Esa solicitud ya se resolvió.");
    if (uid === yoUid) throw new HttpsError("permission-denied", "Tu propio cambio lo aprueba otra persona.");
    const otro = (await dbUsers.ref(`usuarios/${uid}`).get()).val(), aprobar = request.data.aprobar === true, nota = String(request.data.nota || "").trim().slice(0, 200);
    if (!otro) throw new HttpsError("not-found", "Esa persona no tiene perfil.");
    if (!aprobar && !nota) throw new HttpsError("invalid-argument", "Escribe por qué no se aprueba.");
    if (!equipo.administra(yo, s.cuentaNueva ? { ...otro, ...s.datos } : otro)) throw new HttpsError("permission-denied", "Esa persona no está a tu cargo.");
    if (aprobar) {
      await guardarFicha(yoUid, yo, uid, s.cuentaNueva ? { ...otro, ...s.datos } : otro, s.datos, "LUGAR");
      if (otro.porConfirmar) { await quitarAsignacion(String(otro.cedula || "").replace(/\D/g, "")); await dbUsers.ref(`usuarios/${uid}/porConfirmar`).set(null); }
    }
    await dbPlanilla.ref().update({ [`solicitudes/${mia.ruta}`]: null, [`misSolicitudes/${uid}`]: { estado: aprobar ? "APROBADA" : "RECHAZADA", queda: s.queda, nota: nota || null, por: nombreCompleto(yo), en: Date.now() } });
    if (!aprobar) await anotar({ uid: yoUid, yo, lugar: otro, tipo: "LUGAR", sobre: nombreCompleto(otro), texto: `No aprobó el cambio de lugar. ${nota}` });
    await avisarPlanilla([{ uid, user: otro }], `sol_${uid}`, "RESPUESTA", aprobar ? "Aprobaron tu cambio" : "No aprobaron tu cambio", aprobar ? [s.queda.agencia, s.queda.placa && `vehículo ${s.queda.placa}`].filter(Boolean).join(", ") : nota).catch((e) => console.error("solicitud aviso", e?.message));
    return { uid };
  }

  // Camión y agencia de alguien que todavía no tiene cuenta.
  if (accion === "asignar" || accion === "desasignar") {
    const { datos, error } = equipo.revisarFicha(request.data.datos), cedula = String(request.data.datos?.cedula || "").replace(/\D/g, "");
    if (error || cedula.length < 9) throw new HttpsError("invalid-argument", error || "Falta la cédula.");
    const antes = (await dbUsers.ref(`asignaciones/${cedula}`).get()).val(), queda = accion === "asignar" ? { ...datos, rol: "tecnico" } : { ...antes, rol: "tecnico" };
    if ((antes && !equipo.administra(yo, antes)) || !equipo.administra(yo, queda)) throw new HttpsError("permission-denied", "Ese lugar no está a tu cargo.");
    if (accion === "asignar" && (await dbUsers.ref(`idcards/${cedula}`).get()).exists()) throw new HttpsError("already-exists", "Esa persona ya tiene cuenta: cambia su ficha.");
    if (accion === "asignar" && (!datos.nombre || !datos.agencia)) throw new HttpsError("invalid-argument", "Faltan el nombre o la agencia.");
    const x = accion === "asignar" ? sinNulos({ nombre: datos.nombre, placa: datos.placaVehiculo || null, agencia: datos.agencia, agencia_id: datos.agencia_id || null, region: datos.region, region_nombre: datos.region_nombre || null, subregion: datos.subregion, subregion_nombre: datos.subregion_nombre || null }) : null;
    await dbUsers.ref(`asignaciones/${cedula}`).set(x);
    const a = antes && integranteDe({ ...antes, placaVehiculo: antes.placa }), b = x && integranteDe({ ...x, placaVehiculo: x.placa });
    await dbAverias.ref("cuadrillas").update({ ...(a && { [`${a.agencia}/C${cedula}`]: null }), ...(b && { [`${b.agencia}/C${cedula}`]: b.datos }) });
    await dbPlanilla.ref().update({ ...(antes && { [equipo.rutaDeFicha(`C${cedula}`, antes)]: null }), ...(x && { [equipo.rutaDeFicha(`C${cedula}`, x)]: fichaDeAsignado(cedula, x) }) });
    await anotar({ uid: yoUid, yo, lugar: queda, tipo: "EMPLEADO", sobre: queda.nombre, texto: x ? `Quedó asignado antes de tener cuenta${x.placa ? `, en el vehículo ${x.placa}` : ""}` : "Se quitó su asignación" });
    return { uid: cedula };
  }

  // Recién desplegado, las listas aún no existen: las arma la primera jefatura que entra.
  if (accion === "preparar") {
    if (!(await dbPlanilla.ref(`alcances/${yoUid}`).get()).exists()) await armarPersonal();
    return { ok: true };
  }

  if (accion === "configurar") return configurar(yoUid, yo, request.data);

  if (accion === "editar") {
    const antes = (await dbUsers.ref(`usuarios/${claveSegura(uid) || "0"}`).get()).val();
    if (!antes) throw new HttpsError("not-found", "Esa persona no tiene perfil.");
    const { datos, error } = equipo.revisarFicha(request.data.datos);
    if (error) throw new HttpsError("invalid-argument", error);
    return { uid, ...(await guardarFicha(yoUid, yo, uid, antes, datos, "EMPLEADO")) };
  }

  if (accion === "crear") {
    const direccion = String(email || "").trim().toLowerCase();
    if (!correo.correoValido(direccion)) throw new HttpsError("invalid-argument", "El correo no es válido.");
    // Se revisa antes de crear la cuenta, para no dejarla sin perfil.
    const { datos, error } = equipo.revisarFicha(request.data.datos);
    if (error || !datos.nombre) throw new HttpsError("invalid-argument", error || "Faltan los datos de la persona.");
    if (!equipo.administra(yo, { ...datos, rol: datos.rol || "tecnico" })) throw new HttpsError("permission-denied", "No puedes agregar a alguien con ese rol o en ese lugar.");
    const cedula = String(datos.cedula || "").replace(/\D/g, "");
    if (cedula && (await dbUsers.ref(`idcards/${cedula}`).get()).exists()) throw new HttpsError("already-exists", "Ya hay una persona con esa cédula.");
    let creada = null;
    try {
      // Contraseña al azar que nadie conoce: la persona define la suya con el correo de acceso.
      const user = await getAuth().createUser({
        email: direccion, password: crypto.randomBytes(24).toString("base64"), displayName: String(nombre || "").slice(0, 120),
      });
      creada = user.uid;
      // La cuenta ya existe aunque el correo falle: se puede reenviar.
      await dbUsers.ref(`usuarios/${user.uid}`).update({ uid: user.uid, email: direccion, email_lower: direccion, creadaPor: yoUid, createdAt: Date.now() });
      await dbUsers.ref(`emails/${emailKey(direccion)}`).set({ uid: user.uid });
      await guardarFicha(yoUid, yo, user.uid, null, { rol: "tecnico", ...datos }, "EMPLEADO_NUEVO");
      creada = null;
      return { uid: user.uid, correo: await enviarBienvenida(direccion, nombre) };
    } catch (e) {
      if (e?.code === "auth/email-already-exists") throw new HttpsError("already-exists", "Ya hay una cuenta con ese correo.");
      console.error("administrarEmpleado crear", e?.code || e);
      // Sin ficha no sirve y dejaría ocupado el correo: se quita para poder repetirlo.
      if (creada) {
        await dbUsers.ref().update({ [`usuarios/${creada}`]: null, [`emails/${emailKey(direccion)}`]: null }).catch(() => {});
        await getAuth().deleteUser(creada).catch((x) => console.error("cuenta sin ficha", x?.code));
      }
      if (e instanceof HttpsError) throw e;
      throw new HttpsError("internal", "No se pudo crear la cuenta.");
    }
  }

  if (accion === "invitar" || accion === "suspender" || accion === "reactivar") {
    if (!uid || uid === yoUid) throw new HttpsError("invalid-argument", "No puedes hacer esto con tu propia cuenta.");
    const otro = (await dbUsers.ref(`usuarios/${uid}`).get()).val();
    if (!otro) throw new HttpsError("not-found", "Esa persona no tiene perfil.");
    if (!equipo.administra(yo, otro)) throw new HttpsError("permission-denied", "Esa persona no está a tu cargo.");
    if (accion === "invitar") {
      const cuenta = await getAuth().getUser(uid);
      if (!(await enviarBienvenida(cuenta.email, otro.nombre))) throw new HttpsError("unavailable", "No se pudo enviar el correo. Inténtalo de nuevo.");
      return { uid, correo: true };
    }
    const activo = accion === "reactivar";
    await getAuth().updateUser(uid, { disabled: !activo });
    // Cierra las sesiones abiertas en otros equipos.
    if (!activo) await getAuth().revokeRefreshTokens(uid);
    await dbUsers.ref(`usuarios/${uid}/activo`).set(activo);
    // Las reglas de Planillas miran esta copia del rol, no el perfil.
    await anotar({ uid: yoUid, yo, lugar: otro, tipo: activo ? "ACCESO_REACTIVADO" : "ACCESO_SUSPENDIDO", sobre: nombreCompleto(otro), texto: activo ? "Volvió a tener acceso" : "Quedó sin acceso" });
    await ponerRol(uid, activo ? rolPlanilla(otro) : null, activo ? equipo.alcanceDe(otro) : null)
      .catch((e) => console.error("No se pudo actualizar el rol en Planillas", e?.message));
    return { uid };
  }
  throw new HttpsError("invalid-argument", "Acción desconocida.");
};
/** Centro operativo: agencias, subregiones, quién supervisa cada lugar y cuentas de SAP. Solo administración, y todo queda en la bitácora. */
async function configurar(uid, yo, d) {
  if (equipo.rolDe(yo.rol) !== "administrador") throw new HttpsError("permission-denied", "Esto lo configura administración.");
  const dato = (v, n = 80) => String(v ?? "").replace(/[\x00-\x1f]+/g, " ").trim().slice(0, n), malo = (t) => { throw new HttpsError("invalid-argument", t); };
  const hecho = (lugar, sobre, texto, cambios) => anotar({ uid, yo, lugar: { region: yo.region, subregion: yo.subregion, ...lugar }, tipo: "CONFIGURACION", sobre, texto, cambios });
  const REGION = /^[A-Z][A-Z_]{2,40}$/;

  if (d.que === "jefatura") {
    const nivel = ["agencias", "subregiones", "regiones"].includes(d.nivel) ? d.nivel : malo("Elige el lugar."), lugar = claveSegura(d.lugar) || malo("Elige el lugar.");
    const cedula = dato(d.cedula).replace(/\D/g, ""), nombre = dato(d.nombre, 120), ref = dbGenerales.ref(`jefaturas/${nivel}/${lugar}`), antes = (await ref.get()).val();
    if (nombre && cedula.length < 9) malo("Elige a la persona de la lista.");
    await ref.set(nombre ? { cedula, nombre, cargo: nivel === "regiones" ? "coordinador" : "supervisor" } : null);
    await hecho({}, `Jefatura de ${dato(d.titulo) || lugar}`, nombre ? `Quedó a cargo ${nombre}` : "Quedó sin nadie a cargo", [{ campo: nivel === "regiones" ? "Coordinación" : "Supervisión", antes: antes?.nombre || "", ahora: nombre }]);
    return { ok: true };
  }
  if (d.que === "agencia" || d.que === "subregion") {
    const nodo = d.que === "agencia" ? "agencias" : "subregiones", nombre = dato(d.nombre) || malo("Falta el nombre."), region_id = dato(d.region, 40).toUpperCase(), todos = (await dbGenerales.ref(nodo).get()).val() || {};
    if (!REGION.test(region_id)) malo("Elige la región.");
    const clave = d.clave !== undefined && d.clave !== "" ? claveSegura(d.clave) : String(Math.max(-1, ...Object.keys(todos).map(Number).filter(Number.isInteger)) + 1), antes = todos[clave] || null;
    if (d.clave && !antes) throw new HttpsError("not-found", "Ese lugar ya no existe.");
    if (Object.entries(todos).some(([k, x]) => k !== clave && x && normTag(x.nombre) === normTag(nombre) && normTag(x.region_id) === region_id)) throw new HttpsError("already-exists", "Ya hay un lugar con ese nombre en la región.");
    // El nombre de una agencia une el personal, los camiones y las luminarias: cambiarlo los dejaría sueltos.
    if (antes && normTag(antes.nombre) !== normTag(nombre)) malo("El nombre no se puede cambiar: el personal y los vehículos están guardados con él. Agrega un lugar nuevo.");
    const x = d.que === "agencia" ? sinNulos({ ...antes, nombre, region_id, subregion: dato(d.subregion, 60) || null }) : { ...antes, nombre, region_id, id: antes?.id || `S.${normTag(nombre).replace(/^SUBREGION_/, "").replace(/_/g, ".")}` };
    await dbGenerales.ref(`${nodo}/${clave}`).set(x);
    await publicarLugares();
    await hecho({ region: region_id, subregion: x.subregion || x.id || "" }, nombre, antes ? "Cambió los datos del lugar" : `Agregó ${d.que === "agencia" ? "una agencia" : "una subregión"}`);
    return { ok: true, clave };
  }
  if (d.que === "sap") {
    const sub = equipo.claveDeSubregion({ subregion: d.subregion }), ref = dbGenerales.ref(`cuentasSap/${sub}`), antes = (await ref.get()).val() || {};
    const x = Object.fromEntries(["centro", "almacen", "centroGestor"].map((k) => [k, dato(d[k], 20).toUpperCase()]));
    if (Object.values(x).some((v) => v && !/^[A-Z0-9-]+$/.test(v))) malo("Los códigos de SAP llevan solo letras y números.");
    await ref.set(Object.values(x).some(Boolean) ? x : null);
    await hecho({ subregion: d.subregion }, `Cuentas de SAP de ${dato(d.subregion)}`, "Cambió las cuentas de SAP", [["centro", "Centro"], ["almacen", "Almacén"], ["centroGestor", "Centro gestor"]].filter(([k]) => (antes[k] || "") !== x[k]).map(([k, campo]) => ({ campo, antes: antes[k] || "", ahora: x[k] })));
    return { ok: true };
  }
  return malo("Acción desconocida.");
}

const DE_ADMINISTRAR = { region: "us-central1", secrets: [MAIL_USER, MAIL_PASS] };
exports.administrarPersonal = onCall(DE_ADMINISTRAR, administrar);
// El nombre anterior: lo usa la 1.4.9.
exports.administrarEmpleado = onCall(DE_ADMINISTRAR, administrar);

/** Las reglas de una base no pueden leer otra: el rol se copia a la de planillas y a la de averías. */
const rolPlanilla = (user) => (equipo.esJefatura(user) ? "jefatura" : null);
const ponerRol = (uid, rol, alcance = null) => Promise.all([
  conLimite(dbAverias.ref(`roles/${uid}`).set(rol)),
  conLimite(dbPlanilla.ref().update({ [`roles/${uid}`]: rol, [`alcances/${uid}`]: rol ? alcance : null })),
]);

/**
 * Personal por región y subregión: cada jefatura lee solo su parte. Se sigue llamando así porque ya está
 * desplegada con ese nombre.
 */
exports.copiarRolAPlanillas = onValueWritten(
  { region: "us-central1", ref: "/usuarios/{uid}/rol", instance: "tecniapp-ice-user" },
  async (event) => {
    try {
      const u = (await dbUsers.ref(`usuarios/${event.params.uid}`).get()).val();
      const activo = u && u.activo !== false;
      await ponerRol(event.params.uid, activo ? rolPlanilla(u) : null, equipo.alcanceDe(u));
    } catch (e) {
      console.error("copiarRolAPlanillas error", e);
    }
    return null;
  }
);

/**
 * Bitácora: quién hizo qué, cuándo y sobre qué. Solo la escribe el servidor y nadie la puede cambiar.
 * `lugar` es un perfil o un vehículo con región y subregión.
 */
exports.anotarZona = onValueWritten(
  { region: "us-central1", ref: "/zonas/{agencia}", instance: "tecniapp-ice-averias", maxInstances: 2 },
  async (event) => {
    const antes = event.data.before.val(), ahora = event.data.after.val(), uid = String((ahora || antes)?.actualizadaPor || "");
    const yo = uid ? (await dbUsers.ref(`usuarios/${uid}`).get()).val() : null;
    if (!yo) return null;
    const turno = (t) => ({ A: "siempre", D: "de día", N: "de noche" })[t] || "", hora = (m) => (m === undefined ? "" : `${String(Math.floor(m / 60)).padStart(2, "0")}:${String(m % 60).padStart(2, "0")}`);
    const a = antes?.pueblos || {}, b = ahora?.pueblos || {}, cambios = [...new Set([...Object.keys(a), ...Object.keys(b)])].sort().filter((k) => a[k] !== b[k]).map((k) => ({ campo: `Pueblo ${k}`, antes: turno(a[k]), ahora: turno(b[k]) }));
    for (const [k, campo] of [["diaDesde", "El día empieza"], ["nocheDesde", "La noche empieza"]]) if (antes && ahora && antes[k] !== ahora[k]) cambios.push({ campo, antes: hora(antes[k]), ahora: hora(ahora[k]) });
    const p = antes?.emergencia, e = ahora?.emergencia, nombre = (ahora || antes).nombre;
    if (JSON.stringify(p || null) !== JSON.stringify(e || null)) {
      const cubre = (x) => [...Object.keys(x?.agencias || {}), ...Object.keys(x?.pueblos || {}).map((k) => `pueblo ${k}`)].join(", ").slice(0, 200);
      const hasta = e && new Date(Number(e.hasta) - 6 * 3600000).toISOString().slice(0, 16).split("T"), cuando = hasta && `${hasta[0].split("-").reverse().join("/")} ${hasta[1]}`;
      await anotar({ uid, yo, lugar: yo, tipo: "EMERGENCIA", sobre: `Permiso de emergencia de ${nombre}`, texto: e ? `Abierto hasta el ${cuando}. ${e.motivo || ""}` : "Terminado", cambios: e ? [{ campo: "Atiende también", antes: "", ahora: cubre(e) }] : undefined });
    }
    zonasEnMemoria = null;
    if (cambios.length || e) {
      // Los casos que ahora ve otra agencia se anotan para que sus teléfonos los bajen.
      const tag = normTag(yo.region || yo.regionId), region = REGION_DE_PERFIL[tag] || tag, desde = Date.now() - DIAS_INDICE * DIA_MS;
      const casos = Object.entries((await dbAverias.ref("averias").orderByChild("regLU").startAt(claveRegion(region, desde)).endAt(`${region}#~`).get()).val() || {});
      await anotarEnIndice(casos.filter(([, a]) => agenciasDelCaso(a, { [event.params.agencia]: ahora || {} }, Date.now()).includes(event.params.agencia)).map(([id, a]) => [id, { ...a, vehiculoAsignado: "" }]), { [event.params.agencia]: ahora || {} }, Date.now());
    }
    if (cambios.length) await anotar({ uid, yo, lugar: yo, tipo: "ZONA", sobre: `Zona de ${(ahora || antes).nombre}`, texto: cambios.length === 1 ? "Un cambio en los pueblos que atiende" : `${cambios.length} cambios en los pueblos que atiende`, cambios });
    return null;
  }
);

const nombreCompleto = (u) => `${u?.nombre || ""} ${u?.apellidos || ""}`.trim() || "Sin nombre";
async function anotar({ uid, yo, lugar, tipo, sobre, texto, cambios }) {
  const ahora = Date.now(), dia = new Date(ahora - 6 * 3600000).toISOString().slice(0, 10), id = `${ahora}_${crypto.randomBytes(3).toString("hex")}`;
  await conLimite(dbPlanilla.ref(`bitacora/${equipo.claveDeRegion(lugar)}/${equipo.claveDeSubregion(lugar)}/${dia}/${id}`).set({
    ts: ahora, tipo, uid, quien: nombreCompleto(yo), sobre: String(sobre || "").slice(0, 120), texto: String(texto || "").slice(0, 300), ...(cambios?.length && { cambios: cambios.slice(0, 20) }),
  })).catch((e) => console.error("bitácora", tipo, e?.message));
}

// ─── REGISTRO DE CAMBIOS DE LOS CATÁLOGOS ──────────
// Cada catálogo lleva en su nodo de metadatos:
//   lastUpdated           hora del último cambio
//   cambios/{día}/{clave} hora del último cambio de esa clave ese día (UTC, AAAAMMDD)
//   desde                 desde cuándo existe el registro
// Con eso el teléfono baja solo las filas que cambiaron. Sin él, un medidor editado obligaba a
// cada teléfono a bajar los 86.000 (18 MB). Se separa por día para leer solo los días que faltan
// sin necesitar un índice. Lo lee `DescargaIncremental` en la app.

const META_REGION = "us-central1";
const conRegistro = new Set();

async function registrarCambio(meta, clave) {
  try {
    if (!conRegistro.has(meta.toString())) {
      await meta.child("desde").transaction((v) => v || Date.now());
      conRegistro.add(meta.toString());
    }
    const dia = new Date().toISOString().slice(0, 10).replace(/-/g, "");
    await meta.update({ lastUpdated: ServerValue.TIMESTAMP, [`cambios/${dia}/${clave}`]: ServerValue.TIMESTAMP });
  } catch (e) {
    console.error("registrarCambio error", e);
  }
  return null;
}

// Personal y materiales guardan las filas en la raíz, junto a `_meta`: hay que ignorar los eventos
// del propio `_meta` para no entrar en un bucle.
exports.bumpMetaTecnicos = onValueWritten(
  { region: META_REGION, ref: "/{cedula}", instance: "tecniapp-ice-personal" },
  async (event) => event.params.cedula === "_meta" ? null : registrarCambio(dbPersonal.ref("/_meta"), event.params.cedula)
);

exports.bumpMetaMateriales = onValueWritten(
  { region: META_REGION, ref: "/{codigo}", instance: "tecniapp-ice-materiales" },
  async (event) => event.params.codigo === "_meta" ? null : registrarCambio(dbMateriales.ref("/_meta"), event.params.codigo)
);

exports.bumpMetaMedidores = onValueWritten(
  { region: META_REGION, ref: "/Medidores/{sub}/{medidorId}", instance: "tecniapp-ice-default-rtdb" },
  async (event) => {
    const sub = normalizarClave(event.params.sub);
    return sub ? registrarCambio(dbMedidores.ref(`/Medidores_meta/${sub}`), event.params.medidorId) : null;
  }
);

exports.bumpMetaLocalizaciones = onValueWritten(
  { region: META_REGION, ref: "/Localizaciones/{id}", instance: "tecniapp-ice" },
  async (event) => registrarCambio(dbLocalizaciones.ref("/Localizaciones_meta"), event.params.id)
);
