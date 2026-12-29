// Roles, alcance de cada jefatura y ficha del personal. Sin acceso a bases: solo reglas.
// Las mismas están en la app (`session/Rol.kt`) y en la web (`logica/permisos.ts`).

const NIVELES = ["tecnico", "supervisor", "coordinador", "administrador"];
const plano = (v) => String(v ?? "").normalize("NFD").replace(/\p{Mn}+/gu, "").toLowerCase().replace(/[^a-z0-9]+/g, "");
const rolDe = (rol) => (/admin/i.test(rol || "") ? "administrador" : /coord/i.test(rol || "") ? "coordinador" : /super/i.test(rol || "") ? "supervisor" : "tecnico");
const nivel = (rol) => NIVELES.indexOf(rolDe(rol));
const esJefatura = (u) => nivel(u?.rol) > 0;

const REGIONES = [[/norte/, "HUETAR_NORTE"], [/huetar|atlantic|caribe/, "HUETAR_ATLANTICA"], [/pacific/, "PACIFICO_CENTRAL"], [/chorotega/, "CHOROTEGA"], [/brunca/, "BRUNCA"], [/central/, "CENTRAL"]];
const claveDeRegion = (u) => { const n = plano(u?.region_nombre) || plano(u?.region); return REGIONES.find(([r]) => r.test(n))?.[1] || n.toUpperCase() || "SIN_REGION"; };
const SUBREGIONES = { sguapiles: ["guapiles", "subregionguapiles"], ssiquirres: ["siquirres", "subregionsiquirres"], slimontalamanca: ["limontalamanca", "sslimontalamanca", "subregionlimontalamanca"] };
const claveDeSubregion = (u) => { const n = plano(u?.subregion_nombre) || plano(u?.subregion); return Object.keys(SUBREGIONES).find((k) => SUBREGIONES[k].includes(n)) || n || "sin_subregion"; };

/** Si la persona o el lugar queda a cargo de `yo`. */
function alcanza(yo, el) {
  switch (rolDe(yo?.rol)) {
    case "administrador": return true;
    case "coordinador": return claveDeRegion(yo) !== "SIN_REGION" && claveDeRegion(yo) === claveDeRegion(el);
    case "supervisor": return claveDeSubregion(yo) !== "sin_subregion" && claveDeSubregion(yo) === claveDeSubregion(el);
    default: return false;
  }
}
/** Nadie cambia a quien tiene su mismo rol o uno mayor, salvo administración. */
const administra = (yo, el) => alcanza(yo, el) && (rolDe(yo.rol) === "administrador" || nivel(el?.rol) < nivel(yo.rol));

/** Lo que las reglas de las bases comprueban: qué parte del personal puede leer cada jefatura. */
const alcanceDe = (u) => (!u || u.activo === false || u.porConfirmar || !esJefatura(u) ? null : {
  rol: rolDe(u.rol), region: claveDeRegion(u), ...(rolDe(u.rol) === "supervisor" && { subregion: claveDeSubregion(u) }),
});

const DATOS = ["email", "nombre", "apellidos", "primer_apellido", "segundo_apellido", "cedula", "telefono", "region", "region_nombre", "subregion", "subregion_nombre", "agencia", "agencia_id", "placaVehiculo"];
const LABORALES = ["planilla", "puesto", "centro_gestor", "tipo_trabajo", "equipo", "disponibilidad", "supervisor_uid", "departamento", "permiso_averias", "permiso_guardias", "permiso_luminarias", "permiso_medidores"];
const LISTAS = { planilla: ["01", "08"], tipo_trabajo: ["averias", "mantenimiento", "alumbrado", "medidores"], equipo: ["camion", "canasta", "pickup", "moto"], disponibilidad: ["vacaciones", "incapacidad", "permiso", "capacitacion"], departamento: ["mantenimiento", "operaciones", "comercial"], permiso_averias: ["atender", "ver", "no"], permiso_guardias: ["si", "no"], permiso_luminarias: ["si", "no"], permiso_medidores: ["si", "no"] };

/**
 * Lo que puede hacer cada técnico: su departamento da la base y la jefatura lo ajusta por persona. La jefatura puede todo.
 * Las mismas reglas están en `logica/permisos.ts` y `session/Permisos.kt`.
 */
const POR_DEPARTAMENTO = {
  mantenimiento: { averias: "atender", guardias: "si", luminarias: "si", medidores: "si" },
  operaciones: { averias: "atender", guardias: "si", luminarias: "no", medidores: "no" },
  comercial: { averias: "ver", guardias: "no", luminarias: "no", medidores: "si" },
};
function permisosDe(u) {
  const base = POR_DEPARTAMENTO[u?.departamento] || POR_DEPARTAMENTO.mantenimiento;
  return Object.fromEntries(Object.entries(base).map(([k, v]) => [k, esJefatura(u) ? (k === "averias" ? "atender" : "si") : u?.[`permiso_${k}`] || v]));
}

