const nodemailer = require("nodemailer");

const AZUL = "#005DAA";
const TINTA = "#0E1B2A";
const TENUE = "#51606E";
const LETRA = "font-family:Barlow,'Segoe UI',Arial,Helvetica,sans-serif;";

/** Todo dato escrito por una persona pasa por aquí: sin esto podría alterar el correo. */
const esc = (v) => String(v ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

/**
 * Un solo diseño para todos los correos. Tablas y estilos en línea, sin imágenes externas, SVG ni
 * hojas de estilo: Gmail y Outlook los eliminan. Devuelve también la versión de texto.
 */
function plantilla({ titulo, resumen, parrafos = [], codigo, filas = [], boton, nota }) {
  const visibles = filas.filter(([, v]) => String(v ?? "").trim());
  const html = `<!DOCTYPE html>
<html lang="es"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light"><title>${esc(titulo)}</title></head>
<body style="margin:0;padding:0;background-color:#F1F2EF;">
<div style="display:none;max-height:0;overflow:hidden;">${esc(resumen || titulo)}</div>
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background-color:#F1F2EF;"><tr><td align="center" style="padding:24px 12px;">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:560px;background-color:#FFFFFF;border-radius:12px;">
<tr><td style="background-color:${AZUL};border-radius:12px 12px 0 0;padding:20px 28px;${LETRA}font-size:20px;font-weight:bold;color:#FFFFFF;">TecniApp<div style="font-size:13px;font-weight:normal;color:#D3E6F7;">Instituto Costarricense de Electricidad</div></td></tr>
<tr><td style="padding:28px;${LETRA}font-size:16px;line-height:1.5;color:${TINTA};">
<h1 style="margin:0 0 16px;font-size:24px;line-height:1.25;color:${TINTA};">${esc(titulo)}</h1>
${parrafos.map((p) => `<p style="margin:0 0 16px;">${esc(p)}</p>`).join("\n")}
${codigo ? `<p style="margin:8px 0 24px;padding:20px 8px;background-color:#F1F2EF;border-radius:8px;text-align:center;font-size:36px;line-height:1;font-weight:bold;letter-spacing:8px;color:${TINTA};">${esc(codigo)}</p>` : ""}
${boton ? `<table role="presentation" cellpadding="0" cellspacing="0" style="margin:8px 0 24px;"><tr><td style="background-color:${AZUL};border-radius:8px;"><a href="${esc(boton.enlace)}" style="display:inline-block;padding:16px 28px;${LETRA}font-size:16px;font-weight:bold;color:#FFFFFF;text-decoration:none;">${esc(boton.texto)}</a></td></tr></table>` : ""}
${visibles.length ? `<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="margin:8px 0 24px;border-top:1px solid #D5D9D3;">${visibles.map(([k, v]) => `<tr><td width="42%" valign="top" style="padding:10px 12px 10px 0;border-bottom:1px solid #D5D9D3;font-size:15px;color:${TENUE};">${esc(k)}</td><td valign="top" style="padding:10px 0;border-bottom:1px solid #D5D9D3;font-size:15px;font-weight:bold;color:${TINTA};">${esc(v)}</td></tr>`).join("")}</table>` : ""}
${nota ? `<p style="margin:0;font-size:14px;color:${TENUE};">${esc(nota)}</p>` : ""}
</td></tr>
<tr><td style="padding:16px 28px 24px;${LETRA}font-size:13px;color:${TENUE};">Mensaje automático de TecniApp, de Arasoft Solutions. No hace falta responder.</td></tr>
</table></td></tr></table></body></html>`;
  const text = [titulo, ...parrafos, codigo, boton && `${boton.texto}: ${boton.enlace}`, visibles.map(([k, v]) => `${k}: ${v}`).join("\n"), nota, "TecniApp, de Arasoft Solutions"]
    .filter(Boolean).join("\n\n");
  return { html, text };
}

const correoCodigo = (codigo, minutos) => ({
  subject: `${codigo} es tu código de TecniApp`,
  ...plantilla({
    titulo: "Confirma tu correo", resumen: `Tu código vence en ${minutos} minutos.`,
    parrafos: ["Escribe este código en la app para continuar con tu registro."], codigo,
    nota: `Vence en ${minutos} minutos. No lo compartas con nadie. Si no lo pediste, ignora este mensaje.`,
  }),
});

const correoBienvenida = (nombre, email, enlace) => ({
  subject: "Tu cuenta de TecniApp está lista",
  ...plantilla({
    titulo: nombre ? `Hola, ${nombre}` : "Tu cuenta está lista",
    parrafos: ["Tu jefatura creó tu cuenta de TecniApp. Elige una contraseña para empezar a usarla."],
    boton: { texto: "Crear mi contraseña", enlace }, filas: [["Correo de ingreso", email]],
    nota: "El enlace vence pronto y sirve una sola vez. Si ya venció, abre la app, escribe tu correo y toca Olvidé mi contraseña.",
  }),
});

const correoReporte = (nombre, detalle, archivo) => ({
  subject: nombre,
  ...plantilla({
    titulo: nombre, resumen: "El documento va adjunto.", parrafos: [detalle || "El documento que pediste va adjunto."],
    filas: [["Archivo", archivo], ["Generado", fechaCR(new Date().toISOString())]],
  }),
});

const correoCambioMedidor = (c) => ({
  subject: `Cambio de medidor en ${verLocalizacion(c.localizacion) || `el caso ${c.numeroCaso}`}`,
  ...plantilla({
    titulo: "Se cambió un medidor",
    resumen: `${c.medidorAnterior || "Sin número"} por ${c.medidorInstalado}`,
    parrafos: [`${c.tecnicoNombre || "Un técnico"} registró el cambio al atender una avería.`],
    filas: [
      ["Localización", verLocalizacion(c.localizacion)], ["Avería", c.numeroCaso],
      ["Medidor instalado", c.medidorInstalado], ["Lectura del nuevo", c.lecturaNueva], ["Medidor retirado", c.medidorAnterior],
      ["Lectura del retirado", c.lecturaAnteriorVisible === false ? "No visible" : c.lecturaAnterior],
      ["Cliente", c.cliente], ["Agencia", c.agencia],
      ["Fecha", fechaCR(c.fechaCambio)], ["Material", c.materialUsado],
    ],
  }),
});

/** `483081700025` se lee `4830-817-000-25`, como en la app y la web. */
const verLocalizacion = (v) => { const d = String(v ?? "").replace(/\D/g, ""); return d.length < 10 ? String(v ?? "") : [d.slice(0, 4), d.slice(4, 7), d.slice(7, 10), d.slice(10)].filter(Boolean).join("-"); };

/** La app guarda la hora del teléfono sin zona y con fracciones: se interpreta como hora de Costa Rica. */
function fechaCR(v) {
  const s = String(v ?? "").trim();
  if (!s) return "";
  const conZona = /(Z|[+-]\d{2}:?\d{2})$/.test(s);
  const d = new Date(conZona ? s : `${s.replace(/\.\d+$/, "")}-06:00`);
  if (Number.isNaN(d.getTime())) return s;
  return d.toLocaleString("es-CR", { timeZone: "America/Costa_Rica", day: "numeric", month: "long", year: "numeric", hour: "2-digit", minute: "2-digit", hour12: false });
}

/** Una sola dirección: con comas se podría enviar a muchas personas a la vez. */
const correoValido = (v) => /^[^\s@,;<>"]+@[^\s@,;<>"]+\.[^\s@,;<>"]{2,}$/.test(String(v ?? "")) && String(v).length <= 254;

// Credenciales rechazadas o destinatario inexistente: repetir no lo arregla y Gmail puede bloquear la cuenta.
const esDefinitivo = (e) => ["EAUTH", "EENVELOPE", "EMESSAGE"].includes(e?.code) || (e?.responseCode >= 500 && e?.responseCode < 600);

let transporte = null;
let credencial = null;
function abrir(user, pass) {
  const clave = `${user}:${pass}`;
  if (transporte && credencial === clave) return transporte;
  transporte?.close();
  credencial = clave;
  transporte = nodemailer.createTransport({
    service: "gmail", auth: { user, pass }, pool: true, maxConnections: 1,
    connectionTimeout: 8000, greetingTimeout: 8000, socketTimeout: 15000,
  });
  return transporte;
}

/** [crear] se reemplaza en las pruebas. */
async function enviarCorreo({ user, pass, to, subject, html, text, attachments }, crear = abrir) {
  for (let intento = 0; ; intento++) {
    try {
      return await crear(user, pass).sendMail({
        from: { name: "TecniApp", address: user }, to, subject, html, text, attachments, headers: { "Auto-Submitted": "auto-generated" },
      });
    } catch (e) {
      console.warn(`correo intento=${intento} codigo=${e?.code || ""} smtp=${e?.responseCode || ""}`);
      transporte?.close();
      transporte = null;
      if (esDefinitivo(e) || intento >= 2) throw e;
      await new Promise((r) => setTimeout(r, 500 * (intento + 1)));
    }
  }
}

/** Jefatura activa de la agencia; si no hay, la de la subregión de quien hizo el cambio. */
function destinatariosDeJefatura(usuarios, agencia, tecnicoUid, clave) {
  const jefes = Object.entries(usuarios || {}).filter(([uid, u]) =>
    u && uid !== tecnicoUid && u.activo !== false && /super|admin/i.test(String(u.rol || "")) && correoValido(String(u.email || u.correo || "").trim()));
  const de = (u, valor) => valor && [u.agencia, u.agenciaId, u.agencia_id].some((x) => x && clave(x) === clave(valor));
  const sub = (u) => clave(u?.subregion_nombre || u?.subregion || "");
  let elegidos = jefes.filter(([, u]) => de(u, agencia));
  const suya = sub(usuarios?.[tecnicoUid]);
  if (!elegidos.length && suya) elegidos = jefes.filter(([, u]) => sub(u) === suya);
  return [...new Set(elegidos.map(([, u]) => String(u.email || u.correo).trim().toLowerCase()))];
}

module.exports = { plantilla, correoCodigo, correoBienvenida, correoReporte, correoCambioMedidor, fechaCR, correoValido, esDefinitivo, enviarCorreo, destinatariosDeJefatura };
