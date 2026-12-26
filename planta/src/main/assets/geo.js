/* Planta: geometría pura. Una habitación en planta es una lista de esquinas {id, p:[x,z], ar:[x,z]}.
   La pared i va de la esquina i a la i+1 y lleva el id de su primera esquina. Metros. */
(function (raiz) {
  const G = {};
  const sub = (a, b) => [a[0] - b[0], a[1] - b[1]];
  const dist = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);
  G.dist = dist;
  G.area = ps => { let s = 0; ps.forEach((p, i) => { const q = ps[(i + 1) % ps.length]; s += p[0] * q[1] - q[0] * p[1]; }); return s / 2; };
  G.pts = h => h.esquinas.map(e => e.p);
  G.pared = (h, id, k = 'p') => {
    const n = h.esquinas.length, i = h.esquinas.findIndex(e => e.id === id);
    if (i < 0) return null;
    const a = h.esquinas[i][k], b = h.esquinas[(i + 1) % n][k], L = dist(a, b) || 1e-6;
    return { i, a, b, L, d: [(b[0] - a[0]) / L, (b[1] - a[1]) / L] };
  };

  /* ---------- rayos (3D: x, y arriba, z) ---------- */
  G.enPlano = (o, d, q, n) => {
    const k = d[0] * n[0] + d[1] * n[1] + d[2] * n[2];
    if (Math.abs(k) < 1e-5) return null;
    const t = ((q[0] - o[0]) * n[0] + (q[1] - o[1]) * n[1] + (q[2] - o[2]) * n[2]) / k;
    return t > .05 && t < 40 ? [o[0] + d[0] * t, o[1] + d[1] * t, o[2] + d[2] * t] : null;
  };
  G.enSuelo = (o, d, y) => G.enPlano(o, d, [0, y, 0], [0, 1, 0]);
  G.planoPared = (a, b, y) => { const L = dist(a, b) || 1e-6; return { q: [a[0], y, a[1]], n: [-(b[1] - a[1]) / L, 0, (b[0] - a[0]) / L] }; };
  /* Primera pared que toca el rayo. ps en coordenadas del AR. */
  G.paredEnRayo = (o, d, ps, y) => {
    let r = null;
    ps.forEach((a, i) => {
      const b = ps[(i + 1) % ps.length], pl = G.planoPared(a, b, y), h = G.enPlano(o, d, pl.q, pl.n);
      if (!h) return;
      const L = dist(a, b), u = ((h[0] - a[0]) * (b[0] - a[0]) + (h[2] - a[1]) * (b[1] - a[1])) / (L || 1e-6);
      if (u < -.02 || u > L + .02) return;
      const t = Math.hypot(h[0] - o[0], h[1] - o[1], h[2] - o[2]);
      if (!r || t < r.t) r = { i, u, v: h[1] - y, p: h, t, L };
    });
    return r;
  };
  /* Error probable de un punto: medio grado de puntería y 1 cm en la altura del plano. De lejos y en rasante crece mucho. */
  G.error = (o, p, n) => {
    const v = p.map((x, i) => x - o[i]), D = Math.hypot(...v), c = Math.max(Math.abs(v[0] * n[0] + v[1] * n[1] + v[2] * n[2]) / D, .02);
    return Math.hypot(.0087 * D / c, Math.abs(n[1]) > .5 ? .01 * Math.sqrt(1 - Math.min(c * c, 1)) / c : 0);
  };
  G.invertir = m => {
    const a = Array.from({ length: 4 }, (_, r) => [0, 1, 2, 3].map(c => m[c * 4 + r]).concat([0, 1, 2, 3].map(c => c === r ? 1 : 0)));
    for (let c = 0; c < 4; c++) {
      let p = c; for (let r = c + 1; r < 4; r++) if (Math.abs(a[r][c]) > Math.abs(a[p][c])) p = r;
      [a[c], a[p]] = [a[p], a[c]];
      const k = a[c][c]; for (let j = 0; j < 8; j++) a[c][j] /= k;
      for (let r = 0; r < 4; r++) if (r !== c) { const f = a[r][c]; for (let j = 0; j < 8; j++) a[r][j] -= f * a[c][j]; }
    }
    const o = []; for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) o.push(a[r][c + 4]);
    return o;
  };
  const mul = (m, v) => [0, 1, 2, 3].map(r => m[r] * v[0] + m[4 + r] * v[1] + m[8 + r] * v[2] + m[12 + r] * v[3]);
  /* Punto 3D -> fracción de imagen (0..1, y hacia abajo). */
  G.proyectar = (vp, p) => { const o = mul(vp, [p[0], p[1], p[2], 1]); return o[3] > 0 ? [(o[0] / o[3] + 1) / 2, (1 - o[1] / o[3]) / 2] : null; };
  /* Trozo visible de un segmento 3D, en fracciones de imagen. */
  G.segmento = (vp, a, b) => {
    let A = mul(vp, [...a, 1]), B = mul(vp, [...b, 1]); const k = .05; if (A[3] < k && B[3] < k) return null;
    const c = (u, v) => { const t = (k - u[3]) / (v[3] - u[3]); return u.map((x, i) => x + (v[i] - x) * t); }; if (A[3] < k) A = c(A, B); else if (B[3] < k) B = c(B, A);
    return [A, B].map(o => [(o[0] / o[3] + 1) / 2, (1 - o[1] / o[3]) / 2]);
  };
  G.rayoFoto = (vp, pos, x, y) => {
    const o = mul(G.invertir(vp), [x * 2 - 1, 1 - y * 2, .5, 1]), q = [o[0] / o[3], o[1] / o[3], o[2] / o[3]];
    const d = [q[0] - pos[0], q[1] - pos[1], q[2] - pos[2]], L = Math.hypot(...d);
    return d.map(v => v / L);
  };

  /* ---------- planta ---------- */
  G.cruce = (a, b, c, d) => {
    const r = sub(b, a), s = sub(d, c), k = r[0] * s[1] - r[1] * s[0];
    if (Math.abs(k) < .17 * Math.hypot(...r) * Math.hypot(...s)) return null; // menos de 10° entre paredes
    const t = ((c[0] - a[0]) * s[1] - (c[1] - a[1]) * s[0]) / k;
    return [a[0] + r[0] * t, a[1] + r[1] * t];
  };
  G.seCruza = ps => {
    const n = ps.length, o = (a, b, c) => (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    for (let i = 0; i < n; i++) for (let j = i + 2; j < n; j++) {
      if (i === 0 && j === n - 1) continue;
      const a = ps[i], b = ps[(i + 1) % n], c = ps[j], d = ps[(j + 1) % n];
      if (o(a, b, c) * o(a, b, d) < 0 && o(c, d, a) * o(c, d, b) < 0) return true;
    }
    return false;
  };
  /* Giro, escala y desplazamiento que mejor llevan as a bs. */
  G.semejanza = (as, bs, w = as.map(() => 1)) => {
    const n = w.reduce((s, v) => s + v, 0), m = l => [l.reduce((s, p, i) => s + p[0] * w[i], 0) / n, l.reduce((s, p, i) => s + p[1] * w[i], 0) / n];
    const ca = m(as), cb = m(bs); let re = 0, im = 0, k = 0;
    as.forEach((p, i) => { const a = sub(p, ca), b = sub(bs[i], cb); re += w[i] * (a[0] * b[0] + a[1] * b[1]); im += w[i] * (a[0] * b[1] - a[1] * b[0]); k += w[i] * (a[0] * a[0] + a[1] * a[1]); });
    if (k < 1e-9) { re = 1; im = 0; } else { re /= k; im /= k; }
    const f = p => { const a = sub(p, ca); return [cb[0] + re * a[0] - im * a[1], cb[1] + im * a[0] + re * a[1]]; };
    f.s = Math.hypot(re, im); const d = re * re + im * im;
    f.inv = q => { const b = sub(q, cb); return [ca[0] + (re * b[0] + im * b[1]) / d, ca[1] + (re * b[1] - im * b[0]) / d]; };
    return f;
  };
  /* Igual, pero una esquina mal marcada apenas arrastra a las demás. */
  G.encaje = (as, bs) => {
    let f = G.semejanza(as, bs);
    if (as.length > 2) for (let i = 0; i < 12; i++) f = G.semejanza(as, bs, as.map((p, j) => 1 / Math.max(dist(f(p), bs[j]), .01)));
    return f;
  };
  /* Giro y desplazamiento, sin escala, que lleva a y b a las posiciones nuevas a2 y b2. */
  G.recolocar = (a, b, a2, b2, clavada) => {
    const t = Math.atan2(b2[1] - a2[1], b2[0] - a2[0]) - Math.atan2(b[1] - a[1], b[0] - a[0]), c = Math.cos(t), k = Math.sin(t);
    const m = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2], n = [(a2[0] + b2[0]) / 2, (a2[1] + b2[1]) / 2];
    if (clavada) { m[0] = a[0]; m[1] = a[1]; n[0] = a2[0]; n[1] = a2[1]; } // mientras se apunta, gira alrededor de la primera
    return { c, k, x: n[0] - c * m[0] + k * m[1], z: n[1] - k * m[0] - c * m[1], error: Math.abs(dist(a, b) - dist(a2, b2)) };
  };
  const girar = (M, p, dy) => [M.c * p[0] - M.k * p[2] + M.x, p[1] + dy, M.k * p[0] + M.c * p[2] + M.z];
  /* Lleva al sitio nuevo todo lo que está en coordenadas del AR: esquinas y fotos. */
  G.trasladar = (h, M, dy) => {
    const f = o => {
      if (!o) return; o.pos = girar(M, o.pos, dy); o.m = girar(M, o.m, dy); o.q = girar(M, o.q, dy);
      o.n = [M.c * o.n[0] - M.k * o.n[2], o.n[1], M.k * o.n[0] + M.c * o.n[2]];
      const I = G.invertir([M.c, 0, M.k, 0, 0, 1, 0, 0, -M.k, 0, M.c, 0, M.x, dy, M.z, 1]), v = o.vp, r = [];
      for (let c = 0; c < 4; c++) for (let i = 0; i < 4; i++) { let s = 0; for (let k = 0; k < 4; k++) s += v[k * 4 + i] * I[c * 4 + k]; r.push(s); }
      o.vp = r;
    };
    h.esquinas.forEach(e => { const q = girar(M, [e.ar[0], 0, e.ar[1]], 0); e.ar = [q[0], q[2]]; delete e.off; delete e.ojo; f(e.foto); });
    f(h.altoFoto); h.huecos.forEach(o => (o.fotos || []).forEach(f)); h.y += dy;
  };
  /* Dirección dominante de las paredes, en (-45°, 45°]. */
  G.direccion = ps => {
    let c = 0, s = 0;
    ps.forEach((p, i) => { const d = sub(ps[(i + 1) % ps.length], p), L = Math.hypot(...d), a = Math.atan2(d[1], d[0]) * 4; c += L * Math.cos(a); s += L * Math.sin(a); });
    return Math.atan2(s, c) / 4;
  };
  /* Paredes casi rectas: a qué eje pertenece cada una. */
  G.ejes = (h, tol = 14) => {
    const ps = G.pts(h), t = G.direccion(ps), r = {};
    h.esquinas.forEach((e, i) => {
      const d = sub(ps[(i + 1) % ps.length], ps[i]); let a = (Math.atan2(d[1], d[0]) - t) * 180 / Math.PI;
      const q = Math.round(a / 90); if (Math.abs(a - q * 90) <= tol) r[e.id] = Math.abs(q % 2) ? 1 : 0;
    });
    return { t, r };
  };

  function resolver(A, b) { // Gauss con pivote
    const n = b.length; A = A.map((f, i) => f.concat(b[i]));
    for (let c = 0; c < n; c++) {
      let p = c; for (let r = c + 1; r < n; r++) if (Math.abs(A[r][c]) > Math.abs(A[p][c])) p = r;
      [A[c], A[p]] = [A[p], A[c]];
      if (Math.abs(A[c][c]) < 1e-14) continue;
      for (let r = c + 1; r < n; r++) { const f = A[r][c] / A[c][c]; if (f) for (let j = c; j <= n; j++) A[r][j] -= f * A[c][j]; }
    }
    const x = Array(n).fill(0);
    for (let r = n - 1; r >= 0; r--) { let s = A[r][n]; for (let j = r + 1; j < n; j++) s -= A[r][j] * x[j]; x[r] = Math.abs(A[r][r]) < 1e-14 ? 0 : s / A[r][r]; }
    return x;
  }
  /* Recoloca las esquinas lo menos posible respecto a `meta` cumpliendo las medidas fijadas y las
     paredes escuadradas. peso: {idEsquina: cuánto se resiste a moverse}. Devuelve null si no cuadra. */
  G.ajustar = (h, meta, peso = {}) => {
    const es = h.esquinas, n = es.length, x0 = meta.flat(), x = x0.slice();
    const w = es.flatMap(e => { const k = 1 / (peso[e.id] || 1); return [k, k]; });
    const cs = [];
    es.forEach((e, i) => {
      const j = (i + 1) % n;
      if (h.fijas[e.id]) cs.push(X => { const dx = X[2 * j] - X[2 * i], dz = X[2 * j + 1] - X[2 * i + 1], L = Math.hypot(dx, dz) || 1e-6; return [L - h.fijas[e.id], [[2 * i, -dx / L], [2 * i + 1, -dz / L], [2 * j, dx / L], [2 * j + 1, dz / L]]]; });
      if (h.escuadra && h.escuadra.r[e.id] !== undefined) {
        const t = h.escuadra.t, N = h.escuadra.r[e.id] ? [Math.cos(t), Math.sin(t)] : [-Math.sin(t), Math.cos(t)];
        cs.push(X => [(X[2 * j] - X[2 * i]) * N[0] + (X[2 * j + 1] - X[2 * i + 1]) * N[1], [[2 * i, -N[0]], [2 * i + 1, -N[1]], [2 * j, N[0]], [2 * j + 1, N[1]]]]);
      }
    });
    if (!cs.length) return meta.map(p => p.slice());
    for (let it = 0; it < 60; it++) {
      const ev = cs.map(c => c(x)), dx = x.map((v, i) => x0[i] - v);
      const b = ev.map(([c, J]) => c + J.reduce((s, [i, v]) => s + v * dx[i], 0));
      const A = ev.map(([, J], r) => ev.map(([, K], c) => { let s = r === c ? 1e-9 : 0; J.forEach(([i, v]) => K.forEach(([j, u]) => { if (i === j) s += v * u * w[i]; })); return s; }));
      const l = resolver(A, b), paso = dx.slice();
      ev.forEach(([, J], r) => J.forEach(([i, v]) => { paso[i] -= w[i] * v * l[r]; }));
      let m = 0; paso.forEach((v, i) => { x[i] += v; m = Math.max(m, Math.abs(v)); });
      if (!isFinite(m)) return null;
      if (m < 1e-7) break;
    }
    if (cs.some(c => Math.abs(c(x)[0]) > .002)) return null;
    const r = es.map((_, i) => [x[2 * i], x[2 * i + 1]]);
    return Math.sign(G.area(r)) === Math.sign(G.area(meta)) && !G.seCruza(r) ? r : null;
  };
  const poner = (h, ps) => { if (!ps) return false; h.esquinas.forEach((e, i) => { e.p = ps[i]; }); G.encajar(h); return true; };

  G.moverVarias = (h, m) => poner(h, G.ajustar(h, h.esquinas.map(e => m[e.id] || e.p), Object.fromEntries(Object.keys(m).map(i => [i, 50]))));
  G.mover = (h, id, p) => G.moverVarias(h, { [id]: p });
  /* Desplaza la pared i en paralelo una distancia d; sus esquinas resbalan por las paredes vecinas. ps: puntos de la planta. */
  G.correrPared = (ps, i, d) => {
    const n = ps.length, z = ps[(i + n - 1) % n], a = ps[i], b = ps[(i + 1) % n], c = ps[(i + 2) % n], L = dist(a, b) || 1e-6, N = [-(b[1] - a[1]) / L * d, (b[0] - a[0]) / L * d];
    const a2 = [a[0] + N[0], a[1] + N[1]], b2 = [b[0] + N[0], b[1] + N[1]]; return [G.cruce(z, a, a2, b2) || a2, G.cruce(a2, b2, b, c) || b2];
  };
  G.escuadrar = (h, si) => {
    const antes = h.escuadra; h.escuadra = si ? G.ejes(h) : null;
    if (!si) return true;
    const ps = G.ajustar(h, G.pts(h));
    if (ps) { // y se endereza la vista
      const t0 = h.escuadra.t, c = Math.cos(h.escuadra.t), k = Math.sin(h.escuadra.t); h.escuadra.t = 0;
      lleno(h).forEach(o => { if (o.p) { o.a = (o.a || 0) - t0; o.p = [o.p[0] * c + o.p[1] * k, o.p[1] * c - o.p[0] * k]; } });
      return poner(h, ps.map(p => [p[0] * c + p[1] * k, p[1] * c - p[0] * k]));
    }
    h.escuadra = antes; return false;
  };
  /* Medida real de una pared. todo: reescala la habitación; si no, solo esa pared. */
  G.medir = (h, id, real, todo) => {
    const w = G.pared(h, id), k = real / w.L, antes = h.fijas[id];
    h.fijas[id] = real;
    const ps = G.ajustar(h, todo ? h.esquinas.map(e => [e.p[0] * k, e.p[1] * k]) : G.pts(h));
    if (!ps) { if (antes) h.fijas[id] = antes; else delete h.fijas[id]; return false; }
    if (todo) {
      if (!h.altoFijo) h.alto *= k;
      lleno(h).forEach(o => { if (o.p) o.p = [o.p[0] * k, o.p[1] * k]; });
      h.huecos.forEach(o => { ['w', 'h', 'y'].forEach(c => { if (!(o.fijo || {})[c]) o[c] *= k; }); });
    }
    return poner(h, ps);
  };
  /* Qué conviene hacer con una medida real. */
  G.consejo = (h, id, real) => {
    const k = real / G.pared(h, id).L - 1, pc = Math.abs(k) * 100, otras = Object.keys(h.fijas).filter(i => i !== id).length;
    if (otras) return pc <= 1.5 ? { todo: false, texto: 'Coincide con la medida que ya diste: la escala es fiable.' }
      : { todo: false, texto: 'No coincide con la medida que ya diste. Puede haber una esquina mal marcada.' };
    return pc <= 6 ? { todo: true, texto: 'Diferencia pequeña: parece la escala del AR.' } : { todo: false, texto: 'Diferencia grande: parece una esquina mal marcada.' };
  };

  /* ---------- puertas, ventanas y enchufes: {id,tipo,pared,t (centro, 0..1),w,h,y (base)} ---------- */
  G.encajar = h => h.huecos.forEach(o => {
    const w = G.pared(h, o.pared); if (!w) return;
    o.w = Math.min(Math.max(o.w, .02), w.L); o.h = Math.min(Math.max(o.h, .02), h.alto || 9);
    o.y = Math.min(Math.max(o.y, 0), (h.alto || 9) - o.h);
    const m = o.w / 2 / w.L; o.t = Math.min(Math.max(o.t, m), 1 - m);
  }) || lleno(h).forEach(o => {
    o.y = Math.max(0, Math.min(o.y, (h.alto || 9) - o.h)); const w = o.pared && G.pared(h, o.pared); if (!w) return;
    const m = o.w / 2 / w.L; o.t = m > .5 ? .5 : Math.min(Math.max(o.t, m), 1 - m);
  });
  /* ---------- volúmenes: {id,clase,w,f,h,y,n,m, pared,t | p,a}. Pegados a una pared (t: centro, 0..1) o sueltos (p: centro, a: giro) ---------- */
  G.CLASES = {
    radiador: { n: 'Radiador', w: .8, f: .1, h: .6, y: .12, modulos: 10, pieza: 'elemento', colgado: true },
    estanteria: { n: 'Estantería alta', w: .8, f: .28, h: 2, y: 0, modulos: 1, pieza: 'módulo' },
    cubos: { n: 'Estantería cubos', w: 1.5, f: .4, h: 1.5, y: 0, modulos: 1, pieza: 'módulo' },
    bajo: { n: 'Mueble de tele', w: 1.8, f: .4, h: .4, y: 0, modulos: 1, pieza: 'módulo' },
    aparador: { n: 'Aparador', w: 1.6, f: .4, h: .8, y: 0, modulos: 1, pieza: 'módulo' },
    tele: { n: 'Televisión', w: 1.23, f: .05, h: .71, y: .9, colgado: true },
    sofa: { n: 'Sofá', w: 2.2, f: .9, h: .8, y: 0 },
    centro: { n: 'Mesa de centro', w: .9, f: .55, h: .45, y: 0, suelto: true },
    comedor: { n: 'Mesa comedor', w: 1.6, f: .9, h: .75, y: 0, suelto: true },
    caja: { n: 'Caja libre', w: .5, f: .5, h: .5, y: 0 }
  };
  G.TELES = { 55: [1.23, .71], 65: [1.45, .83], 75: [1.67, .96] };
  const lleno = h => h.muebles || [];
  /* Base en planta: centro c, u a lo ancho, v hacia el frente. */
  G.base = (h, m) => {
    const w = m.pared && G.pared(h, m.pared);
    if (!w) { const u = [Math.cos(m.a || 0), Math.sin(m.a || 0)]; return { c: m.p, u, v: [-u[1], u[0]], w: m.w, f: m.f, y: m.y, h: m.h }; }
    const s = G.area(G.pts(h)) > 0 ? 1 : -1, v = [-s * w.d[1], s * w.d[0]], L = w.L * m.t;
    return { c: [w.a[0] + w.d[0] * L + v[0] * m.f / 2, w.a[1] + w.d[1] * L + v[1] * m.f / 2], u: [v[1], -v[0]], v, w: m.w, f: m.f, y: m.y, h: m.h };
  };
  G.vertices = b => [[-1, -1], [1, -1], [1, 1], [-1, 1]].map(([i, j]) => [b.c[0] + b.u[0] * i * b.w / 2 + b.v[0] * j * b.f / 2, b.c[1] + b.u[1] * i * b.w / 2 + b.v[1] * j * b.f / 2]);
  G.chocan = (a, b, e = .005) => {
    if (a.y + a.h <= b.y + e || b.y + b.h <= a.y + e) return false;
    const A = G.vertices(a), B = G.vertices(b);
    return [a.u, a.v, b.u, b.v].every(k => { const q = l => l.map(p => p[0] * k[0] + p[1] * k[1]), x = q(A), y = q(B); return Math.max(...x) > Math.min(...y) + e && Math.max(...y) > Math.min(...x) + e; });
  };
  const frente = (h, o) => G.base(h, { pared: o.pared, t: o.t, w: o.w, f: .06, y: o.y, h: o.h });
  /* Puertas, ventanas y enchufes que quedan tapados. */
  G.tapa = (h, m) => { const b = G.base(h, m); return h.huecos.filter(o => G.chocan(b, frente(h, o))); };
  G.pisa = (h, m) => { const b = G.base(h, m); return lleno(h).filter(o => o.id !== m.id && G.chocan(b, G.base(h, o))); };
  G.dentro = (ps, p) => { let d = false; ps.forEach((a, i) => { const b = ps[(i + 1) % ps.length]; if ((a[1] > p[1]) !== (b[1] > p[1]) && p[0] < (b[0] - a[0]) * (p[1] - a[1]) / (b[1] - a[1]) + a[0]) d = !d; }); return d; };
  const cruzaMuros = (h, b) => { const c = { ...b, w: b.w - .02, f: b.f - .02 }, V = G.vertices(c), ps = G.pts(h); return !V.every(p => G.dentro(ps, p)) || ps.some(p => { const x = (p[0] - c.c[0]) * c.u[0] + (p[1] - c.c[1]) * c.u[1], y = (p[0] - c.c[0]) * c.v[0] + (p[1] - c.c[1]) * c.v[1]; return Math.abs(x) < c.w / 2 && Math.abs(y) < c.f / 2; }); };
  G.sale = (h, m) => cruzaMuros(h, G.base(h, m));
  /* Busca sitio: en la pared pedida, o en la mejor; las mesas, donde haya más hueco. Devuelve si cabe. */
  G.colocar = (h, m, pared) => {
    const ps = G.pts(h), coste = q => G.tapa(h, q).length * 20 + G.pisa(h, q).length * 30 + (G.sale(h, q) ? 60 : 0); let mejor = null;
    if (!pared && G.CLASES[m.clase].suelto) {
      const xs = ps.map(p => p[0]), ys = ps.map(p => p[1]), x0 = Math.min(...xs), y0 = Math.min(...ys), W = Math.max(...xs) - x0, A = Math.max(...ys) - y0, a = W >= A ? 0 : Math.PI / 2;
      for (let i = 1; i < 24; i++) for (let j = 1; j < 24; j++) {
        const p = [x0 + W * i / 24, y0 + A * j / 24]; if (!G.dentro(ps, p)) continue;
        const d = Math.min(...h.esquinas.map(e => { const w = G.pared(h, e.id), u = Math.min(Math.max((p[0] - w.a[0]) * w.d[0] + (p[1] - w.a[1]) * w.d[1], 0), w.L); return dist(p, [w.a[0] + w.d[0] * u, w.a[1] + w.d[1] * u]); }));
        const k = coste({ ...m, pared: null, p, a }) - d; if (!mejor || k < mejor.k) mejor = { k, p, a };
      }
      m.pared = null; m.p = mejor ? mejor.p : ps[0]; m.a = a; return true;
    }
    const bajo = m.clase === 'tele' && lleno(h).filter(o => o.pared && ['bajo', 'aparador'].includes(o.clase) && (!pared || o.pared === pared))[0];
    if (bajo && G.pared(h, bajo.pared).L >= m.w) { m.pared = bajo.pared; m.t = bajo.t; m.y = Math.max(m.y, bajo.y + bajo.h + .15); G.encajar(h); return true; }
    h.esquinas.forEach(e => {
      if (pared && e.id !== pared) return; const w = G.pared(h, e.id); if (m.w > w.L + .001) return;
      const lib = w.L - m.w, n = Math.max(1, Math.ceil(lib / .05));
      for (let i = 0; i <= n; i++) { const t = (m.w / 2 + lib * i / n) / w.L, k = coste({ ...m, pared: e.id, t }) + Math.abs(t - .5) * w.L - (pared ? 0 : w.L); if (!mejor || k < mejor.k) mejor = { k, t, id: e.id }; }
    });
    if (!mejor) return false; m.pared = mejor.id; m.t = mejor.t; return true;
  };
  /* Lleva el centro de un volumen a p. Cerca de una pared se pega a ella; los colgados no se sueltan nunca. */
  G.llevar = (h, m, p) => {
    const c = G.CLASES[m.clase]; let k = null;
    h.esquinas.forEach(e => {
      const w = G.pared(h, e.id); if (m.w > w.L + .001) return; const s = G.area(G.pts(h)) > 0 ? 1 : -1, v = [-s * w.d[1], s * w.d[0]], q = sub(p, w.a);
      const u = Math.min(Math.max(q[0] * w.d[0] + q[1] * w.d[1], m.w / 2), w.L - m.w / 2), n = q[0] * v[0] + q[1] * v[1] - m.f / 2, x = q[0] * w.d[0] + q[1] * w.d[1] - u, d = Math.hypot(n, x); if (!k || d < k.d) k = { d, id: e.id, t: u / w.L };
    });
    if (k && (c.colgado || k.d < (c.suelto ? .08 : .2))) { m.pared = k.id; m.t = k.t; delete m.p; return; }
    if (c.colgado || !G.dentro(G.pts(h), p)) return;
    if (m.pared) { const b = G.base(h, m); m.a = Math.atan2(b.u[1], b.u[0]); m.pared = null; }
    m.p = p.slice();
  };
  /* Pared a la que apunta un rayo desde fuera, mirando por la cara de dentro: {id, u, v}. Coordenadas de la planta, con el suelo en 0. */
  G.paredVista = (h, o, d, solo) => {
    const s = G.area(G.pts(h)) > 0 ? 1 : -1; let m = null;
    h.esquinas.forEach(e => {
      if (solo && e.id !== solo) return; const w = G.pared(h, e.id), k = d[0] * -s * w.d[1] + d[2] * s * w.d[0]; if (!solo && k > -.05) return;
      const pl = G.planoPared(w.a, w.b, 0), kk = d[0] * pl.n[0] + d[2] * pl.n[2]; if (Math.abs(kk) < 1e-4) return;
      const t = ((w.a[0] - o[0]) * pl.n[0] + (w.a[1] - o[2]) * pl.n[2]) / kk, p = [0, 1, 2].map(i => o[i] + d[i] * t), u = (p[0] - w.a[0]) * w.d[0] + (p[2] - w.a[1]) * w.d[1];
      if (t < 0 || (!solo && (u < 0 || u > w.L || p[1] < 0 || p[1] > h.alto))) return; if (!m || t < m.t) m = { t, id: e.id, u, v: p[1], L: w.L };
    });
    return m;
  };
  /* Pone algo de pared con su centro en u y su base en y; se imanta a los extremos, al suelo y a sus vecinos. */
  G.enPared = (h, o, id, u, y, imanY = true) => {
    const w = G.pared(h, id); if (o.w > w.L + .001) return false; let a = u - o.w / 2, m = .04;
    const bordes = [[0, 0], [w.L, 1]]; lleno(h).concat(h.huecos).forEach(q => { if (q === o || q.pared !== id || q.y >= y + o.h || q.y + q.h <= y) return; const c = q.t * w.L; bordes.push([c + q.w / 2, 0], [c - q.w / 2, 1]); });
    const a0 = a; bordes.forEach(([b, der]) => { const x = der ? b - o.w : b, k = Math.abs(x - a0); if (k < m) { m = k; a = x; } });
    o.pared = id; delete o.p; o.t = (Math.min(Math.max(a, 0), w.L - o.w) + o.w / 2) / w.L; o.y = imanY && y < .06 ? 0 : Math.max(0, y); G.encajar(h); return true;
  };
  /* Distancias libres alrededor, para enseñarlas en la planta. */
  G.holguras = (h, m) => {
    const b = G.base(h, m), ps = G.pts(h), r = [], w = m.pared && G.pared(h, m.pared);
    [[b.u, b.w], [b.u.map(x => -x), b.w], [b.v, b.f], [b.v.map(x => -x), b.f]].forEach(([d, g], i) => {
      if (w && i > 1) return; const a = [b.c[0] + d[0] * g / 2, b.c[1] + d[1] * g / 2]; let L = null;
      if (w) { const u = w.L * m.t; L = d[0] * w.d[0] + d[1] * w.d[1] > 0 ? w.L - u - m.w / 2 : u - m.w / 2; }
      else ps.forEach((p, j) => { const q = ps[(j + 1) % ps.length], s = sub(q, p), k = d[0] * s[1] - d[1] * s[0]; if (Math.abs(k) < 1e-9) return; const e = sub(p, a), t = (e[0] * s[1] - e[1] * s[0]) / k, u = (e[0] * d[1] - e[1] * d[0]) / k; if (t >= -.001 && u >= 0 && u <= 1 && (L == null || t < L)) L = t; });
      if (L > .01) r.push({ a, b: [a[0] + d[0] * L, a[1] + d[1] * L], L });
    });
    return r;
  };

  G.centro = (h, o) => { const w = G.pared(h, o.pared); return [w.a[0] + w.d[0] * w.L * o.t, w.a[1] + w.d[1] * w.L * o.t]; };
  const enPared = h => h.huecos.concat(lleno(h).filter(o => o.pared));
  function reasignar(h, cs) {
    enPared(h).forEach((o, k) => {
      let m = null;
      h.esquinas.forEach(e => { const w = G.pared(h, e.id), u = Math.min(Math.max((cs[k][0] - w.a[0]) * w.d[0] + (cs[k][1] - w.a[1]) * w.d[1], 0), w.L), q = [w.a[0] + w.d[0] * u, w.a[1] + w.d[1] * u], D = dist(q, cs[k]); if (!m || D < m.D - 1e-9) m = { D, id: e.id, t: u / w.L }; });
      o.pared = m.id; o.t = m.t;
    });
    G.encajar(h);
  }
  G.partir = (h, id, nuevo) => {
    const w = G.pared(h, id), cs = enPared(h).map(o => G.centro(h, o)), n = h.esquinas.length, A = h.esquinas[w.i], B = h.esquinas[(w.i + 1) % n];
    const m = (a, b) => [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
    h.esquinas.splice(w.i + 1, 0, { id: nuevo, p: m(A.p, B.p), ar: m(A.ar, B.ar), nueva: true });
    delete h.fijas[id]; h.escuadra = null; reasignar(h, cs);
  };
  G.quitar = (h, id) => {
    const n = h.esquinas.length, i = h.esquinas.findIndex(e => e.id === id); if (n <= 3) return false;
    const cs = enPared(h).map(o => G.centro(h, o)), ps = G.pts(h); ps.splice(i, 1); if (G.seCruza(ps)) return false;
    delete h.fijas[id]; delete h.fijas[h.esquinas[(i + n - 1) % n].id]; h.esquinas.splice(i, 1); h.escuadra = null; reasignar(h, cs); return true;
  };
  G.superficie = h => Math.abs(G.area(G.pts(h)));
  G.perimetro = h => h.esquinas.reduce((s, e) => s + G.pared(h, e.id).L, 0);
  /* "2,5" -> 2.5; de 20 en adelante se entiende en centímetros. */
  G.numero = s => { const v = parseFloat(String(s).trim().replace(',', '.')); return isFinite(v) && v >= 0 ? (v >= 20 ? v / 100 : v) : null; };
  G.m = v => v.toFixed(2).replace('.', ',');

  raiz.G = G; if (typeof module !== 'undefined') module.exports = G;
})(typeof window !== 'undefined' ? window : globalThis);
