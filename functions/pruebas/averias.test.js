// Ingesta de averías contra bases en memoria: ni la red ni Firebase intervienen.
const test = require("node:test");
const assert = require("node:assert/strict");
const Module = require("node:module");

process.env.GCLOUD_PROJECT = "demo";
process.env.PAUSA_ICE_MS = "20";
const bases = {}, lecturas = [], avisos = [], cuentas = [], sesiones = {};
let colgada = null; // base que no responde nunca, como una desactivada
const espera = (url) => (url === colgada ? new Promise(() => {}) : null);
const partes = (r) => String(r || "").split("/").filter(Boolean);
function nodo(url, ruta) {
  const raiz = (bases[url] ??= {});
  const ver = () => partes(ruta).reduce((o, k) => (o == null ? undefined : o[k]), raiz.v);
  const poner = (r, v) => {
    const p = [...partes(ruta), ...partes(r)]; if (!p.length) { raiz.v = v; return; }
    raiz.v ??= {}; let o = raiz.v; p.slice(0, -1).forEach((k) => { o = o[k] ??= {}; });
    if (v?.suma) v = (o[p.at(-1)] || 0) + v.suma;
    if (v === null) delete o[p.at(-1)]; else o[p.at(-1)] = JSON.parse(JSON.stringify(v));
  };
  return {
    get: async () => { await espera(url); lecturas.push(ruta || "/"); const v = ver(); return { exists: () => v !== undefined, val: () => (v === undefined ? null : JSON.parse(JSON.stringify(v))), forEach(f) { Object.entries(v || {}).forEach(([key, x]) => f({ key, val: () => x })); } }; },
    set: async (v) => { await espera(url); poner("", v); }, update: async (c) => Object.entries(c).forEach(([k, v]) => poner(k, v)),
    transaction: async (f) => { const v = f(ver() ?? null); if (v !== undefined) poner("", v); return { committed: v !== undefined, snapshot: { val: () => v ?? null } }; }, remove: async () => poner("", null),
    child: (r) => nodo(url, `${ruta || ""}/${r}`), orderByKey() { return this; }, startAt() { return this; }, endAt() { return this; }, orderByChild() { return this; }, equalTo() { return this; }, once() { return this.get(); },
  };
}
const archivos = {}, crudos = {}; let sinArchivo = false;
let origenes = null;
let feed = [], consultas = 0, alConsultar = () => null;
const dobles = {
  "firebase-admin/app": { initializeApp: (o) => ({ url: o?.databaseURL || "principal" }) },
  "firebase-admin/database": { getDatabase: (a) => ({ ref: (r) => nodo(a.url, r) }), ServerValue: { TIMESTAMP: 1, increment: (n) => ({ suma: n }) } },
  "firebase-admin/auth": { getAuth: () => ({ setCustomUserClaims: async (uid, c) => { sesiones[uid] = c; }, getUser: async (uid) => ({ uid, email: `${uid}@ice.go.cr`, emailVerified: uid !== "sincorreo", customClaims: sesiones[uid] ?? { region: "HUETAR_ATLANTICA" } }), deleteUser: async (uid) => { cuentas.push(`-${uid}`); }, updateUser: async () => {}, revokeRefreshTokens: async () => {}, createUser: async (u) => { cuentas.push(u.email); return { uid: "nueva" }; } }) },
  "firebase-admin/messaging": { getMessaging: () => ({ sendEachForMulticast: async (m) => { avisos.push(m); return { successCount: m.tokens.length, failureCount: 0, responses: m.tokens.map(() => ({ success: true })) }; } }) },
  "firebase-admin/storage": { getStorage: () => ({ bucket: () => ({ setCorsConfiguration: async (c) => { origenes = c; }, file: (ruta) => ({ exists: async () => [ruta in crudos], download: async () => [crudos[ruta]], save: async (d) => { if (sinArchivo) throw new Error("sin almacenamiento"); if (ruta.startsWith("servidor/")) { crudos[ruta] = d; return; } archivos[ruta] = require("node:zlib").gunzipSync(d).toString().split("\n").map(JSON.parse); } }) }) }) },
  axios: { get: async () => { consultas += 1; return { data: { respuesta: alConsultar(consultas) ?? feed } }; } },
};
const cargar = Module._load;
Module._load = function (id, ...x) { return dobles[id] || cargar.call(this, id, ...x); };
const { syncAveriasYNotificar, administrarEmpleado, administrarPersonal, registrarCuenta, notifyAveriaManual, enlazarNumeroIce, datosDeRegistro, sendVerificationCode, sendReport, notifyPlanillaRevisada, mantenimientoDiario, limpiarAveriasAntiguas, ordenarPorRegion, indexarPersona, contactoDeAveria, avisarCambioMedidor, consultarServicio, notifyAveriaAsignada, notifyColaboracion, buscarCliente, descargarMaterial, notifyGastoAjeno, entregarMaterial, anotarZona, notifyTrabajoSugerido } = require("../index");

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
  let salio = 0;
  const desde = Date.now(), alSalir = avisos.push;
  avisos.push = function (m) { salio = Date.now() - desde; return alSalir.call(this, m); };
  await ciclo(lista);
  delete avisos.push;
  assert.equal(avisos.length, 1, "avisa del nuevo");
  assert.ok(salio < 4000, `Planillas demoró el aviso ${salio} ms`);
  assert.ok(bases[averias].v.averias_last_snapshot["2026-4"].lastNotifiedAt);
  // Falla de anoche: quedó guardada sin avisar.
  // Así viene la fecha en algunos casos: el día primero.
  const vieja = { ...caso(5), fechaInicio: "20/12/2026 08:00:00" };
  bases[averias].v.averias_last_snapshot["2026-5"] = { estado: "PENDIENTE", estadoClor: "PENDIENTE" };
  bases[averias].v.averias_last_feed.hash = "otra";
  await ciclo([...lista, vieja]);
  assert.equal(avisos.length, 0);
  assert.ok(bases[averias].v.averias_last_snapshot["2026-5"].lastNotifiedAt);
  assert.equal(bases[averias].v.averias["2026-5"].fechaInicioMillis, Date.parse("2026-12-20T08:00:00-06:00"));
  colgada = null;
});

test("cuando el ICE publica se insiste en el mismo ciclo; en los demás minutos no", async () => {
  const lista = [caso(1), caso(2), caso(3), caso(4)];
  await ciclo(lista);
  consultas = 0; avisos.length = 0;
  alConsultar = (n) => (n < 3 ? lista : [...lista, caso(6)]);
  await syncAveriasYNotificar.run({ scheduleTime: "2026-12-25T18:44:00Z" });
  assert.equal(consultas, 1);
  consultas = 0;
  await syncAveriasYNotificar.run({ scheduleTime: "2026-12-25T18:45:00Z" });
  assert.equal(consultas, 3);
  assert.equal(avisos.length, 1);
  alConsultar = () => null;
});

test("una resuelta sale con la misma prioridad que una nueva", async () => {
  await ciclo([caso(1), caso(2), caso(3), caso(4, "Resuelta"), caso(6), caso(7)]);
  assert.deepEqual(avisos.map((m) => m.data.estadoClor).sort(), ["PENDIENTE", "RESUELTA"]);
  assert.ok(avisos.every((m) => m.android.priority === "high" && m.webpush.headers.Urgency === "high"));
});

test("avería registrada a mano: avisa a los demás y se une con la del ICE sin perder lo escrito", async () => {
  const averias = "https://tecniapp-ice-averias.firebaseio.com", usuarios = "https://tecniapp-ice-user.firebaseio.com";
  const autor = { ...bases[usuarios].v.usuarios.u1, uid: "u9", fcmToken: "ficha-autor" };
  bases[usuarios].v.usuarios.u9 = autor;
  const manual = { caseId: "TA-1", estado: "Pendiente", nombreAgencia: "GUAPILES", region: "HUETAR ATLANTICA", observacionesClor: "Poste caído", nise: "77", lat: 10.21, lng: -83.71, numeroIce: "2026-8", registradaPorUid: "u9", registradaPor: "Ana", creadaEn: Date.now() };
  bases[averias].v.averias["TA-1"] = manual;
  avisos.length = 0;
  await notifyAveriaManual.run({ params: { caseId: "TA-1" }, data: { val: () => "u9" } });
  assert.deepEqual(avisos.map((m) => m.tokens), [["ficha-de-prueba-1"]], "no le avisa a quien la registró");
  assert.equal(avisos[0].data.registradaPor, "Ana");
  await enlazarNumeroIce.run({ params: { caseId: "TA-1" }, data: { before: { val: () => null }, after: { val: () => "2026-8" } } });

  const lista = [caso(1), caso(2), caso(3), caso(4, "Resuelta"), caso(6), caso(7)];
  await ciclo([...lista, { ...caso(8), observaciones: "No registra" }]);
  assert.equal(avisos.length, 0, "no se avisa dos veces");
  assert.equal(bases[averias].v.averias["2026-8"], undefined, "no se duplica");
  const a = bases[averias].v.averias["TA-1"];
  assert.deepEqual([a.estadoClor, a.observacionesClor, a.nise, a.lat, a.estado], ["PENDIENTE", "Poste caído", "77", 10.21, "Pendiente"]);
  await ciclo([...lista, caso(8, "Resuelta")]);
  assert.equal(bases[averias].v.averias["TA-1"].estado, "Resuelta");
  assert.deepEqual([...new Set(avisos.map((m) => m.data.caseId))], ["TA-1"]);
  delete bases[usuarios].v.usuarios.u9;
});

