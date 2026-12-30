// Comprueba las reglas de las bases con personas de distintos lugares. Requiere el emulador de RTDB en el puerto 9000.
// Usa espacios de nombres propios (`reglas-*`): no toca lo que siembran las otras pruebas.
import { readFileSync } from 'node:fs'
const URL_BASE = 'http://127.0.0.1:9000', carpeta = new URL('../rules/', import.meta.url)
const b64 = o => Buffer.from(JSON.stringify(o)).toString('base64url')
/** Una sesión del emulador: sin firma, con los datos que lleva una de verdad. */
const ficha = (uid, datos = {}) => `${b64({ alg: 'none', typ: 'JWT' })}.${b64({ iss: 'https://securetoken.google.com/demo-tecniapp', aud: 'demo-tecniapp', sub: uid, user_id: uid, iat: 1, exp: 4102444800, firebase: { sign_in_provider: 'password', identities: {} }, ...datos })}.`
const pedir = (base, ruta, metodo, cuerpo, quien) => fetch(`${URL_BASE}/${ruta}.json?ns=reglas-${base}${quien ? `&auth=${quien}` : ''}`, {
  method: metodo, body: cuerpo === undefined ? undefined : JSON.stringify(cuerpo), headers: quien === undefined ? {} : {}
})
const dueno = (base, ruta, cuerpo) => fetch(`${URL_BASE}/${ruta}.json?ns=reglas-${base}`, { method: 'PUT', headers: { Authorization: 'Bearer owner' }, body: JSON.stringify(cuerpo) })
let malas = 0, n = 0
const caso = async (texto, si, base, ruta, metodo, cuerpo, quien) => {
  n++
  const r = await pedir(base, ruta, metodo, cuerpo, quien)
  if (r.ok !== si || (!r.ok && r.status !== 401)) { malas++; console.error(`MAL: ${texto} (se esperaba ${si ? 'permitir' : 'negar'}, respondió ${r.status} ${(await r.text()).slice(0, 120)})`) }
}
for (const base of ['usuarios', 'personal', 'materiales', 'ordenes', 'inventario', 'medidores', 'planilla', 'averias', 'luminarias', 'programacion', 'generales', 'localizaciones']) {
  const r = await fetch(`${URL_BASE}/.settings/rules.json?ns=reglas-${base}`, { method: 'PUT', headers: { Authorization: 'Bearer owner' }, body: readFileSync(new URL(`${base}.json`, carpeta)) })
  if (!r.ok) throw new Error(`${base}: ${await r.text()}`)
}
const G = { region: 'HUETAR_ATLANTICA', subr: 'sguapiles', agencia: 'GUACIMO', placa: '103001' }
// De Guácimo, de Cariari (misma subregión), de Siquirres (misma región) y de otra región; supervisión, coordinación y administración.
const tec = ficha('tec', { nivel: 0, ...G }), sup = ficha('sup', { nivel: 1, ...G, placa: undefined }), vecino = ficha('vecino', { nivel: 0, ...G, agencia: 'CARIARI', placa: '103002' })
const siq = ficha('siq', { nivel: 0, region: 'HUETAR_ATLANTICA', subr: 'ssiquirres', agencia: 'SIQUIRRES', placa: '103003' }), supSiq = ficha('supSiq', { nivel: 1, region: 'HUETAR_ATLANTICA', subr: 'ssiquirres', agencia: 'SIQUIRRES' })
const lejos = ficha('lejos', { nivel: 0, region: 'BRUNCA', subr: 'x', agencia: 'BUENOS_AIRES', placa: '900' }), coordLejos = ficha('coordLejos', { nivel: 2, region: 'BRUNCA', subr: 'x' }), coord = ficha('coord', { nivel: 2, region: 'HUETAR_ATLANTICA', subr: 'sguapiles' })
const adm = ficha('adm', { nivel: 3, region: 'BRUNCA', subr: 'x' }), sinLugar = ficha('nadie', { nivel: 0 }), comercial = ficha('com', { nivel: 0, ...G, sinAverias: true, sinGuardias: true, sinLuminarias: true }), operaciones = ficha('ope', { nivel: 0, ...G, sinLuminarias: true, sinMedidores: true })
const LUGARES = { placas: { 103001: { a: 'GUACIMO', s: 'sguapiles', r: 'HUETAR_ATLANTICA' }, 103002: { a: 'CARIARI', s: 'sguapiles', r: 'HUETAR_ATLANTICA' } }, agencias: { GUACIMO: { r: 'HUETAR_ATLANTICA', s: 'sguapiles' }, guacimo: { r: 'HUETAR_ATLANTICA', s: 'sguapiles' } }, subs: { sguapiles: 'HUETAR_ATLANTICA', ssiquirres: 'HUETAR_ATLANTICA', x: 'BRUNCA' } }
await Promise.all(['inventario', 'planilla', 'averias', 'luminarias', 'programacion', 'generales', 'medidores', 'localizaciones'].map(b => dueno(b, 'lugares', LUGARES)))
const perfil = { uid: 'tec', nombre: 'Luis', cedula: '100000001', region: 'R1', region_nombre: 'Huetar', subregion: 'S1', subregion_nombre: 'Guápiles', agencia: 'Guápiles', placaVehiculo: '103001', telefono: '88880001' }
await Promise.all([dueno('usuarios', 'usuarios/tec', perfil), dueno('usuarios', 'usuarios/sup', { ...perfil, uid: 'sup', rol: 'supervisor', activo: true }), dueno('personal', '100000001', { nombre: 'Luis' }), dueno('usuarios', 'idcards/100000001', { uid: 'tec' }), dueno('inventario', 'inventario/103001/1', { cantidadDisponible: 1 })])

