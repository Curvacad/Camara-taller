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
