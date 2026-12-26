/* Visor 3D de la habitación. Se empaqueta con three en src/main/assets/visor.js (ver README). */
import {
  WebGLRenderer, Scene, PerspectiveCamera, Shape, Path, ShapeGeometry, ExtrudeGeometry, BoxGeometry, Mesh, Group,
  MeshStandardMaterial, MeshBasicMaterial, HemisphereLight, DirectionalLight, Raycaster, Vector2, Vector3, Color,
  EdgesGeometry, LineSegments, LineBasicMaterial, DoubleSide, Matrix4, SRGBColorSpace
} from 'three';

const COLOR = { pared: 0xece8e1, sel: 0xffb02e, suelo: 0xb79a78, puerta: 0x8a6a4c, ventana: 0x9cc7dd, enchufe: 0xffffff };

window.Visor = class {
  /* alTocar(qué) al pulsar; alMover(fase, rayo) al arrastrar lo elegido. */
  constructor(el, alTocar, alMover) {
    this.r = new WebGLRenderer({ canvas: el, antialias: true, preserveDrawingBuffer: true });
    this.r.outputColorSpace = SRGBColorSpace;
    this.r.shadowMap.enabled = true;
    this.el = el; this.alTocar = alTocar; this.alMover = alMover;
    this.e = new Scene(); this.e.background = new Color(0x17181b);
    this.c = new PerspectiveCamera(42, 1, .05, 200);
    this.e.add(new HemisphereLight(0xffffff, 0x8a7d70, 1.7));
    this.sol = new DirectionalLight(0xffffff, 1.6); this.sol.castShadow = true; this.sol.shadow.mapSize.set(1024, 1024);
    this.sol.shadow.bias = -.0005; this.sol.shadow.normalBias = .03;
    this.e.add(this.sol, this.sol.target);
    this.g = new Group(); this.e.add(this.g);
    this.az = .7; this.al = .85; this.zoom = 1; this.centro = new Vector3(); this.radio = 4;
    this.gestos();
  }
  poner(h, sel) {
    this.g.traverse(o => { o.geometry?.dispose(); o.material?.dispose(); });
    this.g.clear(); this.paredes = []; this.sel = sel;
    const ps = h.esquinas.map(e => e.p), n = ps.length, H = h.alto || 2.5;
    const xs = ps.map(p => p[0]), zs = ps.map(p => p[1]);
    const a = [Math.min(...xs), Math.min(...zs)], b = [Math.max(...xs), Math.max(...zs)];
    this.centro.set((a[0] + b[0]) / 2, H * .35, (a[1] + b[1]) / 2);
    this.radio = Math.hypot(b[0] - a[0], b[1] - a[1], H) / 2;
    this.sol.target.position.copy(this.centro);
    this.sol.position.copy(this.centro).add(new Vector3(this.radio * .5, this.radio * 2.4, this.radio * .8));
    const k = this.sol.shadow.camera; k.left = k.bottom = -this.radio * 1.3; k.right = k.top = this.radio * 1.3; k.far = this.radio * 6; k.updateProjectionMatrix();

    const s = new Shape(ps.map(p => new Vector2(p[0], -p[1])));
    const suelo = new Mesh(new ShapeGeometry(s), new MeshStandardMaterial({ color: COLOR.suelo, roughness: .8, side: DoubleSide }));
    suelo.rotation.x = -Math.PI / 2; suelo.receiveShadow = true; this.g.add(suelo);

    const signo = G.area(ps) > 0 ? 1 : -1; // hacia fuera = signo * (dz, -dx)
    const conc = i => { const p = ps[(i + n - 1) % n], q = ps[i], r = ps[(i + 1) % n]; return ((q[0] - p[0]) * (r[1] - q[1]) - (q[1] - p[1]) * (r[0] - q[0])) * signo < 0; };
    let gr = .08;
    ps.forEach((p, i) => { if (conc(i)) gr = Math.min(gr, G.dist(p, ps[(i + 1) % n]) * .4, G.dist(p, ps[(i + n - 1) % n]) * .4); });
    gr = Math.max(gr, .005);
    h.esquinas.forEach((e, i) => {
      const w = G.pared(h, e.id), f = [signo * w.d[1], -signo * w.d[0]], grupo = new Group();
      const ext = j => { // cuánto alargar para cerrar la esquina por fuera
        if (conc(j)) return 0;
        const u = sub(ps[j], ps[(j + n - 1) % n]), v = sub(ps[(j + 1) % n], ps[j]), g = Math.abs(Math.atan2(u[0] * v[1] - u[1] * v[0], u[0] * v[0] + u[1] * v[1]));
        return Math.min(gr * Math.tan(g / 2), gr * 3);
      };
      const e0 = ext(i), e1 = ext((i + 1) % n), forma = new Shape([new Vector2(-e0, 0), new Vector2(w.L + e1, 0), new Vector2(w.L + e1, H), new Vector2(-e0, H)]);
      const suyos = h.huecos.filter(o => o.pared === e.id), sw = sel && sel.tipo === 'pared' && sel.id === e.id;
      // Ejes locales: u por la pared, v hacia arriba, y el grosor hacia fuera.
      const m = new Matrix4().makeBasis(new Vector3(w.d[0], 0, w.d[1]), new Vector3(0, 1, 0), new Vector3(f[0], 0, f[1])).setPosition(w.a[0], 0, w.a[1]);
      grupo.matrixAutoUpdate = false; grupo.matrix.copy(m);
      suyos.forEach(o => {
        const u = o.t * w.L - o.w / 2, so = sel && sel.tipo === 'hueco' && sel.id === o.id;
        const mat = new MeshStandardMaterial({ color: so ? COLOR.sel : COLOR[o.tipo], roughness: .6, side: DoubleSide });
        let q;
        if (o.tipo === 'enchufe') { q = new Mesh(new BoxGeometry(o.w, o.h, .012), mat); q.position.set(u + o.w / 2, o.y + o.h / 2, -.006); }
        else {
          const y = Math.max(o.y, .001), v = o.y + o.h;
          forma.holes.push(new Path([new Vector2(u, y), new Vector2(u, v), new Vector2(u + o.w, v), new Vector2(u + o.w, y)]));
          if (o.tipo === 'ventana') { mat.transparent = true; mat.opacity = so ? .75 : .45; }
          q = new Mesh(new BoxGeometry(o.w, o.h, .02), mat); q.position.set(u + o.w / 2, o.y + o.h / 2, gr * .6);
          const l = new LineSegments(new EdgesGeometry(q.geometry), new LineBasicMaterial({ color: 0x4a4440 })); l.position.copy(q.position); grupo.add(l);
        }
        q.userData = { tipo: 'hueco', id: o.id }; grupo.add(q);
      });
      const muro = new Mesh(new ExtrudeGeometry(forma, { depth: gr, bevelEnabled: false }), new MeshStandardMaterial({ color: sw ? COLOR.sel : COLOR.pared, roughness: .95, side: DoubleSide }));
      muro.castShadow = muro.receiveShadow = true; muro.userData = { tipo: 'pared', id: e.id }; grupo.add(muro);
      this.g.add(grupo);
      // Contorno a ras de suelo, visible aunque la pared se oculte por estar delante.
      const li = new Mesh(new BoxGeometry(w.L, .015, .02), new MeshBasicMaterial({ color: sw ? COLOR.sel : 0x55585e }));
      li.matrixAutoUpdate = false; li.matrix.copy(m).multiply(new Matrix4().makeTranslation(w.L / 2, .0075, 0)); li.userData = { tipo: 'pared', id: e.id }; this.g.add(li);
      this.paredes.push({ grupo, f, a: w.a, id: e.id });
    });
    this.muebles = (h.muebles || []).map(m => this.mueble(h, m, sel && sel.tipo === 'mueble' && sel.id === m.id));
    this.pintar();
  }
  /* Volumen básico: x a lo ancho, y hacia arriba, z desde la espalda hacia el frente. */
  mueble(h, m, sel) {
    const b = G.base(h, m), g = new Group(), o = [b.c[0] - b.v[0] * m.f / 2, b.c[1] - b.v[1] * m.f / 2], W = m.w, F = m.f, A = m.h, n = m.n || 1;
    g.matrixAutoUpdate = false; g.matrix.makeBasis(new Vector3(b.u[0], 0, b.u[1]), new Vector3(0, 1, 0), new Vector3(b.v[0], 0, b.v[1])).setPosition(o[0], m.y, o[1]);
    const mat = new MeshStandardMaterial({ color: sel ? COLOR.sel : m.clase === 'tele' ? 0x1b1c1f : 0xc3c1bc, roughness: .9 }), raya = new LineBasicMaterial({ color: 0x6d6b67 });
    const caja = (x, y, z, w, a, f, borde) => { // x: centro; y, z: desde el suelo y la espalda
      const q = new Mesh(new BoxGeometry(Math.max(w, .002), Math.max(a, .002), Math.max(f, .002)), mat); q.position.set(x, y + a / 2, z + f / 2); q.castShadow = q.receiveShadow = true; q.userData = { tipo: 'mueble', id: m.id }; g.add(q);
      if (borde) { const l = new LineSegments(new EdgesGeometry(q.geometry), raya); l.position.copy(q.position); g.add(l); }
    };
    const c = m.clase, T = .02;
    if (c === 'radiador') for (let i = 0; i < n; i++) caja(-W / 2 + W / n * (i + .5), 0, 0, W / n * .8, A, F);
    else if (c === 'estanteria' || c === 'cubos') {
      const q = c === 'cubos' ? .375 : .8, cols = c === 'cubos' ? n * Math.max(1, Math.round(W / n / q)) : n, fil = Math.max(1, Math.round(A / (c === 'cubos' ? .375 : .36)));
      caja(0, 0, 0, W, A, .008);
      for (let i = 0; i <= cols; i++) caja(-W / 2 + T / 2 + (W - T) * i / cols, 0, 0, T, A, F);
      for (let i = 0; i <= fil; i++) caja(0, (A - T) * i / fil, 0, W, T, F);
    } else if (c === 'bajo' || c === 'aparador') { const k = n * Math.max(1, Math.round(W / n / .6)); for (let i = 0; i < k; i++) caja(-W / 2 + W / k * (i + .5), 0, 0, W / k, A, F, true); }
    else if (c === 'sofa') { const z = Math.min(.22, F * .3), l = Math.min(.18, W * .15); caja(0, 0, 0, W, A * .52, F, true); caja(0, A * .52, 0, W, A * .48, z, true); [-1, 1].forEach(s => caja(s * (W - l) / 2, A * .52, z, l, A * .2, F - z, true)); }
    else if (c === 'centro' || c === 'comedor') { const p = .05; caja(0, A - .04, 0, W, .04, F, true); [-1, 1].forEach(s => [.03, F - .03 - p].forEach(z => caja(s * (W / 2 - .03 - p / 2), 0, z, p, A - .04, p))); }
    else caja(0, 0, 0, W, A, F, c !== 'tele');
    this.g.add(g); return { g, pared: m.pared, fijo: sel || !(m.y > 0 || A > 1) };
  }
  pintar() {
    if (!this.paredes) return;
    const W = this.el.clientWidth, A = this.el.clientHeight; if (!W || !A) return;
    const d = Math.min(devicePixelRatio, 2.5);
    if (this.tam !== W + 'x' + A) { this.tam = W + 'x' + A; this.r.setPixelRatio(d); this.r.setSize(W, A, false); this.c.aspect = W / A; this.c.updateProjectionMatrix(); }
    const v = this.c.fov * Math.PI / 360, hz = Math.atan(Math.tan(v) * this.c.aspect), R = this.radio / Math.sin(Math.min(v, hz)) * 1.02 / this.zoom;
    this.c.position.set(this.centro.x + R * Math.cos(this.al) * Math.sin(this.az), this.centro.y + R * Math.sin(this.al), this.centro.z + R * Math.cos(this.al) * Math.cos(this.az));
    this.c.lookAt(this.centro);
    // Las paredes que quedan entre la cámara y la habitación no se dibujan.
    this.paredes.forEach(p => { p.grupo.visible = (this.c.position.x - p.a[0]) * p.f[0] + (this.c.position.z - p.a[1]) * p.f[1] < 0; });
    // Y lo alto o colgado de esas paredes, tampoco.
    this.muebles.forEach(m => { const p = m.pared && this.paredes.find(p => p.id === m.pared); m.g.visible = m.fijo || !p || p.grupo.visible; });
    this.r.render(this.e, this.c);
  }
  rayo(x, y) {
    const b = this.el.getBoundingClientRect(), r = new Raycaster();
    r.setFromCamera(new Vector2((x - b.left) / b.width * 2 - 1, 1 - (y - b.top) / b.height * 2), this.c); return r;
  }
  toca(x, y) { return this.rayo(x, y).intersectObjects(this.g.children.filter(o => o.visible), true).find(i => i.object.userData.tipo); }
  /* Si el dedo cae sobre lo elegido, con margen para lo fino. */
  agarra(x, y) {
    const s = this.sel; if (!s || !['mueble', 'hueco'].includes(s.tipo)) return null;
    for (const [i, j] of [[0, 0], [14, 0], [-14, 0], [0, 14], [0, -14]]) { const t = this.toca(x + i, y + j); if (t && t.object.userData.tipo === s.tipo && t.object.userData.id === s.id) return t.point; }
    return null;
  }
  gestos() {
    const el = this.el, ds = new Map(); let mov = 0, sep = 0, cogido = null, movido = false;
    const manda = (f, e, p) => { const r = this.rayo(e.clientX, e.clientY).ray; this.alMover(f, { o: r.origin.toArray(), d: r.direction.toArray(), p: p && p.toArray() }); };
    el.addEventListener('pointerdown', e => { try { el.setPointerCapture(e.pointerId); } catch (_) {} ds.set(e.pointerId, [e.clientX, e.clientY]); if (ds.size === 1) { mov = 0; movido = false; cogido = this.agarra(e.clientX, e.clientY); if (cogido) manda('inicio', e, cogido); } else if (cogido) { if (movido) this.alMover('fin'); cogido = null; } sep = 0; });
    el.addEventListener('pointermove', e => {
      const p = ds.get(e.pointerId); if (!p) return;
      const dx = e.clientX - p[0], dy = e.clientY - p[1]; mov += Math.hypot(dx, dy); ds.set(e.pointerId, [e.clientX, e.clientY]);
      if (ds.size === 1) { if (mov < 8) return; if (cogido) { movido = true; manda('mueve', e); return; } this.az -= dx * .008; this.al = Math.min(1.55, Math.max(.05, this.al + dy * .008)); }
      else { mov = 99; const [a, b] = [...ds.values()], D = Math.hypot(a[0] - b[0], a[1] - b[1]); if (sep) this.zoom = Math.min(8, Math.max(.4, this.zoom * D / sep)); sep = D; }
      requestAnimationFrame(() => this.pintar());
    });
    const fin = e => {
      if (!ds.delete(e.pointerId)) return; sep = 0;
      if (cogido) { cogido = null; if (movido) { this.alMover('fin'); return; } }
      if (e.type === 'pointerup' && mov < 8 && !ds.size) {
        const t = this.toca(e.clientX, e.clientY);
        this.alTocar(t ? { ...t.object.userData } : null);
      }
    };
    el.addEventListener('pointerup', fin); el.addEventListener('pointercancel', fin);
  }
};
const sub = (a, b) => [a[0] - b[0], a[1] - b[1]];
