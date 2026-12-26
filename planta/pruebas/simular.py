"""Recorre la app entera en Chrome con una habitación y un AR simulados (2 % corto). Uso: python3 simular.py [carpeta de capturas]"""
import sys, pathlib, math, json
from playwright.sync_api import sync_playwright
AS = pathlib.Path(__file__).parent.parent / 'src/main/assets'; OUT = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else None
K = .98
REAL = [[0,0],[4,0],[4,3],[2.6,3],[2.6,2.4],[0,2.4]]; ALTO = 2.6
MOCK = """
const K=%f, REAL=%s, ALTO=%f; const A=document.createElement('canvas'); A.id='sim'; A.style.cssText='position:fixed;inset:0;width:100%%;height:100%%;z-index:-1';
window.S={pos:[1.3,1.5,1.3],mir:[2,0,1],mundo:'m1',fotos:{},anclas:{},dib:[],bd:{}};
const g=.37, base=p=>[(p[0]*Math.cos(g)-p[2]*Math.sin(g))*K,(p[1]-0)*K-1.4,(p[0]*Math.sin(g)+p[2]*Math.cos(g))*K]; window.W=[0,0,0,0];
/* W: giro y desplazamiento del mundo del AR (otra sesión o corrección del mapa) */
const rot=p=>{const q=base(p),c=Math.cos(W[0]),s=Math.sin(W[0]);return[c*q[0]-s*q[2]+W[1],q[1]+W[2],s*q[0]+c*q[2]+W[3]]}; window.rot=rot;
window.desvio=()=>{mapear();return Math.max(...HA.esquinas.map((e,i)=>{const q=rot([REAL[i][0],0,REAL[i][1]]);return Math.hypot(e.p[0]-q[0],e.p[1]-q[2])}))};
const nor=v=>{const l=Math.hypot(...v);return v.map(x=>x/l)},cru=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]],dot=(a,b)=>a[0]*b[0]+a[1]*b[1]+a[2]*b[2];
function est(){const p=rot(S.pos),m=rot(S.mir),d=nor(m.map((v,i)=>v-p[i]));return{p,d}}
function VP(){const{p,d}=est(),r=nor(cru(d,[0,1,0])),u=cru(r,d),f=1.7,a=innerWidth/innerHeight,n=.05,F=20;
 const V=[r[0],u[0],-d[0],0,r[1],u[1],-d[1],0,r[2],u[2],-d[2],0,-dot(r,p),-dot(u,p),dot(d,p),1],P=[f/a,0,0,0,0,f,0,0,0,0,(F+n)/(n-F),-1,0,0,2*F*n/(n-F),0],o=[];
 for(let c=0;c<4;c++)for(let i=0;i<4;i++){let s=0;for(let k=0;k<4;k++)s+=P[k*4+i]*V[c*4+k];o.push(s)}return o}
window.VP=VP;
function pinta(cv,W,H,dib){cv.width=W;cv.height=H;const c=cv.getContext('2d');c.fillStyle='#6b665f';c.fillRect(0,0,W,H);const vp=VP(),q=p=>{const o=[0,1,2,3].map(r=>vp[r]*p[0]+vp[4+r]*p[1]+vp[8+r]*p[2]+vp[12+r]);return o[3]>.05?[(o[0]/o[3]+1)/2*W,(1-o[1]/o[3])/2*H]:null};
 const l=(a,b,k,w)=>{const n=24;let u=null;for(let i=0;i<=n;i++){const t=i/n,e=q([0,1,2].map(j=>a[j]+(b[j]-a[j])*t));if(u&&e){c.strokeStyle=k;c.lineWidth=w;c.beginPath();c.moveTo(...u);c.lineTo(...e);c.stroke()}u=e}};
 REAL.forEach((a,i)=>{const b=REAL[(i+1)%%REAL.length];[0,ALTO].forEach(h=>l(rot([a[0],h,a[1]]),rot([b[0],h,b[1]]),'#2d2a27',3));l(rot([a[0],0,a[1]]),rot([a[0],ALTO,a[1]]),'#2d2a27',3)});
 [[[1,0,0],[1.82,0,0],[1.82,2.03,0],[1,2.03,0]],[[4,.9,1],[4,.9,2.2],[4,2.1,2.2],[4,2.1,1]]].forEach(r=>r.forEach((a,i)=>l(rot(a),rot(r[(i+1)%%4]),'#c9d6dd',4)));
 dib&&dib.forEach(x=>{if(x[0]=='l')l(x.slice(1,4),x.slice(4,7),x[7],x[8]);const e=q(x.slice(1,4));if(!e)return;if(x[0]=='p'){c.fillStyle=x[4];c.beginPath();c.arc(...e,x[5],0,7);c.fill()}if(x[0]=='t'){c.fillStyle='#fff';c.font='15px system-ui';c.fillText(x[4],...e)}})}
window.Nativo={ar(v){S.ar=v},dibujar(j){S.dib=JSON.parse(j)},lupa(){},vibrar(){},mundo:()=>S.mundo,ancla(i,x,y,z){S.anclas[i]=[x,y,z]},habitacion(i){S.hab=i},
 guardar(i,j){S.bd[i]=j},leer:i=>S.bd[i],lista:()=>JSON.stringify(Object.values(S.bd)),borrar(i){delete S.bd[i]},
 foto(h,f){const c=document.createElement('canvas');pinta(c,innerWidth*2,innerHeight*2);window.FOTOS=window.FOTOS||{};FOTOS['fotos/'+h+'/'+f]=c.toDataURL('image/jpeg',.9);const v=VP(),p=est().p;setTimeout(()=>fotoLista(f,v,p),20)}};
const de=Object.getOwnPropertyDescriptor(Image.prototype,'src');Object.defineProperty(Image.prototype,'src',{set(v){de.set.call(this,(window.FOTOS||{})[v]||v)}});
window.apunta=(x,y,z,ex)=>{S.mir=[x,y,z];for(let i=0;i<3;i++){muestras.length=0;cuadro({k:S.k||'',...est(),s:-1.4+W[2],n:Object.keys(S.anclas).length,t:Object.keys(S.anclas).length,...(ex||{})})}document.body.append(A);pinta(A,innerWidth,innerHeight,S.dib)};
""" % (K, json.dumps(REAL), ALTO)
fallos = 0
def ok(n, c, d=''):
    global fallos; fallos += not c; print(('ok   ' if c else 'FALLA'), n, d)
