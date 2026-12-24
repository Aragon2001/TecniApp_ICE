// Registro desde la web, contra una base en memoria.
const test = require("node:test");
const assert = require("node:assert/strict");
const Module = require("node:module");

process.env.GCLOUD_PROJECT = "demo";
let nodo = null;
const cuentas = new Map();
const ref = { child: () => ref, transaction: async (f) => { const v = f(nodo && { ...nodo }); if (v !== undefined) nodo = v; }, remove: async () => { nodo = null; } };
const dobles = {
  "firebase-admin/app": { initializeApp: () => ({}) },
  "firebase-admin/database": { getDatabase: () => ({ ref: () => ref }), ServerValue: {} },
  "firebase-admin/auth": { getAuth: () => ({ createUser: async (u) => { if (cuentas.has(u.email)) throw { code: "auth/email-already-exists" }; cuentas.set(u.email, u); return { uid: "u1" }; } }) },
  "firebase-admin/messaging": { getMessaging: () => ({}) },
};
const cargar = Module._load;
Module._load = function (id, ...x) { return dobles[id] || cargar.call(this, id, ...x); };
const { registrarCuenta } = require("../index");
const pedir = (codigo, mas = {}) => registrarCuenta.run({ data: { email: "Ana@ice.go.cr", clave: "clave-de-prueba", codigo, ...mas } });
const vigente = () => { nodo = { code: "123456", expiresAt: Date.now() + 60_000 }; };

test("crea la cuenta con el código correcto y lo gasta", async () => {
  vigente();
  assert.deepEqual(await pedir(" 123456 "), { uid: "u1" });
  assert.equal(cuentas.get("ana@ice.go.cr").emailVerified, true);
  assert.equal(nodo, null);
  vigente();
  await assert.rejects(pedir("123456"), { code: "already-exists" });
});
test("rechaza un código vencido, inexistente o adivinado", async () => {
  cuentas.clear();
  nodo = null;
  await assert.rejects(pedir("123456"), { code: "permission-denied" });
  nodo = { code: "123456", expiresAt: Date.now() - 1 };
  await assert.rejects(pedir("123456"), { code: "permission-denied" });
  vigente();
  for (let i = 0; i < 5; i++) await assert.rejects(pedir("000000"), { code: "permission-denied" });
  await assert.rejects(pedir("123456"), { code: "permission-denied" }, "tras cinco fallos ya no sirve");
  assert.equal(cuentas.size, 0);
});
test("solo correos institucionales y contraseñas de ocho o más", async () => {
  vigente();
  await assert.rejects(pedir("123456", { email: "ana@ejemplo.cr" }), { code: "invalid-argument" });
  await assert.rejects(pedir("123456", { clave: "corta" }), { code: "invalid-argument" });
});