test("si el ICE ya la había publicado, al poner el número deja de estar repetida", async () => {
  const v = bases["https://tecniapp-ice-averias.firebaseio.com"].v;
  v.averias["2026-9"] = { estadoClor: "PENDIENTE", causaClor: "Rama" };
  v.averias["TA-2"] = { caseId: "TA-2", estado: "En atención", numeroIce: "2026-9" };
  await enlazarNumeroIce.run({ params: { caseId: "TA-2" }, data: { before: { val: () => null }, after: { val: () => "2026-9" } } });
  assert.equal(v.averias["2026-9"].estado, "Anulada");
  assert.deepEqual([v.averias["TA-2"].estado, v.averias["TA-2"].causaClor], ["En atención", "Rama"]);
});

test("cada quien recibe lo de su agencia, aunque el perfil la escriba distinto", async () => {
  const usuarios = "https://tecniapp-ice-user.firebaseio.com", u = bases[usuarios].v.usuarios.u1;
  const de = (n, agencia) => ({ ...caso(n), agencia, nombreAgencia: agencia });
  const antes = u.agencia;
  Object.assign(u, { agencia: "Puerto Viejo de Sarapiquí", notificationAgencies: ["guapiles"] });
  await ciclo([de(21, "PUERTO VIEJO")]);
  assert.equal(avisos.length, 1, "avisa de su agencia");
  await ciclo([de(22, "GUAPILES")]);
  assert.equal(avisos.length, 0, "las favoritas de antes ya no cuentan");
  delete u.notificationAgencies; u.agencia = antes;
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
  await mantenimientoDiario.run({});
  const planilla = bases["https://tecniapp-ice-planilla.firebaseio.com"];
  assert.equal(planilla.v.roles.u1, "jefatura");
  await administrarEmpleado.run({ auth: { uid: "jefa" }, data: { accion: "suspender", uid: "u1" } });
  assert.equal(planilla.v.roles.u1, undefined);
  await indexarPersona.run({ params: { uid: "u1" }, data: { before: { val: () => ({ ...usuarios.u1, activo: true }) }, after: { val: () => usuarios.u1 } } });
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

const AV = "https://tecniapp-ice-averias.firebaseio.com", US = "https://tecniapp-ice-user.firebaseio.com";
const persona = (region, x = {}) => ({ uid: "x", rol: "tecnico", region, fcmToken: `ficha-${region}`, ...x });

test("avisos por agencia, y por región a quien no tiene, sin leer los perfiles de todo el país", async () => {
  bases[US].v.usuarios = {
    a: persona("Huetar Atlántica", { agencia: "Guápiles", placaVehiculo: "7-696", nombre: "Ana", apellidos: "Mora" }), b: persona("BRUNCA", { nombre: "Beto" }),
    c: persona("HUETAR", { agencia: "Limón", fcmToken: "ficha-otra" }), d: persona("HUETAR", { fcmToken: "ficha-corta" }),
  };
  await mantenimientoDiario.run({});
  await ciclo([caso(61)]);
  assert.deepEqual(avisos.flatMap((m) => m.tokens).sort(), ["ficha-Huetar Atlántica", "ficha-corta"]);
  assert.ok(!lecturas.includes("usuarios"), "no baja los perfiles");
  bases[AV].v.averias["2026-61"].vehiculoAsignado = "07696"; avisos.length = 0;
  await notifyAveriaAsignada.run({ params: { caseId: "2026-61" }, data: { before: { val: () => null }, after: { val: () => "07696" } } });
  assert.deepEqual(avisos.flatMap((m) => m.tokens), ["ficha-Huetar Atlántica"]);
  assert.deepEqual(bases[AV].v.cuadrillas, { GUAPILES: { a: { nombre: "Ana Mora", placa: "7696" } } }, "la jefatura ve quién va en cada vehículo");
  // Cambia de región: sale de una lista y entra en la otra.
  const antes = bases[US].v.usuarios.a, ahora = { ...antes, region: "BRUNCA", agencia: "Buenos Aires" };
  await indexarPersona.run({ params: { uid: "a" }, data: { before: { val: () => antes }, after: { val: () => ahora } } });
  assert.deepEqual([bases[AV].v.servidor.regiones.HUETAR_ATLANTICA.a, bases[AV].v.servidor.regiones.BRUNCA.a.region], [undefined, "BRUNCA"]);
  assert.deepEqual([bases[AV].v.cuadrillas.GUAPILES.a, bases[AV].v.cuadrillas.BUENOS_AIRES.a.placa], [undefined, "7696"]);
});

test("Aranda completo y datos de la red por NISE, sin tocar lo del técnico", async () => {
  bases[AV].v.servidor.servicios = { 700451: { l: "0483081017", m: "123456", s: "GUA-1" } };
  bases["https://tecniapp-ice.firebaseio.com"].v = { pueblos: { 483: { nombre: "Guácimo" } }, Localizaciones: {
    x: { Pueblo: 483, Calle: 81, "del poste ": 10, "al poste": 20, "Dirección": "Bella Vista" }, y: { Pueblo: 483, Calle: 81, "del poste ": 1, "al poste": 9, "Dirección": "Guácimo centro" } } };
  await mantenimientoDiario.run({});
  const a = { ...caso(62), nise: "0700451", estado: "En Desplazamiento", manualSalidaVehiculo: "2026-12-24 08:40", horaCierreInterrupcion: null };
  await ciclo([caso(61), a]);
  const g = bases[AV].v.averias["2026-62"];
  assert.deepEqual([g.estadoIce, g.salidaIceMillis, g.red.m, g.numeroMedidor], ["En Desplazamiento", Date.parse("2026-12-24T08:40:00-06:00"), "123456", undefined]);
  assert.ok(g.regLU.startsWith("HUETAR_ATLANTICA#1"));
  assert.equal(avisos[0].data.direccion, "Bella Vista, Guácimo", "el tramo de esa calle, con su pueblo");
  await ciclo([caso(61), { ...a, estado: "Aceptado" }]);
  assert.ok(!lecturas.includes("servidor/servicios/700451"), "la red se consulta una sola vez");
  assert.equal(bases[AV].v.averias["2026-62"].estadoIce, "Aceptado");
});

test("un cambio del técnico queda ordenado por región, y uno atrasado no lo devuelve", async () => {
  const pasar = (ms) => ordenarPorRegion.run({ params: { caseId: "2026-62" }, data: { after: { val: () => ms } } });
  await pasar(1900000000000);
  await pasar(1800000000000);
  assert.equal(bases[AV].v.averias["2026-62"].regLU, "HUETAR_ATLANTICA#1900000000000");
});

test("teléfono del cliente: solo con la avería abierta y en la región propia", async () => {
  bases[AV].v.servidor.clientes = { 700451: { n: "Ana Rojas", t: "88887777,22223333" } };
  bases[AV].v.servidor.lugares = { "0483081017": "700451" };
  bases[AV].v.servidor.medidores = { 123456: "700451" };
  const pedir = (uid) => contactoDeAveria.run({ auth: { uid }, data: { caseId: "2026-62" } });
  assert.deepEqual(await pedir("a"), { cliente: "Ana Rojas", telefonos: ["88887777", "22223333"] });
  await assert.rejects(pedir("b"), /otra región/);
  await assert.rejects(contactoDeAveria.run({ data: { caseId: "2026-62" } }), /Inicia sesión/);
  assert.equal(Object.values(bases[AV].v.servidor.consultas)[0].a.contacto[1].ref, "2026-62");
  bases[AV].v.averias["2026-62"].estado = "Resuelta";
  await assert.rejects(pedir("a"), /cerrada/);
  const enLugar = await consultarServicio.run({ auth: { uid: "a" }, data: { localizacion: "0483-081-017-00" } });
  assert.deepEqual([enLugar.n, enLugar.servicio.nise, enLugar.d], [1, "700451", "Bella Vista, Guácimo"]);
  assert.ok(!JSON.stringify(enLugar).includes("Ana"), "sin datos personales");
  const s = (await consultarServicio.run({ auth: { uid: "a" }, data: { medidor: "123456" } })).servicio;
  assert.deepEqual([s.nise, s.d], ["700451", "Bella Vista, Guácimo"]);
});

test("el medidor instalado reemplaza al retirado, y una corrección no toca la red", async () => {
  const v = bases[AV].v, s = v.servidor, cambiar = (c) => avisarCambioMedidor.run({ time: new Date().toISOString(), params: { caseId: "2026-62" }, data: { after: { val: () => JSON.stringify(c) } } }).catch(() => {});
  await cambiar({ medidorAnterior: "123456", medidorInstalado: "999001" });
  assert.deepEqual(s.medidores, { 123456: "700451" }, "sin lectura solo se corrigió el número");
  await cambiar({ medidorAnterior: "123456", medidorInstalado: "999001", lecturaNueva: "0" });
  assert.deepEqual([s.medidores, s.servicios[700451].m, s.cambiosMedidor[700451].de, v.averias["2026-62"].red.m], [{ 999001: "700451" }, "999001", "123456", "999001"]);
  s.medidores[555001] = "800000";
  await cambiar({ medidorAnterior: "999001", medidorInstalado: "555001", lecturaNueva: "0" });
  assert.equal(s.medidores[555001], "800000", "no le quita el medidor a otro servicio");
  delete s.medidores[555001];
});

test("lo que se borra queda archivado, y sin copia no se borra", async () => {
  const v = bases[AV].v;
  v.averias = { vieja: { estado: "Pendiente", lastUpdated: 1 }, hecha: { estado: "Resuelta", lastUpdated: 1 } };
  v.averias_last_snapshot = {}; v.averias_last_feed = { hash: "vacío" };
  sinArchivo = true;
  await limpiarAveriasAntiguas.run({});
  assert.ok(v.averias.vieja, "sin copia sigue ahí");
  sinArchivo = false;
  await limpiarAveriasAntiguas.run({});
  assert.deepEqual(Object.keys(v.averias), ["hecha"]);
  assert.equal(Object.entries(archivos).find(([r]) => r.includes("/borradas/"))[1][0].caseId, "vieja");
});

test("resumen del día por región: cantidades, causas y tiempos", async () => {
  const ayer = Date.now() - 36 * 3600000, base = { region: "BRUNCA", nombreAgencia: "BUENOS AIRES", fechaInicioMillis: ayer };
  bases[AV].v.averias = {
    x: { ...base, estado: "Resuelta", causaClor: "Viento", salidaIceMillis: ayer + 30 * 60000, cierreIceMillis: ayer + 90 * 60000, clientesAfectados: "40", red: { c: "707 - 2" } },
    corta: { ...base, estado: "Resuelta", cierreIceMillis: ayer + 4 * 60000, clientesAfectados: "900" },
    y: { ...base, estado: "Pendiente", causaClor: "Pendiente de verificar" }, z: { ...base, estado: "Anulada" },
  };
  await mantenimientoDiario.run({});
  const [r] = Object.values(bases[AV].v.resumenes.BRUNCA);
  assert.deepEqual([r.n, r.resueltas, r.causas.VIENTO.n, r.salida, r.servicio], [3, 2, 1, { n: 1, min: 30 }, { n: 2, min: 94 }]);
  assert.deepEqual([r.agencias.BUENOS_AIRES.n, r.agencias.BUENOS_AIRES.am, r.ab, r.circuitos["707_2"].am, r.plazos], [3, 3600, 40, 3600, { h2: 1 }], "la de 4 minutos no cuenta para el DPIR");
});

test("rendimiento: lo que hizo cada quien, cada camión y las fallas por ramas de cada línea", async () => {
  const PLA = "https://tecniapp-ice-planilla.firebaseio.com", LU = "https://tecniapp-ice-luminarias.firebaseio.com", GE = "https://tecniapp-ice-datosgenerales.firebaseio.com";
  const ayer = Date.now() - 36 * 3600000, min = (n) => ayer + n * 60000, antes = { usuarios: bases[US].v.usuarios, gen: bases[GE]?.v, averias: bases[AV].v.averias };
  const base = { region: "BRUNCA", nombreAgencia: "BUENOS AIRES", fechaInicioMillis: ayer, estado: "Resuelta", vehiculoAsignado: "103-7696", clientesAfectados: "10", red: { c: "707 - 2", s: "A15" } };
  const tecnicos = JSON.stringify([{ nombre: "Ana Mora Díaz", cedula: "1" }, { nombre: "Luis Paz", cedula: "2" }]);
  bases[AV].v.averias = {
    x: { ...base, atendidoPorNombre: "Ana Mora Diaz", atendidoPorUid: "ana", tecnicosAtendieronJson: tecnicos, causaTipo: "FLORA", atencionHoraInicioMillis: min(10), horaLlegadaMillis: min(40), restablecidoMillis: min(100), atencionHoraFinalMillis: min(120) },
    y: { ...base, causaClor: "Ramas sobre la línea", cierreIceMillis: min(60) }, z: { ...base, causaTipo: "RAYERIA", causaClor: "Árbol", cierreIceMillis: min(60) },
  };
  bases[US].v.usuarios = { ana: { uid: "ana", nombre: "Ana", rol: "tecnico", region: "BRUNCA", agencia: "Buenos Aires" } };
  bases[GE] = { v: { vehiculos: { "103-7696": { placa: "103-7696" } } } };
  const hash = [..."103-7696"].reduce((h, c) => (Math.imul(31, h) + c.charCodeAt(0)) | 0, 0);
  bases[LU] = { v: { luminarias: { buenosaires: { reparadas: { 5: { id: 5, vehiculoId: hash, ejecutorNombre: "Luis Paz", horaInicio: min(0), fechaReparacion: min(25) }, 6: { id: 6, resultado: "FUNCIONABA", ejecutorNombre: "Luis Paz", fechaReparacion: min(25) } } } } } };
  await mantenimientoDiario.run({});
  const [r] = Object.values(bases[PLA].v.rendimiento.BRUNCA), camion = Object.values(r.cuadrillas);
  assert.deepEqual(Object.keys(r.personas).sort(), ["ANA_MORA_DIAZ", "LUIS_PAZ"], "una vez cada quien");
  assert.deepEqual([r.personas.ANA_MORA_DIAZ.n, r.personas.ANA_MORA_DIAZ.am, r.personas.ANA_MORA_DIAZ.llegar, r.personas.ANA_MORA_DIAZ.reparar], [1, 1000, { n: 1, min: 30 }, { n: 1, min: 60 }]);
  assert.deepEqual([r.personas.LUIS_PAZ.lum, r.personas.LUIS_PAZ.lumMin], [1, { n: 1, min: 25 }]);
  assert.deepEqual([camion.length, camion[0].n, camion[0].lum], [1, 3, 1]);
  assert.deepEqual(r.lineas["707_2_A15"], { c: "707 - 2", s: "A15", n: 3, ab: 30, am: 2200, flora: 2, floraAm: 1600 });
  bases[US].v.usuarios = antes.usuarios; bases[GE] = { v: antes.gen }; bases[AV].v.averias = antes.averias;
});

test("zonas: Guácimo recibe de noche un pueblo que de día es de Guápiles", async () => {
  bases[US].v.usuarios = {
    g: persona("HUETAR", { agencia: "Guácimo", fcmToken: "guacimo" }), p: persona("HUETAR", { agencia: "Guápiles", fcmToken: "guapiles" }),
  };
  await mantenimientoDiario.run({});
  bases[AV].v.servidor.servicios = { 100: { l: "31000120250", d: "x" }, 200: { l: "048301202500", d: "y" } };
  const reloj = Date.now, dia = Date.parse("2026-12-24T09:00:00-06:00"), noche = Date.parse("2026-12-24T22:00:00-06:00");
  const quien = async (n, nise, hora) => {
    Date.now = () => hora;
    try { await ciclo([{ ...caso(n), nise, fechaInicio: new Date(hora - 6 * 3600000).toISOString().slice(0, 16) }]); } finally { Date.now = reloj; }
    return avisos.flatMap((m) => m.tokens).sort();
  };
  const zonas = bases[AV].v.zonas = { GUACIMO: { pueblos: { "0310": "N" } } };
  assert.deepEqual(await quien(71, "100", noche), ["guacimo", "guapiles"], "Guápiles sin zona sigue viendo lo suyo");
  zonas.GUAPILES = { pueblos: { "0310": "D", "0483": "A" } };
  assert.deepEqual(await quien(72, "100", dia), ["guapiles"]);
  assert.deepEqual(await quien(73, "100", noche), ["guacimo"]);
  assert.equal(avisos[0].data.atiende, "GUACIMO");
  assert.deepEqual(await quien(74, "200", noche), ["guapiles"]);
  zonas.GUAPILES.pueblos["0483"] = "D";
  assert.deepEqual(await quien(75, "200", noche), ["guapiles"], "sin nadie en el turno, la agencia del ICE");
});

test("lo que no se halló antes de cargar el mapa se vuelve a buscar una sola vez", async () => {
  const reloj = Date.now, a = { ...caso(81), nise: "900" };
  const en = async (hora) => { Date.now = () => Date.parse(hora); try { await ciclo([{ ...a, observaciones: hora }]); } finally { Date.now = reloj; } };
  await en("2026-12-26T05:49:00Z");
  bases[AV].v.servidor.servicios = { 900: { l: "483081700058", c: "707 - 1" } };
  await en("2026-12-26T06:30:00Z");
  assert.equal(bases[AV].v.averias["2026-81"].red.c, "707 - 1");
  const b = { ...caso(82), nise: "901" };
  Date.now = () => Date.parse("2026-12-26T06:31:00Z");
  try {
    await ciclo([a, b]); await ciclo([a, { ...b, observaciones: "otra" }]);
    assert.ok(!lecturas.some((l) => /servicios\/90[01]$/.test(l)), "sin datos nuevos no insiste cada minuto");
  } finally { Date.now = reloj; }
});

test("solicitud a otra cuadrilla: avisa a sus integrantes y le dice a quien la envió cuántos son", async () => {
  const PL = "https://tecniapp-ice-planilla.firebaseio.com";
  bases[US].v.usuarios = { yo: persona("HUETAR", { placaVehiculo: "7696" }), otro: persona("HUETAR", { placaVehiculo: "103-9559", fcmToken: "ficha-invitada" }), sin: persona("HUETAR", { placaVehiculo: "1039559", fcmToken: "" }) };
  await mantenimientoDiario.run({});
  bases[PL].v = { ...bases[PL].v, colaboraciones: { 1039559: { s: { placaOrigen: "7696", origenUid: "yo", titulo: "Avería 5", estado: "PENDIENTE" } }, 5: { s: { origenUid: "yo", placaOrigen: "7696" } } } };
  const cambia = async (placa, estado) => { avisos.length = 0; lecturas.length = 0; await notifyColaboracion.run({ params: { placa, id: "s" }, data: { before: { val: () => null }, after: { val: () => estado } } }); return avisos.flatMap((m) => m.tokens); };
  assert.deepEqual(await cambia("1039559", "PENDIENTE"), ["ficha-invitada"]);
  assert.equal(bases[PL].v.colaboraciones["1039559"].s.avisados, 1);
  assert.ok(!lecturas.includes("usuarios"), "no baja los perfiles");
  assert.deepEqual(await cambia("5", "PENDIENTE"), []);
  assert.equal(bases[PL].v.colaboraciones["5"].s.avisados, 0, "nadie lleva ese vehículo");
  assert.deepEqual(await cambia("1039559", "CANCELADA"), [], "al cancelar no se avisa");
});

test("busca servicios por el nombre del cliente, sin acentos ni orden y sin teléfonos", async () => {
  bases[US].v.usuarios.u9 = { uid: "u9", nombre: "Beto", rol: "tecnico" };
  Object.assign(bases[AV].v.servidor, {
    clientes: { 1: { n: "MORA PEÑA ANA", t: "88887777" }, 2: { n: "Rojas Mora Susana" }, 3: { n: "PÉREZ MORA ANA LUCÍA" }, 301: { n: "SOTO LEÓN EVA", t: "88880000" } },
    servicios: { 1: { l: "483081700058", m: "700" }, 3: { l: "310001202500" }, 301: { l: "483081700100", m: "900" } },
  });
  const buscar = (nombre) => buscarCliente.run({ auth: { uid: "u9" }, data: { nombre } });
  const r = await buscar("ana mora");
  assert.deepEqual(r, { n: 2, clientes: [{ nise: "1", cliente: "MORA PEÑA ANA", medidor: "700", localizacion: "483081700058" }, { nise: "3", cliente: "PÉREZ MORA ANA LUCÍA", medidor: "", localizacion: "310001202500" }] });
  lecturas.length = 0;
  assert.equal((await buscar("perez lucia")).clientes[0].nise, "3");
  assert.ok(!lecturas.includes("servidor/clientes"), "la lista completa se lee una sola vez");
  const uno = await buscarCliente.run({ auth: { uid: "u9" }, data: { nise: "301" } });
  assert.deepEqual(uno, { n: 1, clientes: [{ nise: "301", cliente: "SOTO LEÓN EVA", medidor: "900", localizacion: "483081700100" }] });
  await assert.rejects(buscar("ana"), /cuatro letras/);
  await assert.rejects(buscarCliente.run({ auth: null, data: { nombre: "ana mora" } }), /sesión/);
});

test("material a otro camión: solo cambia de inventario cuando el otro lo aprueba, y una sola vez", async () => {
  const IN = "https://tecniapp-ice-inventario.firebaseio.com", GE = "https://tecniapp-ice-datosgenerales.firebaseio.com", PLA = "https://tecniapp-ice-planilla.firebaseio.com";
  bases[GE] = { v: { vehiculos: { 9559: { placa: "9559" }, 7696: { placa: "7696" } } } };
  bases[IN] = { v: { inventario: { 9559: { F1: { codigoMaterial: "F1", descripcionMaterial: "Fusible", cantidadDisponible: 10 }, C2: { codigoMaterial: "C2", descripcionMaterial: "Cable", cantidadDisponible: 4 } }, 7696: { F1: { codigoMaterial: "F1", descripcionMaterial: "Fusible", cantidadDisponible: 1 } } } } };
  Object.assign(bases[US].v.usuarios, {
    da: { uid: "da", nombre: "Ana", rol: "tecnico", placaVehiculo: "9559", fcmToken: "ficha-de-ana-12345" }, recibe: { uid: "recibe", nombre: "Luis", rol: "tecnico", placaVehiculo: "7696", fcmToken: "ficha-de-luis-1234" }, otro: { uid: "otro", nombre: "Eva", rol: "tecnico", placaVehiculo: "1111" },
  });
  if (bases[AV].v.servidor?.placas) Object.assign(bases[AV].v.servidor.placas, { 7696: { recibe: bases[US].v.usuarios.recibe } });
  const pedir = (uid, data) => entregarMaterial.run({ auth: { uid }, data }), inv = () => bases[IN].v.inventario;
  const enviar = (id, materiales, uid = "da") => pedir(uid, { accion: "ENVIAR", id, de: "9559", a: "7696", materiales });
  const responder = (uid, accion, id) => pedir(uid, { accion, id, cuadrilla: "7696" });
  await assert.rejects(enviar("entrega-1", [{ codigo: "F1", cantidad: 1 }], "otro"), /tu camión/);
  await assert.rejects(enviar("entrega-1", [{ codigo: "F1", cantidad: 11 }]), /suficiente/);
  await assert.rejects(enviar("entrega-1", [{ codigo: "F1", cantidad: -1 }]), /cantidades/);
  avisos.length = 0;
  assert.equal((await enviar("entrega-1", [{ codigo: "F1", cantidad: 3 }, { codigo: "C2", cantidad: 4 }])).avisados, 1);
  await enviar("entrega-1", [{ codigo: "F1", cantidad: 3 }]);
  assert.equal(avisos.length, 1, "repetir el envío no avisa otra vez");
  assert.deepEqual(avisos[0].tokens, ["ficha-de-luis-1234"]);
  assert.equal(inv()["9559"].F1.cantidadDisponible, 10, "enviar no mueve nada");
  await assert.rejects(responder("da", "APROBAR", "entrega-1"), /recibe/);
  await assert.rejects(responder("otro", "RECHAZAR", "entrega-1"), /recibe/);
  await responder("recibe", "APROBAR", "entrega-1"); await responder("recibe", "APROBAR", "entrega-1");
  assert.equal(inv()["9559"].F1.cantidadDisponible, 7); assert.equal(inv()["9559"].C2, undefined);
  assert.equal(inv()["7696"].F1.cantidadDisponible, 4);
  assert.deepEqual(inv()["7696"].C2, { codigoMaterial: "C2", descripcionMaterial: "Cable", cantidadDisponible: 4, vehiculoId: 1692220 });
  assert.equal(bases[PLA].v.entregas["9559"]["entrega-1"].estado, "APROBADA");
  await assert.rejects(pedir("da", { accion: "CANCELAR", id: "entrega-1", cuadrilla: "9559" }), /aprobada/);
  // Si ya no alcanza, sigue pendiente y nada se mueve.
  await enviar("entrega-2", [{ codigo: "F1", cantidad: 7 }]);
  inv()["9559"].F1.cantidadDisponible = 2;
  await assert.rejects(responder("recibe", "APROBAR", "entrega-2"), /quedan 2/);
  assert.equal(bases[PLA].v.entregas["7696"]["entrega-2"].estado, "PENDIENTE");
  await pedir("da", { accion: "CANCELAR", id: "entrega-2", cuadrilla: "9559" });
  await assert.rejects(responder("recibe", "APROBAR", "entrega-2"), /canceló/);
  assert.equal(inv()["7696"].F1.cantidadDisponible, 4);
});

test("descargo: el otro camión aprueba, no se pide dos veces y la jefatura lo cierra con el número de SAP", async () => {
  const PLA = "https://tecniapp-ice-planilla.firebaseio.com", L = { region: "HUETAR ATLANTICA", subregion: "S.GUAPILES" };
  Object.assign(bases[US].v.usuarios, {
    gasto: { uid: "gasto", nombre: "Ana", rol: "tecnico", placaVehiculo: "9559", fcmToken: "ficha-de-ana-12345", ...L }, jefe7: { uid: "jefe7", nombre: "Luis", rol: "tecnico", placaVehiculo: "7696", fcmToken: "ficha-de-luis-1234", ...L },
    otro7: { uid: "otro7", nombre: "Beto", rol: "tecnico", placaVehiculo: "7696", ...L }, sup7: { uid: "sup7", nombre: "Leo", rol: "supervisor", ...L },
  });
  if (bases[AV].v.servidor?.placas) Object.assign(bases[AV].v.servidor.placas, { 7696: { jefe7: bases[US].v.usuarios.jefe7, otro7: bases[US].v.usuarios.otro7 } });
  bases[PLA] ??= {}; bases[PLA].v ??= {};
  const pla = bases[PLA].v, materiales = [{ codigo: "F1", descripcion: "Fusible", cantidad: 2 }];
  (pla.guardias ??= {})["7696"] = { encargado: "jefe7" };
  pla.gastos = { 7696: { AV_1: { uid: "gasto", nombre: "Ana", referencia: "453822-03", estado: "POR_APROBAR", en: 5, materiales } } };
  bases[AV].v.averias["1"] = { caseId: "1", vehiculoAsignado: "7696", materialesDetalleJson: JSON.stringify([{ codigo: "F1", cantidad: 2 }]) };
  pla.lugares = { placas: { 7696: { r: "HUETAR_ATLANTICA", s: "sguapiles" } } };
  const pedir = (uid, data) => descargarMaterial.run({ auth: { uid }, data: { cuadrilla: "7696", placa: "7696", ...data } });
  avisos.length = 0;
  await notifyGastoAjeno.run({ params: { cuadrilla: "7696", trabajo: "AV_1" }, data: { after: { val: () => 5 }, before: { val: () => null } } });
  assert.deepEqual(avisos.map((a) => a.tokens), [["ficha-de-luis-1234"]], "avisa solo al encargado");
  const gastos = [{ trabajo: "AV_1", tipo: "AVERIA", referencia: "453822-03", cuando: 1, orden: "10100447634", materiales }], solicitar = (uid, id, g = gastos) => pedir(uid, { accion: "SOLICITAR", id, gastos: g });
  await assert.rejects(solicitar("jefe7", "solicitud-1"), /Falta aprobar/);
  await assert.rejects(pedir("gasto", { accion: "APROBAR", trabajo: "AV_1", en: 5 }), /tu camión/);
  await assert.rejects(pedir("otro7", { accion: "APROBAR", trabajo: "AV_1", en: 5 }), /a cargo/);
  await assert.rejects(pedir("jefe7", { accion: "APROBAR", trabajo: "AV_1", en: 4 }), /Cambió/);
  await assert.rejects(pedir("jefe7", { accion: "RECHAZAR", trabajo: "AV_1", en: 5 }), /por qué/);
  await pedir("jefe7", { accion: "APROBAR", trabajo: "AV_1", en: 5 });
  assert.equal(pla.gastos["7696"].AV_1.estado, "APROBADO");
  await assert.rejects(solicitar("jefe7", "solicitud-1", [{ ...gastos[0], materiales: [{ codigo: "F1", cantidad: -1 }] }]), /cantidades/);
  await solicitar("jefe7", "solicitud-1"); await solicitar("jefe7", "solicitud-1");
  assert.equal(pla.descargos["7696"]["solicitud-1"].gastos.AV_1.orden, "10100447634");
  await assert.rejects(pedir("jefe7", { accion: "DESCARGAR", id: "solicitud-1", reserva: "1" }), /jefatura/);
  await assert.rejects(pedir("otro7", { accion: "ANULAR", id: "solicitud-1", nota: "x" }), /quien la hizo/);
  await assert.rejects(pedir("sup7", { accion: "DESCARGAR", id: "solicitud-1" }), /reserva/);
  await pedir("sup7", { accion: "DESCARGAR", id: "solicitud-1", reserva: "884" });
  assert.equal(pla.descargos["7696"]["solicitud-1"].estado, "DESCARGADO");
  await assert.rejects(pedir("sup7", { accion: "ANULAR", id: "solicitud-1", nota: "x" }), /descargada/);
  const textos = JSON.stringify(pla.bitacora);
  for (const t of ["Aprobó", "Solicitó", "Reserva 884"]) assert.ok(textos.includes(t), t);
});

test("empleados: cada jefatura administra solo lo suyo, con índices y bitácora", async () => {
  const PLA = "https://tecniapp-ice-planilla.firebaseio.com", L = { region: "HUETAR ATLANTICA", subregion: "S.GUAPILES" };
  Object.assign(bases[US].v.usuarios, {
    admin: { uid: "admin", nombre: "Rosa", rol: "ADMINISTRADOR", ...L }, coord: { uid: "coord", nombre: "Pía", rol: "coordinador", ...L }, sup: { uid: "sup", nombre: "Leo", rol: "supervisor", ...L },
    t1: { uid: "t1", nombre: "Ana", primer_apellido: "Mora", cedula: "101110111", telefono: "88880000", rol: "tecnico", placaVehiculo: "9559", ...L }, t2: { uid: "t2", nombre: "Beto", cedula: "202220222", rol: "tecnico", region: "HUETAR ATLANTICA", subregion: "S.SIQUIRRES" },
  });
  Object.assign(bases[US].v, { idcards: { 101110111: { uid: "t1" }, 202220222: { uid: "t2" } }, phones: { 88880000: { uid: "t1" } } });
  const editar = (quien, uid, datos) => administrarEmpleado.run({ auth: { uid: quien }, data: { accion: "editar", uid, datos } }), t1 = () => bases[US].v.usuarios.t1;
  await assert.rejects(editar("t1", "t2", { nombre: "X" }), /jefatura/);
  await assert.rejects(editar("sup", "t2", { nombre: "X" }), /revisa el rol/);
  await assert.rejects(editar("sup", "t1", { rol: "supervisor" }), /revisa el rol/);
  await assert.rejects(editar("sup", "t1", { subregion: "S.SIQUIRRES" }), /revisa el rol/);
  await assert.rejects(editar("sup", "sup", { rol: "administrador" }), /propio rol/);
  await assert.rejects(editar("sup", "t1", { cedula: "202220222" }), /esa cédula/);
  await assert.rejects(editar("sup", "t1", { planilla: "99" }), /reconoce/);
  assert.equal((await editar("sup", "t1", { telefono: "87770000", placaVehiculo: "7696", planilla: "08", activo: false, email: "otro@x.com" })).cambios, 3);
  assert.deepEqual([t1().telefono, t1().placaVehiculo, t1().planilla, t1().activo, t1().email], ["87770000", "7696", "08", undefined, undefined]);
  assert.deepEqual([bases[US].v.phones["88880000"], bases[US].v.phones["87770000"]], [undefined, { uid: "t1" }]);
  await editar("coord", "t2", { rol: "supervisor" }); await editar("admin", "coord", { puesto: "J1" });
  const dia = Object.values(bases[PLA].v.bitacora.HUETAR_ATLANTICA.sguapiles)[0], nota = Object.values(dia).find((x) => x.sobre.startsWith("Ana"));
  assert.equal(nota.quien, "Leo"); assert.deepEqual(nota.cambios.find((c) => c.campo === "Vehículo"), { campo: "Vehículo", antes: "9559", ahora: "7696" });
  // La copia para las listas cambia de lugar con la persona.
  const antes = { ...t1() }, ahora = { ...antes, subregion: "S.SIQUIRRES" }, val = (v) => ({ val: () => v });
  await indexarPersona.run({ params: { uid: "t1" }, data: { before: val(null), after: val(antes) } });
  assert.equal(bases[PLA].v.personal.HUETAR_ATLANTICA.sguapiles.t1.placaVehiculo, "7696");
  await indexarPersona.run({ params: { uid: "t1" }, data: { before: val(antes), after: val(ahora) } });
  assert.deepEqual([bases[PLA].v.personal.HUETAR_ATLANTICA.sguapiles.t1, bases[PLA].v.personal.HUETAR_ATLANTICA.ssiquirres.t1.nombre], [undefined, "Ana"]);
  cuentas.length = 0;
  await assert.rejects(administrarEmpleado.run({ auth: { uid: "sup" }, data: { accion: "crear", email: "n@ice.go.cr", datos: { nombre: "N", cedula: "303330333", rol: "supervisor", ...L } } }), /ese rol/);
  assert.equal(cuentas.length, 0, "no queda una cuenta sin perfil");
});

test("lugar de cada quien: se solicita, lo aprueba su jefatura y viaja en la sesión", async () => {
  const PLA = "https://tecniapp-ice-planilla.firebaseio.com", AV = "https://tecniapp-ice-averias.firebaseio.com", L = { region: "HUETAR ATLANTICA", subregion: "S.GUAPILES" }, val = (v) => ({ val: () => v }), pla = bases[PLA].v, us = bases[US].v;
  const pedir = (quien, d) => administrarPersonal.run({ auth: { uid: quien }, data: d }), indexar = (uid, a, b) => indexarPersona.run({ params: { uid }, data: { before: val(a), after: val(b) } });
  us.usuarios.t9 = { uid: "t9", nombre: "Eva", cedula: "909090909", agencia: "Guácimo", placaVehiculo: "9559", ...L };
  assert.equal((await pedir("t9", { accion: "solicitar", datos: { placaVehiculo: "9559" } })).estado, "IGUAL");
  assert.equal((await pedir("t9", { accion: "solicitar", datos: { placaVehiculo: "7696", rol: "administrador" } })).estado, "PENDIENTE");
  assert.deepEqual([us.usuarios.t9.placaVehiculo, us.usuarios.t9.rol], ["9559", undefined], "solo es una solicitud");
  assert.equal(pla.solicitudes.HUETAR_ATLANTICA.sguapiles.t9.queda.placa, "7696");
  await assert.rejects(pedir("t9", { accion: "resolver", uid: "t9", aprobar: true }), /jefatura/);
  await assert.rejects(pedir("sup", { accion: "resolver", uid: "t9", aprobar: false }), /por qué/);
  await pedir("sup", { accion: "resolver", uid: "t9", aprobar: true });
  assert.deepEqual([us.usuarios.t9.placaVehiculo, us.usuarios.t9.rol, pla.misSolicitudes.t9.estado, pla.solicitudes.HUETAR_ATLANTICA.sguapiles.t9], ["7696", undefined, "APROBADA", undefined]);
  await assert.rejects(pedir("sup", { accion: "resolver", uid: "t9", aprobar: true }), /ya se resolvió/);
  // A otra subregión ya no le toca a supervisión.
  await pedir("t9", { accion: "solicitar", datos: { subregion: "S.SIQUIRRES", subregion_nombre: "Siquirres", agencia: "Siquirres", placaVehiculo: "" } });
  await assert.rejects(pedir("sup", { accion: "resolver", uid: "t9", aprobar: true }), /revisa el rol/);
  assert.equal(us.usuarios.t9.agencia, "Guácimo");
  await pedir("coord", { accion: "resolver", uid: "t9", aprobar: true });
  assert.equal(us.usuarios.t9.agencia, "Siquirres");
  // La sesión lleva el lugar; suspendida, ninguno.
  await indexar("t9", null, { ...us.usuarios.t9, creadaPor: "sup" });
  assert.deepEqual(sesiones.t9, { nivel: 0, region: "HUETAR_ATLANTICA", subr: "ssiquirres", agencia: "SIQUIRRES" });
  await indexar("t9", us.usuarios.t9, { ...us.usuarios.t9, activo: false });
  assert.deepEqual(sesiones.t9, { nivel: 0 });
  // Quien se registra solo queda por confirmar y no entra a ninguna cuadrilla.
  const nueva = { uid: "n1", nombre: "Iván", cedula: "808080808", agencia: "Guácimo", placaVehiculo: "9559", ...L };
  us.usuarios.n1 = { ...nueva };
  await indexar("n1", null, nueva);
  assert.deepEqual([us.usuarios.n1.porConfirmar, sesiones.n1, pla.solicitudes.HUETAR_ATLANTICA.sguapiles.n1.cuentaNueva], [true, { nivel: 0 }, true]);
  await indexar("n1", nueva, us.usuarios.n1);
  assert.equal(bases[AV].v.cuadrillas?.GUACIMO?.n1, undefined);
  await pedir("sup", { accion: "resolver", uid: "n1", aprobar: true });
  assert.equal(us.usuarios.n1.porConfirmar, undefined);
  await indexar("n1", { ...us.usuarios.n1, porConfirmar: true }, us.usuarios.n1);
  assert.equal(sesiones.n1.placa, "9559");
  // La cédula la escribe cualquiera: lo asignado se propone, pero la cuenta espera a la jefatura.
  await assert.rejects(pedir("sup", { accion: "asignar", datos: { cedula: "707070707", nombre: "Omar", agencia: "Siquirres", region: L.region, subregion: "S.SIQUIRRES" } }), /a tu cargo/);
  await pedir("sup", { accion: "asignar", datos: { cedula: "707070707", nombre: "Omar", agencia: "Guácimo", placaVehiculo: "9593", ...L } });
  assert.deepEqual(bases[AV].v.cuadrillas.GUACIMO.C707070707, { nombre: "Omar", placa: "9593" });
  const omar = { uid: "o1", nombre: "Omar", cedula: "707070707", region: "BRUNCA", subregion: "X", agencia: "Buenos Aires", placaVehiculo: "1" };
  us.usuarios.o1 = { ...omar };
  await indexar("o1", null, omar);
  assert.deepEqual([us.usuarios.o1.placaVehiculo, us.usuarios.o1.agencia, us.usuarios.o1.porConfirmar, pla.solicitudes.HUETAR_ATLANTICA.sguapiles.o1.queda.placa], ["1", "Buenos Aires", true, "9593"]);
  await pedir("sup", { accion: "resolver", uid: "o1", aprobar: true });
  assert.deepEqual([us.usuarios.o1.placaVehiculo, us.usuarios.o1.agencia, us.usuarios.o1.porConfirmar, us.asignaciones["707070707"], bases[AV].v.cuadrillas.GUACIMO.C707070707], ["9593", "Guácimo", undefined, undefined, undefined]);
  // Permisos: la base la da el departamento, la jefatura la ajusta y viaja en la sesión.
  us.usuarios.c1 = { uid: "c1", nombre: "Lía", cedula: "606060606", agencia: "Guácimo", fcmToken: "ficha-comercial", ...L };
  await pedir("sup", { accion: "editar", uid: "c1", datos: { departamento: "comercial" } });
  await indexar("c1", { nombre: "Lía", creadaPor: "sup" }, us.usuarios.c1);
  assert.deepEqual([sesiones.c1.sinAverias, sesiones.c1.sinGuardias, sesiones.c1.sinLuminarias, sesiones.c1.sinMedidores], [true, true, true, undefined]);
  assert.equal(bases[AV].v.servidor.regiones?.HUETAR_ATLANTICA?.c1, undefined, "sin avisos de averías");
  await pedir("sup", { accion: "editar", uid: "c1", datos: { permiso_averias: "atender" } });
  await indexar("c1", { nombre: "Lía", departamento: "comercial" }, us.usuarios.c1);
  assert.deepEqual([sesiones.c1.sinAverias, bases[AV].v.servidor.regiones.HUETAR_ATLANTICA.c1.fcmTokens], [undefined, ["ficha-comercial"]]);
  await assert.rejects(pedir("c1", { accion: "editar", uid: "c1", datos: { permiso_guardias: "si" } }), /jefatura/);
  delete us.usuarios.c1; delete bases[AV].v.servidor.regiones.HUETAR_ATLANTICA.c1;
  // Centro operativo: solo administración, y queda en la bitácora.
  const G = (bases["https://tecniapp-ice-datosgenerales.firebaseio.com"] ??= { v: {} }).v, conf = (quien, d) => pedir(quien, { accion: "configurar", ...d });
  Object.assign(G, { agencias: { 0: { nombre: "Guácimo", region_id: "HUETAR" } }, subregiones: { 0: { id: "S.GUAPILES", nombre: "Guápiles", region_id: "HUETAR" } } });
  await assert.rejects(conf("coord", { que: "jefatura", nivel: "agencias", lugar: "GUACIMO", nombre: "X", cedula: "101010101" }), /administración/);
  await conf("admin", { que: "jefatura", nivel: "regiones", lugar: "HUETAR_ATLANTICA", nombre: "Rosa Mora", cedula: "1-0101-0101", titulo: "Huetar Atlántica" });
  assert.deepEqual(G.jefaturas.regiones.HUETAR_ATLANTICA, { cedula: "101010101", nombre: "Rosa Mora", cargo: "coordinador" });
  assert.equal((await conf("admin", { que: "agencia", nombre: "Cariari", region: "HUETAR", subregion: "S.GUAPILES" })).clave, "1");
  await assert.rejects(conf("admin", { que: "agencia", nombre: "Guacimo", region: "HUETAR" }), /Ya hay/);
  await assert.rejects(conf("admin", { que: "agencia", clave: "0", nombre: "Otro", region: "HUETAR" }), /no se puede cambiar/);
  assert.deepEqual(bases[PLA].v.lugares.agencias.CARIARI, { r: "HUETAR_ATLANTICA", s: "sguapiles" });
  await conf("admin", { que: "sap", subregion: "S.GUAPILES", centro: "2510", almacen: "a01" });
  assert.deepEqual(G.cuentasSap.sguapiles, { centro: "2510", almacen: "A01", centroGestor: "" });
  assert.ok(JSON.stringify(pla.bitacora).includes("Quedó a cargo Rosa Mora"));
  for (const k of ["t9", "n1", "o1"]) delete us.usuarios[k];
});

test("sin localización: el pueblo sale de la calle más cercana, y va en el título del aviso", async () => {
  const averias = "https://tecniapp-ice-averias.firebaseio.com", lugares = "https://tecniapp-ice.firebaseio.com", usuarios = "https://tecniapp-ice-user.firebaseio.com";
  bases[lugares] = { v: { Localizaciones_meta: { lastUpdated: 77 }, pueblos: { 788: { nombre: "Jiménez" }, 310: { nombre: "Guácimo" } }, Localizaciones: {
    a: { Pueblo: 788, Calle: 81, "Dirección": "Frente a la escuela", Latitud: 10.2301, Longitud: -83.7001 }, b: { Pueblo: 310, Calle: 5, "Dirección": "Plaza", Latitud: 10.2500, Longitud: -83.7200 } } } };
  bases[averias].v.zonas = { GUACIMO: { nombre: "Guácimo", diaDesde: 360, nocheDesde: 1080, pueblos: { "0788": "A" } }, GUAPILES: { nombre: "Guápiles", diaDesde: 360, nocheDesde: 1080, pueblos: { "0001": "A" } } };
  bases[usuarios].v.usuarios.g1 = { uid: "g1", nombre: "Gerardo", rol: "tecnico", agencia: "Guácimo", region: "HUETAR ATLANTICA", fcmToken: "ficha-guacimo" };
  delete bases[averias].v.indiceListo;
  await mantenimientoDiario.run({});
  assert.equal(origenes[0].method[0], "GET");
  await ciclo([caso(1), { ...caso(70), latitud: 10.2305, longitud: -83.7003 }]);
  assert.deepEqual([bases[averias].v.averias["2026-70"].cerca.p, bases[averias].v.averias["2026-70"].cerca.c], ["0788", "081"]);
  const m = avisos.find((x) => x.data.caseId === "2026-70");
  assert.equal(m.data.pueblo, "Jiménez");
  assert.equal(m.data.direccion, "Frente a la escuela, Jiménez");
  assert.equal(m.data.localizacion, "", "una calle cercana no es la localización reportada");
  assert.ok(m.tokens.includes("ficha-guacimo") && !m.tokens.includes("ficha-de-prueba-1"));
});

test("índice por agencia: cada quien baja lo suyo, y una emergencia lo amplía mientras dura", async () => {
  const averias = "https://tecniapp-ice-averias.firebaseio.com", usuarios = "https://tecniapp-ice-user.firebaseio.com", planilla = "https://tecniapp-ice-planilla.firebaseio.com", v = bases[averias].v;
  assert.ok(v.indiceListo);
  v.averias["2026-70"].vehiculoAsignado = "103-7696";
  await ordenarPorRegion.run({ params: { caseId: "2026-70" }, data: { after: { val: () => Date.now() } } });
  assert.ok(v.indice.GUACIMO["2026-70"] && v.indice.P_1037696["2026-70"]);
  assert.ok(!v.indice.GUAPILES?.["2026-70"], "la cubre otra agencia todo el día");
  assert.ok(!v.indice.GUACIMO["2026-1"]);

  bases[usuarios].v.usuarios.s1 = { uid: "s1", nombre: "Sara", rol: "supervisor", region: "HUETAR ATLANTICA", subregion: "S.GUAPILES", fcmToken: "ficha-jefa" };
  const antes = JSON.parse(JSON.stringify(v.zonas.GUACIMO)), ahora = { ...antes, actualizadaPor: "s1", emergencia: { desde: Date.now() - 1000, hasta: Date.now() + 3600000, motivo: "Inundación", agencias: { GUAPILES: true } } };
  v.zonas.GUACIMO = ahora;
  await anotarZona.run({ params: { agencia: "GUACIMO" }, data: { before: { val: () => antes }, after: { val: () => ahora } } });
  assert.ok(v.indice.GUACIMO["2026-1"], "los de la otra agencia ya están a mano");
  assert.match(JSON.stringify(bases[planilla].v.bitacora), /EMERGENCIA.*Inundaci/);
  await ciclo([caso(1), { ...caso(70), latitud: 10.2305, longitud: -83.7003 }, caso(71)]);
  assert.ok(avisos.find((x) => x.data.caseId === "2026-71").tokens.includes("ficha-guacimo"));
  v.zonas.GUACIMO.emergencia.hasta = Date.now() - 1;
  await ciclo([caso(1), { ...caso(70), latitud: 10.2305, longitud: -83.7003 }, caso(71), caso(72)]);
  assert.ok(!avisos.find((x) => x.data.caseId === "2026-72").tokens.includes("ficha-guacimo"), "vencido el permiso, ya no");
});

test("trabajo pedido por un técnico: avisa solo a la jefatura de esa subregión", async () => {
  const planilla = "https://tecniapp-ice-planilla.firebaseio.com", v = bases[planilla].v;
  v.alcances = { s1: { rol: "supervisor", subregion: "sguapiles" }, s2: { rol: "supervisor", subregion: "ssiquirres" } };
  v.sugeridos = { sguapiles: { "2026-70": { tipo: "PODA", detalle: "Ramas sobre la línea", caso: "2026-70", uid: "g1", nombre: "Gerardo", estado: "PENDIENTE", en: 1 } } };
  avisos.length = 0;
  await notifyTrabajoSugerido.run({ params: { sub: "sguapiles", caso: "2026-70" }, data: { before: { val: () => null }, after: { val: () => 1 } } });
  assert.deepEqual(avisos.map((m) => [m.tokens, m.data.clase]), [[["ficha-jefa"], "TRABAJO"]]);
  assert.match(avisos[0].data.texto, /Ramas/);
});

// ─── Controles ──────────────────────────────────────────────────────────────
const PLA = "https://tecniapp-ice-planilla.firebaseio.com", LUGAR = { region: "HUETAR ATLANTICA", subregion: "S.GUAPILES", agencia: "Guácimo" }, vale = (v) => ({ val: () => v });

test("una cuenta sin aprobar o sin ficha no consulta, no mueve material ni envía correos", async () => {
  Object.assign(bases[US].v.usuarios, { espera: { uid: "espera", nombre: "Sin aprobar", porConfirmar: true, ...LUGAR }, vacia: { uid: "vacia", ...LUGAR }, sinLugar: { uid: "sinLugar", nombre: "Ana", ...LUGAR } });
  sesiones.sinLugar = { nivel: 0 };
  for (const uid of ["espera", "vacia", "sinLugar"]) {
    const auth = { uid, token: { email: `${uid}@ice.go.cr` } };
    for (const f of [() => contactoDeAveria.run({ auth, data: { caseId: "2026-1" } }), () => buscarCliente.run({ auth, data: { nombre: "ana mora" } }), () => entregarMaterial.run({ auth, data: { accion: "ENVIAR", id: "entrega-9", de: "9559", a: "7696" } }), () => sendReport.run({ auth, data: { filename: "a.pdf", base64: "QQ==" } })]) await assert.rejects(f, /espera la aprobación/, uid);
  }
});

test("la jefatura de otra región no toca los camiones que no son suyos", async () => {
  const pla = bases[PLA].v;
  bases["https://tecniapp-ice-datosgenerales.firebaseio.com"].v.vehiculos = { 9559: { placa: "9559" }, 7696: { placa: "7696" } };
  bases["https://tecniapp-ice-inventario.firebaseio.com"] = { v: { inventario: { 9559: { F1: { descripcionMaterial: "Fusible", cantidadDisponible: 10 } } } } };
  pla.lugares = { placas: { 9559: { r: "HUETAR_ATLANTICA", s: "sguapiles" }, 7696: { r: "HUETAR_ATLANTICA", s: "sguapiles" } } };
  Object.assign(bases[US].v.usuarios, {
    supLejos: { uid: "supLejos", nombre: "Sup", rol: "supervisor", region: "BRUNCA", subregion: "S.X" }, coLejos: { uid: "coLejos", nombre: "Co", rol: "coordinador", region: "BRUNCA" },
    supCerca: { uid: "supCerca", nombre: "Sup", rol: "supervisor", ...LUGAR }, coCerca: { uid: "coCerca", nombre: "Co", rol: "coordinador", region: "Región Huetar Atlántica" },
  });
  const pedir = (uid, d) => entregarMaterial.run({ auth: { uid }, data: d }), enviar = (uid, id) => pedir(uid, { accion: "ENVIAR", id, de: "9559", a: "7696", materiales: [{ codigo: "F1", cantidad: 1 }] });
  for (const uid of ["supLejos", "coLejos"]) await assert.rejects(enviar(uid, "entrega-31"), /tu camión/);
  await enviar("supCerca", "entrega-31"); await enviar("coCerca", "entrega-32");
  for (const uid of ["supLejos", "coLejos"]) {
    await assert.rejects(pedir(uid, { accion: "APROBAR", id: "entrega-31", cuadrilla: "7696" }), /recibe/);
    await assert.rejects(descargarMaterial.run({ auth: { uid }, data: { accion: "SOLICITAR", id: "descargo-31", cuadrilla: "7696", gastos: [] } }), /camión|jefatura/);
  }
  assert.equal(bases["https://tecniapp-ice-inventario.firebaseio.com"].v.inventario["9559"].F1.cantidadDisponible, 10);
});

test("una entrega que se cortó a medias termina al repetirla, una sola vez", async () => {
  const inv = bases["https://tecniapp-ice-inventario.firebaseio.com"].v.inventario, e = bases[PLA].v.entregas["7696"]["entrega-31"], pedir = () => entregarMaterial.run({ auth: { uid: "coCerca" }, data: { accion: "APROBAR", id: "entrega-31", cuadrilla: "7696" } });
  e.estado = "APROBADA";
  bases[AV].v.servidor.cerrojos = { "entrega_entrega-31": Date.now() };
  await assert.rejects(pedir(), /en este momento/);
  bases[AV].v.servidor.cerrojos["entrega_entrega-31"] = Date.now() - 91000;
  await pedir(); await pedir();
  assert.deepEqual([inv["9559"].F1.cantidadDisponible, inv["7696"].F1.cantidadDisponible], [9, 1]);
  assert.ok(bases[PLA].v.entregas["7696"]["entrega-31"].respondioUid);
});

test("descargo: ni dos veces lo mismo ni más de lo que se gastó", async () => {
  bases[AV].v.averias["50"] = { caseId: "50", vehiculoAsignado: "7696", materialesDetalleJson: JSON.stringify([{ codigo: "F1", cantidad: 3 }]) };
  const pedir = (id, cantidad, codigo = "F1") => descargarMaterial.run({ auth: { uid: "supCerca" }, data: { accion: "SOLICITAR", id, cuadrilla: "7696", placa: "7696", gastos: [{ trabajo: "AV_50", referencia: "50", materiales: [{ codigo, descripcion: "Fusible", cantidad }] }] } });
  await assert.rejects(pedir("descargo-51", 500), /no consta/);
  await assert.rejects(pedir("descargo-51", 1, "Z9"), /no consta/);
  await pedir("descargo-51", 3);
  await assert.rejects(pedir("descargo-52", 1), /otra solicitud/);
  bases[PLA].v.descargos["7696"]["descargo-51"].estado = "ANULADO";
  await pedir("descargo-52", 3);
  // Si después se corrige el trabajo, se puede pedir la diferencia.
  bases[AV].v.averias["50"].materialesDetalleJson = JSON.stringify([{ codigo: "F1", cantidad: 5 }]);
  await pedir("descargo-53", 2);
});

test("un número de Aranda equivocado no anula la avería de otro lugar, y corregirlo la devuelve", async () => {
  const v = bases[AV].v, poner = (a, b) => enlazarNumeroIce.run({ params: { caseId: "TA-50" }, data: { before: vale(a), after: vale(b) } });
  bases[US].v.usuarios.g50 = { uid: "g50", nombre: "Gil", ...LUGAR, fcmToken: "ficha-de-gil-1234" };
  v.averias["TA-50"] = { caseId: "TA-50", estado: "Asignada", region: "HUETAR ATLANTICA", lat: 10.2, lng: -83.7, registradaPorUid: "g50" };
  v.averias["2026-501"] = { caseId: "2026-501", estado: "Pendiente", region: "BRUNCA", nombreAgencia: "BUENOS AIRES" };
  v.averias["2026-502"] = { caseId: "2026-502", estado: "Pendiente", region: "HUETAR ATLANTICA", lat: 9.9, lng: -83.1 };
  v.averias["2026-503"] = { caseId: "2026-503", estado: "Pendiente", region: "HUETAR ATLANTICA", lat: 10.21, lng: -83.71 };
  v.averias["2026-504"] = { caseId: "2026-504", estado: "Resuelta", estadoClor: "RESUELTA", region: "HUETAR ATLANTICA", lat: 10.2, lng: -83.7, cierreIceMillis: 77, causaClor: "Rama" };
  for (const n of ["2026-501", "2026-502"]) {
    avisos.length = 0; await poner(null, n);
    assert.equal(v.averias[n].estado, "Pendiente"); assert.equal(v.averias_numeros?.[n], undefined);
    assert.match(avisos[0].data.texto, /otro lugar/);
  }
  await poner("2026-502", "2026-503");
  assert.equal(v.averias["2026-503"].estado, "Anulada");
  await poner("2026-503", "2026-504");
  assert.equal(v.averias["2026-503"].estado, "Pendiente", "al corregir el número vuelve");
  assert.deepEqual([v.averias["TA-50"].estado, v.averias["TA-50"].cierreIceMillis, v.averias["TA-50"].causaClor], ["Resuelta", 77, "Rama"]);
});

test("si el ICE manda la lista incompleta, lo que vuelve no se avisa otra vez", async () => {
  bases[US].v.usuarios.u1 = { uid: "u1", nombre: "T", rol: "tecnico", agencia: "GUAPILES", region: "HUETAR ATLANTICA", fcmToken: "ficha-de-prueba-1" };
  const todos = [61, 62, 63, 64].map((n) => caso(`6${n}`));
  await ciclo(todos); assert.equal(avisos.length, 4);
  await ciclo(todos.slice(0, 1)); await ciclo(todos);
  assert.equal(avisos.length, 0);
});

test("si el ICE deja de responder se avisa a administración una vez, y otra cuando vuelve", async () => {
  const v = bases[PLA].v, cae = async () => { avisos.length = 0; alConsultar = () => []; await syncAveriasYNotificar.run({}); };
  bases[US].v.usuarios.adm9 = { uid: "adm9", nombre: "Adm", rol: "administrador", fcmToken: "ficha-de-adm-1234" }; v.alcances = { adm9: { rol: "administrador" }, s1: { rol: "supervisor" } };
  await cae(); assert.equal(v.fuenteIce.ok, false); assert.equal(avisos.length, 0);
  const reloj = Date.now; Date.now = () => reloj() + 11 * 60000;
  try { await cae(); assert.match(avisos[0].data.titulo, /no responde/); await cae(); assert.equal(avisos.length, 0, "una sola vez"); } finally { Date.now = reloj; }
  alConsultar = () => null; avisos.length = 0; await syncAveriasYNotificar.run({});
  assert.ok(avisos.some((m) => /volvió/.test(m.data.titulo || ""))); assert.equal(v.fuenteIce.ok, true);
});

test("registro: solo correos del ICE, y los datos se piden con el código o con la cuenta", async () => {
  const u = bases[US].v;
  await assert.rejects(sendVerificationCode.run({ data: "alguien@otro.com" }), /institucional/);
  await assert.rejects(datosDeRegistro.run({ data: { email: "n@ice.go.cr", codigo: "000000", cedula: "101110111" } }), /código/);
  u.idcards = { 101110111: { uid: "otra" } }; u.phones = { 88880000: { uid: "otra" } };
  bases["https://tecniapp-ice-personal.firebaseio.com"] = { v: { 202220333: { nombre: "Eva", primer_apellido: "Soto", telefono: "88889999" } } };
  const auth = { uid: "n7", token: { email: "n@ice.go.cr" } };
  assert.deepEqual(await datosDeRegistro.run({ auth, data: { cedula: "101110111", telefono: "88880000" } }), { cedulaOcupada: true, telefonoOcupado: true, correoOcupado: false, ficha: null });
  const r = await datosDeRegistro.run({ auth, data: { cedula: "202220333" } });
  assert.deepEqual(r.ficha, { nombre: "Eva", primer_apellido: "Soto" }, "solo el nombre");
  for (let i = 0; i < 28; i++) await datosDeRegistro.run({ auth, data: { cedula: "202220333" } });
  await assert.rejects(datosDeRegistro.run({ auth, data: { cedula: "202220333" } }), /límite/);
});

test("crear una persona con la cédula de otra no deja una cuenta a medias", async () => {
  bases[US].v.usuarios.adm = { uid: "adm", nombre: "Adm", rol: "administrador", ...LUGAR };
  const van = cuentas.length;
  await assert.rejects(administrarPersonal.run({ auth: { uid: "adm" }, data: { accion: "crear", email: "otra@ice.go.cr", datos: { nombre: "Otra", cedula: "101110111", ...LUGAR } } }), /esa cédula/);
  assert.equal(cuentas.length, van); assert.equal(bases[US].v.usuarios.nueva?.nombre === "Otra", false);
});

test("aprobar o devolver una planilla queda en la bitácora", async () => {
  await notifyPlanillaRevisada.run({ params: { sub: "sguapiles", dia: "2026-12-28", uid: "g50" }, data: { before: vale(null), after: vale({ estado: "APROBADA", porUid: "supCerca", por: "Sup", en: 5, version: 1 }) } });
  assert.match(JSON.stringify(bases[PLA].v.bitacora), /Aprobó la planilla del 28\/12\/2026/);
});