/** Copia del perfil para las listas de la jefatura, sin fichas de avisos ni nada interno. */
function fichaDe(u) {
  if (!u || !u.nombre || u.porConfirmar) return null;
  const f = { activo: u.activo !== false, rol: rolDe(u.rol) };
  for (const k of [...DATOS, ...LABORALES, "fotoUrl"]) if (u[k]) f[k] = String(u[k]);
  return f;
}
const rutaDeFicha = (uid, u) => `personal/${claveDeRegion(u)}/${claveDeSubregion(u)}/${uid}`;

/** Limpia lo que llega de la ficha. Devuelve `{ datos }` o `{ error }`. */
function revisarFicha(d) {
  const datos = {};
  for (const k of [...DATOS, ...LABORALES]) if (d?.[k] !== undefined) datos[k] = String(d[k] ?? "").replace(/[\x00-\x1f]+/g, " ").trim().slice(0, 120);
  if (datos.nombre !== undefined && !datos.nombre) return { error: "Falta el nombre." };
  if (datos.cedula !== undefined && plano(datos.cedula).length < 9) return { error: "La cédula debe tener al menos 9 dígitos." };
  if (datos.telefono && datos.telefono.replace(/\D/g, "").length < 8) return { error: "El teléfono debe tener 8 dígitos." };
  for (const [k, l] of Object.entries(LISTAS)) if (datos[k] && !l.includes(datos[k])) return { error: "Hay un dato que no se reconoce." };
  // El correo es el de ingreso: no cambia desde la ficha.
  delete datos.email;
  if (d?.rol !== undefined) datos.rol = rolDe(d.rol);
  return { datos };
}

const TITULOS = {
  nombre: "Nombre", primer_apellido: "Primer apellido", segundo_apellido: "Segundo apellido", cedula: "Cédula", telefono: "Teléfono", region: "Región", subregion: "Subregión", agencia: "Agencia",
  placaVehiculo: "Vehículo", rol: "Rol", planilla: "Planilla", puesto: "Puesto", centro_gestor: "Centro gestor", tipo_trabajo: "Trabajo", equipo: "Equipo", disponibilidad: "Disponibilidad", supervisor_uid: "A cargo de",
  departamento: "Departamento", permiso_averias: "Averías", permiso_guardias: "Guardias", permiso_luminarias: "Luminarias", permiso_medidores: "Medidores",
};
/** Qué cambió, para la bitácora. */
const diferencias = (antes, datos) => Object.keys(TITULOS).filter((k) => datos[k] !== undefined && String(antes?.[k] ?? "") !== String(datos[k] ?? ""))
  .map((k) => ({ campo: TITULOS[k], antes: String(antes?.[k] ?? ""), ahora: String(datos[k] ?? "") }));

/**
 * El lugar de la persona, dentro de su sesión: lo pone solo el servidor y las reglas de cada base lo comparan.
 * Suspendida o por confirmar queda sin lugar: puede leer, no cambiar nada de una agencia.
 */
function lugarDeSesion(u) {
  if (!u || !u.nombre || u.activo === false || u.porConfirmar) return { nivel: 0 };
  const placa = String(u.placaVehiculo || "").toUpperCase().replace(/[^A-Z0-9]/g, "");
  return { nivel: nivel(u.rol), region: claveDeRegion(u), subr: claveDeSubregion(u), ...(u.agencia && { agencia: etiqueta(u.agencia) }), ...(placa && { placa }), ...sesionDePermisos(u) };
}
/** Solo lo que NO puede, para no alargar la sesión. */
const sesionDePermisos = (u) => { const p = permisosDe(u); return { ...(p.averias !== "atender" && { sinAverias: true }), ...(p.guardias === "no" && { sinGuardias: true }), ...(p.luminarias === "no" && { sinLuminarias: true }), ...(p.medidores === "no" && { sinMedidores: true }) }; };
const etiqueta = (v) => String(v ?? "").normalize("NFD").replace(/\p{Mn}+/gu, "").toUpperCase().replace(/[^A-Z0-9]+/g, "_").replace(/^_+|_+$/g, "");

/** Lo que una persona no cambia por su cuenta: su jefatura lo aprueba. */
const DE_LUGAR = ["region", "region_nombre", "subregion", "subregion_nombre", "agencia", "agencia_id", "placaVehiculo"];
/** Quién la resuelve: en la misma subregión, supervisión; en otra, coordinación; en otra región, administración. */
function rutaDeSolicitud(uid, antes, queda, cuentaNueva) {
  const r = claveDeRegion(antes), s = claveDeSubregion(antes);
  if (cuentaNueva || (r === claveDeRegion(queda) && s === claveDeSubregion(queda))) return `${r}/${s}/${uid}`;
  return r === claveDeRegion(queda) ? `${r}/otra/${uid}` : `VARIAS/otra/${uid}`;
}

module.exports = { permisosDe, lugarDeSesion, etiqueta, DE_LUGAR, rutaDeSolicitud, rolDe, nivel, esJefatura, alcanza, administra, alcanceDe, claveDeRegion, claveDeSubregion, fichaDe, rutaDeFicha, revisarFicha, diferencias };
