const t = require('node:test'), A = require('node:assert'), G = require('../src/main/assets/geo.js');
const cerca = (a, b, e = 1e-3) => A.ok(Math.abs(a - b) < e, `${a} != ${b}`);
const hab = ps => ({ esquinas: ps.map((p, i) => ({ id: 'e' + i, p: p.slice(), ar: p.slice() })), fijas: {}, alto: 2.5, huecos: [], escuadra: null });
const L6 = [[0, 0], [4, 0], [4, 3], [2.5, 3], [2.5, 2], [0, 2]];
t('superficie en L', () => cerca(G.superficie(hab(L6)), 9.5));
t('ajustar todo reescala altura y huecos', () => {
  const h = hab(L6); h.huecos.push({ id: 'p', tipo: 'puerta', pared: 'e0', t: .5, w: .8, h: 2, y: 0 });
  A.ok(G.medir(h, 'e0', 4.08, true)); cerca(G.pared(h, 'e1').L, 3.06); cerca(h.alto, 2.55); cerca(h.huecos[0].w, .816); cerca(h.huecos[0].t, .5);
});
t('solo esta pared deja la planta cerrada y el resto casi igual', () => {
  const h = hab([[0, 0], [2.1, 0], [2.1, 4], [0, 4]]); A.ok(G.medir(h, 'e0', 2.5, false)); cerca(G.pared(h, 'e0').L, 2.5); cerca(h.alto, 2.5); cerca(G.pared(h, 'e2').L, 2.1);
});
t('escuadrada: cambiar una pared cambia la de enfrente', () => {
  const h = hab([[0, 0], [2.1, .03], [2.08, 4], [0.02, 3.97]]); A.ok(G.escuadrar(h, true)); A.ok(G.medir(h, 'e0', 2.5, false));
  cerca(G.pared(h, 'e0').L, 2.5); cerca(G.pared(h, 'e2').L, 2.5);
  const a = G.pared(h, 'e0').d, b = G.pared(h, 'e1').d; cerca(a[0] * b[0] + a[1] * b[1], 0, 1e-6);
});
t('dos medidas se respetan a la vez', () => { const h = hab(L6); G.medir(h, 'e0', 4.1, true); A.ok(G.medir(h, 'e1', 3, false)); cerca(G.pared(h, 'e0').L, 4.1, .002); cerca(G.pared(h, 'e1').L, 3, .002); });
t('medida imposible se rechaza sin tocar nada', () => {
  const h = hab([[0, 0], [2, 0], [2, 4], [0, 4]]); G.escuadrar(h, true); A.ok(G.medir(h, 'e0', 2.1, false)); const antes = JSON.stringify(h);
  A.equal(G.medir(h, 'e2', 3, false), false); A.equal(JSON.stringify(h), antes);
});
t('escuadrar respeta la pared en diagonal', () => { const h = hab([[0, 0], [4, .1], [4.05, 2], [3, 3], [0, 3.05]]); A.ok(G.escuadrar(h, true)); A.equal(h.escuadra.r.e2, undefined); });
t('mover respeta la pared fijada', () => { const h = hab(L6); h.fijas.e0 = 4; A.ok(G.mover(h, 'e1', [4.5, .3])); cerca(G.pared(h, 'e0').L, 4, .002); });
t('semejanza', () => { const f = G.semejanza([[0, 0], [1, 0], [1, 2]], [[5, 5], [5, 7], [1, 7]]), q = f([0, 2]); cerca(f.s, 2); cerca(q[0], 1); cerca(q[1], 5); });
t('esquina tapada', () => { const c = G.cruce([0, 0], [1, 0], [3, 2], [3, 1]); cerca(c[0], 3); cerca(c[1], 0); A.equal(G.cruce([0, 0], [1, 0], [0, 1], [1, 1.05]), null); });
t('rayo a la pared más cercana (columna)', () => { const r = G.paredEnRayo([1, 1.5, 1], [1, 0, 0], [[0, 0], [4, 0], [4, 3], [0, 3]], 0); A.equal(r.i, 1); cerca(r.u, 1); cerca(r.v, 1.5); });
t('partir y quitar conservan la puerta en su sitio', () => {
  const h = hab([[0, 0], [4, 0], [4, 3], [0, 3]]); h.huecos.push({ id: 'p', tipo: 'puerta', pared: 'e0', t: .75, w: .8, h: 2, y: 0 }); const c = G.centro(h, h.huecos[0]);
  G.partir(h, 'e0', 'n'); A.equal(h.huecos[0].pared, 'n'); cerca(G.dist(G.centro(h, h.huecos[0]), c), 0); A.ok(G.quitar(h, 'n')); A.equal(h.huecos[0].pared, 'e0'); cerca(h.huecos[0].t, .75);
});
t('consejo', () => { const h = hab(L6); A.equal(G.consejo(h, 'e0', 4.08).todo, true); A.equal(G.consejo(h, 'e0', 4.76).todo, false); });
t('numero', () => { A.equal(G.numero('2,5'), 2.5); A.equal(G.numero('250'), 2.5); A.equal(G.numero(''), null); });
t('encaje: una esquina mala no arrastra a las demás', () => { const a = [[0, 0], [4, 0], [4, 3], [0, 3]], b = [[0, 0], [4, 0], [4, 3], [.45, 3]], f = G.encaje(a, b); [0, 1, 2].forEach(i => A.ok(G.dist(f(a[i]), b[i]) < .02)); });
t('recolocar', () => { const g = p => [-p[1] + 2, p[0] - 1], M = G.recolocar([0, 0], [3, 1], g([0, 0]), g([3, 1])); cerca(M.error, 0); const h = hab([[0, 0], [3, 1], [1, 4]]); h.y = 0; G.trasladar(h, M, .1); h.esquinas.forEach(e => cerca(G.dist(e.ar, g(e.p)), 0)); cerca(h.y, .1); });
const nuevo = (c, x = {}) => ({ id: 'm' + Math.random(), clase: c, ...(({ w, f, h, y }) => ({ w, f, h, y }))(G.CLASES[c]), ...x });
const sala = () => { const h = hab([[0, 0], [5, 0], [5, 4], [0, 4]]); h.muebles = []; return h; };
t('el volumen queda dentro, con la espalda en la pared, en los dos sentidos', () => { for (const ps of [[[0, 0], [5, 0], [5, 4], [0, 4]], [[0, 0], [0, 4], [5, 4], [5, 0]]]) { const h = hab(ps); h.muebles = []; h.esquinas.forEach(e => { const m = nuevo('sofa'); A.ok(G.colocar(h, m, e.id)); A.equal(G.sale(h, m), false); const b = G.base(h, m), w = G.pared(h, e.id); cerca(Math.abs((b.c[0] - w.a[0]) * w.d[1] - (b.c[1] - w.a[1]) * w.d[0]), .45); }); } });
t('busca hueco sin tapar la puerta ni pisar otro', () => { const h = sala(); h.huecos.push({ id: 'p', tipo: 'puerta', pared: 'e0', t: .5, w: .8, h: 2, y: 0 }); const a = nuevo('estanteria'), b = nuevo('estanteria'); G.colocar(h, a, 'e0'); h.muebles.push(a); G.colocar(h, b, 'e0'); h.muebles.push(b); [a, b].forEach(m => { A.equal(G.tapa(h, m).length, 0); A.equal(G.pisa(h, m).length, 0); }); });
t('avisa de lo que tapa, según la altura', () => { const h = sala(); h.huecos.push({ id: 'v', tipo: 'ventana', pared: 'e0', t: .5, w: 1.2, h: 1.2, y: .95 }); A.equal(G.tapa(h, nuevo('radiador', { pared: 'e0', t: .5 })).length, 0); A.equal(G.tapa(h, nuevo('estanteria', { pared: 'e0', t: .5 })).length, 1); });
t('la tele se centra sobre su mueble', () => { const h = sala(), b = nuevo('bajo', { pared: 'e2', t: .3 }); h.muebles.push(b); const m = nuevo('tele'); A.ok(G.colocar(h, m)); A.equal(m.pared, 'e2'); cerca(m.t, .3); A.ok(m.y >= .55); });
t('no cabe', () => A.equal(G.colocar(hab([[0, 0], [1, 0], [1, 1], [0, 1]]), nuevo('sofa'), 'e0'), false));
t('arrastrar pega y despega; lo colgado no se suelta', () => { const h = sala(), m = nuevo('sofa'), r = nuevo('radiador'); G.llevar(h, m, [2.5, .5]); A.equal(m.pared, 'e0'); G.llevar(h, m, [2.5, 2]); A.equal(m.pared, null); cerca(m.p[1], 2); G.llevar(h, r, [2.4, 1.9]); A.ok(r.pared); });
t('mesa suelta: dentro y con holguras correctas', () => { const h = sala(), m = nuevo('comedor'); G.colocar(h, m); A.equal(G.sale(h, m), false); const s = G.holguras(h, m).map(g => g.L); A.equal(s.length, 4); cerca(s[0] + s[1] + 1.6, 5); cerca(s[2] + s[3] + .9, 4); });
t('escuadrar y ajustar todo llevan consigo lo suelto', () => { const h = hab([[0, 0], [5, .1], [4.9, 4.1], [-.1, 4]]); h.muebles = [nuevo('comedor', { p: [2.45, 2.05], a: 0, pared: null })]; const m = h.muebles[0]; const d = G.holguras(h, m).map(g => g.L); G.escuadrar(h, true); G.holguras(h, m).forEach((g, i) => cerca(g.L, d[i], .06)); G.medir(h, 'e0', 5.25, true); A.ok(!G.sale(h, m)); cerca(m.w, 1.6); });
t('error: crece de lejos y sentado', () => { const e = (h, d) => G.error([0, h, 0], [d, 0, 0], [0, 1, 0]); A.ok(e(1.5, 1.5) < .04); A.ok(e(1.5, 5) > .14); A.ok(e(1.1, 5) > e(1.5, 5)); });
t('pared vista desde fuera: ignora la que da la espalda', () => { for (const ps of [[[0, 0], [5, 0], [5, 4], [0, 4]], [[0, 0], [0, 4], [5, 4], [5, 0]]]) { const h = hab(ps), k = G.paredVista(h, [2, 1.2, 9], [0, 0, -1]), w = G.pared(h, k.id); cerca(w.a[1], 0); cerca(w.b[1], 0); cerca(k.v, 1.2); } });
t('en la pared se imanta al suelo, al extremo y al vecino', () => { const h = sala(), a = nuevo('aparador', { pared: 'e0', t: .5 }), b = nuevo('estanteria'); h.muebles.push(a, b); G.enPared(h, b, 'e0', .43, .05); cerca(b.y, 0); cerca(b.t * 5, .4); G.enPared(h, b, 'e0', 3.72, .02); cerca(b.t * 5 - .4, 3.3); A.equal(G.enPared(h, nuevo('sofa', { w: 9 }), 'e0', 1, 0), false); });
