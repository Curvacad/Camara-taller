/* Planta 0.5: pantallas y pasos. La parte nativa (objeto Nativo) solo pone la cámara y el AR. */
'use strict';
const $ = id => document.getElementById(id), N = window.Nativo;
const TIPOS = { puerta: 'Puerta', ventana: 'Ventana', enchufe: 'Enchufe' };
const POR_DEFECTO = { puerta: [.8, 2.05, 0], ventana: [1.2, 1.2, .95], enchufe: [.08, .08, .3] };
let H = null, pila = [], sel = null, pantalla = 'inicio', en3D = false, visor = null;
window.insetsNativos = (a, b) => { document.documentElement.style.setProperty('--ar', a + 'px'); document.documentElement.style.setProperty('--ab', b + 'px'); setTimeout(ponerLupa, 0); };

let avisoT;
function avisar(t, ms = 3200) { $('aviso').textContent = t; $('aviso').hidden = false; clearTimeout(avisoT); avisoT = setTimeout(() => { $('aviso').hidden = true; }, ms); }
function ir(p) {
  pantalla = p; ['inicio', 'ar', 'plano', 'foto', 'ajuste'].forEach(s => { $(s).hidden = s !== p; });
  N.habitacion(H ? H.id : ''); N.ar(p === 'ar'); if (p !== 'ar') N.dibujar('[]'); ponerLupa();
}
function boton(t, f, c = '') { const b = document.createElement('button'); b.className = 'b ' + c; b.textContent = t; b.onclick = f; return b; }
/* Paso para deshacer. movida: esquina cuyo punto en el AR cambia; las demás conservan el que tengan. */
const foto1 = movida => { pila.push({ s: JSON.stringify(H), movida }); if (pila.length > 80) pila.shift(); };
const guardar = () => { if (H) N.guardar(H.id, JSON.stringify(H)); };
const nuevoId = l => l + (H.n = (H.n || 0) + 1);
const vivo = () => !!H && H.mundo === N.mundo();
const esq = id => H.esquinas.find(e => e.id === id), hueco = id => H.huecos.find(o => o.id === id), mueble = id => H.muebles.find(o => o.id === id);

/* ================= Inicio ================= */
function inicio() {
  H = null; sel = null; ir('inicio'); const l = $('lista'); l.textContent = '';
  JSON.parse(N.lista()).map(s => { try { return JSON.parse(s); } catch (_) { return null; } }).filter(h => h && h.esquinas).sort((a, b) => b.creada - a.creada).forEach(h => {
    const d = document.createElement('div'); d.className = 'it';
    const a = document.createElement('button'); a.className = 'a'; a.textContent = h.nombre;
    const s = document.createElement('small'); s.textContent = h.cerrada ? `${G.m(G.superficie(h))} m² · ${new Date(h.creada).toLocaleDateString('es')}` : 'Suelo sin terminar'; a.append(s);
    a.onclick = () => abrir(h);
    const x = document.createElement('button'); x.className = 'x'; x.textContent = '✕'; x.setAttribute('aria-label', 'Borrar ' + h.nombre);
    x.onclick = () => { if (x.classList.contains('seg')) { N.borrar(h.id); inicio(); } else { x.classList.add('seg'); x.textContent = 'Borrar'; setTimeout(() => { x.classList.remove('seg'); x.textContent = '✕'; }, 3000); } };
    d.append(a, x); l.append(d);
  });
}
function abrir(h) {
  H = h; H.muebles = H.muebles || []; pila = []; sel = null;
  if (h.cerrada) return aPlano();
  if (vivo()) return aCamara('suelo');
  if (h.esquinas.length >= 3 && !G.seCruza(G.pts(h))) { h.cerrada = true; avisar('Se cerró el suelo con las esquinas que había'); return aPlano(); }
  avisar('Se quedó a medias: hay que empezar de nuevo');
}
$('nueva').onclick = () => {
  const n = JSON.parse(N.lista()).length + 1;
  H = { v: 1, id: 'h' + Date.now(), nombre: 'Habitación ' + n, creada: Date.now(), esquinas: [], fijas: {}, huecos: [], muebles: [], alto: 0, altoFijo: false, escuadra: null, cerrada: false, editado: false, y: null, mundo: N.mundo(), n: 0 };
  pila = []; aCamara('suelo');
};

/* ================= Cámara ================= */
let fase = 'suelo', tipo = 'puerta', ini = null, tapada = null, mover = null, recien = null;
let bajo = 0;
let reco = null, HA = null, Esc = 1, aj = null;
let C = null, muestras = [], rayo = null, congelado = null;
/* Al volver desde la planta se pasa siempre por recolocar; `luego` es la esquina que se quería apuntar. */
function aCamara(f, luego) {
  fase = f; ini = tapada = mover = recien = null; reco = f === 'recolocar' ? empezarReco(luego) : null; muestras = []; rayo = null; C = null; ir('ar'); botonesAR();
}
function ponerLupa() {
  if (pantalla !== 'ar') return N.lupa(0, 0, 0, 0, 1);
  const r = $('lupa').getBoundingClientRect(); N.lupa(r.left, r.top, r.width, r.height, 4);
}
/* Encaje entre el AR y la planta, con las esquinas que se marcaron de verdad. */
const buenas = sin => { const l = H.esquinas.filter(e => !e.nueva && e.id !== sin); return l.length > 1 ? l : H.esquinas.filter(e => e.id !== sin); };
const aPlanta = sin => { const l = buenas(sin); return G.encaje(l.map(e => e.ar), l.map(e => e.p)); };
const escala = () => H.editado ? aPlanta().s : 1;
/* HA es la planta tal como está ahora, ya corregida, puesta en coordenadas del AR. Esc: metros de planta por metro del AR. */
function mapear() {
  if (aj && aj.f) { HA = { f: aj.f, esquinas: H.esquinas.map(e => ({ id: e.id, p: aj.f(e.p) })) }; Esc = 1 / aj.f.s; return; } // sobre la imagen congelada el encaje no cambia
  if (!H.editado) { HA = { esquinas: H.esquinas.map(e => ({ id: e.id, p: e.ar })) }; Esc = 1; return; }
  const l = buenas(), f = G.encaje(l.map(e => e.p), l.map(e => e.ar)); HA = { f, esquinas: H.esquinas.map(e => ({ id: e.id, p: f(e.p) })) }; Esc = 1 / f.s;
}
const arPts = () => HA.esquinas.map(e => e.p), paredAR = id => G.pared(HA, id);
const anclar = e => { delete e.off; N.ancla(e.id, e.ar[0], H.y, e.ar[1]); };

/* Llega de la parte nativa en cada imagen: posición y dirección de la cámara, altura del suelo y anclas. */
window.cuadro = o => {
  if (pantalla !== 'ar' || !H) return;
  C = o;
  if (o.a && vivo()) { const l = Object.values(o.a); if (l.length) H.y = l.reduce((s, a) => s + a[1], 0) / l.length; }
  if (o.a) for (const id in o.a) { const e = esq(id); if (e && !e.nueva && vivo()) { const f = e.off || [0, 0]; e.ar = [o.a[id][0] + f[0], o.a[id][2] + f[1]]; if (!H.editado) e.p = e.ar.slice(); } }
  o.lejos = !o.k && fase !== 'recolocar' && vivo() && o.n > 0 && !o.t; // hay referencias, pero el AR aún no las reconoce
  if (o.k || o.lejos) { rayo = null; muestras = []; } else {
    const t = performance.now(); muestras.push({ t, p: o.p, d: o.d }); while (muestras.length > 1 && t - muestras[0].t > 220) muestras.shift();
    rayo = media(o);
  }
  // Aparece un suelo claramente más bajo que el usado (era una mesa o un sofá): se corrige lo ya marcado.
  bajo = fase === 'suelo' && !mover && !o.k && H.y != null && H.esquinas.length && o.s != null && o.s < H.y - .1 ? bajo + 1 : 0;
  if (bajo > 15) { bajo = 0; if (H.esquinas.every(e => e.ojo && e.sy != null)) { rehacerSuelo(o.s); tapada = null; guardar(); botonesAR(); avisar('He encontrado el suelo de verdad, más abajo, y he corregido las esquinas', 5000); } else avisar('El suelo está más abajo de lo que creía. Deshaz las esquinas y repítelas', 5000); }
  pasoAR();
};
/* Con el móvil quieto se promedian las últimas lecturas; en movimiento manda la última. */
function media(o) {
  if (muestras.some(m => m.d[0] * o.d[0] + m.d[1] * o.d[1] + m.d[2] * o.d[2] < Math.cos(.6 * Math.PI / 180))) return { p: o.p, d: o.d };
  const m = c => [0, 1, 2].map(i => muestras.reduce((s, x) => s + x[c][i], 0) / muestras.length), d = m('d'), L = Math.hypot(...d);
  return { p: m('p'), d: d.map(v => v / L) };
}
const suelo = () => { const s = C && C.s != null ? C.s : null; return fase === 'recolocar' ? s : fase === 'suelo' && !mover && (H.y == null || (s != null && Math.abs(s - H.y) < .1)) ? s : H.y; };

/* Punto al que se apunta, según el paso. */
function objetivo(r = rayo) {
  if (!r) return null; mapear();
  const y = suelo(); if (y == null) return null;
  const pl = (q, n) => { const p = G.enPlano(r.p, r.d, q, n); return p && Math.hypot(p[0] - r.p[0], p[2] - r.p[2]) < 15 ? { p, q, n } : null; };
  if (mover) {
    if (mover.tipo === 'esquina') return r.d[1] > 0 && H.alto ? pl([0, y + H.alto / Esc, 0], [0, 1, 0]) : pl([0, y, 0], [0, 1, 0]);
    const w = paredAR(hueco(mover.id).pared), k = G.planoPared(w.a, w.b, y); return conUV(pl(k.q, k.n), w, y);
  }
  if (fase === 'suelo' || fase === 'recolocar') return pl([0, y, 0], [0, 1, 0]);
  if (fase === 'huecos' && ini) { const w = paredAR(ini.pared), k = G.planoPared(w.a, w.b, y); return conUV(pl(k.q, k.n), w, y); }
  const h = G.paredEnRayo(r.p, r.d, arPts(), y); if (!h || (fase === 'huecos' && (h.v < -.1 || h.v > H.alto / Esc + .1))) return null;
  const e = H.esquinas[h.i], w = paredAR(e.id), k = G.planoPared(w.a, w.b, y);
  return { p: h.p, q: k.q, n: k.n, u: h.u, v: h.v, pared: e.id, L: h.L };
}
function conUV(o, w, y) {
  if (!o) return null;
  o.u = Math.min(Math.max((o.p[0] - w.a[0]) * w.d[0] + (o.p[2] - w.a[1]) * w.d[1], 0), w.L); o.v = Math.min(Math.max(o.p[1] - y, 0), H.alto / Esc); o.L = w.L;
  o.p = [w.a[0] + w.d[0] * o.u, y + o.v, w.a[1] + w.d[1] * o.u]; return o;
}
/* Todos los puntos marcados, para ajustarlos. lado: qué borde del hueco mueve cada uno. */
function agarres() {
  mapear(); if (H.y == null) return [];
  const y = H.y, s = Esc, l = HA.esquinas.map(e => ({ tipo: 'esquina', id: e.id, p: [e.p[0], y, e.p[1]] }));
  if (H.cerrada && H.alto) HA.esquinas.forEach(e => l.push({ tipo: 'techo', id: e.id, p: [e.p[0], y + H.alto / s, e.p[1]] }));
  H.huecos.forEach(o => { const w = paredAR(o.pared), u = o.t * w.L; (o.tipo === 'enchufe' ? [[0, 0]] : [[-1, -1], [1, -1], [1, 1], [-1, 1]]).forEach(c => {
    const a = u + c[0] * o.w / 2 / s, v = (o.y + o.h / 2 + c[1] * o.h / 2) / s; l.push({ tipo: 'hueco', id: o.id, lado: c, p: [w.a[0] + w.d[0] * a, y + v, w.a[1] + w.d[1] * a] }); }); });
  return l;
}
const mismo = (a, b) => !!a && !!b && a.tipo === b.tipo && a.id === b.id && String(a.lado) === String(b.lado);