with sync_playwright() as pw:
    b = pw.chromium.launch(executable_path='/usr/bin/google-chrome', args=['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'])
    pg = b.new_page(viewport={'width': 412, 'height': 892}, device_scale_factor=1.5, has_touch=True)
    errs = []; pg.on('pageerror', lambda e: errs.append(str(e))); pg.on('console', lambda m: errs.append(m.text) if m.type == 'error' else None)
    pg.add_init_script(MOCK); pg.goto('file://' + str(AS / 'index.html')); pg.evaluate('insetsNativos(36,24)')
    J = pg.evaluate; cap = lambda n: OUT and pg.screenshot(path=str(OUT / (n + '.png')))
    ap = lambda *p: J('p=>apunta(...p)', list(p)); T = lambda t: pg.get_by_role('button', name=t, exact=True).locator('visible=true').click(); cl = lambda: pg.click('#arPrincipal')
    H = lambda e: J('H.' + e)
    L = lambda i: J('i=>G.pared(H,H.esquinas[i].id).L', i)
    cap('01_inicio'); T('Nueva habitación')
    J("cuadro({k:'luz'})"); ok('avisa si falta luz', 'Falta luz' in pg.inner_text('#arTexto')); ok('sin AR no deja marcar', pg.is_disabled('#arPrincipal'))
    for i, p in enumerate(REAL):
        if i == 2: ap(3.2, 0, 2.2); cap('02_suelo')
        if i == 4:  # esquina tapada: un punto de la pared anterior y dos de la siguiente
            T('Esquina tapada'); ap(2.6, 0, 2.7); cl(); ap(2, 0, 2.4); cap('03_tapada'); cl(); ap(1, 0, 2.4); cl(); continue
        q = [p[0] + (.45 if i == 5 else 0), p[1]]  # la última, mal marcada 45 cm
        ap(q[0], 0, q[1]); cl()
    ok('6 esquinas', H('esquinas.length') == 6); ok('mide con el error del AR', abs(L(0) - 3.92) < .005, L(0)); ok('esquina tapada en su sitio', abs(L(3) - .6 * K) < .005, L(3))
    ap(0.45, 0, 2.4); ok('se ilumina un punto marcado', pg.get_by_role('button', name='Mover punto').is_visible()); cap('04_mover')
    T('Mover punto'); ap(0, 0, 2.4); cl(); ok('esquina recolocada', abs(L(4) - 2.6 * K) < .005, L(4)); T('Deshacer'); ok('deshacer el movimiento', abs(L(4) - 2.15 * K) < .005, L(4))
    # el AR corrige el mapa: las esquinas siguen a su ancla
    J("()=>{const e=H.esquinas[1];apunta(1,0,1,{a:{[e.id]:[e.ar[0]+.02,-1.4,e.ar[1]]}})}"); ok('sigue las correcciones del AR', abs(L(0) - 3.92) > .01); J("()=>{const e=H.esquinas[1];apunta(1,0,1,{a:{[e.id]:[e.ar[0]-.02,-1.4,e.ar[1]]}})}")
    T('Suelo hecho'); ap(2, ALTO, 0); cap('05_altura'); cl(); ok('altura', abs(H('alto') - ALTO * K) < .01, H('alto'))
    ap(1, 0.02, 0); cl(); ap(1.82, 2.03, 0); cap('06_puerta'); cl(); pg.wait_for_timeout(60)
    o = H('huecos[0]'); ok('puerta', abs(o['w'] - .82 * K) < .01 and abs(o['h'] - 2.03 * K) < .01 and o['y'] == 0 and len(o['fotos']) == 2, o['w']); ap(1.8, 2, 0); cap('07_puerta_medidas'); cl()
    T('Ventanas'); ap(4, 2.1, 1); cl(); ap(4, .9, 2.2); cl(); pg.wait_for_timeout(60); o = H('huecos[1]'); ok('ventana', abs(o['w'] - 1.2 * K) < .01 and abs(o['y'] - .9 * K) < .01, o['y']); cl()
    T('Enchufes'); ap(3, .3, 0); cl(); pg.wait_for_timeout(60); ok('enchufe', H('huecos.length') == 3 and abs(H('huecos[2].y') - (.3 * K - .04)) < .01); cl()
    ap(1.82, 2.03, 0); T('Mover punto'); ap(1.9, 2.03, 0); cl(); pg.wait_for_timeout(60); ok('mover el lado de una puerta', abs(H('huecos[0].w') - .9 * K) < .01, H('huecos[0].w')); T('Deshacer')
    T('Ver planta'); cap('08_planta'); ok('planta derecha', abs(J('G.direccion(G.pts(H))')) < 1e-6 or abs(abs(J('G.direccion(G.pts(H))')) - math.pi/2) < 1e-6)
    xy = lambda i: J("i=>{const b=lienzo_().getBoundingClientRect(),c=px(H.esquinas[i].p);return[c[0]+b.left,c[1]+b.top]}".replace('lienzo_()', "document.getElementById('lienzo')"), i)
    # corregir la esquina mala sobre la foto
    J("()=>{S.mir=[.45,0,2.4]}"); pg.mouse.click(*xy(5)); ok('elige la esquina', J('sel&&sel.tipo') == 'esquina'); cap('09_esquina'); T('Ver foto'); pg.wait_for_timeout(200); cap('10_foto')
    J("()=>{const m=G.proyectar(F.f.vp,rot([0,0,2.4]));F.x=m[0];F.y=m[1];pintarFoto()}"); cap('11_foto_corregida'); T('Poner aquí'); ok('corregida por foto', abs(L(4) - 2.6 * K) < .006 and abs(L(5) - 2.4 * K) < .006, L(4))
    # arrastrar con el dedo, con lupa
    x, y = xy(5); pg.mouse.move(x, y); pg.mouse.down(); pg.mouse.move(x + 30, y - 12, steps=4); cap('12_arrastre'); pg.mouse.up(); ok('arrastrar mueve', abs(L(4) - 2.6 * K) > .1); T('Deshacer'); ok('deshacer arrastre', abs(L(4) - 2.6 * K) < .006)
    T('Abajo'); T('Arriba')
    # medida real
    m = lambda i, d=.38: J("([i,d])=>{const b=document.getElementById('lienzo').getBoundingClientRect(),w=G.pared(H,H.esquinas[i].id),c=px([(w.a[0]+w.b[0])/2+w.d[0]*w.L*d,(w.a[1]+w.b[1])/2+w.d[1]*w.L*d]);return[c[0]+b.left,c[1]+b.top]}", [i, d])
    pg.wait_for_timeout(350); pg.mouse.click(*m(5, 0)); ok('elige la pared', J('sel&&sel.tipo') == 'pared'); pg.fill('#hoja input', '4,00'); ok('aviso de diferencia grande', 'grande' in pg.inner_text('#hoja'))
    pg.wait_for_timeout(350); pg.mouse.click(*m(1)); pg.fill('#hoja input', '3'); ok('recomienda ajustar todo', 'pequeña' in pg.inner_text('#hoja')); cap('13_medida'); T('Ajustar todo')
    for i, r in enumerate([4, 3, 1.4, .6, 2.6, 2.4]): ok(f'pared {i} tras el ajuste', abs(L(i) - r) < .012, f'{L(i):.3f} / {r}')
    ok('altura tras el ajuste', abs(H('alto') - ALTO) < .01, H('alto')); pg.wait_for_timeout(350); pg.mouse.click(*J("()=>{const b=document.getElementById('lienzo').getBoundingClientRect(),w=G.pared(H,H.esquinas[0].id),c=px([w.a[0]+w.d[0]*w.L*.6,w.a[1]+w.d[1]*w.L*.6]);return[c[0]+b.left,c[1]+b.top]}")); pg.fill('#hoja input', '4,01'); ok('segunda medida coincide', 'Coincide' in pg.inner_text('#hoja'), pg.inner_text('#hoja')[:20]); T('Solo esta pared'); ok('las dos fijadas', abs(L(0) - 4.01) < .002 and abs(L(1) - 3) < .002)
    J('atras()'); T('Escuadrar'); ok('vista derecha', abs(J('G.pared(H,H.esquinas[0].id).d[1]')) < 1e-6); ok('escuadrada', J("G.pts(H).every((p,i,a)=>{const q=a[(i+1)%a.length],r=a[(i+2)%a.length];return Math.abs((q[0]-p[0])*(r[0]-q[0])+(q[1]-p[1])*(r[1]-q[1]))<1e-4})")); cap('14_ajustada')
    T('3D'); pg.wait_for_timeout(300); cap('15_3d'); J("()=>{visor.az+=2.6;visor.al=.6;visor.pintar()}"); cap('16_3d_otro_lado'); J("()=>{visor.az-=2.6;visor.al=.85;visor.pintar()}")
    bx = pg.locator('#tres').bounding_box(); n = None
    for fx, fy in [(.4,.4),(.35,.45),(.3,.5),(.5,.35),(.6,.4),(.25,.55)]:
        J('()=>{sel=null;pintar()}'); pg.mouse.click(bx['x'] + bx['width'] * fx, bx['y'] + bx['height'] * fy); n = J('sel&&sel.tipo')
        if n: break
    ok('tocar en el 3D elige', n in ('pared', 'hueco'), n); cap('17_3d_elegido')
    # volver a la cámara con la planta ya corregida y mover una esquina
    J('()=>{sel=null;pintar()}'); n0 = J('JSON.stringify(S.anclas)'); T('Cámara'); ap(2, 1, 0); cap('18_vuelta')
    ok('al volver no se tocan las anclas', J('JSON.stringify(S.anclas)') == n0); ok('la planta corregida cae en la habitación', J('desvio()') < .02, J('desvio()'))
    J("()=>{W=[.3,.4,.05,-.2];const c=Math.cos(.3),s=Math.sin(.3),a={};for(const i in S.anclas){const q=S.anclas[i];a[i]=S.anclas[i]=[c*q[0]-s*q[2]+.4,q[1]+.05,s*q[0]+c*q[2]-.2]}apunta(2,1,0,{a})}")
    ok('si el AR corrige su mapa, la planta le sigue', J('desvio()') < .02 and abs(H('y') + 1.35) < 1e-6, J('desvio()'))
    J("()=>apunta(2,1,0,{t:0})"); ok('perdido: avisa y no deja marcar', 'Ubic' in pg.inner_text('#arTexto') and pg.is_disabled('#arPrincipal')); cap('19_ubicandome')
    ap(4, 0, 3); a0 = L(1); T('Mover punto'); ap(4, 0, 2.9); cl(); ok('mover en cámara respeta lo fijado', abs(L(1) - 3) < .002, L(1)); T('Deshacer'); ap(2, 1, 0); ok('deshacerlo la deja en su sitio', J('desvio()') < .02, J('desvio()')); T('Ver planta')
    # cerrar y abrir
    antes = J('JSON.stringify(H)'); J('()=>{sel=null;atras()}'); cap('20_lista'); J("()=>{S.mundo='m2';S.anclas={};W=[-2.1,1.5,-.2,.7]}"); pg.click('.it .a'); ok('se conserva al reabrir', J('JSON.stringify(H)') == antes); 
    fm = "()=>H.huecos.flatMap(o=>o.fotos).map(f=>G.proyectar(f.vp,f.m).map(v=>+v.toFixed(5))).join()"; f0 = J(fm)
    T('Cámara'); ap(1, 0, 1); ok('otro día pide recolocar', 'naranja' in pg.inner_text('#arTexto')); cap('21_recolocar')
    q = lambda: J("REAL_[H.esquinas.findIndex(e=>e.id===reco.id)]".replace('REAL_', json.dumps(REAL)))
    a = q(); ap(a[0], 0, a[1]); cl(); ap(2.6, 0, 2.4); cl(); ok('esquinas equivocadas: se rechaza', 'No coincide' in pg.inner_text('#aviso') and H('mundo') == 'm1')
    a = q(); ap(a[0], 0, a[1]); cl(); a = q(); ap(a[0], 0, a[1]); cap('22_recolocar_2'); cl(); ok('recolocada en otra sesión', H('mundo') == 'm2' and J('desvio()') < .03, J('desvio()')); ap(2, 1, 0); cap('23_recolocada')
    ok('las fotos siguen apuntando a su punto', J(fm) == f0); T('Enchufes'); ap(1, .3, 2.4); cl(); pg.wait_for_timeout(60); ok('se puede seguir marcando', H('huecos.length') == 4 and H('huecos[3].pared') == H('esquinas[4].id')); cl(); T('Ver planta'); 
    n = lambda: H('muebles.length'); xm = lambda: J("()=>{const b=document.getElementById('lienzo').getBoundingClientRect(),c=px(G.base(H,mueble(sel.id)).c);return[c[0]+b.left,c[1]+b.top]}")
    pg.wait_for_timeout(350); pg.mouse.click(*m(0, .12)); T('+ Volumen'); cap('25_lista'); T('Mueble de tele'); ok('avisa o cabe', n() == 1 and J('sel.tipo') == 'mueble')
    J('()=>{sel=null;pintar()}'); T('+ Volumen'); T('Televisión'); ok('tele sobre su mueble', abs(H('muebles[1].t') - H('muebles[0].t')) < 1e-6 and H('muebles[1].pared') == H('muebles[0].pared')); T('65″'); ok('tele de 65', H('muebles[1].w') == 1.45)
    J('()=>{sel=null;pintar()}'); pg.wait_for_timeout(350); pg.mouse.click(*m(4, -.25)); T('+ Volumen'); T('Estantería alta'); T('Añadir módulo'); T('Añadir módulo'); ok('tres módulos', abs(H('muebles[2].w') - 2.4) < 1e-6 and H('muebles[2].n') == 3); T('Añadir módulo'); ok('el cuarto no cabe', H('muebles[2].n') == 3); cap('26_modulos')
    J('()=>{sel=null;pintar()}'); T('+ Volumen'); T('Radiador'); T('Añadir elemento'); ok('radiador por elementos', abs(H('muebles[3].w') - .88) < 1e-6)
    J('()=>{sel=null;pintar()}'); T('+ Volumen'); T('Mesa de centro'); T('Girar 90°'); ok('mesa suelta', H('muebles[4].pared') is None); p0 = H('muebles[4].p'); x, y = xm(); pg.mouse.move(x, y); pg.mouse.down(); pg.mouse.move(x + 25, y - 10, steps=4); cap('27_mover_mesa'); pg.mouse.up(); ok('se arrastra', H('muebles[4].p') != p0); T('Deshacer'); ok('y se deshace', H('muebles[4].p') == p0)
    T('Duplicar'); ok('duplicar', n() == 6); T('Borrar'); ok('borrar', n() == 5)
    J('()=>{sel=null;pintar()}'); T('+ Volumen'); T('Caja libre'); pg.locator('#hoja input').first.fill('1,1'); pg.locator('#hoja input').first.press('Enter'); ok('caja a medida', H('muebles[5].w') == 1.1); T('Borrar')
    J('()=>{sel=null;pintar()}'); cap('28_planta_muebles'); T('3D'); J("()=>{visor.az=.7;visor.pintar()}"); cap('29_3d'); J("()=>{visor.az=3.6;visor.al=.7;visor.pintar()}"); cap('30_3d_b'); J("()=>{sel={tipo:'mueble',id:H.muebles[2].id};pintar()}"); cap('31_3d_sel')
    J('()=>{sel=null;pintar()}'); T('Cámara'); ap(1.4, .6, 0); cap('32_camara_muebles'); T('Ver planta')
    ok('sin errores', not errs, errs[:3]); b.close()
print('FALLOS:', fallos); sys.exit(bool(fallos))
