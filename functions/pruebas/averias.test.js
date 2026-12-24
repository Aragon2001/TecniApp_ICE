// Ingesta de averías contra bases en memoria: ni la red ni Firebase intervienen.
const test = require("node:test");
const assert = require("node:assert/strict");
const Module = require("node:module");

process.env.GCLOUD_PROJECT = "demo";
const bases = {}, lecturas = [], avisos = [];
let colgada = null; // base que no responde nunca, como una desactivada
const espera = (url) => (url === colgada ? new Promise(() => {}) : null);
const partes = (r) => String(r || "").split("/").filter(Boolean);
function nodo(url, ruta) {
  const raiz = (bases[url] ??= {});
  const ver = () => partes(ruta).reduce((o, k) => (o == null ? undefined : o[k]), raiz.v);
  const poner = (r, v) => {
    const p = partes(r); if (!p.length) { raiz.v = v; return; }
    raiz.v ??= {}; let o = raiz.v; p.slice(0, -1).forEach((k) => { o = o[k] ??= {}; });
    if (v === null) delete o[p.at(-1)]; else o[p.at(-1)] = JSON.parse(JSON.stringify(v));
  };
  return {
    get: async () => { await espera(url); lecturas.push(ruta || "/"); const v = ver(); return { exists: () => v !== undefined, val: () => (v === undefined ? null : JSON.parse(JSON.stringify(v))), forEach() {} }; },
    set: async (v) => { await espera(url); poner(ruta, v); }, update: async (c) => Object.entries(c).forEach(([k, v]) => poner(`${ruta || ""}/${k}`, v)),
    child: (r) => nodo(url, `${ruta || ""}/${r}`), orderByChild() { return this; }, equalTo() { return this; }, once() { return this.get(); },
  };
}
let feed = [];
const dobles = {
  "firebase-admin/app": { initializeApp: (o) => ({ url: o?.databaseURL || "principal" }) },
  "firebase-admin/database": { getDatabase: (a) => ({ ref: (r) => nodo(a.url, r) }), ServerValue: { TIMESTAMP: 1 } },
  "firebase-admin/auth": { getAuth: () => ({}) },
  "firebase-admin/messaging": { getMessaging: () => ({ sendEachForMulticast: async (m) => { avisos.push(m); return { successCount: m.tokens.length, failureCount: 0, responses: m.tokens.map(() => ({ success: true })) }; } }) },
  axios: { get: async () => ({ data: { respuesta: feed } }) },
};
const cargar = Module._load;
Module._load = function (id, ...x) { return dobles[id] || cargar.call(this, id, ...x); };
const { syncAveriasYNotificar } = require("../index");

const caso = (n, estado = "Pendiente") => ({ noCaso: `2026-${n}`, estado, agencia: "GUAPILES", nombreAgencia: "GUAPILES", region: "HUETAR ATLANTICA", latitud: 10.2, longitud: -83.7, fechaInicio: "2026-12-24T08:00:00" });
const ciclo = async (l) => { feed = l; lecturas.length = 0; avisos.length = 0; await syncAveriasYNotificar.run({}); return lecturas.filter((r) => r === "averias_last_snapshot").length; };

test("ingesta: guarda, avisa una sola vez y no vuelve a bajar el estado anterior", async () => {
  const averias = "https://tecniapp-ice-averias.firebaseio.com", usuarios = "https://tecniapp-ice-user.firebaseio.com";
  bases[usuarios] = { v: { usuarios: { u1: { uid: "u1", rol: "tecnico", agencia: "GUAPILES", region: "HUETAR ATLANTICA", region_nombre: "HUETAR ATLANTICA", subregion: "S.GUAPILES", fcmToken: "ficha-de-prueba-1" } } } };
  assert.equal(await ciclo([caso(1)]), 1);
  assert.ok(bases[averias].v.averias["2026-1"]);
  const primeros = avisos.length;
  assert.equal(await ciclo([caso(1)]), 0, "sin cambios no se lee");
  assert.equal(avisos.length, 0);
  assert.equal(await ciclo([caso(1), caso(2)]), 0, "con cambios usa la copia en memoria");
  assert.ok(bases[averias].v.averias["2026-2"]);
  assert.equal(avisos.length, primeros, "solo avisa del caso nuevo");
  bases[averias].v.averias_last_feed.hash = "otra instancia";
  assert.equal(await ciclo([caso(1), caso(2), caso(3)]), 1, "si otra instancia escribió, se lee");
  assert.equal(primeros, 1);
});

test("con Planillas desactivada los avisos salen igual, y lo atrasado no llega de golpe", async () => {
  const averias = "https://tecniapp-ice-averias.firebaseio.com";
  colgada = "https://tecniapp-ice-planilla.firebaseio.com";
  const lista = [caso(1), caso(2), caso(3), caso(4)];
  await ciclo(lista);
  assert.equal(avisos.length, 1, "avisa del nuevo");
  assert.ok(bases[averias].v.averias_last_snapshot["2026-4"].lastNotifiedAt);
  // Falla de anoche: quedó guardada sin avisar.
  const vieja = { ...caso(5), fechaInicio: "2026-12-20T08:00:00" };
  bases[averias].v.averias_last_snapshot["2026-5"] = { estado: "PENDIENTE", estadoClor: "PENDIENTE" };
  bases[averias].v.averias_last_feed.hash = "otra";
  await ciclo([...lista, vieja]);
  assert.equal(avisos.length, 0);
  assert.ok(bases[averias].v.averias_last_snapshot["2026-5"].lastNotifiedAt);
  colgada = null;
});

test("agencias favoritas de varias palabras: la app las guarda sin espacios", async () => {
  const usuarios = "https://tecniapp-ice-user.firebaseio.com", u = bases[usuarios].v.usuarios.u1;
  const de = (n, agencia) => ({ ...caso(n), agencia, nombreAgencia: agencia });
  u.notificationAgencies = ["puertoviejo"];
  await ciclo([de(21, "PUERTO VIEJO")]);
  assert.equal(avisos.length, 1, "avisa de la agencia elegida");
  await ciclo([de(22, "GUAPILES")]);
  assert.equal(avisos.length, 0, "no avisa de las demás");
  delete u.notificationAgencies;
});
