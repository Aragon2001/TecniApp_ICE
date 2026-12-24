/* eslint-disable */

const { onSchedule } = require("firebase-functions/v2/scheduler");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { onValueCreated, onValueWritten } = require("firebase-functions/v2/database");
const { defineSecret } = require("firebase-functions/params");
const { setGlobalOptions } = require("firebase-functions/v2");

require("firebase-admin/database");

const admin = require("firebase-admin");
const axios = require("axios");
const nodemailer = require("nodemailer");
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

admin.initializeApp();

const averiasApp = admin.initializeApp(
  { databaseURL: DB_AVERIAS_URL },
  "averias"
);

const usersApp = admin.initializeApp(
  { databaseURL: DB_USERS_URL },
  "users"
);

const dbAverias = admin.database(averiasApp);
const dbUsers = admin.database(usersApp);

// ─── META DE CATÁLOGOS (compuerta de descarga incremental) ──
// Los catálogos de técnicos/materiales/medidores no tienen campo de fecha por registro, así que
// la app no puede hacer delta-sync como en Averías. En su lugar, estas funciones mantienen un
// único timestamp pequeño `_meta/lastUpdated` (o `/Medidores_meta/{sub}/lastUpdated`) que avanza
// en cada alta/baja/edición del catálogo. La app lee ese timestamp (unos bytes) y solo re-descarga
// el catálogo completo si avanzó. Ver RoomRepository.debeDescargarCatalogo / FirebaseSyncManager.
const DB_PERSONAL_URL = "https://tecniapp-ice-personal.firebaseio.com";
const DB_MATERIALES_URL = "https://tecniapp-ice-materiales.firebaseio.com";
const DB_MEDIDORES_URL = "https://tecniapp-ice-default-rtdb.firebaseio.com";

const personalApp = admin.initializeApp({ databaseURL: DB_PERSONAL_URL }, "personal");
const materialesApp = admin.initializeApp({ databaseURL: DB_MATERIALES_URL }, "materiales");
const medidoresApp = admin.initializeApp({ databaseURL: DB_MEDIDORES_URL }, "medidores");

// Planillas, guardias y colaboraciones entre cuadrillas.
const DB_PLANILLA_URL = "https://tecniapp-ice-planilla.firebaseio.com";
const planillaApp = admin.initializeApp({ databaseURL: DB_PLANILLA_URL }, "planilla");
const dbPlanilla = admin.database(planillaApp);

const dbPersonal = admin.database(personalApp);
const dbMateriales = admin.database(materialesApp);
const dbMedidores = admin.database(medidoresApp);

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

// ─── TRANSPORTER ────────────────────────────────────────────────────────────
// aumentado maxConnections a 3 para envíos concurrentes, añadidos
// socketTimeout y connectionTimeout para no bloquear en cold starts.
// cachedAuthKey invalida el cache si cambian las credenciales (rotación de
// secrets).  Siempre revisar que el transporter esté vivo antes de reutilizar.

let cachedTransporter = null;
let cachedAuthKey = null;

function getTransporter(user, pass) {
  const key = `${user}:${pass}`;
  if (cachedTransporter && cachedAuthKey === key) return cachedTransporter;
  // Crear transporter nuevo (también descarta el anterior si el key cambió)
  cachedAuthKey = key;
  cachedTransporter = nodemailer.createTransport({
    service: "gmail",
    auth: { user, pass },
    pool: true,
    maxConnections: 3,   // antes era 1; permite envíos paralelos
    maxMessages: 100,
    socketTimeout: 10000,      // nuevo — cierra si el socket se congela
    connectionTimeout: 8000,   // nuevo — falla rápido en cold start
  });
  return cachedTransporter;
}

// sendMailWithRetry — reintenta hasta `retries` veces.
// En cada fallo descarta el transporter cacheado (puede estar con conexión
// muerta) para que el próximo intento abra una conexión fresca.
async function sendMailWithRetry({ to, subject, html, user, pass, attachments }, retries = 2) {
  let lastError;
  for (let attempt = 0; attempt <= retries; attempt++) {
    try {
      const transporter = getTransporter(user, pass);
      const t = Date.now();
      const info = await transporter.sendMail({
        from: `"TecniApp ICE" <${user}>`,
        to,
        subject,
        html,
        attachments,
      });
      console.log(`sendMail ok attempt=${attempt} ms=${Date.now() - t} id=${info?.messageId}`);
      return info;
    } catch (e) {
      lastError = e;
      console.warn(`sendMail attempt=${attempt} failed: ${e?.message}`);
      // Descartar transporter para forzar reconexión en el siguiente intento
      cachedTransporter = null;
      cachedAuthKey = null;
    }
  }
  throw lastError;
}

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

