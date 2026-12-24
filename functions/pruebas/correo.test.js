const test = require("node:test");
const assert = require("node:assert/strict");
const c = require("../correo");

test("los datos escritos por personas no alteran el correo", () => {
  const m = c.correoCambioMedidor({ numeroCaso: "1", medidorInstalado: "<a href=x>1</a>", tecnicoNombre: '"><script>', cliente: "" });
  assert.ok(!m.html.includes("<script>") && !m.html.includes("<a href=x>"));
  assert.ok(!m.html.includes(">Cliente<"), "las filas vacías no se muestran");
});
test("sin recursos que los lectores de correo eliminan, y con versión de texto", () => {
  for (const m of [c.correoCodigo("123456", 10), c.correoBienvenida("Ana", "a@b.cr", "https://x.cr/?a=1&b=2"), c.correoReporte("Planilla", ""), c.correoCambioMedidor({ numeroCaso: "9", medidorInstalado: "77" })]) {
    assert.doesNotMatch(m.html, /<svg|<img|<style|@import|display:flex|rgba\(|undefined|null/);
    assert.ok(m.text.length > 30 && m.subject);
  }
  assert.ok(c.correoCodigo("123456", 10).text.includes("123456"));
  assert.ok(c.correoBienvenida("Ana", "a@b.cr", "https://x.cr/?a=1&b=2").html.includes("a=1&amp;b=2"));
});
test("la hora del teléfono es de Costa Rica", () => {
  assert.match(c.fechaCR("2026-12-24T15:04:05.123456"), /24.*diciembre.*2026.*15:04/);
  assert.match(c.fechaCR("2026-12-24T21:04:05Z"), /15:04/);
});
test("una sola dirección por correo", () => {
  assert.ok(c.correoValido("ana.mora@ejemplo.cr"));
  for (const x of ["", "a@b", "a@b.cr,c@d.cr", "a b@c.cr", "A <a@b.cr>"]) assert.ok(!c.correoValido(x), x);
});
test("reintenta fallos pasajeros y no los definitivos", async () => {
  let n = 0;
  const falla = (e, veces) => () => ({ sendMail: async () => { if (n++ < veces) throw e; return { ok: true }; } });
  assert.deepEqual(await c.enviarCorreo({}, falla({ code: "ETIMEDOUT" }, 1)), { ok: true });
  n = 0;
  await assert.rejects(c.enviarCorreo({}, falla({ code: "EAUTH" }, 9)));
  assert.equal(n, 1);
});
test("avisa a la jefatura de la agencia o, si no hay, de la subregión", () => {
  const u = {
    t: { rol: "tecnico", subregion: "S1", email: "t@x.cr" }, a: { rol: "supervisor", agencia: "Guápiles", subregion: "S1", email: "A@x.cr" },
    b: { rol: "supervisor", agencia: "Cariari", subregion: "S1", email: "b@x.cr" }, s: { rol: "supervisor", agencia: "Guápiles", subregion: "S1", email: "s@x.cr", activo: false }, o: { rol: "administrador", agencia: "Liberia", subregion: "S2", email: "o@x.cr" },
  };
  const k = (v) => String(v).normalize("NFD").replace(/[^a-zA-Z0-9]/g, "").toLowerCase();
  assert.deepEqual(c.destinatariosDeJefatura(u, "GUAPILES", "t", k), ["a@x.cr"]);
  assert.deepEqual(c.destinatariosDeJefatura(u, "Siquirres", "t", k), ["a@x.cr", "b@x.cr"]);
  assert.deepEqual(c.destinatariosDeJefatura(u, "", "", k), []);
});