// Sin iniciar sesión no se lee ni se escribe nada: el registro pasa por el servidor.
for (const [b, r] of [['personal', ''], ['materiales', ''], ['ordenes', ''], ['inventario', 'inventario'], ['medidores', 'Medidores'], ['usuarios', 'usuarios/tec'], ['usuarios', 'verificationCodes/x'], ['personal', '100000001'], ['personal', 'personal/100000001'], ['usuarios', 'idcards/100000001'], ['usuarios', 'emails/x'], ['usuarios', 'phones/88880001']]) {
  await caso(`sin sesión lee ${b}/${r}`, false, b, r, 'GET')
  await caso(`sin sesión escribe ${b}/${r}`, false, b, `${r || 'x'}/z`, 'PUT', 1)
}
// Con sesión: los catálogos se leen y no se tocan.
for (const b of ['personal', 'materiales', 'ordenes']) { await caso(`lee ${b}`, true, b, '', 'GET', undefined, tec); await caso(`cambia ${b}`, false, b, '100000001/nombre', 'PUT', 'X', tec) }
await caso('descuenta material', true, 'inventario', 'inventario/103001/1/cantidadDisponible', 'PUT', 0, tec)
await caso('borra todo el inventario', false, 'inventario', 'inventario', 'DELETE', undefined, tec)
await caso('borra todos los medidores', false, 'medidores', 'Medidores', 'DELETE', undefined, tec)
await caso('cambia la marca de medidores', false, 'medidores', 'Medidores_meta/x', 'PUT', 1, tec)
await caso('registra un medidor', true, 'medidores', 'Medidores/S_GUAPILES/55', 'PUT', { medidorNumber: '55' }, tec)
// Nadie se da un rol ni toca el perfil de otra persona.
await caso('se da un rol', false, 'usuarios', 'usuarios/tec/rol', 'PUT', 'administrador', tec)
await caso('se da un rol junto con otros datos', false, 'usuarios', 'usuarios/tec', 'PATCH', { telefono: '88880002', rol: 'supervisor' }, tec)
await caso('borra su perfil para rehacerlo', false, 'usuarios', 'usuarios/tec', 'DELETE', undefined, tec)
await caso('una cuenta nueva llega con rol', false, 'usuarios', 'usuarios/nue', 'PUT', { ...perfil, uid: 'nue', rol: 'admin' }, ficha('nue', { nivel: 0 }))
await caso('una cuenta nueva sin rol', true, 'usuarios', 'usuarios/nue', 'PUT', { ...perfil, uid: 'nue', rol: '' }, ficha('nue', { nivel: 0 }))
await Promise.all(['bla', 'ble'].map(u => dueno('usuarios', `usuarios/${u}`, null)))
await caso('una cuenta sin perfil deja uno en blanco', true, 'usuarios', 'usuarios/bla', 'PUT', { uid: 'bla', nombre: '', cedula: '', telefono: '', region: '', rol: '' }, ficha('bla', { nivel: 0 }))
await caso('y después lo completa, con DIMEX y teléfono con guion', true, 'usuarios', 'usuarios/bla', 'PUT', { ...perfil, uid: 'bla', cedula: '155812345678', telefono: '8765-1234', rol: '' }, ficha('bla', { nivel: 0 }))
await caso('ya completo, no cambia de región', false, 'usuarios', 'usuarios/bla', 'PATCH', { region: 'R9' }, ficha('bla', { nivel: 0 }))
await caso('una cédula con letras', false, 'usuarios', 'usuarios/ble', 'PUT', { ...perfil, uid: 'ble', cedula: 'ABC123456', rol: '' }, ficha('ble', { nivel: 0 }))
await caso('cambia el perfil de otra persona', false, 'usuarios', 'usuarios/sup/telefono', 'PUT', '88880009', tec)
await caso('lee el perfil de otra persona', false, 'usuarios', 'usuarios/sup', 'GET', undefined, tec)
await caso('cambia su teléfono y manda el resto igual', true, 'usuarios', 'usuarios/tec', 'PATCH', { telefono: '88880003', region: 'R1', placaVehiculo: '103001', password: null }, tec)
await caso('guarda su aviso', true, 'usuarios', 'usuarios/tec', 'PATCH', { notificationEnabled: true, fcmToken: 'x' }, tec)
await caso('la jefatura cambia su teléfono', true, 'usuarios', 'usuarios/sup/telefono', 'PUT', '88880004', sup)
await caso('la jefatura se pasa de región', false, 'usuarios', 'usuarios/sup', 'PATCH', { region: 'R2', region_nombre: 'Brunca' }, sup)
await caso('borra que está suspendida', false, 'usuarios', 'usuarios/sup/activo', 'DELETE', undefined, sup)
await caso('pone un código de verificación', false, 'usuarios', 'verificationCodes/a', 'PUT', { code: '123456', createdAt: 1, expiresAt: 2 }, tec)
// ─── Por lugar: [texto, base, ruta, método, cuerpo, quiénes sí, quiénes no] ───
await Promise.all([dueno('generales', 'vehiculos/n1', null), dueno('generales', 'vehiculos/n2', null)])
await Promise.all([
  dueno('averias', 'averias/A1', { region: 'Huetar Atlántica', estado: 'Pendiente', lastUpdated: 1, prueba: true }), dueno('averias', 'averias/A2', { region: 'Brunca', estado: 'Pendiente', vehiculoAsignado: '900' }), dueno('averias', 'zonas/GUACIMO', { nombre: 'G', diaDesde: 1, nocheDesde: 2, updatedAt: 1, emergencia: { hasta: Date.now() + 3600000, motivo: 'x' } }), dueno('averias', 'averias/A3', { region: 'No registra', estado: 'Pendiente' }),
  dueno('averias', 'averias/A4', { region: 'Brunca', estado: 'Pendiente' }), dueno('averias', 'averias/A5', { region: 'Brunca', estado: 'Pendiente' }), dueno('averias', 'averias/A6', { region: 'Huetar Atlántica', estado: 'Pendiente', vinculadaA: 'A7' }), dueno('averias', 'averias/A7', { region: 'Huetar Atlántica', estado: 'Resuelta', atendidoPorUid: 'ana' }), dueno('averias', 'indice/GUACIMO', { A5: 1 }),
  dueno('planilla', 'gastos/103001/AV_1', { uid: 'ana', nombre: 'A', estado: 'APROBADO', referencia: 'r', en: 1 }), dueno('localizaciones', 'Localizaciones/10', { calle: 1, subregion: 'S.GUAPILES' }),
  dueno('generales', 'vehiculos/103001', { placa: '103001', agencia: 'Guácimo', subregion: 'S.GUAPILES', kmActual: 10 }),
  dueno('planilla', 'planillas/sguapiles/2026-12-28/tec/datos', { estado: 'ENVIADA', updatedAt: 5 }), dueno('planilla', 'solicitudes/HUETAR_ATLANTICA/sguapiles/tec', { uid: 'tec' }),
  dueno('programacion', 'programaciones/S_GUAPILES/v1/p1', { programacionId: 'p1', vehiculoId: 'v1', localizacion: 'x', estado: 'PENDIENTE', supervisorId: 'sup', fechaAsignacion: 1, updatedAt: 1 })
])
const lum = { id: 1, localizacion: 'x', estado: 'PENDIENTE', fechaRegistro: 1 }, orden = uid => ({ programacionId: 'p9', vehiculoId: 'v1', localizacion: 'x', estado: 'PENDIENTE', supervisorId: uid, fechaAsignacion: 1, updatedAt: 1 })
const guardia = { inicio: '2026-12-28', cadaSemanas: 2, dias: 7, relevo: 1 }
/** En un cuerpo, la persona que hace la llamada. */
const YO = '{yo}', conYo = (c, q) => (c === undefined ? c : JSON.parse(JSON.stringify(c).replaceAll(YO, nombres.get(q))))
const nombres = new Map(Object.entries({ comercial, operaciones, tec, sup, vecino, siq, supSiq, lejos, coordLejos, coord, adm, sinLugar }).map(([k, v]) => [v, k]))
for (const [texto, base, ruta, metodo, cuerpo, si, no] of [
  ['material de un camión', 'inventario', 'inventario/103001/1/cantidadDisponible', 'PUT', 3, [tec, sup, coord, adm], [vecino, siq, supSiq, lejos, coordLejos, sinLugar]],
  ['material de un camión sin lugar conocido', 'inventario', 'inventario/zzz/1', 'PUT', { a: 1 }, [adm], [tec, sup, coord, sinLugar]],
  ['cargar el inventario completo de un camión', 'inventario', 'inventario/103001', 'PUT', { 1: { cantidadDisponible: 3 } }, [tec, sup], [vecino, lejos]], ['vaciar un camión de una vez', 'inventario', 'inventario/103001', 'DELETE', undefined, [], [tec, sup, coord, adm]],
  ['quitar un material', 'inventario', 'inventario/103001/2', 'PUT', null, [tec, sup], [vecino, lejos]],
  ['kilometraje', 'generales', 'vehiculos/103001/kmActual', 'PUT', 12, [tec, sup, coord, adm], [vecino, siq, lejos, sinLugar]],
  ['mantenimiento', 'generales', 'vehiculo_mantenimiento/103001/2026-12-28/Aceite', 'PUT', { km: 1 }, [tec, sup], [vecino, supSiq, coordLejos, sinLugar]],
  ['pasar un camión a otra agencia', 'generales', 'vehiculos/103001/agencia', 'PUT', 'Cariari', [sup, coord, adm], [tec, vecino, supSiq, coordLejos]],
  ['llevarse un camión a otra subregión', 'generales', 'vehiculos/103001/subregion', 'PUT', 'S.SIQUIRRES', [], [tec, sup, supSiq, coordLejos]],
  ['agregar un camión', 'generales', 'vehiculos/n1', 'PATCH', { placa: 'n1', subregion: 'S.GUAPILES' }, [sup, adm], [tec, supSiq, coordLejos]], ['agregar otro camión', 'generales', 'vehiculos/n2', 'PATCH', { placa: 'n2', subregion: 'S.GUAPILES' }, [coord], []],
  ['agencias', 'generales', 'agencias/0/nombre', 'PUT', 'X', [], [tec, sup, coord, adm]], ['jefaturas', 'generales', 'jefaturas/agencias/GUACIMO', 'PUT', { nombre: 'X' }, [], [tec, sup, coord]],
  ['calles', 'localizaciones', 'Localizaciones/9', 'PUT', { calle: 1 }, [sup, adm], [tec, sinLugar]], ['borrar todas las calles', 'localizaciones', 'Localizaciones', 'DELETE', undefined, [], [tec, sup, adm]],
  ['atender una avería', 'averias', 'averias/A1', 'PATCH', { estado: 'En atención', lastUpdated: 2 }, [tec, operaciones, vecino, siq, sup, coord, adm], [comercial, lejos, coordLejos, sinLugar]],
  ['unir dos averías', 'averias', 'averias/A1', 'PATCH', { vinculadaA: 'A2', unionJson: '{"p":"Luis"}' }, [tec, sup], [comercial, lejos, sinLugar]], ['unir una avería consigo misma', 'averias', 'averias/A1/vinculadaA', 'PUT', 'A1', [], [tec, sup]],
  ['unir a una avería que no existe', 'averias', 'averias/A1/vinculadaA', 'PUT', 'NOEXISTE', [], [tec, sup]], ['separar una avería', 'averias', 'averias/A1/vinculadaA', 'PUT', null, [tec, sup], [lejos]],
  ['cambiar de región una avería', 'averias', 'averias/A1/region', 'PUT', 'Brunca', [], [tec, sup, coord]], ['marcar una avería como prueba', 'averias', 'averias/A2/prueba', 'PUT', true, [], [lejos, coordLejos]],
  ['avería asignada a su camión', 'averias', 'averias/A2/estado', 'PUT', 'Asignada', [lejos, coordLejos], [tec, sup]], ['avería sin región', 'averias', 'averias/A3/estado', 'PUT', 'Asignada', [tec, lejos], [sinLugar]],
  ['zona de atención', 'averias', 'zonas/GUACIMO', 'PUT', { nombre: 'Guácimo', diaDesde: 1, nocheDesde: 2, updatedAt: 1, actualizadaPor: YO, emergencia: { hasta: Date.now() + 3600000, motivo: 'x' } }, [sup, coord, adm], [tec, supSiq, coordLejos]],
  ['zona a nombre de otra persona', 'averias', 'zonas/GUACIMO', 'PUT', { nombre: 'Guácimo', diaDesde: 1, nocheDesde: 2, updatedAt: 1, actualizadaPor: 'otra' }, [], [sup, coord, adm]],
  ['luminarias de una agencia', 'luminarias', 'luminarias/guacimo/pendientes/1', 'PUT', lum, [tec, sup, coord, adm], [comercial, operaciones, vecino, siq, lejos, supSiq, coordLejos, sinLugar]],
  ['guardia de un camión', 'planilla', 'guardias/103001', 'PUT', guardia, [tec, operaciones, sup, coord, adm], [comercial, vecino, siq, supSiq, coordLejos, sinLugar]],
  ['reglas de horas', 'planilla', 'parametros/sguapiles', 'PUT', { entrada: 1 }, [sup, coord, adm], [tec, supSiq, coordLejos]],
  ['ver planillas', 'planilla', 'planillas/sguapiles', 'GET', undefined, [sup, coord, adm], [tec, supSiq, coordLejos]],
  ['ver solicitudes de su subregión', 'planilla', 'solicitudes/HUETAR_ATLANTICA/sguapiles', 'GET', undefined, [], [tec, supSiq]],
  ['escribir una solicitud a mano', 'planilla', 'solicitudes/HUETAR_ATLANTICA/sguapiles/tec', 'PUT', { uid: 'tec' }, [], [tec, sup, adm]],
  ['medidores de su subregión', 'medidores', 'Medidores/S_GUAPILES/56', 'PUT', { medidorNumber: '56' }, [tec, comercial, sup, coord, adm], [operaciones, siq, lejos, sinLugar]],
  ['medidores con el nombre largo de la subregión', 'medidores', 'Medidores/SubRegion%20Guapiles/56', 'PUT', { medidorNumber: '56' }, [tec, comercial, sup, coord, adm], [operaciones, siq, lejos, sinLugar]],
  ['avanzar una orden', 'programacion', 'programaciones/S_GUAPILES/v1/p1', 'PATCH', { estado: 'REALIZADA' }, [tec, sup, coord, adm], [siq, supSiq, coordLejos, sinLugar]],
  ['medidores de otra región', 'medidores', 'Medidores/S_GUAPILES/57', 'PUT', { medidorNumber: '57' }, [], [coordLejos]], ['borrar los medidores de una subregión', 'medidores', 'Medidores/S_GUAPILES', 'DELETE', undefined, [], [tec, sup, coord, adm]], ['quitar un medidor', 'medidores', 'Medidores/S_GUAPILES/56', 'DELETE', undefined, [tec], [siq, lejos]],
  ['calle de su región', 'localizaciones', 'Localizaciones/10', 'PATCH', { calle: 2, subregion: 'S.GUAPILES' }, [sup, supSiq, coord, adm], [tec, coordLejos]], ['llevarse una calle a otra región', 'localizaciones', 'Localizaciones/10/subregion', 'PUT', 'X', [], [sup, coordLejos]],
  ['avería de otra región sin emergencia para ella', 'averias', 'averias/A4/estado', 'PUT', 'Resuelta', [lejos], [siq, tec]], ['avería con la emergencia abierta', 'averias', 'averias/A5/estado', 'PUT', 'Asignada', [tec, lejos], [siq]],
  ['un estado inventado', 'averias', 'averias/A1/estado', 'PUT', 'Cualquiera', [], [tec, sup, adm]], ['atender a su nombre', 'averias', 'averias/A1', 'PATCH', { estado: 'Resuelta', atendidoPorUid: YO }, [tec, vecino, sup], [lejos]],
  ['cerrar una avería unida con quien atendió la principal', 'averias', 'averias/A6', 'PATCH', { estado: 'Resuelta', atendidoPorUid: 'ana' }, [tec], [lejos]],
  ['atender a nombre de otra persona', 'averias', 'averias/A7/atendidoPorUid', 'PUT', 'otra', [], [tec, vecino]], ['la jefatura corrige quién atendió', 'averias', 'averias/A7/atendidoPorUid', 'PUT', 'otra', [sup, coord], []],
  ['cambiar el gasto de otra persona', 'planilla', 'gastos/103001/AV_1', 'PUT', { uid: YO, nombre: 'T', estado: 'RETIRADO', referencia: 'r', en: 2, materiales: [{ codigo: '1', cantidad: 9 }] }, [], [tec, vecino]],
  ['volver a pedir la aprobación de un gasto', 'planilla', 'gastos/103001/AV_1', 'PUT', { uid: YO, nombre: 'T', estado: 'POR_APROBAR', referencia: 'r', en: 2, materiales: [{ codigo: '1', cantidad: 9 }] }, [vecino], [sinLugar]],
  ['dar por aprobado un gasto', 'planilla', 'gastos/103001/AV_1/estado', 'PUT', 'APROBADO', [], [tec, sup, adm]],
  ['material de su labor', 'planilla', 'gastos/103001/LA_tec_1', 'PUT', { uid: YO, nombre: 'T', estado: 'RETIRADO', referencia: 'r', en: 2, materiales: [{ codigo: '1', cantidad: 9 }] }, [tec], [vecino, sup]],
  ['revisar la planilla de otra persona', 'planilla', 'planillas/sguapiles/2026-12-27/tec/revision', 'PUT', { estado: 'DEVUELTA', porUid: YO, version: 1 }, [sup, coord, adm], [tec, supSiq, coordLejos]],
  ['si el ICE responde', 'planilla', 'fuenteIce', 'GET', undefined, [sup, coord, adm], [tec, sinLugar]],
  ...[['averias', 'averias'], ['averias', 'zonas'], ['averias', 'red/0483'], ['averias', 'puntos/0483'], ['averias', 'indice/GUACIMO'], ['averias', 'resumenes'], ['inventario', 'inventario'], ['medidores', 'Medidores'], ['personal', ''], ['luminarias', 'luminarias'], ['programacion', 'programaciones/S_GUAPILES'], ['planilla', 'colaboraciones/103001'], ['planilla', 'gastos/103001'], ['planilla', 'descargos/103001'], ['planilla', 'cuadrillas/103001/2026-12-28'], ['planilla', 'ordenesAveria/sguapiles/1']].map(([b, r]) => [`leer ${b}/${r}`, b, r, 'GET', undefined, [tec, sup, adm], [sinLugar]]),
  ['lugares', 'inventario', 'lugares/placas/zzz', 'PUT', { a: 'GUACIMO' }, [], [tec, sup, coord, adm]]
]) { for (const q of si) await caso(`${texto} (${nombres.get(q)})`, true, base, ruta, metodo, conYo(cuerpo, q), q); for (const q of no) await caso(`${texto} (${nombres.get(q)})`, false, base, ruta, metodo, conYo(cuerpo, q), q) }
for (const [q, uid, si] of [[sup, 'sup', true], [tec, 'tec', false], [supSiq, 'supSiq', false], [coord, 'coord', true]]) await caso(`crear una orden (${uid})`, si, 'programacion', 'programaciones/S_GUAPILES/v1/p9', 'PUT', orden(uid), q), await dueno('programacion', 'programaciones/S_GUAPILES/v1/p9', null)
// Nadie se aprueba lo suyo.
const dia = '2026-12-26', planilla = (uid, q, estado, si, texto) => caso(texto, si, 'planilla', `planillas/sguapiles/${dia}/${uid}/datos`, 'PUT', { estado, updatedAt: 9 }, q)
await planilla('tec', tec, 'ENVIADA', true, 'envía su planilla'); await planilla('tec', tec, 'APROBADA', false, 'envía su planilla ya aprobada'); await planilla('nadie', sinLugar, 'ENVIADA', false, 'envía planilla sin estar aprobada')
for (const [q, uid] of [[sup, 'sup'], [coord, 'coord'], [adm, 'adm']]) await caso(`aprueba su propia planilla (${uid})`, false, 'planilla', `planillas/sguapiles/${dia}/${uid}/revision`, 'PUT', { estado: 'APROBADA', porUid: uid, version: 1 }, q)
await caso('ve si su cédula quedó anotada', true, 'usuarios', 'idcards/100000001', 'GET', undefined, tec); await caso('ve de quién es otra cédula', false, 'usuarios', 'idcards/100000001', 'GET', undefined, sup)
// El propio lugar no se cambia: se solicita.
for (const c of [{ placaVehiculo: '103002' }, { agencia: 'Cariari' }, { region: 'R2' }, { porConfirmar: false }, { permiso_averias: 'atender' }, { departamento: 'operaciones' }, { planilla: '01' }, { cedula: '200000002' }]) await caso(`se cambia ${Object.keys(c)[0]}`, false, 'usuarios', 'usuarios/tec', 'PATCH', c, tec)
await caso('una cuenta nueva se confirma sola', false, 'usuarios', 'usuarios/nue2', 'PUT', { ...perfil, uid: 'nue2', creadaPor: 'x' }, ficha('nue2'))
console.log(malas ? `${malas} de ${n} mal` : `bien: ${n} casos`)
process.exitCode = malas ? 1 : 0
