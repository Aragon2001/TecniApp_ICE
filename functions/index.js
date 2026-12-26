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

const dbPersonal = getDatabase(personalApp);
const dbMateriales = getDatabase(materialesApp);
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
function agenciasQueAtienden(agenciaTag, pueblo, zonas, ahora) {
  const atienden = pueblo ? Object.keys(zonas || {}).filter((tag) => {
    const t = zonas[tag]?.pueblos?.[pueblo];
    return t === "A" || t === turnoDe(zonas[tag], ahora);
  }) : [];
  if (!atienden.length) return [agenciaTag];
  // La del ICE, si aún no configuró su zona, sigue viendo lo suyo.
  return zonas[agenciaTag]?.pueblos ? atienden : [...new Set([agenciaTag, ...atienden])];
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
  const tokens = u ? extractUserTokens(u) : [];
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
  if (!placa || !agencia || u.activo === false) return null;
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

exports.indexarPersona = onValueWritten(
  { region: "us-central1", ref: "/usuarios/{uid}", instance: "tecniapp-ice-user" },
  async (event) => {
    const equipo = cambiosDeCuadrilla(event.params.uid, event.data.before.val(), event.data.after.val());
    if (Object.keys(equipo).length) await dbAverias.ref("cuadrillas").update(equipo);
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
    const caso = dbAverias.ref(`averias/${event.params.caseId}`);
    const [region, puesta] = await Promise.all(["region", "regLU"].map((c) => caso.child(c).get().then((s) => s.val())));
    const clave = claveRegion(region, ms);
    // Si ya hay una más nueva, este evento llegó tarde. Sin región, el caso se borró entre tanto.
    if (region && !(puesta && String(puesta).startsWith(`${normTag(region)}#`) && puesta >= clave)) await caso.child("regLU").set(clave);
    return null;
  }
);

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
  return { uid, yo };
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
/** Servicios de quien tenga todas esas palabras en el nombre. Sin teléfonos; cada consulta queda anotada. */
exports.buscarCliente = onCall({ region: "us-central1", maxInstances: 3, memory: "512MiB" }, async (request) => {
  const { uid } = await personaActiva(request);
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
  const clientes = await Promise.all(hallados.map(async (nise) => {
    const [c, s] = await Promise.all([servidor(`clientes/${nise}/n`).get(), servidor(`servicios/${nise}`).get()]).then((l) => l.map((x) => x.val()));
    return { nise, cliente: String(c || ""), medidor: String(s?.m || ""), localizacion: String(s?.l || "") };
  }));
  return { clientes, n };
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

const DIAS_RESUMEN = 8;
const lista = (snap) => Object.entries(snap.val() || {}).map(([caseId, a]) => ({ ...a, caseId }));

exports.mantenimientoDiario = onSchedule(
  { schedule: "every day 02:00", timeZone: "America/Costa_Rica", maxInstances: 1, retryCount: 0, timeoutSeconds: 300, memory: "512MiB" },
  async () => {
    const ahora = Date.now(), medianoche = Math.floor((ahora - 6 * 3600000) / DIA_MS) * DIA_MS + 6 * 3600000;
    // Cada parte por separado: que falle una no detiene las demás.
    const parte = async (nombre, tarea) => { try { await tarea(); } catch (e) { console.error(`mantenimiento ${nombre}`, e?.message); } };

    await parte("personas", async () => {
      const users = await todas(), indice = { regiones: {}, placas: {} }, roles = {}, cuadrillas = {};
      for (const [uid, u] of Object.entries(users)) {
        for (const [ruta, p] of Object.entries(cambiosDeIndice(uid, null, perfilDeAviso(u)))) {
          if (!p) continue;
          const [clase, grupo] = ruta.split("/");
          (indice[clase][grupo] ??= {})[uid] = p;
        }
        const en = integranteDe(u);
        if (en) (cuadrillas[en.agencia] ??= {})[uid] = en.datos;
        const rol = u?.activo === false ? null : rolPlanilla(u);
        if (rol) roles[uid] = rol;
      }
      await servidor("").update({ ...indice, indiceEn: ahora });
      await dbAverias.ref("roles").set(roles);
      await dbAverias.ref("cuadrillas").set(cuadrillas);
      await conLimite(dbPlanilla.ref("roles").set(roles));
    });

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
    });

    await parte("calles", async () => {
      const marca = (await dbLocalizaciones.ref("Localizaciones_meta/lastUpdated").get()).val() || 1;
      if ((await servidor("callesDe").get()).val() === marca) return;
      const [calles, pueblos] = await Promise.all(["Localizaciones", "pueblos"].map((r) => dbLocalizaciones.ref(r).get().then((s) => s.val() || {})));
      const indice = indiceDeCalles(calles, pueblos);
      if (Object.keys(indice).length) await servidor("").update({ calles: indice, callesDe: marca });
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
const DEL_ICE = ["regLU", "estadoIce", "salidaIceMillis", "cierreIceMillis", "estado", "estadoClor", "observacionesClor", "causaClor", "lastUpdated"];
const conDato = (v) => { const t = normTag(v); return Boolean(t) && t !== "NO_REGISTRA" && t !== "PENDIENTE_DE_VERIFICAR"; };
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

      let averias = envelopePayload((await axios.get(ICE_URL, { timeout: 20000 })).data);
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
        return;
      }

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
      const destino = (id) => enlazadas[id]?.caso || id;
      const [resueltasEnApp, redDe] = await Promise.all([
        resueltasPorTecnico(dbA, averias, last, now, destino),
        serviciosDe(averias.filter((a) => faltaRed(last[String(a.noCaso || "").trim()]?.redEn, now))),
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

        const red = redDe.get(caseId);
        if (red || hasMeaningfulChanges(existing, payload)) {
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
          pueblo: red ? puebloDe(red.l) : existing.pueblo ?? null,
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

        toNotify.push({ caseId, agenciaTag, regionTag, pueblo, data });
      }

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

// Es pública (aún no hay cuenta): los límites por dirección evitan que se use para enviar en masa.
exports.sendVerificationCode = onCall({ region: "us-central1", secrets: [MAIL_USER, MAIL_PASS] }, async (request) => {
  const email = String(extractEmail(request.data)).trim().toLowerCase();
  if (!correo.correoValido(email)) throw new HttpsError("invalid-argument", "El correo no es válido.");
  const ref = dbUsers.ref("verificationCodes").child(emailKey(email));
  const ahora = Date.now();
  const previo = (await ref.get()).val();
  const vigente = previo?.code && previo.expiresAt > ahora + 60 * 1000;
  // Volver un paso atrás y continuar no debe dar error: el código recién enviado sigue sirviendo.
  if (vigente && ahora - previo.createdAt < 30 * 1000) return { success: true, yaEnviado: true };
  const mismaHora = previo?.desde && ahora - previo.desde < 3600 * 1000;
  const envios = mismaHora ? previo.envios || 0 : 0;
  if (envios >= CODIGOS_POR_HORA) throw new HttpsError("resource-exhausted", "Pediste muchos códigos. Inténtalo de nuevo en una hora.");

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
  if (!bien) throw new HttpsError("permission-denied", "El código no coincide o ya venció. Revisa el último correo o pide otro.");
  if (comprobar) return { ok: true };
  try {
    const user = await getAuth().createUser({ email: direccion, password: clave, emailVerified: true });
    await ref.remove().catch(() => {});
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
  const { reportName, subtitle, fileBase64, fileName } = request.data || {};
  const archivo = Buffer.from(String(fileBase64 || ""), "base64");
  if (!archivo.length) throw new HttpsError("invalid-argument", "Falta el archivo.");
  const filename = String(fileName || "").replace(/[\\/:*?"<>|\r\n]+/g, " ").trim().slice(0, 120);
  if (!/\.(pdf|xlsx|csv)$/i.test(filename)) throw new HttpsError("invalid-argument", "Ese tipo de archivo no se puede enviar.");
  const nombre = String(reportName || filename).replace(/[\r\n]+/g, " ").slice(0, 120);
  try {
    await enviarCorreo({ to, ...correo.correoReporte(nombre, String(subtitle || "").slice(0, 300)), attachments: [{ filename, content: archivo }] });
  } catch (e) {
    console.error("sendReport", e?.code || e);
    throw new HttpsError("unavailable", "No se pudo enviar el correo. Inténtalo de nuevo.");
  }
  return { success: true };
});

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
    const [caso, usuarios] = await Promise.all([dbAverias.ref("averias").child(caseId).get(), dbUsers.ref("usuarios").get()]);
    const a = caso.val() || {};
    const agencia = a.nombreAgencia || a.agencia || "";
    const to = correo.destinatariosDeJefatura(usuarios.val(), agencia, cambio.tecnicoUid || "", normalizarClave);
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
      const atienden = agenciasQueAtienden(agenciaTag, puebloDe(a.localizacion || a.red?.l), await leerZonas(), Date.now());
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
      const numeros = dbAverias.ref("averias_numeros");
      if (antes && (await numeros.child(antes).get()).val()?.caso === caseId) await numeros.child(antes).remove();
      if (!numero) return null;
      const otro = (await numeros.child(numero).get()).val();
      if (otro?.caso && otro.caso !== caseId) return null; // ya lo tiene otra avería registrada a mano
      await numeros.child(numero).set({ caso: caseId, ts: Date.now() });

      // El ICE ya lo había publicado: se pasa lo suyo y, si nadie lo tomó, deja de estar pendiente.
      const delIce = (await dbAverias.ref(`averias/${numero}`).get()).val();
      if (!delIce) return null;
      const cambios = {}, now = Date.now();
      for (const campo of ["estadoClor", "observacionesClor", "causaClor"]) if (conDato(delIce[campo])) cambios[`${caseId}/${campo}`] = delIce[campo];
      if (Object.keys(cambios).length) cambios[`${caseId}/lastUpdated`] = now;
      if (normalizeEstado(delIce.estado || delIce.estadoClor) === "PENDIENTE") Object.assign(cambios, { [`${numero}/estado`]: "Anulada", [`${numero}/lastUpdated`]: now });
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

exports.notifyPlanillaRevisada = onValueWritten(
  { region: "us-central1", ref: "/planillas/{sub}/{dia}/{uid}/revision", instance: "tecniapp-ice-planilla" },
  async (event) => {
    const r = event.data.after.val();
    if (!r) return null;
    try {
      const { uid, dia } = event.params;
      const user = (await dbUsers.ref(`usuarios/${uid}`).get()).val();
      const fecha = dia.split("-").reverse().join("/");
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

// Crear cuentas y suspender accesos desde el panel web. Necesita permisos de servidor.
exports.administrarEmpleado = onCall({ region: "us-central1", secrets: [MAIL_USER, MAIL_PASS] }, async (request) => {
  const yoUid = request.auth?.uid;
  if (!yoUid) throw new HttpsError("unauthenticated", "Vuelve a iniciar sesión.");
  const yo = (await dbUsers.ref(`usuarios/${yoUid}`).get()).val();
  if (!rolPlanilla(yo) || yo.activo === false) throw new HttpsError("permission-denied", "Solo la jefatura puede administrar empleados.");
  const soyAdmin = String(yo.rol).toLowerCase().includes("admin");
  const { accion, uid, email, nombre } = request.data || {};

  if (accion === "crear") {
    const direccion = String(email || "").trim().toLowerCase();
    if (!correo.correoValido(direccion)) throw new HttpsError("invalid-argument", "El correo no es válido.");
    try {
      // Contraseña al azar que nadie conoce: la persona define la suya con el correo de acceso.
      const user = await getAuth().createUser({
        email: direccion, password: crypto.randomBytes(24).toString("base64"), displayName: String(nombre || "").slice(0, 120),
      });
      // La cuenta ya existe aunque el correo falle: se puede reenviar.
      return { uid: user.uid, correo: await enviarBienvenida(direccion, nombre) };
    } catch (e) {
      if (e?.code === "auth/email-already-exists") throw new HttpsError("already-exists", "Ya hay una cuenta con ese correo.");
      console.error("administrarEmpleado crear", e?.code || e);
      throw new HttpsError("internal", "No se pudo crear la cuenta.");
    }
  }

  if (accion === "invitar" || accion === "suspender" || accion === "reactivar") {
    if (!uid || uid === yoUid) throw new HttpsError("invalid-argument", "No puedes hacer esto con tu propia cuenta.");
    const otro = (await dbUsers.ref(`usuarios/${uid}`).get()).val();
    if (!otro) throw new HttpsError("not-found", "Esa persona no tiene perfil.");
    const suSub = normalizarClave(otro.subregion_nombre || otro.subregion);
    if (!soyAdmin && (rolPlanilla(otro) || suSub !== normalizarClave(yo.subregion_nombre || yo.subregion))) {
      throw new HttpsError("permission-denied", "Solo administración puede hacer este cambio.");
    }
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
    await ponerRol(uid, activo ? rolPlanilla(otro) : null)
      .catch((e) => console.error("No se pudo actualizar el rol en Planillas", e?.message));
    return { uid };
  }
  throw new HttpsError("invalid-argument", "Acción desconocida.");
});

/** Las reglas de una base no pueden leer otra: el rol se copia a la de planillas. */
function rolPlanilla(user) {
  const rol = String(user?.rol || "").toLowerCase();
  return rol.includes("super") || rol.includes("admin") ? "jefatura" : null;
}

/** Planillas y averías (zonas de atención) comprueban el rol en su propia base. */
const ponerRol = (uid, rol) => Promise.all([dbPlanilla, dbAverias].map((db) => conLimite(db.ref(`roles/${uid}`).set(rol))));

exports.copiarRolAPlanillas = onValueWritten(
  { region: "us-central1", ref: "/usuarios/{uid}/rol", instance: "tecniapp-ice-user" },
  async (event) => {
    try {
      await ponerRol(event.params.uid, rolPlanilla({ rol: event.data.after.val() }));
    } catch (e) {
      console.error("copiarRolAPlanillas error", e);
    }
    return null;
  }
);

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
