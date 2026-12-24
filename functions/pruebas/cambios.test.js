// Registro de cambios de los catálogos, contra una base en memoria.
const test = require("node:test");
const assert = require("node:assert/strict");
const Module = require("node:module");

process.env.GCLOUD_PROJECT = "demo";
const datos = {};
const ref = (ruta) => ({
  toString: () => ruta,
  child: (hijo) => ref(`${ruta}/${hijo}`),
  transaction: async (f) => { datos[ruta] = f(datos[ruta] ?? null); },
  update: async (v) => { for (const [k, x] of Object.entries(v)) datos[`${ruta}/${k}`] = x; },
});
const dobles = {
  "firebase-admin/app": { initializeApp: () => ({}) },
  "firebase-admin/database": { getDatabase: () => ({ ref }), ServerValue: { TIMESTAMP: "AHORA" } },
  "firebase-admin/auth": { getAuth: () => ({}) },
  "firebase-admin/messaging": { getMessaging: () => ({}) },
};
const cargar = Module._load;
Module._load = function (id, ...x) { return dobles[id] || cargar.call(this, id, ...x); };
const { bumpMetaMedidores, bumpMetaTecnicos } = require("../index");
const dia = () => new Date().toISOString().slice(0, 10).replace(/-/g, "");

test("anota qué medidor cambió y conserva el inicio del registro", async () => {
  await bumpMetaMedidores.run({ params: { sub: "SubRegion Guapiles", medidorId: "714" } });
  const desde = datos["/Medidores_meta/subregionguapiles/desde"];
  await bumpMetaMedidores.run({ params: { sub: "SubRegion Guapiles", medidorId: "715" } });
  assert.equal(datos["/Medidores_meta/subregionguapiles/desde"], desde);
  assert.equal(datos["/Medidores_meta/subregionguapiles/lastUpdated"], "AHORA");
  for (const n of ["714", "715"]) assert.equal(datos[`/Medidores_meta/subregionguapiles/cambios/${dia()}/${n}`], "AHORA");
});
test("no responde a sus propias escrituras", async () => {
  const antes = Object.keys(datos).length;
  await bumpMetaTecnicos.run({ params: { cedula: "_meta" } });
  assert.equal(Object.keys(datos).length, antes);
});
