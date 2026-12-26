/* Visor 3D de la habitación. Se empaqueta con three en src/main/assets/visor.js (ver README). */
import {
  WebGLRenderer, Scene, PerspectiveCamera, Shape, Path, ShapeGeometry, ExtrudeGeometry, BoxGeometry, Mesh, Group,
  MeshStandardMaterial, MeshBasicMaterial, HemisphereLight, DirectionalLight, Raycaster, Vector2, Vector3, Color,
  EdgesGeometry, LineSegments, LineBasicMaterial, DoubleSide, Matrix4, SRGBColorSpace
} from 'three';

const COLOR = { pared: 0xece8e1, sel: 0xffb02e, suelo: 0xb79a78, puerta: 0x8a6a4c, ventana: 0x9cc7dd, enchufe: 0xffffff };

window.Visor = class {
  constructor(el, alTocar) {
    this.r = new WebGLRenderer({ canvas: el, antialias: true, preserveDrawingBuffer: true });
    this.r.outputColorSpace = SRGBColorSpace;
    this.r.shadowMap.enabled = true;
    this.el = el; this.alTocar = alTocar;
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
    this.g.clear(); this.paredes = [];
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
      this.paredes.push({ grupo, f, a: w.a });
    });
    this.pintar();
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
    this.r.render(this.e, this.c);
  }
  gestos() {
    const el = this.el, ds = new Map(); let mov = 0, sep = 0;
    el.addEventListener('pointerdown', e => { try { el.setPointerCapture(e.pointerId); } catch (_) {} ds.set(e.pointerId, [e.clientX, e.clientY]); if (ds.size === 1) mov = 0; sep = 0; });
    el.addEventListener('pointermove', e => {
      const p = ds.get(e.pointerId); if (!p) return;
      const dx = e.clientX - p[0], dy = e.clientY - p[1]; mov += Math.hypot(dx, dy); ds.set(e.pointerId, [e.clientX, e.clientY]);
      if (ds.size === 1) { if (mov < 8) return; this.az -= dx * .008; this.al = Math.min(1.55, Math.max(.05, this.al + dy * .008)); }
      else { mov = 99; const [a, b] = [...ds.values()], D = Math.hypot(a[0] - b[0], a[1] - b[1]); if (sep) this.zoom = Math.min(8, Math.max(.4, this.zoom * D / sep)); sep = D; }
      requestAnimationFrame(() => this.pintar());
    });
    const fin = e => {
      if (!ds.delete(e.pointerId)) return; sep = 0;
      if (e.type === 'pointerup' && mov < 8 && !ds.size) {
        const b = el.getBoundingClientRect(), r = new Raycaster();
        r.setFromCamera(new Vector2((e.clientX - b.left) / b.width * 2 - 1, 1 - (e.clientY - b.top) / b.height * 2), this.c);
        const t = r.intersectObjects(this.g.children.filter(o => o.visible), true).find(i => i.object.userData.tipo);
        this.alTocar(t ? { ...t.object.userData } : null);
      }
    };
    el.addEventListener('pointerup', fin); el.addEventListener('pointercancel', fin);
  }
};
const sub = (a, b) => [a[0] - b[0], a[1] - b[1]];