const ROJO = '#ff6b5e', NARANJA = '#ffb02e', BLANCO = '#ffffff', VERDE = '#4cd07d';
function pasoAR() {
  mapear();
  const o = objetivo(), y = suelo();
  let t = '', s = '', lee = '', mal = false; const d = [], u = H.esquinas[H.esquinas.length - 1], s1 = Esc, E = HA.esquinas;
  const L = (a, b, c = BLANCO, w = 3, g = 0) => d.push(['l', ...a, ...b, c, w, g]), P = (p, c = BLANCO, r = 6) => d.push(['p', ...p, c, r]), T = (p, x) => d.push(['t', ...p, x]);
  const v3 = (q, h = 0) => [q[0], y + h, q[1]], med = (a, b) => [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
  if (!C || C.k) { mal = true; [t, s] = C ? ({ luz: ['Falta luz', 'Enciende las luces de la habitación'], rapido: ['Más despacio', 'Mueve el móvil con calma'], liso: ['Apunta a una zona con más detalle', 'Una pared lisa no da referencias'], camara: ['No se puede abrir la cámara', C.e || ''] }[C.k] || ['Mueve el móvil despacio de lado a lado', 'Buscando la posición']) : ['Preparando la cámara', '']; }
  else if (C.lejos) { mal = true; t = 'Ubicándome'; s = 'Enfoca las esquinas. Si tarda, pulsa Recolocar'; }
  else if (y == null) { mal = true; t = 'Apunta al suelo y muévete despacio'; s = 'Buscando el suelo'; }
  else {
    const n = H.esquinas.length, alto = H.alto / s1;
    if (fase !== 'recolocar') E.forEach((e, i) => {
      if (i === n - 1 && !H.cerrada) return;
      const b = E[(i + 1) % n];
      L(v3(e.p), v3(b.p));
      if (H.cerrada && alto && fase !== 'alto') { L(v3(e.p, alto), v3(b.p, alto), BLANCO, 2); L(v3(e.p), v3(e.p, alto), BLANCO, 2); }
      if (fase !== 'huecos') T(v3(med(e.p, b.p)), G.m(G.dist(e.p, b.p) * s1));
    });
    if (fase !== 'recolocar') H.huecos.forEach(q => { const w = paredAR(q.pared), a = q.t * w.L - q.w / 2 / s1, b = a + q.w / s1, r = [[a, q.y], [b, q.y], [b, q.y + q.h], [a, q.y + q.h]].map(([m, k]) => [w.a[0] + w.d[0] * m, y + k / s1, w.a[1] + w.d[1] * m]); d.push(['f', VERDE, .25, ...r.flat()]); r.forEach((p, i) => L(p, r[(i + 1) % 4], VERDE)); });
    if (fase === 'huecos' && HA.f) H.muebles.forEach(m => { const v = G.vertices(G.base(H, m)).map(HA.f), a = v.map(q => v3(q, m.y / s1)), b = v.map(q => v3(q, (m.y + m.h) / s1)); d.push(['f', '#c3c1bc', .3, ...b.flat()]); a.forEach((q, i) => { const j = (i + 1) % 4; L(q, a[j], '#c3c1bc', 2); L(b[i], b[j], '#c3c1bc', 2); L(q, b[i], '#c3c1bc', 2); }); });
    if (fase !== 'recolocar') E.forEach(e => P(v3(e.p), mover && mover.id === e.id ? NARANJA : (esq(e.id).err || 0) > LEJOS && !H.editado ? ROJO : BLANCO, 8));
    if (o && fase !== 'repaso') P(o.p, NARANJA, 5);
    if (mover) {
      t = 'Apunta al sitio correcto'; s = mover.tipo === 'esquina' ? (H.alto ? 'En el suelo, o en la misma esquina del techo si hay un mueble' : 'En el suelo, y pulsa Poner aquí') : 'Y pulsa Poner aquí';
      if (o && mover.tipo === 'esquina') { const i = H.esquinas.findIndex(e => e.id === mover.id), a = E[(i + n - 1) % n], b = E[(i + 1) % n], q = [o.p[0], o.p[2]]; if (n > 1) { [a, b].forEach(k => { L(v3(q), v3(k.p), NARANJA, 3, 1); }); lee = [a, b].filter((k, j) => j === 0 || k !== a).map(k => G.m(G.dist(q, k.p) * s1)).join(' · ') + ' m'; } }
    } else if (fase === 'suelo') {
      if (tapada) {
        const f = tapada.length; tapada.forEach(p => P(v3(p), NARANJA, 5));
        t = f < 2 ? (f === 0 ? 'Primera pared: marca un punto' : 'Marca otro punto de esa misma pared') : f === 2 ? 'Pared siguiente: marca un punto' : 'Marca otro punto de esa pared';
        s = 'Donde se vea la línea entre pared y suelo';
        if (f % 2 && o) L(v3(tapada[f - 1]), o.p, NARANJA, 3, 1);
      } else {
        t = n ? 'Apunta a la siguiente esquina' : 'Apunta a una esquina del suelo'; s = n ? 'Sigue siempre el mismo sentido' : 'Donde se juntan las dos paredes y el suelo';
        if (n >= 3) s = 'Cuando estén todas, pulsa Suelo hecho';
        if (o && u) { L(v3(u.ar), o.p, NARANJA, 4); lee = G.m(G.dist(u.ar, [o.p[0], o.p[2]])) + ' m'; if (n >= 2) L(o.p, v3(H.esquinas[0].ar), BLANCO, 2, 1); }
      }
      if (!o) { s = 'Baja la cruz hasta el suelo'; }
    } else if (fase === 'recolocar') {
      t = reco.a ? 'Ahora, a la otra esquina naranja' : reco.id === H.esquinas[0].id ? 'Apunta a la primera esquina' : 'Apunta a la esquina naranja del plano'; s = reco.a ? 'La planta gira contigo hasta que cuadre' : 'La naranja del plano. Si está tapada, toca otra';
      // Con una esquina puesta, la planta gira con la puntería; antes, se enseña dónde cree el AR que está.
      const de = id => E.find(e => e.id === id).p, M = reco.a && o ? G.recolocar(de(reco.a.id), de(reco.id), reco.a.q, [o.p[0], o.p[2]], true) : null, k = q => M ? [M.c * q[0] - M.k * q[1] + M.x, M.k * q[0] + M.c * q[1] + M.z] : q;
      if (M || (!reco.a && yaCuadra())) { const c = M ? BLANCO : '#ffffff88', yy = M || H.y == null ? y : H.y, q3 = (q, h = 0) => [q[0], yy + h, q[1]]; E.forEach((e, i) => { const a = k(e.p), b = k(E[(i + 1) % n].p); L(q3(a), q3(b), c); L(q3(a), q3(a, alto), c, 2); L(q3(a, alto), q3(b, alto), c, 2); }); }
      if (reco.a) { P(v3(reco.a.q), VERDE, 8); if (o) { L(v3(reco.a.q), o.p, NARANJA, 3, 1); lee = `${G.m(G.dist(reco.a.q, [o.p[0], o.p[2]]) * s1)} m · plano ${G.m(G.dist(esq(reco.a.id).p, esq(reco.id).p))}`; } }
      if (!o) s = 'Baja la cruz hasta el suelo';
    } else if (fase === 'repaso') {
      t = 'Repasa las esquinas'; { const k = H.esquinas.filter(e => e.err > LEJOS).length; s = k ? `${k} en rojo, ${k > 1 ? 'marcadas' : 'marcada'} de lejos: acércate y ajústala`.replace(k > 1 ? 'ajústala' : '-', 'ajústalas') : 'Enfócalas y toca la que no cuadre'; }
    } else if (fase === 'alto') {
      t = 'Sube la cruz hasta el techo'; s = 'Justo donde la pared se junta con el techo';
      if (o && o.v > .3) { lee = G.m(o.v * s1) + ' m'; E.forEach((e, i) => { const b = E[(i + 1) % n]; L(v3(e.p, o.v), v3(b.p, o.v), NARANJA); L(v3(e.p), v3(e.p, o.v), NARANJA, 2); }); }
    } else {
      const nom = TIPOS[tipo].toLowerCase();
      if (recien) { t = `${TIPOS[hueco(recien).tipo]} puesta`.replace('Enchufe puesta', 'Enchufe puesto'); s = 'Corrige los números si hace falta'; }
      else if (ini) { t = 'Ahora, la esquina opuesta'; s = `En diagonal, de la misma ${nom}`; if (o) { const w = paredAR(ini.pared), q = (a, v) => [w.a[0] + w.d[0] * a, y + v, w.a[1] + w.d[1] * a], r = [q(ini.u, ini.v), q(o.u, ini.v), q(o.u, o.v), q(ini.u, o.v)]; d.push(['f', NARANJA, .3, ...r.flat()]); r.forEach((p, i) => L(p, r[(i + 1) % 4], NARANJA)); lee = `${G.m(Math.abs(o.u - ini.u) * s1)} × ${G.m(Math.abs(o.v - ini.v) * s1)} m`; } }
      else if (tipo === 'enchufe') { t = 'Apunta al centro del enchufe'; s = 'Con un toque basta'; if (o) lee = `a ${G.m(o.v * s1)} m del suelo`; }
      else { t = `Apunta a una esquina de la ${nom}`; s = 'Después marcarás la opuesta'; if (o) lee = `${G.m(Math.min(o.u, o.L - o.u) * s1)} m a la esquina`; }
      if (!o && !recien) s = 'Apunta a una de las paredes';
    }
  }
  $('arTexto').className = mal ? 'mal' : ''; $('arTexto').children[0].textContent = t; $('arTexto').children[1].textContent = s;
  precision(o && !mal && !recien && !(fase === 'repaso' && !mover) ? o : null);
  $('lectura').textContent = recien ? '' : lee; $('cruz').className = fase === 'repaso' && !mover ? 'fuera' : o ? '' : 'no'; $('lupa').className = $('cruz').className === 'fuera' ? 'fuera' : '';
  $('arPrincipal').disabled = !recien && !(fase === 'repaso' && !mover) && !(o && (fase !== 'alto' || o.v > .3 || mover));
  N.dibujar(JSON.stringify(d));
}
/* Error que se puede esperar apuntando desde aquí. */
const errorDe = (o, r = rayo) => o && r && o.n ? G.error(r.p, o.p, o.n) : 0, LEJOS = .08;
function precision(o) {
  const e = $('prec'); e.hidden = !o; if (!o) return; const v = errorDe(o), alto = rayo.p[1] - (suelo() ?? 0);
  e.className = v < .045 ? 'bien' : v < LEJOS ? 'regular' : 'mal'; e.textContent = `± ${Math.max(1, Math.round(v * 100))} cm` + (v < .045 ? '' : fase !== 'alto' && alto < 1.25 && Math.abs(o.n[1]) > .5 ? ' · Acércate y ponte de pie' : ' · Acércate');
}
function botonesAR() {
  const b = $('arBotones'), k = $('arTipos'), p = $('arPrincipal'), hj = $('arHoja'); b.textContent = k.textContent = ''; k.hidden = true; hj.hidden = !recien && !reco;
  if (mover) { p.textContent = 'Poner aquí'; b.append(boton('Cancelar', () => { mover = null; botonesAR(); })); return; }
  if (reco) {
    planito(hj); p.textContent = 'Marcar esa esquina';
    b.append(boton('Cancelar', () => { if (reco.a) reco = empezarReco(reco.luego); else return terminar(); botonesAR(); }));
    if (!reco.a && vivo()) b.append(boton('Ya está bien', () => { if (!yaCuadra()) return avisar('El AR aún no reconoce la habitación. Marca las dos esquinas'); reco = finReco(); botonesAR(); }, 'si')); return;
  }
  if (recien) { hoja(hj, { tipo: 'hueco', id: recien }, true); p.textContent = 'Vale'; return; }
  const des = boton('Deshacer', deshacer); des.disabled = !pila.length && !ini && !tapada;
  const aju = boton('Ajustar', () => congelar(null), 'o'); aju.disabled = !H.esquinas.length;
  if (fase === 'suelo') {
    p.textContent = tapada ? 'Marcar punto' : 'Marcar esquina';
    if (tapada) { b.append(boton('Cancelar', () => { tapada = null; botonesAR(); })); return; }
    k.hidden = false; k.append(boton('Esquina tapada', () => { const u = H.esquinas[H.esquinas.length - 1]; tapada = u ? [u.ar.slice()] : []; botonesAR(); }));
    k.append(aju); b.append(des); if (H.esquinas.length >= 3) b.append(boton('Suelo hecho', cerrarSuelo, 'si'));
  } else if (fase === 'repaso') {
    p.textContent = 'Están bien, seguir'; b.append(des, aju);
  } else if (fase === 'alto') {
    p.textContent = 'Marcar altura'; b.append(des, aju, boton('Escribirla', () => { H.alto = H.alto || 2.5; terminar(); sel = { tipo: 'alto' }; pintar(); }));
  } else {
    p.textContent = ini ? 'Marcar esquina opuesta' : tipo === 'enchufe' ? 'Marcar enchufe' : 'Marcar esquina de la ' + TIPOS[tipo].toLowerCase();
    if (ini) { b.append(boton('Cancelar', () => { ini = null; botonesAR(); })); return; }
    k.hidden = false; for (const t in TIPOS) k.append(boton(TIPOS[t] + 's', () => { tipo = t; botonesAR(); }, t === tipo ? 'si' : ''));
    b.append(des, aju, boton('Recolocar', () => aCamara('recolocar')), boton('Ver planta', terminar, 'si'));
  }
}
/* La puntería se toma al apoyar el dedo, antes de que el toque mueva el móvil. */
$('arPrincipal').addEventListener('pointerdown', () => { congelado = rayo && { ...rayo, t: performance.now() }; });
$('arPrincipal').onclick = () => { const r = congelado && performance.now() - congelado.t < 1200 ? congelado : rayo; congelado = null; if (recien) { recien = null; guardar(); return botonesAR(); } if (fase === 'repaso' && !mover) { fase = 'alto'; return botonesAR(); } marcar(r); };

const esperan = {};
function sacarFoto(o, donde) { // `donde` recibe la foto cuando llega
  const f = 'f' + Date.now() + Math.floor(Math.random() * 1e3) + '.jpg'; esperan[f] = { donde, m: o.p, q: o.q, n: o.n, h: H.id }; N.foto(H.id, f);
}
window.fotoLista = (f, vp, pos) => { const e = esperan[f]; delete esperan[f]; if (!e || !H || H.id !== e.h) return; e.donde({ f, vp, pos, m: e.m, q: e.q, n: e.n }); guardar(); };

function marcar(r) {
  const o = objetivo(r); if (!o) return;
  if (mover) return ponerMovido(o, r);
  if (fase === 'recolocar') return marcarReco([o.p[0], o.p[2]]);
  if (fase === 'suelo') {
    const p = [o.p[0], o.p[2]];
    if (tapada) {
      if (tapada.length % 2 && G.dist(tapada[tapada.length - 1], p) < .2) return avisar('Sepáralo más del punto anterior');
      tapada.push(p); N.vibrar(15);
      if (tapada.length < 4) return botonesAR();
      const c = G.cruce(...tapada); tapada = null; botonesAR();
      if (!c || Math.hypot(c[0] - r.p[0], c[1] - r.p[2]) > 15) return avisar('Esas dos paredes no se cruzan bien. Repite los puntos');
      return ponerEsquina(c, o, r, false);
    }
    if (H.esquinas.length >= 3 && G.dist(H.esquinas[0].ar, p) < .15) return cerrarSuelo();
    if (H.esquinas.some(e => G.dist(e.ar, p) < .04)) return avisar('Esa esquina ya está marcada');
    return ponerEsquina(p, o, r, true);
  }
  if (fase === 'alto') {
    if (o.v < 1) return avisar('Demasiado bajo: apunta al borde del techo');
    foto1(); H.alto = o.v; H.altoFijo = false; sacarFoto(o, f => { H.altoFoto = f; }); N.vibrar(30); guardar(); fase = 'huecos'; tipo = 'puerta'; return botonesAR();
  }
  if (tipo === 'enchufe') { foto1(); return ponerHueco(o.pared, o.u, o.u, o.v, o.v, o, null, o.L); }
  if (!ini) { ini = { pared: o.pared, u: o.u, v: o.v, o }; sacarFoto(o, f => { o.foto = f; }); N.vibrar(15); return botonesAR(); }
  if (Math.abs(o.u - ini.u) < .1 || Math.abs(o.v - ini.v) < .1) return avisar('Marca la esquina opuesta, en diagonal');
  foto1(); const a = ini; ini = null; ponerHueco(a.pared, a.u, o.u, a.v, o.v, a.o, o, o.L);
}
function ponerEsquina(p, o, r, conFoto) {
  foto1(); const id = nuevoId('e'); if (H.y == null) H.y = suelo();
  const e = { id, p: p.slice(), ar: p.slice(), ojo: conFoto ? r.p.slice() : null, sy: suelo(), err: conFoto ? errorDe(o, r) : 0 }; H.esquinas.push(e); if (e.err > LEJOS) avisar(`Marcada de lejos: puede fallar ${Math.round(e.err * 100)} cm. Mejor deshaz y acércate`); H.mundo = N.mundo();
  N.ancla(id, p[0], H.y, p[1]); if (conFoto) sacarFoto(o, f => { const x = esq(id); if (x) x.foto = f; });
  N.vibrar(30); guardar(); botonesAR();
}
function ponerHueco(pared, u0, u1, v0, v1, A, B, L) {
  const s = Esc, id = nuevoId('o'), q = { id, tipo, pared, t: (u0 + u1) / 2 / L, w: Math.abs(u1 - u0) * s, h: Math.abs(v1 - v0) * s, y: Math.min(v0, v1) * s, fotos: [], fijo: {} };
  if (tipo === 'enchufe') { [q.w, q.h] = POR_DEFECTO.enchufe; q.y -= q.h / 2; }
  if (tipo === 'puerta' && q.y < .25) { q.h += q.y; q.y = 0; }
  H.huecos.push(q); G.encajar(H);
  const su = Math.sign(u1 - u0), sv = Math.sign(v1 - v0), pon = l => f => { const x = hueco(id); if (x) x.fotos.push({ ...f, lado: l }); };
  if (!B) sacarFoto(A, pon([0, 0])); else { if (A.foto) q.fotos.push({ ...A.foto, lado: [-su, -sv] }); sacarFoto(B, pon([su, sv])); }
  recien = id; N.vibrar(30); guardar(); botonesAR();
}
/* Vuelve a calcular las esquinas con otra altura del suelo, desde donde se miró cada una. */
function rehacerSuelo(s) {
  H.esquinas.forEach(e => { if (e.ojo && e.sy != null && Math.abs(s - e.sy) > .001) { const k = (e.ojo[1] - s) / (e.ojo[1] - e.sy) - 1, x = e.foto ? e.foto.m : [e.ar[0], 0, e.ar[1]], d = [(x[0] - e.ojo[0]) * k, (x[2] - e.ojo[2]) * k]; e.ar = [e.ar[0] + d[0], e.ar[1] + d[1]]; e.p = e.ar.slice(); if (e.foto) { e.foto.m = [x[0] + d[0], s, x[2] + d[1]]; e.foto.q = [0, s, 0]; } e.sy = s; } });
  H.y = s; H.esquinas.forEach(anclar);
}
function cerrarSuelo() {
  if (G.seCruza(arPts())) return avisar('Las paredes se cruzan. Deshaz o mueve la esquina que esté mal', 4500);
  if (Math.abs(G.area(arPts())) < .3) return avisar('La planta es demasiado pequeña. Revisa los puntos');
  foto1();
  // El AR afina la altura del suelo según lo ve mejor: se rehacen los puntos con la definitiva.
  const s = C && C.s != null ? C.s : H.y;
  if (s != null && Math.abs(s - H.y) < .08) rehacerSuelo(s);
  H.cerrada = true; fase = 'repaso'; N.vibrar(40); guardar(); botonesAR();
}
/* Lleva una esquina a un punto del AR, aunque la planta ya esté girada, reescalada o corregida. */
function llevarEsquina(e, q) {
  if (!H.editado) { if (H.cerrada && G.seCruza(H.esquinas.map(x => x === e ? q : x.ar))) return false; e.ar = q; e.p = q.slice(); return true; }
  mapear(); if (!G.mover(H, e.id, HA.f.inv(q))) return false; e.ar = q; delete e.nueva; return true;
}
function moverLado(o, lado, u, v) { // u y v: nueva posición de ese lado, en metros de planta
  const w = G.pared(H, o.pared), c = o.t * w.L;
  if (!lado[0] && !lado[1]) { o.t = u / w.L; o.y = v - o.h / 2; return G.encajar(H); }
  const uf = c - lado[0] * o.w / 2, vf = lado[1] > 0 ? o.y : o.y + o.h;
  o.w = Math.abs(u - uf); o.t = (u + uf) / 2 / w.L; const y0 = o.tipo === 'puerta' && Math.min(v, vf) < .25 ? 0 : Math.min(v, vf); o.h = Math.max(v, vf) - y0; o.y = y0; G.encajar(H);
}
function ponerMovido(o, r) {
  const m = mover; foto1(m.id);
  if (m.tipo === 'esquina') {
    const e = esq(m.id), techo = r.d[1] > 0;
    if (!llevarEsquina(e, [o.p[0], o.p[2]])) { pila.pop(); return avisar('Ahí no cuadra con el resto o con una medida fijada'); }
    e.ojo = techo ? null : r.p.slice(); e.sy = H.y; e.err = errorDe(o, r); anclar(e); delete e.foto; sacarFoto(o, f => { const x = esq(m.id); if (x) x.foto = f; });
  } else { const h = hueco(m.id), s = Esc, w = G.pared(H, h.pared); moverLado(h, m.lado, o.u / o.L * w.L, o.v * s); h.fotos = h.fotos.filter(f => String(f.lado) !== String(m.lado)); sacarFoto(o, f => { const x = hueco(m.id); if (x) x.fotos.push({ ...f, lado: m.lado }); }); }
  mover = null; N.vibrar(30); guardar(); botonesAR();
}
function deshacer() {
  if (ini) { ini = null; return botonesAR(); }
  if (tapada) { tapada = null; return botonesAR(); }
  const paso = pila.pop(); if (!paso) return;
  const n = H.n, y = H.y, ar = Object.fromEntries(H.esquinas.map(e => [e.id, { ar: e.ar, off: e.off || [0, 0], sy: e.sy, foto: e.foto }])), nombre = H.nombre;
  H = JSON.parse(paso.s); H.n = n; H.nombre = nombre; // ids nunca se repiten
  // El ancla de una esquina movida se queda donde está: se apunta cuánto se aparta de ella.
  H.esquinas.forEach(e => { const k = ar[e.id]; if (!k) return; if ([].concat(paso.movida).includes(e.id)) e.off = [e.ar[0] - k.ar[0] + k.off[0], e.ar[1] - k.ar[1] + k.off[1]]; else { e.ar = k.ar; e.off = k.off; e.sy = k.sy; if (k.foto) e.foto = k.foto; if (!H.editado) e.p = e.ar.slice(); } });
  if (pantalla === 'ajuste') { if (y != null) H.y = y; guardar(); return pintarAjuste(); }
  if (pantalla === 'ar') {
    recien = mover = null; if (y != null && H.esquinas.length) H.y = y;
    fase = !H.cerrada ? 'suelo' : !H.alto ? 'repaso' : 'huecos'; guardar(); return botonesAR();
  }
  if (sel && ((sel.tipo === 'hueco' && !hueco(sel.id)) || (sel.tipo === 'mueble' && !mueble(sel.id)) || sel.tipo === 'lista' || (['esquina', 'pared'].includes(sel.tipo) && !esq(sel.id)))) sel = null;
  guardar(); pintar();
}
/* Volver a encajar la planta en la habitación: dos esquinas conocidas, apuntadas otra vez. */
function empezarReco(luego) { return { a: null, id: H.esquinas[0].id, luego }; }
const yaCuadra = () => vivo() && !!C && !C.k && !(C.n > 0 && !C.t);
function finReco() { fase = 'huecos'; if (reco.luego) mover = { tipo: 'esquina', id: reco.luego }; return null; }
function marcarReco(q) {
  if (!reco.a) { const n = H.esquinas.length, i = H.esquinas.findIndex(e => e.id === reco.id), v = [H.esquinas[(i + 1) % n], H.esquinas[(i + n - 1) % n]].sort((x, y) => G.dist(y.p, H.esquinas[i].p) - G.dist(x.p, H.esquinas[i].p)); reco = { a: { id: reco.id, q }, id: v[0].id, luego: reco.luego }; N.vibrar(15); return botonesAR(); }
  const de = id => HA.esquinas.find(e => e.id === id).p, M = G.recolocar(de(reco.a.id), de(reco.id), reco.a.q, q);
  if (M.error > .12 + .04 * G.dist(reco.a.q, q)) { const c = Math.round(M.error * 100); reco = empezarReco(reco.luego); botonesAR(); return avisar(`No coincide con el plano por ${c} cm. ¿Eran esas dos esquinas? Prueba otra vez`, 5500); }
  G.trasladar(H, M, C.s - H.y); H.mundo = N.mundo(); H.esquinas.forEach(e => { if (!e.nueva) anclar(e); });
  pila = []; reco = finReco(); N.vibrar(40); guardar(); botonesAR(); avisar('Recolocada. Comprueba que las líneas caen en las paredes');
}
function planito(h) {
  h.textContent = ''; h.className = ''; const c = document.createElement('canvas'), W = 300, A = 150, D = devicePixelRatio; c.id = 'planito'; c.width = W * D; c.height = A * D; c.style.cssText = `display:block;margin:auto;width:${W}px;height:${A}px`; h.append(c);
  const x = c.getContext('2d'), ps = G.pts(H), xs = ps.map(p => p[0]), ys = ps.map(p => p[1]), x0 = Math.min(...xs), x1 = Math.max(...xs), y0 = Math.min(...ys), y1 = Math.max(...ys), k = Math.min((W - 36) / (x1 - x0), (A - 30) / (y1 - y0)), q = p => [W / 2 + (p[0] - (x0 + x1) / 2) * k, A / 2 + (p[1] - (y0 + y1) / 2) * k];
  x.scale(D, D); x.beginPath(); ps.forEach((p, i) => i ? x.lineTo(...q(p)) : x.moveTo(...q(p))); x.closePath(); x.fillStyle = '#34373d'; x.fill(); x.lineWidth = 4; x.strokeStyle = '#ece8e1'; x.stroke();
  H.huecos.forEach(o => { if (o.tipo === 'enchufe') return; const w = G.pared(H, o.pared), m = G.centro(H, o), a = q([m[0] - w.d[0] * o.w / 2, m[1] - w.d[1] * o.w / 2]), b = q([m[0] + w.d[0] * o.w / 2, m[1] + w.d[1] * o.w / 2]); x.beginPath(); x.moveTo(...a); x.lineTo(...b); x.lineWidth = 5; x.strokeStyle = o.tipo === 'ventana' ? '#8fc4e0' : '#a8743f'; x.stroke(); });
  H.esquinas.forEach(e => { const s = e.id === reco.id, y = reco.a && reco.a.id === e.id; x.beginPath(); x.arc(...q(e.p), s ? 10 : 6, 0, 7); x.fillStyle = y ? VERDE : s ? NARANJA : '#fff'; x.fill(); });
  c.onclick = e => { const b = c.getBoundingClientRect(), p = [e.clientX - b.left, e.clientY - b.top]; let m = null; H.esquinas.forEach(s => { const d = Math.hypot(q(s.p)[0] - p[0], q(s.p)[1] - p[1]); if (d < 40 && !(reco.a && reco.a.id === s.id) && (!m || d < m.d)) m = { d, id: s.id }; }); if (m) { reco.id = m.id; botonesAR(); } };
}
function terminar() {
  if (!H.editado) { // primera vez: se endereza la vista
    const t = -G.direccion(G.pts(H)), c = Math.cos(t), s = Math.sin(t); H.esquinas.forEach(e => { e.p = [e.ar[0] * c - e.ar[1] * s, e.ar[0] * s + e.ar[1] * c]; }); H.editado = true;
  }
  if (!H.alto) H.alto = 2.5;
  pila = []; guardar(); aPlano();
}
$('arAtras').onclick = () => atras();
window.atras = () => { // botón atrás del móvil
  if (pantalla === 'ar') { if (recien) { recien = null; botonesAR(); } else if (reco) $('arBotones').firstChild.click(); else if (mover || ini || tapada) { mover = ini = tapada = null; botonesAR(); } else if (H.cerrada && H.alto) terminar(); else { guardar(); if (!H.esquinas.length) N.borrar(H.id); inicio(); } return true; }
  if (pantalla === 'foto') { $('fNo').click(); return true; }
  if (pantalla === 'ajuste') { salirAjuste(); return true; }
  if (pantalla === 'plano') { if (sel) { sel = null; pintar(); } else { guardar(); inicio(); } return true; }
  return false;
};

/* ================= Planta y 3D ================= */
let V = null; // vista: k px por metro, x e y del origen
const lz = $('lienzo'), cx = lz.getContext('2d');
function aPlano() { if (!H.editado) { terminar(); return; } sel = null; en3D = false; V = null; $('nombre').value = H.nombre; ir('plano'); pintar(); }
$('nombre').onchange = e => { H.nombre = e.target.value.trim() || H.nombre; e.target.value = H.nombre; guardar(); };
$('pAtras').onclick = () => { guardar(); inicio(); }; $('pDeshacer').onclick = deshacer;
$('tPlanta').onclick = () => { en3D = false; pintar(); }; $('t3D').onclick = () => { en3D = true; pintar(); };
function pintar() {
  if (pantalla !== 'plano') return;
  $('tPlanta').className = en3D ? '' : 'si'; $('t3D').className = en3D ? 'si' : ''; lz.hidden = en3D; $('tres').hidden = !en3D; $('pDeshacer').disabled = !pila.length;
  hoja($('hoja'), sel, false); $('med3D').hidden = !(en3D && sel && ['mueble', 'hueco'].includes(sel.tipo)); $('med3D').textContent = 'Arrástralo para moverlo'; lienzo();
}
function lienzo() {
  if (en3D) {
    if (!visor) try { visor = new Visor($('tres'), s => { sel = s; pintar(); }, mover3D); } catch (e) { en3D = false; avisar('Este móvil no puede mostrar el 3D'); return pintar(); }
    return visor.poner(H, sel);
  }
  dibujarPlanta();
}
new ResizeObserver(() => { if (pantalla !== 'plano') return; if (en3D && visor) visor.pintar(); else dibujarPlanta(); }).observe($('lienzos'));
/* Arrastrar en el 3D lo elegido: por la pared si va en ella; por el suelo, los sofás, las mesas y lo suelto. */
let m3 = null;
function mover3D(f, r) {
  const c = sel.tipo === 'hueco' ? hueco(sel.id) : mueble(sel.id);
  if (f === 'inicio') {
    const enMuro = sel.tipo === 'hueco' || (c.pared && !['sofa', 'centro', 'comedor'].includes(c.clase)); m3 = { base: null, hecho: false };
    if (enMuro) { const k = G.paredVista(H, r.o, r.d, c.pared); if (!k) { m3 = null; return; } m3.pared = c.pared; m3.du = k.u - c.t * k.L; m3.dv = k.v - c.y; }
    else { m3.y = r.p[1]; m3.a = r.p; m3.c = G.base(H, c).c; }
    return;
  }
  if (!m3) return;
  if (f === 'fin') { m3 = null; guardar(); return pintar(); }
  if (!m3.base) { foto1(); m3.base = JSON.stringify(H); if (sel.tipo === 'hueco') { c.fotos = []; m3.base = JSON.stringify(H); } }
  restaurar(m3.base);
  if (m3.pared) {
    const puerta = c.tipo === 'puerta', va = k => k && G.enPared(H, c, k.id, k.u - m3.du, puerta ? 0 : k.v - m3.dv);
    va(G.paredVista(H, r.o, r.d)) || va(G.paredVista(H, r.o, r.d, m3.pared));
  } else { const p = G.enPlano(r.o, r.d, [0, m3.y, 0], [0, 1, 0]); if (p) G.llevar(H, c, [m3.c[0] + p[0] - m3.a[0], m3.c[1] + p[2] - m3.a[2]]); }
  const w = c.pared && G.pared(H, c.pared);
  $('med3D').textContent = w ? `${G.m(c.t * w.L - c.w / 2)} ← esquinas → ${G.m(w.L - c.t * w.L - c.w / 2)}` + (c.y > 0 ? ` · del suelo ${G.m(c.y)}` : '') : G.holguras(H, c).map(g => G.m(g.L)).join(' · ') + ' m libres';
  requestAnimationFrame(() => visor.poner(H, sel));
}
function encuadrar(W, A) {
  const ps = G.pts(H), xs = ps.map(p => p[0]), ys = ps.map(p => p[1]), x0 = Math.min(...xs), x1 = Math.max(...xs), y0 = Math.min(...ys), y1 = Math.max(...ys);
  const k = Math.min((W - 104) / (x1 - x0), (A - 104) / (y1 - y0)); V = { k, x: W / 2 - (x0 + x1) / 2 * k, y: A / 2 - (y0 + y1) / 2 * k, auto: true };
}
const px = p => [p[0] * V.k + V.x, p[1] * V.k + V.y], mt = (x, y) => [(x - V.x) / V.k, (y - V.y) / V.k];
let dedo = null;
function dibujarPlanta() {
  const W = lz.clientWidth, A = lz.clientHeight, D = devicePixelRatio; if (!W || !A) return;
  if (lz.width !== Math.round(W * D) || lz.height !== Math.round(A * D)) { lz.width = Math.round(W * D); lz.height = Math.round(A * D); }
  if (!V || (V.auto && !dedo)) encuadrar(W, A);
  cx.setTransform(D, 0, 0, D, 0, 0); cx.clearRect(0, 0, W, A); escena();
  if (dedo && sel.tipo === 'esquina') { // lupa por encima del dedo
    const R = 62, e = esq(sel.id), c = px(e.p), y = dedo[1] - 130 < R + 4 ? dedo[1] + 130 : dedo[1] - 130, x = Math.min(Math.max(dedo[0], R + 4), W - R - 4);
    cx.save(); cx.beginPath(); cx.arc(x, y, R, 0, 7); cx.clip(); cx.fillStyle = '#17181b'; cx.fillRect(x - R, y - R, 2 * R, 2 * R); cx.translate(x, y); cx.scale(2.2, 2.2); cx.translate(-c[0], -c[1]); escena(); cx.restore();
    cx.strokeStyle = '#fff'; cx.lineWidth = 2; cx.beginPath(); cx.arc(x, y, R, 0, 7); cx.stroke();
  }
}
function escena() {
  const ps = G.pts(H).map(px), n = ps.length, sg = G.area(G.pts(H)) > 0 ? 1 : -1;
  cx.lineJoin = cx.lineCap = 'round'; cx.beginPath(); ps.forEach((p, i) => i ? cx.lineTo(...p) : cx.moveTo(...p)); cx.closePath(); cx.fillStyle = '#2b2d32'; cx.fill(); cx.strokeStyle = '#ece8e1'; cx.lineWidth = 7; cx.stroke();
  const linea = (a, b, c, w) => { cx.strokeStyle = c; cx.lineWidth = w; cx.beginPath(); cx.moveTo(...a); cx.lineTo(...b); cx.stroke(); };
  H.esquinas.forEach((e, i) => { if (sel && sel.tipo === 'pared' && sel.id === e.id) linea(ps[i], ps[(i + 1) % n], NARANJA, 8); });
  H.muebles.forEach(m => {
    const v = G.vertices(G.base(H, m)).map(px), s = sel && sel.tipo === 'mueble' && sel.id === m.id; cx.beginPath(); v.forEach((p, i) => i ? cx.lineTo(...p) : cx.moveTo(...p)); cx.closePath(); cx.fillStyle = s ? 'rgba(255,176,46,.35)' : m.clase === 'tele' ? '#0c0d0e' : 'rgba(195,193,188,.28)'; cx.fill(); cx.strokeStyle = s ? NARANJA : '#a5a39e'; cx.lineWidth = s ? 2.5 : 1.5; cx.stroke();
    if (m.clase === 'sofa') { const q = (a, b) => [a[0] + (b[0] - a[0]) * .24, a[1] + (b[1] - a[1]) * .24]; linea(q(v[0], v[3]), q(v[1], v[2]), s ? NARANJA : '#a5a39e', 1); }
  });
  H.huecos.forEach(o => {
    const w = G.pared(H, o.pared), c = px(G.centro(H, o)), r = o.w / 2 * V.k, a = [c[0] - w.d[0] * r, c[1] - w.d[1] * r], b = [c[0] + w.d[0] * r, c[1] + w.d[1] * r], s = sel && sel.tipo === 'hueco' && sel.id === o.id, col = s ? NARANJA : o.tipo === 'ventana' ? '#8fc4e0' : '#d8a873', d = [-w.d[1] * sg, w.d[0] * sg];
    cx.lineCap = 'butt';
    if (o.tipo === 'enchufe') { cx.fillStyle = s ? NARANJA : VERDE; cx.beginPath(); cx.arc(c[0] + d[0] * 9, c[1] + d[1] * 9, 5, 0, 7); cx.fill(); return; }
    linea(a, b, '#17181b', 9); linea(a, b, col, o.tipo === 'ventana' ? 4 : 2);
    if (o.tipo === 'puerta') { const f = [a[0] + d[0] * 2 * r, a[1] + d[1] * 2 * r]; linea(a, f, col, 2); cx.beginPath(); const g = Math.atan2(d[1], d[0]), q = Math.atan2(w.d[1], w.d[0]); cx.arc(a[0], a[1], 2 * r, g, q, sg > 0); cx.lineWidth = 1; cx.stroke(); }
  });
  H.esquinas.forEach((e, i) => { const s = sel && sel.tipo === 'esquina' && sel.id === e.id; cx.beginPath(); cx.arc(...ps[i], s ? 10 : 5.5, 0, 7); cx.fillStyle = s ? NARANJA : '#fff'; cx.fill(); });
  cx.textAlign = 'center'; cx.textBaseline = 'middle';
  H.esquinas.forEach((e, i) => {
    const w = G.pared(H, e.id), a = ps[i], b = ps[(i + 1) % n]; if (w.L * V.k < 26) return;
    let g = Math.atan2(w.d[1], w.d[0]); if (g > Math.PI / 2 + .01 || g <= -Math.PI / 2 + .01) g += Math.PI;
    cx.save(); cx.translate((a[0] + b[0]) / 2 + w.d[1] * sg * 18, (a[1] + b[1]) / 2 - w.d[0] * sg * 18); cx.rotate(g); const f = H.fijas[e.id];
    cx.font = (f ? '650' : '450') + ' 14px system-ui'; cx.fillStyle = f ? NARANJA : '#d2d4d8'; cx.fillText(G.m(w.L), 0, 0); cx.restore();
  });
  const m = sel && sel.tipo === 'mueble' && mueble(sel.id); // distancias del volumen elegido
  if (m) G.holguras(H, m).forEach(g => { const a = px(g.a), b = px(g.b); cx.setLineDash([4, 4]); linea(a, b, NARANJA, 1); cx.setLineDash([]); if (g.L * V.k < 12) return; const x = (a[0] + b[0]) / 2, y = (a[1] + b[1]) / 2, t = G.m(g.L); cx.font = '600 13px system-ui'; const w = cx.measureText(t).width + 8; cx.fillStyle = '#17181b'; cx.fillRect(x - w / 2, y - 9, w, 18); cx.fillStyle = NARANJA; cx.fillText(t, x, y); });
}
/* A cuántos píxeles queda un toque de la base de un volumen. */
const enMueble = (m, p) => { const b = G.base(H, m), q = mt(...p), x = Math.abs((q[0] - b.c[0]) * b.u[0] + (q[1] - b.c[1]) * b.u[1]) - b.w / 2, y = Math.abs((q[0] - b.c[0]) * b.v[0] + (q[1] - b.c[1]) * b.v[1]) - b.f / 2; return Math.hypot(Math.max(x, 0), Math.max(y, 0)) * V.k; };
/* Gestos: un toque selecciona, arrastrar la esquina elegida la mueve, dos dedos amplían, doble toque acerca. */
(() => {
  const ds = new Map(); let mov = 0, sep = null, ult = null, agarre = null;
  const loc = e => { const b = lz.getBoundingClientRect(); return [e.clientX - b.left, e.clientY - b.top]; };
  const zoom = (p, f) => { const k = Math.min(1500, Math.max(8, V.k * f)); f = k / V.k; V = { k, x: p[0] + (V.x - p[0]) * f, y: p[1] + (V.y - p[1]) * f }; };
  lz.addEventListener('pointerdown', e => {
    try { lz.setPointerCapture(e.pointerId); } catch (_) {} document.activeElement.blur(); const p = loc(e); ds.set(e.pointerId, p); sep = null;
    if (ds.size === 1) { mov = 0; agarre = null; if (sel && sel.tipo === 'esquina') { const c = px(esq(sel.id).p); if (Math.hypot(c[0] - p[0], c[1] - p[1]) < 34) agarre = [c[0] - p[0], c[1] - p[1]]; } if (sel && sel.tipo === 'mueble' && enMueble(mueble(sel.id), p) < 18) { const c = px(G.base(H, mueble(sel.id)).c); agarre = [c[0] - p[0], c[1] - p[1]]; } } else { mov = 99; if (dedo) soltar(); agarre = null; }
  });
  const soltar = () => { dedo = null; guardar(); pintar(); };
  lz.addEventListener('pointermove', e => {
    const a = ds.get(e.pointerId); if (!a) return; const p = loc(e); mov += Math.hypot(p[0] - a[0], p[1] - a[1]); ds.set(e.pointerId, p); if (mov < 7) return;
    if (ds.size === 1) {
      if (agarre) { if (!dedo) foto1(); dedo = p; V.auto = false; const q = mt(p[0] + agarre[0], p[1] + agarre[1]); if (sel.tipo === 'mueble') G.llevar(H, mueble(sel.id), q); else G.mover(H, sel.id, q); }
      else { V.x += p[0] - a[0]; V.y += p[1] - a[1]; V.auto = false; }
    } else { const [q, r] = [...ds.values()], m = { d: Math.hypot(q[0] - r[0], q[1] - r[1]), c: [(q[0] + r[0]) / 2, (q[1] + r[1]) / 2] }; if (sep) { zoom(m.c, m.d / (sep.d || 1)); V.x += m.c[0] - sep.c[0]; V.y += m.c[1] - sep.c[1]; } sep = m; }
    requestAnimationFrame(dibujarPlanta);
  });
  const fin = e => {
    const p = ds.get(e.pointerId); if (!p) return; ds.delete(e.pointerId); sep = null; if (dedo) return soltar();
    if (e.type !== 'pointerup' || mov >= 7 || ds.size) return;
    const t = performance.now(); if (ult && t - ult.t < 320 && Math.hypot(p[0] - ult.p[0], p[1] - ult.p[1]) < 30) { ult = null; if (V.auto) zoom(p, 2.5); else V = null; return dibujarPlanta(); }
    ult = { t, p }; sel = tocado(p); pintar();
  };
  lz.addEventListener('pointerup', fin); lz.addEventListener('pointercancel', fin);
})();
function tocado(p) {
  let m = null; const mira = (d, max, s) => { if (d < max && (!m || d < m.d)) m = { d, s }; };
  H.esquinas.forEach(e => { const c = px(e.p); mira(Math.hypot(c[0] - p[0], c[1] - p[1]), 24, { tipo: 'esquina', id: e.id }); }); if (m) return m.s;
  H.huecos.forEach(o => { const c = px(G.centro(H, o)); mira(Math.max(0, Math.hypot(c[0] - p[0], c[1] - p[1]) - o.w * V.k / 2), 12, { tipo: 'hueco', id: o.id }); }); if (m) return m.s;
  H.muebles.forEach(o => mira(enMueble(o, p) + o.w * o.f * .01, 10, { tipo: 'mueble', id: o.id })); if (m) return m.s;
  H.esquinas.forEach(e => { const w = G.pared(H, e.id), a = px(w.a), u = Math.min(Math.max((p[0] - a[0]) * w.d[0] + (p[1] - a[1]) * w.d[1], 0), w.L * V.k); mira(Math.hypot(a[0] + w.d[0] * u - p[0], a[1] + w.d[1] * u - p[1]), 26, { tipo: 'pared', id: e.id }); });
  return m && m.s;
}

/* Hoja inferior con lo que está elegido. */
const elem = (t, x, c) => { const e = document.createElement(t); if (x != null) e.textContent = x; if (c) e.className = c; return e; };
const fila = (...b) => { const f = elem('div', null, 'fila'); f.append(...b.filter(Boolean)); return f; };
/* Vuelve a un estado anterior sin cambiar los objetos, para que lo que está en pantalla siga apuntando a ellos. */
function restaurar(base) {
  const b = JSON.parse(base), pon = (o, n) => { for (const k in o) if (!(k in n)) delete o[k]; Object.assign(o, n); };
  ['esquinas', 'huecos', 'muebles'].forEach(l => { H[l].forEach((o, i) => pon(o, b[l][i])); delete b[l]; }); Object.assign(H, b);
}
let arrastre = null; // mientras se arrastra un número: los cambios no abren paso de deshacer ni rehacen la hoja
/* Número: un toque abre el teclado; pulsar y arrastrar suma a la derecha y resta a la izquierda. */
function campo(n, v, f, alEscribir, alArrastrar = f) {
  const l = elem('label', n, 'c'), i = document.createElement('input'); i.inputMode = 'decimal'; i.value = G.m(v); i.setAttribute('aria-label', n); l.append(elem('i', '↔'));
  i.onfocus = () => setTimeout(() => i.select(), 0); i.onkeydown = e => { if (e.key === 'Enter') i.blur(); }; if (alEscribir) i.oninput = () => alEscribir(G.numero(i.value));
  i.onchange = () => { const x = G.numero(i.value); if (x == null) i.value = G.m(v); else if (f && Math.abs(x - v) > .0005) f(x); }; l.append(i);
  let x0 = null, base = null, ult = v;
  i.ondragstart = e => e.preventDefault();
  i.oncontextmenu = e => { if (document.activeElement !== i) e.preventDefault(); };
  i.addEventListener('pointerdown', e => { if (document.activeElement === i) return; x0 = e.clientX; base = null; ult = v; });
  i.addEventListener('pointermove', e => {
    if (x0 == null) return; const d = e.clientX - x0, a = Math.abs(d);
    if (!base) { if (a < 8) return; try { i.setPointerCapture(e.pointerId); } catch (_) {} const otro = document.activeElement; if (otro !== i) otro.blur(); foto1(); base = JSON.stringify(H); i.classList.add('mov'); }
    const cm = Math.round(a < 80 ? (a - 8) / 6 : 12 + (a - 80) / 2) * Math.sign(d), x = Math.max(0, Math.round(v * 100) + cm) / 100;
    if (x === ult) return; const prueba = y => { restaurar(base); arrastre = {}; alArrastrar(y); const ok = arrastre.ok; arrastre = null; return ok; };
    if (prueba(x)) ult = x; else if (ult === v) restaurar(base); else prueba(ult);
    i.value = G.m(ult); if (pantalla === 'plano') requestAnimationFrame(lienzo);
  });
  const fin = () => { if (x0 == null) return; x0 = null; if (!base) return; i.classList.remove('mov'); i.blur(); if (ult === v) pila.pop(); guardar(); if (pantalla === 'plano') pintar(); else botonesAR(); };
  i.addEventListener('pointerup', fin); i.addEventListener('pointercancel', fin); return l;
}
const enArrastre = f => { if (!arrastre) return false; arrastre.ok = f() !== false; return true; };
const cambio = f => { if (enArrastre(f)) return; foto1(); if (f() === false) { pila.pop(); avisar('Esa medida no cuadra con las otras que has fijado', 4500); } guardar(); pintar(); };
function hoja(h, s, enAR) {
  h.textContent = ''; if (enAR) h.className = 'hoja';
  const tit = (t, n) => { const x = elem('h2', t); if (n) x.append(elem('small', n)); h.append(x); }, listo = () => boton('Listo', () => { sel = null; pintar(); }, 'p'), rep = f => enArrastre(f) ? null : enAR ? (foto1(), f(), guardar(), hoja(h, s, true)) : cambio(f);
  if (!s) {
    tit(`${G.m(G.superficie(H))} m²`, `Perímetro ${G.m(G.perimetro(H))} m`);
    const e = boton(H.escuadra ? 'A 90° ✓' : 'Escuadrar', () => cambio(() => G.escuadrar(H, !H.escuadra)), H.escuadra ? 'si' : '');
    const vol = boton('+ Volumen', () => { sel = { tipo: 'lista' }; pintar(); });
    h.append(fila(boton(`Altura ${G.m(H.alto)}`, () => { sel = { tipo: 'alto' }; pintar(); }), e, boton('Cámara', () => aCamara('recolocar'))), fila(vol), elem('p', 'Toca cualquier cosa para corregirla.', 'nota')); return;
  }
  if (s.tipo === 'lista') {
    tit('Volúmenes', s.pared ? 'Se pone en la pared elegida' : 'Luego lo arrastras'); const g = elem('div', null, 'tres');
    for (const c in G.CLASES) g.append(boton(G.CLASES[c].n, () => ponerMueble(c, s.pared)));
    h.append(g, fila(boton('Cancelar', () => { sel = s.pared ? { tipo: 'pared', id: s.pared } : null; pintar(); }))); return;
  }
  if (s.tipo === 'mueble') return hojaMueble(h, mueble(s.id), tit);
  if (s.tipo === 'alto') {
    tit('Altura', H.altoFijo ? 'Medida real' : 'Medida con la cámara'); const g = elem('div', null, 'campos'); g.append(campo('Suelo a techo', H.alto, x => cambio(() => { if (x < 1 || x > 12) return false; H.alto = x; H.altoFijo = !arrastre; G.encajar(H); }))); h.append(g);
    h.append(fila(H.altoFoto ? boton('Ver foto', () => verFoto(H.altoFoto, s)) : null, listo())); return;
  }
  if (s.tipo === 'esquina') {
    const e = esq(s.id); tit('Esquina', 'Arrástrala o muévela 1 cm'); const f = (t, x, y, n) => { const b = boton(t, () => cambio(() => { if (!G.mover(H, s.id, [e.p[0] + x, e.p[1] + y])) return false; })); b.setAttribute('aria-label', n); return b; };
    h.append(fila(f('←', -.01, 0, 'Izquierda'), f('↑', 0, -.01, 'Arriba'), f('↓', 0, .01, 'Abajo'), f('→', .01, 0, 'Derecha')));
    h.append(fila(e.foto ? boton('Ver foto', () => verFoto(e.foto, s)) : null, boton('Cámara', () => aCamara('recolocar', s.id)), boton('Quitar', () => cambio(() => { if (!G.quitar(H, s.id)) return false; sel = null; }), 'r'), listo())); return;
  }
  if (s.tipo === 'pared') {
    const w = G.pared(H, s.id), fj = H.fijas[s.id]; tit('Pared', fj ? 'Medida fijada' : 'Medida con la cámara');
    const nota = elem('p', 'Escribe la medida real si la has tomado con cinta.', 'nota'), op = fila(), g = elem('div', null, 'campos'); let val = null;
    const ofrecer = x => { val = x; op.textContent = ''; const ok = x != null && x >= .05 && x < 60 && Math.abs(x - w.L) > .0005; op.hidden = !ok; if (!ok) { nota.textContent = 'Escribe la medida real si la has tomado con cinta.'; nota.className = 'nota'; return; } const c = G.consejo(H, s.id, x); nota.textContent = c.texto; nota.className = 'nota o'; const ap = todo => cambio(() => G.medir(H, s.id, val, todo)); op.append(boton('Ajustar todo', () => ap(true), c.todo ? 'o' : ''), boton('Solo esta pared', () => ap(false), c.todo ? '' : 'o')); };
    const c = campo('Largo', w.L, null, ofrecer, x => cambio(() => { const fija = H.fijas[s.id]; if (x < .05 || !G.medir(H, s.id, x, false)) return false; if (!fija) delete H.fijas[s.id]; })); c.style.gridColumn = 'span 2'; const cand = boton(fj ? 'Soltar medida' : 'Fijar medida', () => cambio(() => { if (fj) delete H.fijas[s.id]; else H.fijas[s.id] = w.L; })); cand.style.cssText = 'grid-column:span 2;align-self:end'; g.append(c, cand); h.append(g, op, nota); op.hidden = true;
    const mas = t => boton('+ ' + TIPOS[t], () => cambio(() => { const [a, b, y] = POR_DEFECTO[t], id = nuevoId('o'); H.huecos.push({ id, tipo: t, pared: s.id, t: .5, w: a, h: b, y, fotos: [], fijo: {} }); G.encajar(H); sel = { tipo: 'hueco', id }; }));
    h.append(fila(mas('puerta'), mas('ventana'), mas('enchufe')), fila(boton('+ Volumen', () => { sel = { tipo: 'lista', pared: s.id }; pintar(); }), boton('+ Esquina', () => cambio(() => { const id = nuevoId('e'); G.partir(H, s.id, id); sel = { tipo: 'esquina', id }; })), listo())); return;
  }
  const o = hueco(s.id), w = G.pared(H, o.pared), g = elem('div', null, 'campos'); tit(TIPOS[o.tipo], `Pared de ${G.m(w.L)} m`);
  const pon = (c, x) => rep(() => { if (x < .02 && c !== 'y') return false; const izq = o.t * w.L - o.w / 2; o[c] = x; (o.fijo = o.fijo || {})[c] = true; if (c === 'w' && o.tipo !== 'enchufe') o.t = (izq + x / 2) / w.L; G.encajar(H); });
  g.append(campo('Ancho', o.w, x => pon('w', x)), campo('Alto', o.h, x => pon('h', x)), campo('Del suelo', o.y, x => pon('y', x)), campo('A esquina', o.t * w.L - o.w / 2, x => rep(() => { o.t = (x + o.w / 2) / w.L; G.encajar(H); }))); h.append(g);
  const borrar = boton('Borrar', () => { if (enAR) { foto1(); H.huecos = H.huecos.filter(q => q !== o); recien = null; guardar(); botonesAR(); } else cambio(() => { H.huecos = H.huecos.filter(q => q !== o); sel = null; }); }, 'r');
  h.append(fila(...(enAR ? [] : (o.fotos || []).slice(0, 2).map((f, i) => boton(o.fotos.length > 1 ? `Foto ${i + 1}` : 'Ver foto', () => verFoto(f, s)))), borrar, enAR ? null : listo()));
}

function ponerMueble(clase, pared) {
  const c = G.CLASES[clase], m = { id: nuevoId('m'), clase, w: c.w, f: c.f, h: c.h, y: c.y }; if (c.modulos) m.n = c.modulos;
  if (!G.colocar(H, m, pared)) return avisar(pared ? `No cabe: esta pared mide ${G.m(G.pared(H, pared).L)} m y hacen falta ${G.m(m.w)}` : 'No cabe en ninguna pared');
  foto1(); H.muebles.push(m); G.encajar(H); sel = { tipo: 'mueble', id: m.id }; guardar(); pintar();
}
function hojaMueble(h, m, tit) {
  const c = G.CLASES[m.clase], w = m.pared && G.pared(H, m.pared), cabe = x => !w || x <= w.L + .001 || (avisar(`No cabe: la pared mide ${G.m(w.L)} m`), false);
  const haz = f => { if (enArrastre(f)) return; foto1(); if (f() === false) pila.pop(); G.encajar(H); guardar(); pintar(); };
  // Al cambiar de ancho se queda quieto el lado que da a la primera esquina de la pared.
  const ancho = x => { if (x < .02 || !cabe(x)) return false; if (w) m.t = (m.t * w.L - m.w / 2 + x / 2) / w.L; m.w = x; };
  tit(c.n, w ? `Pared de ${G.m(w.L)} m` : 'Suelto'); const g = elem('div', null, 'campos'), pon = k => x => haz(() => { if (x < .01 && k !== 'y') return false; m[k] = x; });
  g.append(campo('Ancho', m.w, x => haz(() => ancho(x))), campo('Fondo', m.f, pon('f')), campo('Alto', m.h, pon('h')), campo('Del suelo', m.y, pon('y')));
  if (w) g.append(campo('A esquina', m.t * w.L - m.w / 2, x => haz(() => { m.t = (x + m.w / 2) / w.L; })));
  const b = boton, extra = [];
  if (m.n) { const paso = d => haz(() => { const n = m.n + d; if (n < 1 || ancho(m.w / m.n * n) === false) return false; m.n = n; }), q = m.clase === 'radiador' ? `${m.n} elementos` : m.n > 1 ? `${m.n} módulos` : '1 módulo'; const menos = b('−', () => paso(-1)), mas = b('+', () => paso(1)); menos.disabled = m.n < 2; menos.setAttribute('aria-label', 'Quitar ' + c.pieza); mas.setAttribute('aria-label', 'Añadir ' + c.pieza); extra.push(menos, elem('span', q, 'cuenta'), mas); }
  if (m.clase === 'tele') for (const p in G.TELES) extra.push(b(p + '″', () => haz(() => { const [x, y] = G.TELES[p]; if (!cabe(x)) return false; m.w = x; m.h = y; }), Math.abs(m.w - G.TELES[p][0]) < .01 ? 'si' : ''));
  if (!w) extra.push(b('↺ 15°', () => haz(() => { m.a = (m.a || 0) - Math.PI / 12; })), b('↻ 15°', () => haz(() => { m.a = (m.a || 0) + Math.PI / 12; })), b('Girar 90°', () => haz(() => { m.a = (m.a || 0) + Math.PI / 2; })));
  if (w && extra.length) { const f = fila(...extra); f.style.cssText = 'grid-column:span 3;align-self:end'; g.append(f); }
  h.append(g); if (!w && extra.length) for (let i = 0; i < extra.length; i += 3) h.append(fila(...extra.slice(i, i + 3)));
  const n = G.tapa(H, m).map(o => TIPOS[o.tipo].toLowerCase()), av = []; if (n.length) av.push('Tapa ' + [...new Set(n)].map(t => (t === 'enchufe' ? 'un ' : 'una ') + t).join(' y ')); const pi = G.pisa(H, m); if (pi.length) av.push('Choca con: ' + [...new Set(pi.map(o => G.CLASES[o.clase].n.toLowerCase()))].join(', ')); if (m.y + m.h > H.alto + .001) av.push('Más alto que el techo'); if (G.sale(H, m)) av.push('Se sale de la habitación');
  if (av.length) h.append(elem('p', av.join('. ') + '.', 'nota o'));
  h.append(fila(boton('Duplicar', () => { const q = { ...JSON.parse(JSON.stringify(m)), id: nuevoId('m') }; if (m.pared) { if (!G.colocar(H, q, m.pared)) return; if (q.clase === 'tele') q.y = m.y; } else q.p = [m.p[0] + .3, m.p[1] + .3]; foto1(); H.muebles.push(q); G.encajar(H); sel = { tipo: 'mueble', id: q.id }; guardar(); pintar(); }), boton('Borrar', () => haz(() => { H.muebles = H.muebles.filter(o => o !== m); sel = null; }), 'r'), boton('+ Otro', () => { sel = { tipo: 'lista' }; pintar(); }), boton('Listo', () => { sel = null; pintar(); }, 'p')));
}

/* ================= Corregir sobre la foto ================= */
let F = null; const fl = $('fLienzo'), fc = fl.getContext('2d');
function verFoto(f, s) {
  const im = new Image(); im.onload = () => { const m = G.proyectar(f.vp, f.m) || [.5, .5]; F = { f, s, im, x: m[0], y: m[1], x0: m[0], y0: m[1], z: 0 }; ir('foto'); pintarFoto(); };
  im.onerror = () => avisar('No encuentro esa foto'); im.src = 'fotos/' + H.id + '/' + f.f;
}
function medirFoto() { const d = G.rayoFoto(F.f.vp, F.f.pos, F.x, F.y), p = G.enPlano(F.f.pos, d, F.f.q, F.f.n); return p && Math.hypot(...p.map((v, i) => v - F.f.pos[i])) < 20 ? p : null; }
function pintarFoto() {
  const W = fl.clientWidth, A = fl.clientHeight, D = devicePixelRatio; if (!W || !F) return; fl.width = W * D; fl.height = A * D; fc.setTransform(D, 0, 0, D, 0, 0);
  if (!F.z) F.z = W / F.im.width * 2.5;
  const w = F.im.width * F.z, h = F.im.height * F.z, X = W / 2 - F.x * w, Y = A / 2 - F.y * h; fc.imageSmoothingQuality = 'high'; fc.drawImage(F.im, X, Y, w, h);
  fc.strokeStyle = '#fff'; fc.lineWidth = 2; fc.beginPath(); fc.arc(X + F.x0 * w, Y + F.y0 * h, 9, 0, 7); fc.stroke();
  const c = (k, a) => { fc.strokeStyle = k; fc.lineWidth = a; fc.beginPath(); [[-30, 0, -6, 0], [6, 0, 30, 0], [0, -30, 0, -6], [0, 6, 0, 30]].forEach(l => { fc.moveTo(W / 2 + l[0], A / 2 + l[1]); fc.lineTo(W / 2 + l[2], A / 2 + l[3]); }); fc.stroke(); }; c('#000', 4); c(NARANJA, 2); fc.fillStyle = NARANJA; fc.fillRect(W / 2 - 1, A / 2 - 1, 2, 2);
  const p = medirFoto(); $('fSi').disabled = !p; const cm = p ? Math.hypot(...p.map((v, i) => v - F.f.m[i])) * 100 : 0;
  $('fTexto').textContent = !p ? 'Ahí no se puede medir' : cm < .1 ? 'Arrastra la foto hasta que la cruz caiga en el punto exacto' : `Se mueve ${cm.toFixed(1).replace('.', ',')} cm`;
}
(() => {
  const ds = new Map(); let sep = 0;
  fl.addEventListener('pointerdown', e => { try { fl.setPointerCapture(e.pointerId); } catch (_) {} ds.set(e.pointerId, [e.clientX, e.clientY]); sep = 0; });
  fl.addEventListener('pointermove', e => { const a = ds.get(e.pointerId); if (!a || !F) return; const p = [e.clientX, e.clientY]; ds.set(e.pointerId, p);
    if (ds.size === 1) { F.x = Math.min(1, Math.max(0, F.x - (p[0] - a[0]) / (F.im.width * F.z))); F.y = Math.min(1, Math.max(0, F.y - (p[1] - a[1]) / (F.im.height * F.z))); }
    else { const [q, r] = [...ds.values()], d = Math.hypot(q[0] - r[0], q[1] - r[1]); if (sep) F.z = Math.min(12, Math.max(fl.clientWidth / F.im.width, F.z * d / sep)); sep = d; }
    requestAnimationFrame(pintarFoto); });
  ['pointerup', 'pointercancel'].forEach(t => fl.addEventListener(t, e => { ds.delete(e.pointerId); sep = 0; }));
})();
const salirFoto = () => { F = null; ir('plano'); pintar(); };
$('fNo').onclick = salirFoto;
$('fSi').onclick = () => {
  const p = medirFoto(); if (!p) return; const { f, s } = F, d = p.map((v, i) => v - f.m[i]); foto1(s.id); let ok = true;
  if (s.tipo === 'esquina') { const e = esq(s.id); const f = e.off || [0, 0]; ok = llevarEsquina(e, [e.ar[0] + d[0], e.ar[1] + d[2]]); if (ok) e.off = [f[0] + d[0], f[1] + d[2]]; }
  else if (s.tipo === 'alto') { H.alto += d[1] * escala(); H.altoFijo = false; G.encajar(H); }
  else { const o = hueco(s.id), w = G.pared(H, o.pared), a = (mapear(), paredAR(o.pared)), k = w.L / a.L, du = (d[0] * a.d[0] + d[2] * a.d[1]) * k, dv = d[1] * escala(), l = f.lado; moverLado(o, l, o.t * w.L + l[0] * o.w / 2 + du, o.y + o.h / 2 + l[1] * o.h / 2 + dv); }
  if (ok) f.m = p; else { pila.pop(); avisar('Ahí no cuadra con el resto o con una medida fijada', 4500); }
  guardar(); salirFoto();
};
/* ================= Ajustar sobre la imagen congelada ================= */
const al = $('aLienzo'), ac = al.getContext('2d'); let congelando = null;
/* Congela lo que se ve; g es el punto tocado, si lo hay. */
function congelar(g) {
  if (congelando || !C || C.k || C.lejos || H.y == null) return; const f = 'a' + Date.now() + '.jpg', h = H.id; congelando = f;
  esperan[f] = { h, m: null, donde: x => { const im = new Image(); im.onload = () => { congelando = null; if (pantalla !== 'ar' || !H || H.id !== h) return; mapear(); aj = { foto: x, im, sel: g, pasos: pila.length, z: 1, x: 0, y: 0, f: HA.f || null }; ir('ajuste'); pintarAjuste(); }; im.onerror = () => { congelando = null; }; im.src = 'fotos/' + h + '/' + f; } };
  setTimeout(() => { if (congelando === f) congelando = null; }, 4000); N.vibrar(15); N.foto(h, f);
}
/* Tocar un punto en la cámara lo congela y lo elige. */
$('toque').addEventListener('pointerup', e => {
  if (reco || mover || ini || tapada || recien || !C || !C.vp) return; let m = null;
  agarres().forEach(g => { const q = G.proyectar(C.vp, g.p); if (!q) return; const d = Math.hypot(q[0] * innerWidth - e.clientX, q[1] * innerHeight - e.clientY); if (d < 44 && (!m || d < m.d)) m = { d, g }; }); if (m) congelar(m.g);
});
function salirAjuste() { aj = null; muestras = []; rayo = null; C = null; guardar(); ir('ar'); botonesAR(); }
$('aListo').onclick = salirAjuste; $('aDeshacer').onclick = () => { deshacer(); };
$('aApuntar').onclick = () => { const g = aj.sel; salirAjuste(); mover = { tipo: 'esquina', id: g.id }; botonesAR(); };
const aPant = q => [q[0] * al.clientWidth * aj.z + aj.x, q[1] * al.clientHeight * aj.z + aj.y], aFrac = p => [(p[0] - aj.x) / aj.z / al.clientWidth, (p[1] - aj.y) / aj.z / al.clientHeight];
const paredSuelo = id => { const w = paredAR(id); return [[w.a[0], H.y, w.a[1]], [w.b[0], H.y, w.b[1]]]; };
function pintarAjuste() {
  if (!aj) return; const W = al.clientWidth, A = al.clientHeight, D = devicePixelRatio; if (!W) return;
  if (al.width !== Math.round(W * D)) { al.width = Math.round(W * D); al.height = Math.round(A * D); }
  mapear(); ac.setTransform(D, 0, 0, D, 0, 0); ac.fillStyle = '#17181b'; ac.fillRect(0, 0, W, A); escenaAjuste();
  if (aj.dedo) { const R = 66, c = aj.centro, p = aj.dedo, y = p[1] - 140 < R + 90 ? p[1] + 140 : p[1] - 140, x = Math.min(Math.max(p[0], R + 6), W - R - 6); ac.save(); ac.beginPath(); ac.arc(x, y, R, 0, 7); ac.clip(); ac.translate(x, y); ac.scale(2.5, 2.5); ac.translate(-c[0], -c[1]); escenaAjuste(2.5); ac.restore(); ac.strokeStyle = '#fff'; ac.lineWidth = 2; ac.beginPath(); ac.arc(x, y, R, 0, 7); ac.stroke(); }
  const g = aj.sel, n = H.esquinas.length; let t = 'Toca un punto y arrástralo', s = 'También puedes arrastrar la línea de una pared';
  if (g) {
    const i = H.esquinas.findIndex(e => e.id === g.id), L = j => { const e = H.esquinas[(j + n) % n]; return G.m(G.pared(H, e.id).L); };
    if (g.tipo === 'esquina') { t = n < 2 ? 'Esquina' : H.cerrada || (i && i < n - 1) ? `${L(i - 1)} · ${L(i)} m` : `${L(i ? i - 1 : i)} m`; s = 'Cuadra las líneas con el rodapié que se vea'; }
    else if (g.tipo === 'pared') { t = `Pared de ${L(i)} m`; s = 'Llévala hasta su rodapié'; }
    else if (g.tipo === 'techo') { t = `Altura ${G.m(H.alto)} m`; s = 'Súbela o bájala hasta el techo'; }
    else { const o = hueco(g.id); t = `${TIPOS[o.tipo]} ${G.m(o.w)} × ${G.m(o.h)} m`; s = 'Lleva el punto a su sitio'; }
  }
  $('aTexto').children[0].textContent = t; $('aTexto').children[1].textContent = s; $('aDeshacer').disabled = pila.length <= aj.pasos; $('aApuntar').hidden = !(g && g.tipo === 'esquina');
}
function escenaAjuste(k = 1) {
  const W = al.clientWidth, A = al.clientHeight, vp = aj.foto.vp, y = H.y, alto = H.alto / Esc, E = HA.esquinas, n = E.length, v3 = (p, h = 0) => [p[0], y + h, p[1]];
  ac.imageSmoothingQuality = 'high'; ac.drawImage(aj.im, aj.x, aj.y, W * aj.z, A * aj.z);
  const L = (a, b, c, w) => { const q = G.segmento(vp, a, b); if (!q) return; ac.beginPath(); ac.moveTo(...aPant(q[0])); ac.lineTo(...aPant(q[1])); ac.lineCap = 'round'; ac.strokeStyle = 'rgba(0,0,0,.45)'; ac.lineWidth = (w + 1.6) / k; ac.stroke(); ac.strokeStyle = c; ac.lineWidth = w / k; ac.stroke(); };
  E.forEach((e, i) => { if (i === n - 1 && n < 3) return; const b = E[(i + 1) % n], g = aj.sel, s = g && ((g.tipo === 'pared' && g.id === e.id) || (g.tipo === 'esquina' && (g.id === e.id || g.id === b.id))); L(v3(e.p), v3(b.p), s ? NARANJA : BLANCO, s ? 2.5 : 2); if (H.cerrada && alto) { L(v3(e.p), v3(e.p, alto), BLANCO, 1.2); L(v3(e.p, alto), v3(b.p, alto), g && g.tipo === 'techo' ? NARANJA : BLANCO, 1.5); } });
  H.huecos.forEach(o => { const w = paredAR(o.pared), a = o.t * w.L - o.w / 2 / Esc, b = a + o.w / Esc, q = [[a, o.y], [b, o.y], [b, o.y + o.h], [a, o.y + o.h]].map(([m, h]) => [w.a[0] + w.d[0] * m, y + h / Esc, w.a[1] + w.d[1] * m]); q.forEach((p, i) => L(p, q[(i + 1) % 4], VERDE, 1.5)); });
  agarres().forEach(g => { const q = G.proyectar(vp, g.p); if (!q) return; const p = aPant(q), s = mismo(g, aj.sel), R = (g.tipo === 'esquina' ? 12 : 9) / k; ac.beginPath(); ac.arc(...p, R, 0, 7); ac.fillStyle = s ? 'rgba(255,176,46,.35)' : 'rgba(255,255,255,.3)'; ac.fill(); ac.strokeStyle = s ? NARANJA : BLANCO; ac.lineWidth = 2 / k; ac.stroke(); ac.beginPath(); ac.arc(...p, 1.5 / k, 0, 7); ac.fillStyle = s ? NARANJA : BLANCO; ac.fill(); });
}
/* Dónde cae un toque, en el plano por el que se mueve lo elegido. */
function enAjuste(g, p) {
  const { vp, pos } = aj.foto, d = G.rayoFoto(vp, pos, ...aFrac(p)); let q = [0, H.y, 0], n = [0, 1, 0];
  if (g.tipo === 'techo') { const e = HA.esquinas.find(e => e.id === g.id).p; q = [e[0], 0, e[1]]; n = [pos[0] - e[0], 0, pos[2] - e[1]]; }
  else if (g.tipo === 'hueco') { const w = paredAR(hueco(g.id).pared), k = G.planoPared(w.a, w.b, H.y); q = k.q; n = k.n; }
  const r = G.enPlano(pos, d, q, n); return r && Math.hypot(r[0] - pos[0], r[2] - pos[2]) < 20 ? { p: r, q, n } : null;
}
/* Mueve lo elegido. da: desde dónde y hasta dónde, en metros del AR. */
function moverAjuste(g, a, b) {
  const d = b.map((v, i) => v - a[i]);
  if (g.tipo === 'techo') { const v = (H.alto / Esc + d[1]) * Esc; if (H.altoFijo || v < 1 || v > 9) return false; H.alto = v; G.encajar(H); return true; }
  if (g.tipo === 'hueco') { const o = hueco(g.id), w = G.pared(H, o.pared), u = paredAR(o.pared), k = w.L / u.L, l = g.lado; moverLado(o, l, o.t * w.L + l[0] * o.w / 2 + (d[0] * u.d[0] + d[2] * u.d[1]) * k, o.y + o.h / 2 + l[1] * o.h / 2 + d[1] * Esc); return true; }
  const m = {}, ps = arPts(), i = H.esquinas.findIndex(e => e.id === g.id), n = ps.length;
  if (g.tipo === 'esquina') m[g.id] = [ps[i][0] + d[0], ps[i][1] + d[2]];
  else { const w = paredAR(g.id), N = [-w.d[1], w.d[0]], k = G.correrPared(ps, i, d[0] * N[0] + d[2] * N[1]); m[g.id] = k[0]; m[H.esquinas[(i + 1) % n].id] = k[1]; }
  if (H.editado) { if (!G.moverVarias(H, Object.fromEntries(Object.entries(m).map(([id, q]) => [id, aj.f.inv(q)])))) return false; }
  else if (H.cerrada && G.seCruza(H.esquinas.map(e => m[e.id] || e.ar))) return false;
  for (const id in m) { const e = esq(id), f = e.off || [0, 0]; e.off = [f[0] + m[id][0] - e.ar[0], f[1] + m[id][1] - e.ar[1]]; e.ar = m[id]; if (!H.editado) e.p = m[id].slice(); delete e.nueva; }
  return true;
}
/* La foto congelada pasa a ser la del punto, con su marca nueva. */
function fotosAjuste(g) {
  const pon = (p, q, n) => ({ f: aj.foto.f, vp: aj.foto.vp, pos: aj.foto.pos, m: p, q, n }), y = H.y; mapear();
  const l = g.tipo === 'pared' ? [g.id, H.esquinas[(H.esquinas.findIndex(e => e.id === g.id) + 1) % H.esquinas.length].id] : [g.id];
  if (g.tipo === 'esquina' || g.tipo === 'pared') l.forEach(id => { const e = esq(id), p = HA.esquinas.find(x => x.id === id).p, m = [p[0], y, p[1]], q = G.proyectar(aj.foto.vp, m), ve = q && q[0] > 0 && q[0] < 1 && q[1] > 0 && q[1] < 1; e.err = ve ? G.error(aj.foto.pos, m, [0, 1, 0]) : 0; if (ve) e.foto = pon(m, [0, y, 0], [0, 1, 0]); else delete e.foto; e.ojo = ve ? aj.foto.pos.slice() : null; e.sy = y; });
  else { const a = agarres().find(x => mismo(x, g)), k = enAjuste(g, aPant(G.proyectar(aj.foto.vp, a.p))); if (!k) return; if (g.tipo === 'techo') H.altoFoto = pon(a.p, k.q, k.n); else { const o = hueco(g.id); o.fotos = (o.fotos || []).filter(f => String(f.lado) !== String(g.lado)).concat({ ...pon(a.p, k.q, k.n), lado: g.lado }); } }
}
(() => {
  const ds = new Map(); let mov = 0, sep = null, g = null, a = null, base = null, desde = null, bien = null, falla = false;
  const punto = p => { let m = null; agarres().forEach(x => { const q = G.proyectar(aj.foto.vp, x.p); if (!q) return; const c = aPant(q), d = Math.hypot(c[0] - p[0], c[1] - p[1]) - (mismo(x, aj.sel) ? 14 : 0); if (d < 34 && (!m || d < m.d)) m = { d, g: x }; }); if (m) return m.g;
    H.esquinas.forEach((e, i) => { if (!H.cerrada) return; const s = G.segmento(aj.foto.vp, ...paredSuelo(e.id)); if (!s) return; const [u, v] = s.map(aPant), L = Math.hypot(v[0] - u[0], v[1] - u[1]) || 1, t = Math.min(Math.max(((p[0] - u[0]) * (v[0] - u[0]) + (p[1] - u[1]) * (v[1] - u[1])) / L / L, 0), 1), d = Math.hypot(u[0] + (v[0] - u[0]) * t - p[0], u[1] + (v[1] - u[1]) * t - p[1]); if (d < 24 && (!m || d < m.d)) m = { d, g: { tipo: 'pared', id: e.id } }; }); return m && m.g; };
  al.addEventListener('pointerdown', e => {
    try { al.setPointerCapture(e.pointerId); } catch (_) {} const p = [e.clientX, e.clientY]; ds.set(e.pointerId, p); sep = null;
    if (ds.size > 1) { if (base) acabar(); g = null; mov = 99; return; }
    mapear(); mov = 0; g = punto(p); if (g) { aj.sel = g; desde = p; a = enAjuste(g, p); } else a = null; pintarAjuste();
  });
  const acabar = () => { if (bien) { fotosAjuste(g); N.vibrar(15); } else { restaurar(base); pila.pop(); } if (falla) avisar(g.tipo === 'techo' && H.altoFijo ? 'La altura tiene una medida real fijada' : 'Ahí no cuadra con el resto o con una medida fijada'); base = null; aj.dedo = null; guardar(); pintarAjuste(); };
  al.addEventListener('pointermove', e => {
    const q = ds.get(e.pointerId); if (!q || !aj) return; const p = [e.clientX, e.clientY]; mov += Math.hypot(p[0] - q[0], p[1] - q[1]); ds.set(e.pointerId, p); if (mov < 6) return;
    if (ds.size > 1) { const [u, v] = [...ds.values()], m = { d: Math.hypot(u[0] - v[0], u[1] - v[1]), c: [(u[0] + v[0]) / 2, (u[1] + v[1]) / 2] }; if (sep) { const z = Math.min(8, Math.max(1, aj.z * m.d / (sep.d || 1))), k = z / aj.z; aj.x = m.c[0] + (aj.x - sep.c[0]) * k; aj.y = m.c[1] + (aj.y - sep.c[1]) * k; aj.z = z; } sep = m; }
    else if (g && a) {
      if (!base) { foto1(g.tipo === 'esquina' ? g.id : g.tipo === 'pared' ? [g.id, H.esquinas[(H.esquinas.findIndex(x => x.id === g.id) + 1) % H.esquinas.length].id] : undefined); base = JSON.stringify(H); bien = null; }
      restaurar(base); mapear(); const b = enAjuste(g, p); falla = !(b && moverAjuste(g, a.p, b.p)); if (!falla) bien = b.p; else { restaurar(base); mapear(); if (bien) moverAjuste(g, a.p, bien); }
      mapear(); const c = g.tipo === 'pared' ? p : aPant(G.proyectar(aj.foto.vp, agarres().find(x => mismo(x, g)).p) || aFrac(p)); aj.dedo = p; aj.centro = c;
    } else if (!g) { aj.x += p[0] - q[0]; aj.y += p[1] - q[1]; }
    const W = al.clientWidth, A = al.clientHeight; aj.x = Math.min(0, Math.max(W * (1 - aj.z), aj.x)); aj.y = Math.min(0, Math.max(A * (1 - aj.z), aj.y)); requestAnimationFrame(pintarAjuste);
  });
  const fin = e => { if (!ds.delete(e.pointerId)) return; sep = null; if (base) acabar(); else if (e.type === 'pointerup' && mov < 6 && !g && aj) { aj.sel = null; pintarAjuste(); } };
  al.addEventListener('pointerup', fin); al.addEventListener('pointercancel', fin);
})();
inicio();
