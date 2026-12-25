// Ingesta de averías contra bases en memoria: ni la red ni Firebase intervienen.
const test = require("node:test");
const assert = require("node:assert/strict");
const Module = require("node:module");

process.env.GCLOUD_PROJECT = "demo";
const bases = {}, lecturas = [], avisos = [], cuentas = [];
let colgada = null; // base que no responde nunca, como una desactivada
const espera = (url) => (url === colgada ? new Promise(() => {}) : null);
const partes = (r) => String(r || "").split("/").filter(Boolean);
function nodo(url, ruta) {
  const raiz = (bases[url] ??= {});
  const ver = () => partes(ruta).reduce((o, k) => (o == null ? undefined : o[k]), raiz.v);
  const poner = (r, v) => {
    const p = [...partes(ruta), ...partes(r)]; if (!p.length) { raiz.v = v; return; }
    raiz.v ??= {}; let o = raiz.v; p.slice(0, -1).forEach((k) => { o = o[k] ??= {}; });
    if (v === null) delete o[p.at(-1)]; else o[p.at(-1)] = JSON.parse(JSON.stringify(v));
  };
  return {
    get: async () => { await espera(url); lecturas.push(ruta || "/"); const v = ver(); return { exists: () => v !== undefined, val: () => (v === undefined ? null : JSON.parse(JSON.stringify(v))), forEach() {} }; },
    set: async (v) => { await espera(url); poner("", v); }, update: async (c) => Object.entries(c).forEach(([k, v]) => poner(k, v)),
    transaction: async (f) => poner("", f(ver() ?? null)), remove: async () => poner("", null),
    child: (r) => nodo(url, `${ruta || ""}/${r}`), orderByChild() { return this; }, equalTo() { return this; }, once() { return this.get(); },
  };
}
let feed = [];
const dobles = {
  "firebase-admin/app": { initializeApp: (o) => ({ url: o?.databaseURL || "principal" }) },
  "firebase-admin/database": { getDatabase: (a) => ({ ref: (r) => nodo(a.url, r) }), ServerValue: { TIMESTAMP: 1 } },
  "firebase-admin/auth": { getAuth: () => ({ updateUser: async () => {}, revokeRefreshTokens: async () => {}, createUser: async (u) => { cuentas.push(u.email); return { uid: "nueva" }; } }) },
  "firebase-admin/messaging": { getMessaging: () => ({ sendEachForMulticast: async (m) => { avisos.push(m); return { successCount: m.tokens.length, failureCount: 0, responses: m.tokens.map(() => ({ success: true })) }; } }) },
  axios: { get: async () => ({ data: { respuesta: feed } }) },
};
const cargar = Module._load;
Module._load = function (id, ...x) { return dobles[id] || cargar.call(this, id, ...x); };
const { syncAveriasYNotificar, administrarEmpleado, registrarCuenta } = require("../index");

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

test("un caso que resolvió el técnico sigue siendo suyo cuando el ICE lo cierra", async () => {
  const b = bases["https://tecniapp-ice-averias.firebaseio.com"].v;
  await ciclo([caso(31), caso(32)]);
  Object.assign(b.averias["2026-31"], { estado: "Resuelta", causa: "Fusible" });
  await ciclo([caso(31, "Resuelta"), caso(32, "Resuelta")]);
  assert.equal(b.averias["2026-31"].estadoClor, "PENDIENTE");
  assert.equal(b.averias["2026-31"].causa, "Fusible");
  assert.equal(b.averias["2026-32"].estadoClor, "RESUELTA", "el que nadie atendió sí lo cierra el ICE");
  assert.equal(avisos.length, 1);
  await ciclo([caso(31, "Resuelta"), caso(32, "Resuelta"), caso(33)]);
  assert.ok(!lecturas.includes("averias/2026-31/estado"), "no se vuelve a leer en cada ciclo");
  assert.equal(b.averias["2026-31"].estadoClor, "PENDIENTE");
});

test("una persona suspendida no recibe avisos y pierde su permiso en Planillas", async () => {
  const usuarios = bases["https://tecniapp-ice-user.firebaseio.com"].v.usuarios;
  usuarios.jefa = { rol: "administrador", subregion: "S.GUAPILES" };
  usuarios.u1.rol = "supervisor";
  await ciclo([caso(41)]);
  assert.equal(avisos.length, 1);
  const planilla = bases["https://tecniapp-ice-planilla.firebaseio.com"];
  assert.equal(planilla.v.roles.u1, "jefatura");
  await administrarEmpleado.run({ auth: { uid: "jefa" }, data: { accion: "suspender", uid: "u1" } });
  assert.equal(planilla.v.roles.u1, undefined);
  await ciclo([caso(41), caso(42)]);
  assert.equal(avisos.length, 0);
  assert.equal(planilla.v.roles.u1, undefined, "la sincronización no se lo devuelve");
  await administrarEmpleado.run({ auth: { uid: "jefa" }, data: { accion: "reactivar", uid: "u1" } });
  assert.equal(planilla.v.roles.u1, "jefatura");
});

test("registro: comprobar el código no crea la cuenta y los intentos fallidos se agotan", async () => {
  const base = bases["https://tecniapp-ice-user.firebaseio.com"].v, email = "persona@ice.go.cr";
  const poner = () => { base.verificationCodes = { "persona@ice,go,cr": { code: "123456", expiresAt: Date.now() + 60000 } }; };
  const pedir = (data) => registrarCuenta.run({ data: { email, ...data } });
  poner();
  assert.deepEqual(await pedir({ codigo: "123456", comprobar: true }), { ok: true });
  assert.equal(cuentas.length, 0);
  await assert.rejects(pedir({ codigo: "123456" }), /8 caracteres/);
  assert.equal((await pedir({ codigo: "123456", clave: "una-clave-larga" })).uid, "nueva");
  assert.deepEqual(cuentas, [email]);
  poner();
  for (let i = 0; i < 5; i++) await assert.rejects(pedir({ codigo: "000000", comprobar: true }));
  await assert.rejects(pedir({ codigo: "123456", comprobar: true }), /no coincide/);
});