function toStringArray(v) {
  if (!v) return [];
  if (Array.isArray(v)) return v;
  return [String(v)];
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
        a.latitud, a.longitud, a.fechaInicio, a.observaciones, a.causa,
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

function userWantsThisAveria(user, averiaAgencyTag, averiaRegionTag) {
  const agencyList = toStringArray(user?.notificationAgencies)
    .map(normTag)
    .filter(Boolean);

  if (agencyList.length > 0) {
    return agencyList.includes(averiaAgencyTag);
  }

  const userRegionTag = normTag(user?.region || user?.regionId || "");
  if (userRegionTag) {
    return userRegionTag === averiaRegionTag;
  }

  const fallbackAgency = normTag(user?.agenciaId || user?.agencia || "");
  if (fallbackAgency) {
    return fallbackAgency === averiaAgencyTag;
  }

  return true;
}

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
   HTML TEMPLATES
   ========================================================= */

function verificationEmailHtml(code) {
  return `
<!DOCTYPE html>
<html lang="es">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>Código de verificación – TecniApp ICE</title>
  <style>
    @import url('https://fonts.googleapis.com/css2?family=DM+Sans:wght@400;500;600&family=DM+Mono:wght@500&display=swap');
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body { background-color: #0a0f1e; font-family: 'DM Sans', -apple-system, BlinkMacSystemFont, sans-serif; }
    .email-wrapper { background: #0a0f1e; padding: 48px 16px; }
    .email-card { max-width: 560px; margin: 0 auto; background: #0d1425; border-radius: 20px; border: 1px solid rgba(255,255,255,0.06); overflow: hidden; }
    .hero { background: linear-gradient(135deg, #003e8a 0%, #0052b3 60%, #0070e0 100%); padding: 40px 40px 36px; position: relative; overflow: hidden; }
    .hero::before { content: ''; position: absolute; top: -60px; right: -60px; width: 200px; height: 200px; border-radius: 50%; background: rgba(255,255,255,0.04); }
    .hero::after { content: ''; position: absolute; bottom: -40px; left: -40px; width: 140px; height: 140px; border-radius: 50%; background: rgba(255,255,255,0.03); }
    .hero-inner { position: relative; z-index: 1; }
    .brand-row { display: flex; align-items: center; gap: 14px; margin-bottom: 28px; }
    .brand-logo { width: 44px; height: 44px; background: rgba(255,255,255,0.15); border-radius: 12px; display: flex; align-items: center; justify-content: center; border: 1px solid rgba(255,255,255,0.2); }
    .brand-logo img { width: 28px; height: 28px; display: block; }
    .brand-name { font-size: 16px; font-weight: 600; color: #ffffff; letter-spacing: -0.02em; }
    .brand-sub { font-size: 12px; color: rgba(255,255,255,0.55); margin-top: 1px; font-weight: 400; }
    .hero-title { font-size: 26px; font-weight: 600; color: #ffffff; letter-spacing: -0.03em; line-height: 1.25; }
    .hero-title span { color: rgba(255,255,255,0.6); font-weight: 400; }
    .body-section { padding: 36px 40px; }
    .intro-text { font-size: 15px; color: rgba(255,255,255,0.55); line-height: 1.65; margin-bottom: 32px; }
    .intro-text strong { color: rgba(255,255,255,0.85); font-weight: 500; }
    .code-block { background: #111827; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 28px 24px; margin-bottom: 24px; text-align: center; }
    .code-label { font-size: 11px; font-weight: 600; letter-spacing: 0.1em; text-transform: uppercase; color: rgba(255,255,255,0.3); margin-bottom: 16px; }
    .code-digits { font-family: 'DM Mono', 'Courier New', monospace; font-size: 44px; font-weight: 500; letter-spacing: 0.22em; color: #4d9fff; display: block; line-height: 1; margin-bottom: 18px; }
    .code-timer { display: inline-flex; align-items: center; gap: 6px; background: rgba(255,171,0,0.1); border: 1px solid rgba(255,171,0,0.2); border-radius: 20px; padding: 5px 14px; font-size: 12px; color: #ffc340; font-weight: 500; }
    .code-timer svg { width: 13px; height: 13px; flex-shrink: 0; }
    .info-row { display: flex; gap: 10px; margin-bottom: 30px; }
    .info-pill { flex: 1; background: #111827; border: 1px solid rgba(255,255,255,0.06); border-radius: 10px; padding: 14px 16px; display: flex; align-items: flex-start; gap: 10px; }
    .pill-icon { width: 30px; height: 30px; border-radius: 8px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
    .pill-icon svg { width: 16px; height: 16px; }
    .pill-icon.blue { background: rgba(77,159,255,0.1); }
    .pill-icon.blue svg { color: #4d9fff; }
    .pill-icon.red { background: rgba(255,80,80,0.1); }
    .pill-icon.red svg { color: #ff5050; }
    .pill-title { font-size: 12px; color: rgba(255,255,255,0.8); font-weight: 500; line-height: 1.3; }
    .pill-desc { font-size: 11px; color: rgba(255,255,255,0.35); margin-top: 2px; line-height: 1.4; }
    .divider { height: 1px; background: rgba(255,255,255,0.05); margin: 0 40px; }
    .footer { padding: 24px 40px 28px; display: flex; align-items: center; justify-content: space-between; gap: 16px; }
    .footer-brand { font-size: 12px; color: rgba(255,255,255,0.2); font-weight: 500; }
    .footer-meta { font-size: 11px; color: rgba(255,255,255,0.15); text-align: right; line-height: 1.5; }
    @media (max-width: 520px) {
      .hero, .body-section { padding: 28px 24px; }
      .footer { padding: 20px 24px 24px; flex-direction: column; text-align: center; }
      .footer-meta { text-align: center; }
      .divider { margin: 0 24px; }
      .info-row { flex-direction: column; }
      .hero-title { font-size: 22px; }
      .code-digits { font-size: 36px; }
    }
  </style>
</head>
<body>
  <div class="email-wrapper">
    <div class="email-card">
      <div class="hero">
        <div class="hero-inner">
          <div class="brand-row">
            <div class="brand-logo"><img src="https://i.imgur.com/tGUD2Vo.png" alt="ICE"></div>
            <div>
              <div class="brand-name">TecniApp ICE</div>
              <div class="brand-sub">Portal técnico eléctrico</div>
            </div>
          </div>
          <div class="hero-title">Verificación<br><span>de identidad</span></div>
        </div>
      </div>
      <div class="body-section">
        <p class="intro-text">Ingresa este código en <strong>TecniApp ICE</strong> para confirmar tu dirección de correo y activar tu cuenta. El código es de uso único.</p>
        <div class="code-block">
          <div class="code-label">Tu código de acceso</div>
          <span class="code-digits">${code}</span>
          <div class="code-timer">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/></svg>
            Válido por 5 minutos
          </div>
        </div>
        <div class="info-row">
          <div class="info-pill">
            <div class="pill-icon blue">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/></svg>
            </div>
            <div>
              <div class="pill-title">Código de un solo uso</div>
              <div class="pill-desc">Expira automáticamente tras el primer ingreso</div>
            </div>
          </div>
          <div class="info-pill">
            <div class="pill-icon red">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"/><line x1="12" y1="9" x2="12" y2="13"/><line x1="12" y1="17" x2="12.01" y2="17"/></svg>
            </div>
            <div>
              <div class="pill-title">No compartas este código</div>
              <div class="pill-desc">ICE nunca te lo solicitará por llamada</div>
            </div>
          </div>
        </div>
        <p style="font-size: 13px; color: rgba(255,255,255,0.25); line-height: 1.6;">Si no solicitaste este código, puedes ignorar este mensaje. Tu cuenta permanece segura.</p>
      </div>
      <div class="divider"></div>
      <div class="footer">
        <div class="footer-brand">© 2025 Arasoft Solutions</div>
        <div class="footer-meta">Correo generado automáticamente<br>TecniApp ICE · Sistema de averías</div>
      </div>
    </div>
  </div>
</body>
</html>
  `.trim();
}

function reportEmailHtml({ reportName, downloadUrl, subtitle }) {
  const safeName = String(reportName || "Reporte").trim();
  const safeSubtitle = String(subtitle || "").trim();
  const hasDownloadUrl = Boolean(downloadUrl);

  return `
<!DOCTYPE html>
<html lang="es">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>${safeName} – TecniApp ICE</title>
  <style>
    @import url('https://fonts.googleapis.com/css2?family=DM+Sans:wght@400;500;600&display=swap');
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body { background-color: #0a0f1e; font-family: 'DM Sans', -apple-system, BlinkMacSystemFont, sans-serif; }
    .email-wrapper { background: #0a0f1e; padding: 48px 16px; }
    .email-card { max-width: 560px; margin: 0 auto; background: #0d1425; border-radius: 20px; border: 1px solid rgba(255,255,255,0.06); overflow: hidden; }
    .hero { background: linear-gradient(135deg, #06402b 0%, #0a5c3c 60%, #0d7a50 100%); padding: 40px 40px 36px; position: relative; overflow: hidden; }
    .hero-inner { position: relative; z-index: 1; }
    .brand-row { display: flex; align-items: center; gap: 14px; margin-bottom: 28px; }
    .brand-logo { width: 44px; height: 44px; background: rgba(255,255,255,0.12); border-radius: 12px; display: flex; align-items: center; justify-content: center; border: 1px solid rgba(255,255,255,0.18); }
    .brand-logo img { width: 28px; height: 28px; display: block; }
    .brand-name { font-size: 16px; font-weight: 600; color: #ffffff; letter-spacing: -0.02em; }
    .brand-sub { font-size: 12px; color: rgba(255,255,255,0.5); margin-top: 1px; }
    .hero-title { font-size: 24px; font-weight: 600; color: #ffffff; letter-spacing: -0.03em; line-height: 1.2; }
    .hero-subtitle { font-size: 14px; color: rgba(255,255,255,0.5); margin-top: 8px; line-height: 1.5; }
    .body-section { padding: 36px 40px; }
    .intro-text { font-size: 15px; color: rgba(255,255,255,0.5); line-height: 1.65; margin-bottom: 28px; }
    .intro-text strong { color: rgba(255,255,255,0.8); font-weight: 500; }
    .divider { height: 1px; background: rgba(255,255,255,0.05); margin: 0 40px; }
    .footer { padding: 24px 40px 28px; display: flex; align-items: center; justify-content: space-between; gap: 16px; }
    .footer-brand { font-size: 12px; color: rgba(255,255,255,0.2); font-weight: 500; }
    .footer-meta { font-size: 11px; color: rgba(255,255,255,0.15); text-align: right; line-height: 1.5; }
  </style>
</head>
<body>
  <div class="email-wrapper">
    <div class="email-card">
      <div class="hero">
        <div class="hero-inner">
          <div class="brand-row">
            <div class="brand-logo"><img src="https://i.imgur.com/tGUD2Vo.png" alt="ICE"></div>
            <div>
              <div class="brand-name">TecniApp ICE</div>
              <div class="brand-sub">Portal técnico eléctrico</div>
            </div>
          </div>
          <div class="hero-title">${safeName}</div>
          ${safeSubtitle ? `<div class="hero-subtitle">${safeSubtitle}</div>` : ""}
        </div>
      </div>
      <div class="body-section">
        <p class="intro-text">Tu reporte <strong>${safeName}</strong> ha sido generado exitosamente. ${hasDownloadUrl ? "Puedes descargarlo usando el enlace a continuación." : "Lo encontrarás adjunto en este correo."}</p>
        ${hasDownloadUrl ? `<p style="font-size:13px;color:rgba(77,159,255,0.8);word-break:break-all;">${downloadUrl}</p>` : ""}
        <p style="font-size: 13px; color: rgba(255,255,255,0.2); line-height: 1.6; margin-top:20px;">Este reporte fue generado automáticamente por TecniApp ICE.</p>
      </div>
      <div class="divider"></div>
      <div class="footer">
        <div class="footer-brand">© 2025 Arasoft Solutions</div>
        <div class="footer-meta">Correo generado automáticamente<br>TecniApp ICE · Sistema de averías</div>
      </div>
    </div>
  </div>
</body>
</html>
  `.trim();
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
  const s = String(v).trim();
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

async function sendFcmChunked(tokens, data, tokenToUid, dbU) {
  const CHUNK = 500;
  let totalOk = 0;
  let totalFail = 0;

  for (let i = 0; i < tokens.length; i += CHUNK) {
    const chunk = tokens.slice(i, i + CHUNK);

    const res = await admin.messaging().sendEachForMulticast({ tokens: chunk, data });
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
      await userRef.update({
        fcmToken: null,
        "fcm/currentToken": null,
        [`fcm/tokens/${key}`]: null,
      });
    }
  }

  return { totalOk, totalFail };
}

/* =========================================================
   CRON: AVERÍAS + FCM
   ========================================================= */

const ICE_URL = "https://agenciaelectricidad.cn.ice.go.cr/api/AveriasAranda/";

exports.syncAveriasYNotificar = onSchedule(
  {
    // la ingesta de averías es un POLL a una API REST externa del ICE
    // (Aranda, ICE_URL) que no tiene webhook — no se puede volver event-driven. El margen de
    // detección es el intervalo de este poll. Se bajó de 5 a 2 min para reducirlo a la mitad
    // menos; sigue costando ~$0 en Blaze (invocaciones baratas, sin tráfico saliente caro).
    schedule: "every 2 minutes",
    maxInstances: 1,
    retryCount: 0,
    timeZone: "America/Costa_Rica",
  },
  async () => {
    const executionStartedAt = Date.now();
    let totalCasesRead = 0;
    let totalCasesUpdated = 0;
    let totalCasesSkipped = 0;

    try {
      const dbA = dbAverias;
      const dbU = dbUsers;

      const resp = await axios.get(ICE_URL, { timeout: 20000 });
      const averias = envelopePayload(resp.data);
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
      const feedHash = hashFeed(averias);
      const previo = (await hashRef.get()).val() || {};
      if (previo.hash === feedHash && Date.now() - (previo.ts || 0) < 60 * 60 * 1000) {
        totalCasesSkipped = averias.length;
        return;
      }

      const snap = await snapRef.get();
      const last = snap.exists() ? snap.val() : {};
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

        const bloquearPromocionAClorResuelta =
          isEstadoAppResuelta(existing.estado) &&
          normalizeEstado(existing.estadoClor) !== "RESUELTA" &&
          estado === "RESUELTA";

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
          source: "clor_sync",
        };

        if (estadoClorEfectivo === "RESUELTA" && !bloquearPromocionAClorResuelta) {
          payload.estado = "Resuelta";
        }

        if (hasMeaningfulChanges(existing, payload)) {
          for (const [campo, valor] of Object.entries(payload)) {
            cambios[`averias/${caseId}/${campo}`] = valor;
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
          agenciaTag,
          regionTag,
          ts: now,
          lastNotifiedAt: existing.lastNotifiedAt ?? null,
        };

        if (!shouldNotify(prevEstado, estadoClorEfectivo, existingIsNew, existingHasBeenNotified)) {
          continue;
        }

        const data = {
          caseId: String(caseId),
          estadoClor: String(estadoClorEfectivo),
          estado: String(estadoClorEfectivo),
          agencia: String(agencia || ""),
          nombreAgencia: String(nombreAgencia || ""),
          region: String(region || ""),
          descripcion: String(a.observaciones || ""),
          localizacion: "",
          nise: String(a.nise || ""),
          causa: String(a.causa || ""),
          clientesAfectados: String(a.clientesAfectados || ""),
          lat: String(a.latitud || ""),
          lng: String(a.longitud || ""),
          agenciaTag: String(agenciaTag),
          regionTag: String(regionTag),
          fechaInicioMillis: String(toMillisCR(a.fechaInicio) ?? 0),
          lastUpdated: String(now),
        };

        toNotify.push({ caseId, agenciaTag, regionTag, data });
      }

      // Averías y snapshot en una sola escritura: si falla, no queda uno sin el otro.
      await dbA.ref().update({ ...cambios, averias_last_snapshot: next });

      if (!toNotify.length) {
        await hashRef.set({ hash: feedHash, ts: now });
        console.log("Sin averías nuevas/cambio a resuelta para notificar");
        return;
      }

      const usersSnap = await dbU.ref("usuarios").get();
      const users = usersSnap.exists() ? usersSnap.val() : {};

      // Los perfiles ya están leídos: se aprovecha para dejar al día los roles de Planillas.
      const roles = Object.fromEntries(
        Object.entries(users).map(([uid, u]) => [uid, rolPlanilla(u)]).filter(([, rol]) => rol)
      );
      await dbPlanilla.ref("roles").set(roles).catch((e) => console.error("No se pudieron copiar roles", e));

      // Si no se pueden leer las guardias, los avisos salen igual con la preferencia de cada quien.
      const [guardias, avisos] = await Promise.all(
        ["guardias", "avisos"].map((nodo) =>
          dbPlanilla.ref(nodo).get().then((s) => s.val() || {}).catch((e) => {
            console.error(`No se pudo leer ${nodo}`, e);
            return {};
          })
        )
      );

      for (const item of toNotify) {
        const recipients = [];

        for (const uid of Object.keys(users)) {
          const u = users[uid];
          if (!u) continue;
          if (!debeAvisar(uid, u, guardias, avisos, now)) continue;

          const userTokens = extractUserTokens(u);
          if (!userTokens.length) continue;

          if (userWantsThisAveria(u, item.agenciaTag, item.regionTag)) {
            userTokens.forEach((token) => recipients.push({ uid, token }));
          }
        }

        if (!recipients.length) {
          console.log(`Sin tokens para caseId=${item.caseId}`);
          // Ya se evaluó. Sin esta marca, una agencia sin usuarios hacía descargar todos los
          // perfiles cada 2 minutos mientras la avería siguiera pendiente.
          await snapRef.child(item.caseId).update({ lastNotifiedAt: now });
          continue;
        }

        const tokens = recipients.map((r) => r.token);
        const tokenToUid = new Map(recipients.map((r) => [r.token, r.uid]));

        const { totalOk, totalFail } = await sendFcmChunked(tokens, item.data, tokenToUid, dbU);
        console.log(`FCM enviado caseId=${item.caseId} ok=${totalOk} fail=${totalFail}`);

        await dbA.ref("averias").child(item.caseId).update({
          lastNotifiedAt: now,
        });

        // replicar la señal en el snapshot para que existingHasBeenNotified
        // sea correcto en el próximo ciclo (el snapshot se persiste con set() antes
        // de este punto, cuando aún no se había notificado). Escritura chica, solo
        // ocurre para casos efectivamente notificados.
        await snapRef.child(item.caseId).update({ lastNotifiedAt: now });
      }

      // Al final: si algo falló antes, el próximo ciclo vuelve a procesar.
      await hashRef.set({ hash: feedHash, ts: now });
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
      candSnap.forEach((child) => {
        scanned += 1;
        const caseId = child.key;
        if (enFeed[caseId]) return; // sigue en el feed del ICE → no tocar

        const v = child.val() || {};
        const lu = Number(v.lastUpdated) || 0;
        if (lu > cutoff) return; // solo con más de RETENTION_DAYS

        const esResuelta =
          normalizeEstado(v.estado) === "RESUELTA" ||
          normalizeEstado(v.estadoClor) === "RESUELTA" ||
          isEstadoAppResuelta(v.estado);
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
          updates[caseId] = null; // borra /averias/{caseId}
          snapUpdates[caseId] = null;
          deleted += 1;
        }
      });

      if (deleted > 0) {
        await dbA.ref("averias").update(updates);
        await dbA.ref("averias_last_snapshot").update(snapUpdates);
      }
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
   CALLABLE: ENVIAR CÓDIGO DE VERIFICACIÓN
   FIX: escritura en RTDB ANTES de enviar el correo para evitar
   race condition (usuario recibe código antes de que exista en DB).
   FIX: usa sendMailWithRetry para reintentar en caso de fallo SMTP.
   ========================================================= */

exports.sendVerificationCode = onCall(
  {
    region: "us-central1",
    secrets: [MAIL_USER, MAIL_PASS],
  },
  async (request) => {
    try {
      const data = request.data;
      const email = String(extractEmail(data)).trim();

      if (!email) throw new HttpsError("invalid-argument", "Email requerido");

      const now = Date.now();
      // Es pública (aún no hay cuenta): sin espera, cualquiera podría enviar correos en masa.
      const previo = (await dbUsers.ref("verificationCodes").child(emailKey(email)).get()).val();
      if (previo?.createdAt && now - previo.createdAt < 30 * 1000) {
        throw new HttpsError("resource-exhausted", "Espera 30 segundos antes de pedir otro código.");
      }

      const code = generateCode();
      const expiresAt = now + 5 * 60 * 1000;
      const key = emailKey(email);

      // primero escribir en RTDB, después enviar el correo.
      // Antes estaban casi en paralelo; si el correo llegaba antes de que
      // RTDB confirmara la escritura, verifyCode encontraba el nodo vacío.
      await dbUsers.ref("verificationCodes").child(key).set({
        code,
        createdAt: now,
        expiresAt,
      });

      // usar sendMailWithRetry para recuperarse de conexiones muertas
      await sendMailWithRetry({
        to: email,
        subject: "Código de verificación – TecniApp ICE",
        html: verificationEmailHtml(code),
        user: MAIL_USER.value(),
        pass: MAIL_PASS.value(),
      });

      return { success: true };
    } catch (e) {
      console.error("sendVerificationCode ERROR:", e);
      if (e instanceof HttpsError) throw e;
      throw new HttpsError("internal", e?.message || "Error interno");
    }
  }
);

/* =========================================================
   CALLABLE: ENVIAR REPORTE POR CORREO
   ========================================================= */

exports.sendReport = onCall(
  {
    region: "us-central1",
    secrets: [MAIL_USER, MAIL_PASS],
  },
  async (request) => {
    try {
      if (!request.auth) throw new HttpsError("unauthenticated", "Inicia sesión para continuar.");
      const data = request.data;
      const email = String(extractEmail(data)).trim();
      const reportName = String(data?.reportName || "Reporte").trim();
      const downloadUrl = String(data?.downloadUrl || "").trim();
      const subtitle = String(data?.subtitle || "").trim();
      const fileBase64 = String(data?.fileBase64 || "").trim();
      const fileName = String(data?.fileName || "reporte.xlsx").trim();

      if (!email || (!downloadUrl && !fileBase64)) {
        throw new HttpsError("invalid-argument", "Datos incompletos");
      }

      const html = reportEmailHtml({ reportName, downloadUrl, subtitle });
      const attachments = fileBase64
        ? [{ filename: fileName, content: Buffer.from(fileBase64, "base64") }]
        : undefined;

      await sendMailWithRetry({
        to: email,
        subject: `Reporte ${reportName} – TecniApp ICE`,
        html,
        user: MAIL_USER.value(),
        pass: MAIL_PASS.value(),
        attachments,
      });

      return { success: true };
    } catch (e) {
      console.error("sendReport ERROR:", e);
      if (e instanceof HttpsError) throw e;
      throw new HttpsError("internal", e?.message || "Error interno enviando reporte");
    }
  }
);

/* =========================================================
   CALLABLE: NOTIFICAR SUPERVISOR — CAMBIO DE MEDIDOR
   ========================================================= */

function cambioMedidorEmailHtml({ numeroCaso, agencia, tecnicoNombre, fechaCambio, medidorAnterior, lecturaAnterior, lecturaAnteriorVisible, medidorInstalado, lecturaNueva, materialUsado }) {
  const lecturaAnteriorDisplay = lecturaAnteriorVisible === false
    ? "No aplica"
    : (String(lecturaAnterior || "").trim() || "—");

  return `<!DOCTYPE html>
<html lang="es">
<head>
  <meta charset="UTF-8">
  <title>Cambio de medidor registrado</title>
</head>
<body style="margin:0;padding:0;background-color:#f4f6f8;font-family:Arial,Helvetica,sans-serif;color:#1f2933;">
  <table width="100%" cellpadding="0" cellspacing="0" style="background-color:#f4f6f8;padding:24px 0;">
    <tr><td align="center">
      <table width="640" cellpadding="0" cellspacing="0" style="background-color:#ffffff;border-radius:16px;overflow:hidden;box-shadow:0 8px 24px rgba(0,0,0,0.08);">
        <tr>
          <td style="background:linear-gradient(135deg,#004b8d,#0077c8);padding:28px 32px;color:#ffffff;">
            <h1 style="margin:0;font-size:24px;">Cambio de medidor registrado</h1>
            <p style="margin:8px 0 0;font-size:14px;">Notificación automática generada desde TecniApp ICE</p>
          </td>
        </tr>
        <tr>
          <td style="padding:28px 32px;">
            <p style="font-size:16px;line-height:1.6;margin:0 0 20px;">Se ha registrado un cambio de medidor durante la atención de una avería.</p>
            <table width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse;margin-bottom:24px;">
              <tr><td style="padding:12px;background-color:#f9fafb;border:1px solid #e5e7eb;font-weight:bold;">Número de caso</td><td style="padding:12px;border:1px solid #e5e7eb;">${numeroCaso}</td></tr>
              <tr><td style="padding:12px;background-color:#f9fafb;border:1px solid #e5e7eb;font-weight:bold;">Agencia</td><td style="padding:12px;border:1px solid #e5e7eb;">${agencia}</td></tr>
              <tr><td style="padding:12px;background-color:#f9fafb;border:1px solid #e5e7eb;font-weight:bold;">Técnico responsable</td><td style="padding:12px;border:1px solid #e5e7eb;">${tecnicoNombre}</td></tr>
              <tr><td style="padding:12px;background-color:#f9fafb;border:1px solid #e5e7eb;font-weight:bold;">Fecha y hora</td><td style="padding:12px;border:1px solid #e5e7eb;">${fechaCambio}</td></tr>
            </table>
            <h2 style="font-size:18px;margin:0 0 12px;color:#004b8d;">Detalle del cambio</h2>
            <table width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse;">
              <tr><td style="padding:14px;background-color:#fff7ed;border:1px solid #fed7aa;font-weight:bold;">Medidor anterior</td><td style="padding:14px;border:1px solid #fed7aa;">${medidorAnterior || "—"}</td></tr>
              <tr><td style="padding:14px;background-color:#fff7ed;border:1px solid #fed7aa;font-weight:bold;">Lectura anterior</td><td style="padding:14px;border:1px solid #fed7aa;">${lecturaAnteriorDisplay}</td></tr>
              <tr><td style="padding:14px;background-color:#ecfdf5;border:1px solid #a7f3d0;font-weight:bold;">Medidor nuevo instalado</td><td style="padding:14px;border:1px solid #a7f3d0;">${medidorInstalado}</td></tr>
              <tr><td style="padding:14px;background-color:#ecfdf5;border:1px solid #a7f3d0;font-weight:bold;">Lectura nueva</td><td style="padding:14px;border:1px solid #a7f3d0;">${String(lecturaNueva || "").trim() || "—"}</td></tr>
              <tr><td style="padding:14px;background-color:#eff6ff;border:1px solid #bfdbfe;font-weight:bold;">Material utilizado</td><td style="padding:14px;border:1px solid #bfdbfe;">${materialUsado || "—"}</td></tr>
            </table>
            <p style="font-size:13px;line-height:1.6;color:#6b7280;margin:24px 0 0;">Este correo fue generado automáticamente por TecniApp ICE como respaldo operativo del cambio realizado en campo.</p>
          </td>
        </tr>
        <tr>
          <td style="background-color:#f9fafb;padding:18px 32px;text-align:center;font-size:12px;color:#6b7280;">TecniApp ICE · Arasoft Solutions</td>
        </tr>
      </table>
    </td></tr>
  </table>
</body>
</html>`;
}

exports.notifyCambioMedidorSupervisor = onCall(
  {
    region: "us-central1",
    secrets: [MAIL_USER, MAIL_PASS],
  },
  async (request) => {
    try {
      if (!request.auth) throw new HttpsError("unauthenticated", "Inicia sesión para continuar.");
      const data = request.data || {};
      const caseId = String(data.caseId || "").trim();
      if (!caseId) throw new HttpsError("invalid-argument", "caseId requerido");

      const agencia = String(data.agencia || data.nombreAgencia || "").trim();
      const agenciaTag = normTag(agencia);
      const tecnicoNombre = String(data.tecnicoNombre || "Técnico").trim();
      const tecnicoUid = String(data.tecnicoUid || "").trim();

      // Verificar si la notificación ya fue enviada
      const cambioRef = dbAverias.ref("averias").child(caseId).child("cambioMedidor");
      const cambioSnap = await cambioRef.get();
      const cambioVal = cambioSnap.exists() ? cambioSnap.val() : {};

      if (cambioVal.notificacionSupervisorEnviada === true) {
        console.log(`notifyCambioMedidorSupervisor: ya enviada para caseId=${caseId}`);
        return { success: true, skipped: true };
      }

      // Buscar supervisores de la misma agencia
      const usersSnap = await dbUsers.ref("usuarios").get();
      const users = usersSnap.exists() ? usersSnap.val() : {};

      const destinatarios = [];
      for (const uid of Object.keys(users)) {
        if (uid === tecnicoUid) continue;
        const u = users[uid];
        if (!u) continue;
        const rol = String(u.rol || "").trim().toLowerCase();
        const esSupervisor = rol.includes("supervisor") || rol.includes("admin");
        if (!esSupervisor) continue;
        const email = String(u.email || u.correo || "").trim();
        if (!email) continue;
        const userAgenciaTag = normTag(u.agencia || u.agenciaId || "");
        if (agenciaTag && userAgenciaTag && userAgenciaTag !== agenciaTag) continue;
        destinatarios.push(email);
      }

      const now = new Date().toISOString();

      if (!destinatarios.length) {
        console.warn(`notifyCambioMedidorSupervisor: sin supervisores para agencia=${agencia} caseId=${caseId}`);
        await cambioRef.update({
          notificacionSupervisorEnviada: false,
          notificacionSupervisorPendiente: false,
          errorNotificacionSupervisor: `Sin supervisores activos para agencia ${agencia}`,
          fechaNotificacionSupervisor: now,
        });
        return { success: false, reason: "no_supervisors" };
      }

      const html = cambioMedidorEmailHtml({
        numeroCaso: caseId,
        agencia,
        tecnicoNombre,
        fechaCambio: String(data.fechaCambio || now).trim(),
        medidorAnterior: String(data.medidorAnterior || "").trim(),
        lecturaAnterior: data.lecturaAnterior,
        lecturaAnteriorVisible: data.lecturaAnteriorVisible,
        medidorInstalado: String(data.medidorInstalado || "").trim(),
        lecturaNueva: data.lecturaNueva,
        materialUsado: String(data.materialUsado || "").trim(),
      });

      const subject = `Cambio de medidor registrado - Caso ${caseId}`;
      const to = destinatarios.join(",");

      try {
        await sendMailWithRetry({
          to,
          subject,
          html,
          user: MAIL_USER.value(),
          pass: MAIL_PASS.value(),
        });
        await cambioRef.update({
          notificacionSupervisorEnviada: true,
          notificacionSupervisorPendiente: false,
          fechaNotificacionSupervisor: now,
        });
        console.log(`notifyCambioMedidorSupervisor: correo enviado a ${to} para caseId=${caseId}`);
        return { success: true };
      } catch (mailErr) {
        console.error(`notifyCambioMedidorSupervisor: error enviando correo caseId=${caseId}`, mailErr);
        await cambioRef.update({
          notificacionSupervisorEnviada: false,
          notificacionSupervisorPendiente: true,
          errorNotificacionSupervisor: String(mailErr?.message || "Error de correo"),
        });
        return { success: false, reason: "mail_error" };
      }
    } catch (e) {
      console.error("notifyCambioMedidorSupervisor ERROR:", e);
      if (e instanceof HttpsError) throw e;
      throw new HttpsError("internal", e?.message || "Error interno");
    }
  }
);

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
        const usersSnap = await dbUsers.ref("usuarios").get();
        const users = usersSnap.exists() ? usersSnap.val() : {};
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

// ─── PLANILLAS ──────────────────────────────────

/** Envía un aviso de planillas; la app lo muestra y sincroniza. */
async function avisarPlanilla(destinatarios, id, titulo, texto) {
  const recipients = destinatarios.flatMap(({ uid, user }) =>
    extractUserTokens(user).map((token) => ({ uid, token }))
  );
  if (!recipients.length) return;
  await sendFcmChunked(
    [...new Set(recipients.map((r) => r.token))],
    { type: "PLANILLA", id: String(id), titulo, texto },
    new Map(recipients.map((r) => [r.token, r.uid])),
    dbUsers
  );
}

// Una cuadrilla enlazó a otra (se avisa a la invitada) o la invitada respondió (se avisa a quien enlazó).
exports.notifyColaboracion = onValueWritten(
  { region: "us-central1", ref: "/colaboraciones/{placa}/{id}/estado", instance: "tecniapp-ice-planilla" },
  async (event) => {
    const estado = event.data.after.val();
    if (!estado || estado === event.data.before.val()) return null;
    try {
      const { placa, id } = event.params;
      const c = (await dbPlanilla.ref(`colaboraciones/${placa}/${id}`).get()).val();
      if (!c) return null;
      if (estado === "PENDIENTE") {
        const users = (await dbUsers.ref("usuarios").get()).val() || {};
        const cuadrilla = Object.entries(users)
          .filter(([, u]) => u && normalizarPlacaCuadrilla(u.placaVehiculo) === placa)
          .map(([uid, user]) => ({ uid, user }));
        await avisarPlanilla(
          cuadrilla, id, `La cuadrilla ${c.placaOrigen} trabajó contigo`,
          `${c.titulo || "Trabajo compartido"}. Completa las horas y los datos de tu cuadrilla.`
        );
      } else {
        const user = (await dbUsers.ref(`usuarios/${c.origenUid}`).get()).val();
        await avisarPlanilla(
          [{ uid: c.origenUid, user: user || {} }], id,
          estado === "COMPLETADA" ? `La cuadrilla ${placa} completó sus datos` : `La cuadrilla ${placa} indicó que no participó`,
          String(c.titulo || "Trabajo compartido")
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
        [{ uid, user: user || {} }], `rev_${dia}`,
        r.estado === "APROBADA" ? `Planilla del ${fecha} aprobada` : `Planilla del ${fecha} devuelta`,
        String(r.comentario || (r.estado === "APROBADA" ? `Revisada por ${r.por || "la jefatura"}.` : "Ábrela para corregirla."))
      );
    } catch (e) {
      console.error("notifyPlanillaRevisada error", e);
    }
    return null;
  }
);

/** Las reglas de una base no pueden leer otra: el rol se copia a la de planillas. */
function rolPlanilla(user) {
  const rol = String(user?.rol || "").toLowerCase();
  return rol.includes("super") || rol.includes("admin") ? "jefatura" : null;
}

exports.copiarRolAPlanillas = onValueWritten(
  { region: "us-central1", ref: "/usuarios/{uid}/rol", instance: "tecniapp-ice-user" },
  async (event) => {
    try {
      await dbPlanilla.ref(`roles/${event.params.uid}`).set(rolPlanilla({ rol: event.data.after.val() }));
    } catch (e) {
      console.error("copiarRolAPlanillas error", e);
    }
    return null;
  }
);

// ─── MANTENEDORES DE _meta/lastUpdated ──────────
// Estas funciones son baratas (una escritura pequeña por cambio de catálogo) y caben de sobra en
// la capa gratuita de Blaze. Sin ellas, la compuerta de la app cae al comportamiento antiguo
// (descarga completa en cada sync) — es decir, son requisito para que el AHORRO se active, pero su
// ausencia no rompe la app.

const META_REGION = "us-central1";

// TÉCNICOS — datos como hijos de la raíz por cédula; `_meta` también vive en la raíz, así que hay
// que ignorar los eventos del propio `_meta` para no entrar en bucle infinito.
exports.bumpMetaTecnicos = onValueWritten(
  { region: META_REGION, ref: "/{cedula}", instance: "tecniapp-ice-personal" },
  async (event) => {
    if (event.params.cedula === "_meta") return null;
    try {
      await dbPersonal.ref("/_meta/lastUpdated").set(admin.database.ServerValue.TIMESTAMP);
    } catch (e) {
      console.error("bumpMetaTecnicos error", e);
    }
    return null;
  }
);

// MATERIALES — datos como hijos de la raíz por código; misma guardia contra bucle con `_meta`.
exports.bumpMetaMateriales = onValueWritten(
  { region: META_REGION, ref: "/{codigo}", instance: "tecniapp-ice-materiales" },
  async (event) => {
    if (event.params.codigo === "_meta") return null;
    try {
      await dbMateriales.ref("/_meta/lastUpdated").set(admin.database.ServerValue.TIMESTAMP);
    } catch (e) {
      console.error("bumpMetaMateriales error", e);
    }
    return null;
  }
);

// MEDIDORES — estructura `/Medidores/{sub}/{medidorId}`. El `_meta` vive en un árbol HERMANO
// `/Medidores_meta/{claveNormalizada}` (no bajo `/Medidores`), por lo que NO puede re-disparar
// este trigger: no hace falta guardia de bucle. La clave se normaliza igual que en el cliente para
// que la app la encuentre. Se re-normaliza la subregión en cada evento (barato).
exports.bumpMetaMedidores = onValueWritten(
  { region: META_REGION, ref: "/Medidores/{sub}/{medidorId}", instance: "tecniapp-ice-default-rtdb" },
  async (event) => {
    const sub = normalizarClave(event.params.sub);
    if (!sub) return null;
    try {
      await dbMedidores.ref(`/Medidores_meta/${sub}/lastUpdated`).set(admin.database.ServerValue.TIMESTAMP);
    } catch (e) {
      console.error("bumpMetaMedidores error", e);
    }
    return null;
  }
);