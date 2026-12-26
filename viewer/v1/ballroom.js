// Ballroom renderer. The room is built from modules whose lighting was rendered
// offline (walls, entrances, stage set, ceiling); furniture is low-poly with
// ambient occlusion stored per vertex. Everything is placed from the hall layout.
import * as T from './vendor/three/three.module.min.js';
import {kit} from './kit.js';
import {rotate,insideZone} from './studio-link.js';

const M=54;                                   // layout units per metre
const half=Math.PI/2,TAU=Math.PI*2;
const {clamp,lerp,smoothstep}=T.MathUtils;
const WARM=new T.Color(1,.66,.34);
const BAY=4.6/8.5,TILES={mirror:0,drape:1,door:2,panel:3};

export const ballroomHeight=(W,H)=>clamp(Math.min(W,H)*.235,170,460);

function bytes(text){
    const raw=atob(text),out=new Uint8Array(raw.length);
    for(let i=0;i<raw.length;i++)out[i]=raw.charCodeAt(i);
    return out;
}
function kitGeometry(name,group){
    const {s,p,n,c,i}=kit[name][group];
    const g=new T.BufferGeometry();
    g.setAttribute('position',new T.BufferAttribute(Float32Array.from(new Int16Array(bytes(p).buffer),v=>v/32767*s),3));
    g.setAttribute('normal',new T.BufferAttribute(Float32Array.from(new Int8Array(bytes(n).buffer),v=>v/127),3));
    g.setAttribute('color',new T.BufferAttribute(Float32Array.from(bytes(c),v=>(v/255)**2.2),3));
    g.setIndex(new T.BufferAttribute(new Uint16Array(bytes(i).buffer),1));
    return g;
}
// Quads with their own colour and texture coordinates, merged into one geometry.
function quads(){
    const P=[],U=[],C=[],I=[];
    return {
        add(corners,uv,shade=1){
            const b=P.length/3,tone=Array.isArray(shade)?shade:[shade,shade,shade,shade];
            corners.forEach((v,k)=>{P.push(...v);U.push(...uv[k]);C.push(tone[k],tone[k],tone[k]);});
            I.push(b,b+1,b+2,b,b+2,b+3);
        },
        geometry(){
            const g=new T.BufferGeometry();
            g.setAttribute('position',new T.Float32BufferAttribute(P,3));
            g.setAttribute('uv',new T.Float32BufferAttribute(U,2));
            g.setAttribute('color',new T.Float32BufferAttribute(C,3));
            g.setIndex(I);g.computeVertexNormals();return g;
        }
    };
}
// The miniature chair uses the same pivot and fabric/trim colours as the kit.
function miniatureChair(frame){
    const q=quads(),uv=[[0,0],[1,0],[1,1],[0,1]];
    function box(x,y,z,w,h,d){
        const v=Array.from({length:8},(_,i)=>[x+(i&1?w:0),y+(i&2?h:0),z+(i&4?d:0)]);
        for(const face of [[0,2,3,1],[4,5,7,6],[0,4,6,2],[1,3,7,5],[2,6,7,3],[0,1,5,4]])
            q.add(face.map(i=>v[i]),uv,face[0]===2?1:.84);
    }
    if(frame){
        for(const x of [-.51,.43]){
            box(x,0,-.48,.08,1,.08);
            box(x,0,.41,.08,2.13,.09);
        }
        box(-.48,2.11,.43,.96,.09,.13);
    }else{
        box(-.5,.93,-.5,1,.19,1);
        box(-.44,1.1,.39,.88,1.02,.16);
    }
    return q.geometry();
}

// A run of wall modules facing +Z. rows: [height 0..1, projection]. Pilasters sit on every joint.
function wallRun(modules,tiles,h,rows,pilaster,cap){
    const q=quads();
    for(const {x0,x1,tile} of modules){
        const w=x1-x0,p=Math.min(.45,pilaster.width/w),pu=pilaster.u;
        const cols=[[0,0,1],[p,pu,1],[p,pu,0],[1-p,1-pu,0],[1-p,1-pu,1],[1,1,1]];
        const depth=(row,pil)=>Math.max(row[1],pil&&row[0]<=pilaster.top?pilaster.depth:0);
        for(let c=0;c<5;c++)for(let r=0;r<rows.length-1;r++){
            const [a,ua,pa]=cols[c],[b,ub,pb]=cols[c+1],lo=rows[r],hi=rows[r+1];
            const flat=lo[0]===hi[0],side=a===b;
            const z=[depth(lo,pa),depth(lo,pb),depth(hi,pb),depth(hi,pa)];
            if(flat&&z[0]===z[3]&&z[1]===z[2])continue;
            if(side&&z[0]===z[1]&&z[2]===z[3])continue;
            const top=flat&&hi[1]<lo[1],fade=!flat&&lo[0]>.9?[1,1,cap.fade,cap.fade]:null;
            const v0=top?Math.min(.995,lo[0]+.012):lo[0],v1=top?v0:hi[0];
            const X=[x0+a*w,x0+b*w,x0+b*w,x0+a*w],Y=[lo[0]*h,lo[0]*h,hi[0]*h,hi[0]*h];
            q.add(X.map((x,k)=>[x,Y[k],z[k]]),[[ua,v0],[ub,v0],[ub,v1],[ua,v1]].map(([u,v])=>[(tile+u)/tiles,v]),fade??(side?.66:flat&&!top?.55:1));
        }
        const last=rows.at(-1)[1];
        q.add([[x0,h,last],[x1,h,last],[x1,h,-cap.depth],[x0,h,-cap.depth]],Array(4).fill([(tile+.5)/tiles,cap.v]),cap.shade);
    }
    return q.geometry();
}
// Floor-length cloth with folds. Valleys and the hem are darker, so it needs no extra light to read as fabric.
function clothGeometry(w,d,h,round,seed=1){
    const ring=[];
    if(round){
        const n=Math.max(40,Math.round(Math.PI*w/4.6));
        for(let i=0;i<n;i++){const t=i/n*TAU;ring.push({x:Math.sin(t)*w/2,z:Math.cos(t)*w/2,u:Math.sin(t),v:Math.cos(t),c:0});}
    }else{
        const r=2.2,x=w/2,z=d/2;
        const edge=(ax,az,bx,bz,u,v)=>{
            const len=Math.hypot(bx-ax,bz-az),n=Math.max(3,Math.round(len/4.6));
            for(let i=0;i<n;i++){const k=i/n;ring.push({x:ax+(bx-ax)*k,z:az+(bz-az)*k,u,v,c:Math.max(0,1-Math.min(k,1-k)*len/12)});}
        };
        const corner=(cx,cz,a0)=>{for(let i=0;i<4;i++){const a=a0+i/4*half;ring.push({x:cx+Math.sin(a)*r,z:cz+Math.cos(a)*r,u:Math.sin(a),v:Math.cos(a),c:1});}};
        edge(-x+r,z,x-r,z,0,1);corner(x-r,z-r,0);edge(x,z-r,x,-z+r,1,0);corner(x-r,-z+r,half);
        edge(x-r,-z,-x+r,-z,0,-1);corner(-x+r,-z+r,Math.PI);edge(-x,-z+r,-x,z-r,-1,0);corner(-x+r,z-r,3*half);
    }
    const n=ring.length;let along=0;
    ring.forEach((p,i)=>{p.s=along;const q=ring[(i+1)%n];along+=Math.hypot(q.x-p.x,q.z-p.z);});
    const n1=Math.round(along/17),n2=Math.round(along/9.7),rows=[0,.035,.13,.31,.53,.77,1];
    const P=[],C=[],I=[];
    for(const t of rows)for(const p of ring){
        const s=p.s/along*TAU;
        const f=Math.sin(s*n1+1.4*Math.sin(s*3+seed))*.62+Math.sin(s*n2+seed*2.1)*.38;
        const out=t?.35+1.3*t+f*(.15+2.1*t**1.15)*(1+.5*p.c)+p.c*3.2*t:-.7;
        P.push(p.x+p.u*out,h*(1-t)+.35*t,p.z+p.v*out);
        const shade=Math.max(.26,(1-(.08+.42*t**.8)*(.5-.5*f)-.28*smoothstep(t,.60,1))*(1-.17*smoothstep(t,0,.1)));
        C.push(shade,shade,shade);
    }
    for(let j=0;j<rows.length-1;j++)for(let i=0;i<n;i++){
        const a=j*n+i,b=j*n+(i+1)%n,c=a+n,e=b+n;I.push(a,c,e,a,e,b);
    }
    const skirt=new T.BufferGeometry();
    skirt.setAttribute('position',new T.Float32BufferAttribute(P,3));skirt.setIndex(I);skirt.computeVertexNormals();
    const N=[...skirt.attributes.normal.array],base=P.length/3;
    for(const p of ring){P.push(p.x-p.u*.7,h,p.z-p.v*.7);N.push(0,1,0);C.push(1,1,1);}
    P.push(0,h,0);N.push(0,1,0);C.push(1,1,1);
    for(let i=0;i<n;i++)I.push(base+n,base+i,base+(i+1)%n);
    skirt.setAttribute('position',new T.Float32BufferAttribute(P,3));
    skirt.setAttribute('normal',new T.Float32BufferAttribute(N,3));
    skirt.setAttribute('color',new T.Float32BufferAttribute(C,3));
    skirt.setIndex(I);return skirt;
}
// A ball of rendered flower cards: roses outside, leaves tucked underneath.
function bouquetGeometry(radius=1,count=24){
    const P=[],N=[],U=[],C=[],I=[],n=new T.Vector3(),a=new T.Vector3(),b=new T.Vector3(),v=new T.Vector3();
    for(let i=0;i<count;i++){
        const leaf=i%4===3,kind=leaf?3:[0,1,0,2,1,0,0,1][i%8];
        const y=1-(i+.4)/count*1.28,r=Math.sqrt(Math.max(0,1-y*y)),t=i*2.39996;
        n.set(Math.cos(t)*r,y,Math.sin(t)*r).normalize();
        a.set(0,1,0).cross(n);if(a.lengthSq()<1e-4)a.set(1,0,0);a.normalize();b.crossVectors(n,a);
        const size=radius*(leaf?.62:.44+.10*((i*7)%5)/5),lift=radius*(leaf?.74:.86+.08*((i*3)%4)/4),spin=i*1.7,c=Math.cos(spin),s=Math.sin(spin),k0=P.length/3;
        for(let q=0;q<9;q++){
            const x=q%3-1,z=Math.floor(q/3)-1,dome=-.24*(x*x+z*z)*size;
            v.copy(n).multiplyScalar(lift+dome).addScaledVector(a,(x*c-z*s)*size).addScaledVector(b,(x*s+z*c)*size);
            P.push(v.x,v.y*.86,v.z);
            v.copy(n).addScaledVector(a,(x*c-z*s)*.35).addScaledVector(b,(x*s+z*c)*.35).normalize();N.push(v.x,v.y,v.z);
            U.push(((kind%2)+.5+x*.49)/2,1-((kind>>1)+.5-z*.49)/2);
            const shade=(leaf?.6:.72)+.36*Math.max(0,y);C.push(shade,shade,shade);
        }
        for(const q of [0,1,3,4])I.push(k0+q,k0+q+1,k0+q+4,k0+q,k0+q+4,k0+q+3);
    }
    const g=new T.BufferGeometry();
    for(const [name,data,size] of [['position',P,3],['normal',N,3],['uv',U,2],['color',C,3]])g.setAttribute(name,new T.Float32BufferAttribute(data,size));
    g.setIndex(I);return g;
}
// Tablecloth follows the section colour: warm sections get a rich cloth, cool ones stay ivory with a hint of the colour.
function clothTint(color){
    const {h,s}=new T.Color(color).getHSL({},T.SRGBColorSpace),out=new T.Color();
    if(s<.15)return out.set('#ddd4cc');
    if(h>.92||h<.04)return out.setHSL(h,.66,.27,T.SRGBColorSpace);
    if(h<.17)return out.setHSL(.098,.44,.56,T.SRGBColorSpace);
    return out.set('#ded6d0').lerp(new T.Color(color),.06);
}

export {usesBallroom} from './studio-link.js';

export function buildBallroom(ctx){
    const {scene,keep,renderer,request,W,H,height:HW,layoutGroups,groups,label,walls,targets,blockers,chairs,tableSurfaces,gates,appearance}=ctx;
    const U=HW/8.5;                          // layout units per modelled metre on the walls
    const file=name=>new URL('./venue/'+name,import.meta.url).href;
    const mobile=typeof MOBILE_VIEWER!=='undefined'&&MOBILE_VIEWER;
    const aniso=Math.min(8,renderer.capabilities.getMaxAnisotropy());
    const loader=new T.TextureLoader();
    function image(name,repeat){
        const map=keep(loader.load(file(name),()=>{if(name==='flowers.webp')renderer.shadowMap.needsUpdate=true;request();}));
        map.colorSpace=T.SRGBColorSpace;map.anisotropy=aniso;
        if(repeat)map.wrapS=map.wrapT=T.RepeatWrapping;
        return map;
    }
    function canvas(w,h,paint,srgb=true,mips=true){
        // Bake once on a CPU-backed canvas. Thousands of blurred seat shadows
        // can exhaust GPU resources while WebGL is preparing the first frame.
        const c=document.createElement('canvas');c.width=w;c.height=h;paint(c.getContext('2d',{willReadFrequently:true}),w,h);
        const map=keep(new T.CanvasTexture(c));if(srgb)map.colorSpace=T.SRGBColorSpace;map.anisotropy=aniso;if(!mips){map.generateMipmaps=false;map.minFilter=T.LinearFilter;}return map;
    }
    const css=(r,g,b,a=1)=>'rgba('+[r,g,b].map(v=>Math.round(255*clamp(v<=.0031308?v*12.92:1.055*v**(1/2.4)-.055,0,1))).join()+','+a+')';
    const basic=o=>keep(new T.MeshBasicMaterial({toneMapped:false,...o})),standard=o=>keep(new T.MeshStandardMaterial(o));
    const geo=(name,group)=>keep(kitGeometry(name,group)),keepColor=c=>new T.Color(c);

    renderer.toneMapping=T.ACESFilmicToneMapping;renderer.toneMappingExposure=.86;
    scene.background=keepColor(0x060505);
    // ---- reflections: a tiny dim room with bright lamps, only used for metal, glass and china
    if(!mobile){
        const room=new T.Scene(),box=new T.BoxGeometry(),mats=[];
        const add=(c,x,y,z,w,h,d,side=T.FrontSide)=>{const m=new T.MeshBasicMaterial({color:c,side});mats.push(m);const q=new T.Mesh(box,m);q.position.set(x,y,z);q.scale.set(w,h,d);room.add(q);};
        add(new T.Color(.20,.145,.10),0,2,0,20,8,14,T.BackSide);add(new T.Color(.06,.045,.035),0,-1.9,0,19,.1,13);add(new T.Color(.55,.42,.30),0,5.9,0,19,.1,13);
        for(let i=0;i<14;i++)add(new T.Color(18,12.5,7.5),-8.5+(i%7)*2.8,i<7?4.6:3.9,i<7?-3.5:3.5,.55,.35,.55);
        for(let i=0;i<8;i++)add(new T.Color(11,6.8,3.4),(i%4)*5-7.5,1.1,i<4?-6.8:6.8,.35,.7,.2);
        const pmrem=new T.PMREMGenerator(renderer),target=pmrem.fromScene(room,.015,.1,100,{size:128});
        scene.environment=target.texture;keep(target);pmrem.dispose();box.dispose();mats.forEach(m=>m.dispose());
        scene.environmentIntensity=.42;
    }
    // ---- layout facts
    const recess=gates.filter(o=>o.objectType==='GATE_RECESS'),doors=gates.filter(o=>o.objectType==='GATE');
    const signs=gates.filter(o=>o.objectType==='ENTRANCE'&&o.label);
    const front=recess.length?Math.max(...recess.concat(doors).map(o=>o.layoutY+o.layoutDepth))+6:null;   // outer face of the entrance wall
    const D=front?front-24:H,END=front?front+310:H+150;                                     // inside depth of the room, end of the lobby floor
    const stage=layoutGroups.find(g=>g.o.kind==='stage');

    // ---- tables and chairs
    const tables=[],seats=[];
    for(const g of layoutGroups){
        const {o}=g;if(o.kind!=='section')continue;
        const named=new Map(),tint=clothTint(o.color);
        for(const t of g.tables){
            const c=rotate(o,t.x+t.w/2,t.y+t.d/2),short=Math.min(t.w,t.d);
            const spec={x:c.x,z:c.y,w:t.w,d:t.d,h:Math.min(38,Math.max(18,short*.6)),a:-(o.angle+(t.rotation??0))*Math.PI/180,round:t.shape==='CIRCLE',tint,color:o.color,t,seats:[]};
            tables.push(spec);named.set(t.label,spec);
        }
        for(const c of g.chairs){
            const depth=c.d||c.h,p=rotate(o,c.renderCenterX??(c.x+c.w/2),c.y+depth/2),table=named.get(c.rowLabel);
            const s={c,x:p.x,z:p.y,w:c.renderWidth??c.w,base:c.elevation||0,color:c.color??o.color,table,angle:-(o.angle+(c.renderRotation??c.rotation??0))*Math.PI/180};
            if(table){
                const dx=s.x-table.x,dz=s.z-table.z,ca=Math.cos(table.a),sa=Math.sin(table.a);
                s.lx=dx*ca-dz*sa;s.lz=dx*sa+dz*ca;
                if(table.round)s.turn=Math.atan2(s.lx,s.lz);
                // A chair squares up to the edge it sits at, instead of twisting toward the centre of a long table.
                else if(Math.abs(s.lz)-table.d/2>=Math.abs(s.lx)-table.w/2)s.turn=s.lz>0?0:Math.PI;
                else s.turn=s.lx>0?half:-half;
                s.angle=table.a+s.turn;table.seats.push(s);
            }
            seats.push(s);
        }
    }

    // ---- light on the floor: pools and soft contact shadows painted once from the layout
    const pad=70,X0=-pad,Z0=-30,FW=W+2*pad,FD=END-Z0;
    const pools=[];                                   // x, z, radius, r, g, b
    const bays=len=>Math.max(1,Math.round(len/(HW*BAY)));
    const nb=bays(W),ns=bays(D);
    for(let i=0;i<=nb;i++)pools.push([W*i/nb,6,HW*.36,.34,.245,.155]);
    for(let i=1;i<=ns;i++)for(const x of [6,W-6])pools.push([x,D*i/ns,HW*.36,.34,.245,.155]);
    for(let i=0;i<4;i++)for(let j=0;j<2;j++)pools.push([W*(i+.5)/4,D*(j+.5)/2,Math.max(W/4,D/2)*.8,.22,.185,.150]);
    if(front)for(const g of doors)pools.push([g.layoutX+g.layoutWidth/2,front+34,130,.40,.29,.18]);
    let set=null;
    if(stage){
        set=stageSpan(stage);const c=stage.points.reduce((a,p)=>({x:a.x+p.x/stage.points.length,y:a.y+p.y/stage.points.length}),{x:0,y:0});
        pools.push([set.mid.x,set.mid.y+stage.o.h*.10,set.span*.86,.20,.18,.27],[c.x,c.y,set.span*.62,.24,.24,.28]);
    }
    const lightAt=(x,z)=>{                             // coarse version for furniture
        let r=.40,g=.366,b=.330;
        for(const [px,pz,q,cr,cg,cb] of pools){const k=1-Math.hypot(x-px,z-pz)/q;if(k>0){const f=k*k*(3-2*k);r+=cr*f;g+=cg*f;b+=cb*f;}}
        return new T.Color(r,g,b);
    };
    const mean=lightAt(W*.36,D*.62);
    const relight=(color,x,z,amount=.75)=>{
        const l=lightAt(x,z);return color.clone().multiply(new T.Color(lerp(1,l.r/mean.r,amount),lerp(1,l.g/mean.g,amount),lerp(1,l.b/mean.b,amount)));
    };
    const lightSize=mobile?896:1408;
    const lit=canvas(lightSize,Math.round(lightSize*FD/FW),(c,w,h)=>{
        const k=w/FW,X=x=>(x-X0)*k,Y=z=>(z-Z0)*k;
        c.fillStyle=css(.40/2.1,.366/2.1,.330/2.1);c.fillRect(0,0,w,h);
        c.globalCompositeOperation='lighter';
        for(const [x,z,r,cr,cg,cb] of pools){
            const g=c.createRadialGradient(X(x),Y(z),0,X(x),Y(z),r*k);
            for(let i=0;i<=8;i++){const t=1-i/8,f=t*t*(3-2*t);g.addColorStop(i/8,css(cr*f/2.1*.62,cg*f/2.1*.62,cb*f/2.1*.62));}
            c.fillStyle=g;c.fillRect(X(x)-r*k,Y(z)-r*k,2*r*k,2*r*k);
        }
        c.globalCompositeOperation='multiply';
        const far=8000,soft=(alpha,blur,dx=0,dz=0)=>{c.shadowColor='rgba(10,5,2,'+alpha+')';c.shadowBlur=blur*k*2;c.shadowOffsetX=far+dx*k;c.shadowOffsetY=dz*k;c.fillStyle='#000';};
        // Reuse a blurred silhouette within this floor paint only. Bound the
        // temporary canvases for layouts with many custom sizes and angles.
        const stamps=new Map();
        let remainingPixels=1024*1024;
        const block=(x,z,w0,d0,a,round)=>{
            if(mobile&&w0>0&&d0>0){
                const angle=round&&w0===d0?0:a;
                const dx=c.shadowOffsetX-far,dy=c.shadowOffsetY;
                const key=[w0,d0,angle,!!round,c.shadowBlur,c.shadowColor].join('/');
                let stamp=stamps.get(key);
                if(!stamp){
                    const side=Math.ceil(Math.hypot(w0,d0)*k+4*c.shadowBlur+8);
                    if(side<=384&&side*side<=remainingPixels&&stamps.size<128){
                        stamp=document.createElement('canvas');
                        stamp.width=stamp.height=side;
                        const pen=stamp.getContext('2d',{willReadFrequently:true});
                        if(pen){
                            // Draw the shape off-canvas, keeping just its shadow.
                            pen.shadowColor=c.shadowColor;
                            pen.shadowBlur=c.shadowBlur;
                            pen.shadowOffsetX=side*2;
                            pen.translate(-side*1.5,side*.5);
                            pen.rotate(-angle);
                            if(round)pen.ellipse(0,0,w0*k/2,d0*k/2,0,0,TAU);
                            else pen.rect(-w0*k/2,-d0*k/2,w0*k,d0*k);
                            pen.fill();
                            stamps.set(key,stamp);
                            remainingPixels-=side*side;
                        }else stamp=null;
                    }
                }
                if(stamp){
                    c.save();
                    c.shadowColor='transparent';
                    c.drawImage(stamp,X(x)+dx-stamp.width/2,Y(z)+dy-stamp.height/2);
                    c.restore();
                    return;
                }
            }
            c.save();c.translate(X(x)-far,Y(z));c.rotate(-a);c.beginPath();
            if(round)c.ellipse(0,0,w0*k/2,d0*k/2,0,0,TAU);else c.rect(-w0*k/2,-d0*k/2,w0*k,d0*k);
            c.fill();c.restore();
        };
        soft(.55,20,4,8);for(const t of tables)block(t.x,t.z,t.w+22,t.d+22,t.a,t.round);
        soft(.78,5);for(const t of tables)block(t.x,t.z,t.w+6,t.d+6,t.a,t.round);
        soft(.50,6,2,3);for(const s of seats)if(!s.base)block(s.x,s.z,s.w*1.02,s.w*1.0,s.angle,true);
        if(stage){soft(.8,16,0,6);c.beginPath();stage.points.forEach((p,i)=>c[i?'lineTo':'moveTo'](X(p.x)-far,Y(p.y)));c.fill();}
        soft(.75,14);for(const [x,z,a,b] of [[W/2,-14,W,34],[-14,D/2,34,D],[W+14,D/2,34,D]])block(x,z,a,b,0);
        if(front)block(W/2,front-10,W,30,0);
        c.shadowColor='transparent';
        if(front)for(const g of doors){                // runners from the gates, dark with gilt edges
            const x=X(g.layoutX+g.layoutWidth/2),w0=96*k,z=Y(front+2),z1=Y(END);
            c.fillStyle='rgba(52,38,34,.62)';c.fillRect(x-w0/2,z,w0,z1-z);
            c.globalCompositeOperation='lighter';c.fillStyle='rgba(120,84,40,.55)';for(const s of [-1,1])c.fillRect(x+s*(w0/2-5*k)-1.4*k,z,2.8*k,z1-z);
            c.globalCompositeOperation='multiply';
        }
        // The floor falls into darkness beyond the building.
        const fade=(x0,y0,x1,y1,rx,ry,rw,rh)=>{const g=c.createLinearGradient(x0,y0,x1,y1);g.addColorStop(0,'#000');g.addColorStop(1,'#fff');c.fillStyle=g;c.fillRect(rx,ry,rw,rh);};
        const y1=Y(front?front+170:H-60);fade(0,h,0,y1,0,y1,w,h-y1);
        const y0=front?Y(front):Y(H);fade(0,0,X(110),0,0,y0,X(110),h-y0);fade(w,0,X(W-110),0,X(W-110),y0,w-X(W-110),h-y0);
        c.fillStyle='#000';c.fillRect(0,0,X(-12),y0);c.fillRect(X(W+12),0,w,y0);c.fillRect(0,0,w,Y(-12));
    },true,false);
    lit.anisotropy=2;
    const carpet=image('carpet.webp',true);carpet.repeat.set(FW/236,FD/236);
    const floor=new T.Mesh(keep(new T.PlaneGeometry().rotateX(-half)),basic({map:carpet,lightMap:lit,lightMapIntensity:Math.PI*2.1*1.35,toneMapped:true}));
    floor.scale.set(FW,1,FD);floor.position.set(X0+FW/2,0,Z0+FD/2);scene.add(floor);

    // ---- room light for the furniture
    scene.add(new T.HemisphereLight(0xffeedd,0x3a2a20,1.42));
    const key=new T.DirectionalLight(0xffe6cc,1.85),mid=new T.Vector3(W/2,0,D/2),radius=Math.hypot(W,D)*.53;
    key.target.position.copy(mid);key.position.copy(mid).add(new T.Vector3(-.26,1,.30).multiplyScalar(radius*1.7));
    key.castShadow=true;const px=Math.min(seats.length>800?1024:2048,renderer.capabilities.maxTextureSize);key.shadow.mapSize.set(px,px);
    Object.assign(key.shadow.camera,{left:-radius,right:radius,top:radius,bottom:-radius,near:1,far:radius*4});
    key.shadow.camera.updateProjectionMatrix();key.shadow.normalBias=1.6;key.shadow.bias=-.0004;key.shadow.intensity=.72;key.shadow.radius=2.5;
    scene.add(key,key.target);

    // ---- instancing
    const batches=new Map(),dummy=new T.Object3D(),white=new T.Color(1,1,1);
    function place(g,m,x,y,z,s=1,angle=0,tint=null,extra=null){
        dummy.position.set(x,y,z);dummy.rotation.set(0,angle,0);
        if(Array.isArray(s))dummy.scale.set(...s);else dummy.scale.setScalar(s);
        dummy.updateMatrix();return push(g,m,dummy.matrix.clone(),tint,extra);
    }
    function push(g,m,matrix,tint=null,extra=null){
        if(!batches.has(m))batches.set(m,new Map());
        const by=batches.get(m);if(!by.has(g))by.set(g,[]);
        const item={matrix,tint,...extra};by.get(g).push(item);return item;
    }
    const rodGeo=keep(new T.CylinderGeometry(1,1,1,6,1,true)),box=keep(new T.BoxGeometry()),flat=keep(new T.PlaneGeometry().rotateX(-half));
    const q=new T.Quaternion(),Y=new T.Vector3(0,1,0);
    function rod(a,b,r,m){
        const dir=b.clone().sub(a),len=dir.length();
        push(rodGeo,m,new T.Matrix4().compose(a.clone().lerp(b,.5),q.setFromUnitVectors(Y,dir.divideScalar(len)),new T.Vector3(r,len,r)));
    }
    const fabric=standard({vertexColors:true,roughness:.86,envMapIntensity:.55}),trim=standard({color:new T.Color(1.25,1.32,1.45),vertexColors:true,roughness:.34,metalness:.85,envMapIntensity:2.6});
    const metal=standard({vertexColors:true,roughness:.26,metalness:.95,envMapIntensity:2.5}),matte=standard({vertexColors:true,roughness:.62});
    const leaf=standard({vertexColors:true,roughness:.55,side:T.DoubleSide}),steel=standard({color:0x9b9da6,roughness:.38,metalness:.85,envMapIntensity:1.7});
    const linen=standard({vertexColors:true,roughness:.80,envMapIntensity:.5}),satin=standard({roughness:.46,envMapIntensity:.9});
    const crystal=standard({color:0x8f98a6,roughness:.10,metalness:1,envMapIntensity:.85,transparent:true,blending:T.AdditiveBlending,depthWrite:false});
    const stemware=keep(new T.ShaderMaterial({transparent:true,depthWrite:false,blending:T.AdditiveBlending,
        vertexShader:'varying vec3 vN;varying vec3 vV;void main(){mat4 m=modelViewMatrix*instanceMatrix;vec4 p=m*vec4(position,1.);vN=normalize(mat3(m)*normal);vV=normalize(-p.xyz);gl_Position=projectionMatrix*p;}',
        fragmentShader:'varying vec3 vN;varying vec3 vV;void main(){vec3 n=normalize(vN),v=normalize(vV);float f=1.-abs(dot(n,v));vec3 r=reflect(-v,n);float s=smoothstep(.90,.99,r.y*.86+r.z*.4+r.x*.3);gl_FragColor=vec4(vec3(.92,.94,1.)*(.035+.42*f*f*f)+vec3(1.,.90,.74)*s*.55,1.);}'}));
    const lamp=basic({color:new T.Color(1,.90,.70)}),china=standard({map:image('setting.webp'),transparent:true,depthWrite:false,roughness:.34,envMapIntensity:.7,polygonOffset:true,polygonOffsetFactor:-2,polygonOffsetUnits:-2});
    const petals=standard({map:image('flowers.webp'),alphaTest:.45,vertexColors:true,roughness:.8,side:T.DoubleSide,envMapIntensity:.5});
    const noShadow=new Set([stemware,crystal,lamp,china,satin]);

    // ---- tables
    const cloths=new Map(),card=keep(new T.PlaneGeometry().rotateX(-half)),bouquet=keep(bouquetGeometry());
    const vase=geo('vase','metal'),glass=geo('glass','crystal'),cup=geo('votive','crystal'),flames=[],accents=new Map();
    for(const t of tables){
        const key0=[t.w,t.d,t.h,t.round].join();
        if(!cloths.has(key0))cloths.set(key0,keep(clothGeometry(t.w,t.d,t.h,t.round,cloths.size+1)));
        const id={tableId:t.t.tableId},g=cloths.get(key0);
        place(g,linen,t.x,0,t.z,1,t.a,relight(t.tint,t.x,t.z,.8),id);
        const long=Math.max(t.w,t.d),short=Math.min(t.w,t.d),axis=t.a+(t.d>t.w?half:0),ca=Math.cos(axis),sa=Math.sin(axis);
        const at=(u,v)=>[t.x+ca*u+sa*v,t.z-sa*u+ca*v],top=t.h+.1,s=Math.min(1,short/64);
        if(!t.round){
            if(!accents.has(t.color))accents.set(t.color,t.tint.getHSL({}).l<.12?t.tint.clone().multiplyScalar(.55):t.tint.clone().lerp(new T.Color('#a98a63'),.6));
            place(card,satin,t.x,top+.06,t.z,[long+1.2,1,short*.24],axis,relight(accents.get(t.color),t.x,t.z,.7));
        }
        const n=t.round?1:Math.max(1,Math.round(long/92));
        for(let i=0;i<n;i++){
            const u=((i+.5)/n-.5)*long,[x,z]=at(u,0),r=(t.round?12:10.2)*s;
            place(vase,metal,x,top,z,M*.95*s);place(bouquet,petals,x,top+M*.17*s+r*.50,z,[r*1.12,r*.92,r*1.12],i*1.3+t.x,relight(white,x,z,.5));
            for(const e of [-1,1]){
                const [cx,cz]=t.round?at(e*17*s,e*6*s):at(u+e*long/n*.30,0);
                place(cup,stemware,cx,top,cz,M*s);flames.push(cx,top+2.4*s,cz);
            }
        }
        for(const c of t.seats){
            const inset=13.2*s,fit=Math.min(s,c.w/23);
            const lx=t.round?Math.sin(c.turn)*(t.w/2-inset):Math.abs(c.turn)===half?Math.sign(c.lx)*(t.w/2-inset):clamp(c.lx,-t.w/2+14*s,t.w/2-14*s);
            const lz=t.round?Math.cos(c.turn)*(t.d/2-inset):Math.abs(c.turn)===half?clamp(c.lz,-t.d/2+14*s,t.d/2-14*s):Math.sign(c.lz)*(t.d/2-inset);
            const wx=(x,z)=>[t.x+x*Math.cos(t.a)+z*Math.sin(t.a),t.z-x*Math.sin(t.a)+z*Math.cos(t.a)],[x,z]=wx(lx,lz);
            place(card,china,x,top+.12,z,[28*fit,1,20*fit],c.angle,relight(white,x,z,.5));
            const gx=lx+Math.cos(c.turn)*9.5*fit-Math.sin(c.turn)*11.5*fit,gz=lz-Math.sin(c.turn)*9.5*fit-Math.cos(c.turn)*11.5*fit,[ux,uz]=wx(gx,gz);
            place(glass,stemware,ux,top,uz,M*fit);
        }
        const sign=label(t.t.display??t.t.source?.label??String(t.t.num),t.x,t.h+26,t.z,Math.min(31,short*.56),t.w*45);
        if(t.t.tableId!=null){sign.userData.tableId=t.t.tableId;}
    }
    // ---- chairs: the only pickable instances
    const seatPad=geo('chair','fabric'),seatFrame=geo('chair','frame');
    for(const s of seats){
        const color=new T.Color(s.color),hsl=color.getHSL({},T.SRGBColorSpace);
        color.setHSL(hsl.h,hsl.s*.86,hsl.l*.80,T.SRGBColorSpace);
        chairs.set(s.c.seatId,{x:s.x,z:s.z,w:s.w,base:s.base,angle:s.angle,color:relight(color,s.x,s.z,.7),label:s.c.label,top:s.w*1.3});
        // V2 has no booking-state repaint. Give it the same initial upholstery and gold frame.
        const editing=s.c.seatId==null;
        place(seatPad,fabric,s.x,s.base,s.z,s.w,s.angle,editing?color:null,{seatId:s.c.seatId});
        place(seatFrame,trim,s.x,s.base,s.z,s.w,s.angle,editing?new T.Color(0xc79453):null,{seatId:s.c.seatId});
    }

    // ---- walls
    const paint=basic({map:image('walls.webp'),vertexColors:true}),gateArt=basic({map:image('facade.webp'),vertexColors:true});
    const profile=[[0,0],[.8212,0],[.8212,.10*U],[.873,.10*U],[.8859,.22*U],[.9059,.40*U],[.9176,.44*U],[.9176,0],[1,0]];
    const haloMap=canvas(4,64,(c,w,h)=>{const g=c.createLinearGradient(0,0,0,h);g.addColorStop(0,'#000');g.addColorStop(.5,'#ffb877');g.addColorStop(1,'#000');c.fillStyle=g;c.fillRect(0,0,w,h);});
    const halo=basic({map:haloMap,transparent:true,blending:T.AdditiveBlending,depthWrite:false,opacity:.16});
    const lamps=[];
    function wall(x,z,length,angle,nx,nz,pattern){
        const n=bays(length),w=length/n;
        const modules=Array.from({length:n},(_,i)=>({x0:-length/2+i*w,x1:-length/2+(i+1)*w,tile:TILES[pattern(i,n)]}));
        const mesh=new T.Mesh(keep(wallRun(modules,4,HW,profile,{width:.31*U,u:.31/4.6,depth:.19*U,top:.8212},{depth:26,v:.985,shade:.34,fade:.50})),paint);
        const root=new T.Group();root.position.set(x,0,z);root.rotation.y=angle;root.add(mesh);
        const glow=quads(),y=HW*.92;glow.add([[-length/2,y,.44*U+44],[length/2,y,.44*U+44],[length/2,y+26,-8],[-length/2,y+26,-8]],[[0,0],[1,0],[1,1],[0,1]]);
        root.add(new T.Mesh(keep(glow.geometry()),halo));scene.add(root);walls.push({mesh:root,x:nx,z:nz});
        const c=Math.cos(angle),s=Math.sin(angle);
        for(let i=0;i<=n;i++){const u=-length/2+i*w,d=.34*U;lamps.push(x+u*c+d*s,HW*.372,z-u*s+d*c);}
    }
    const back=['mirror','drape','panel','drape'],sideBays=['drape','door','panel'];
    wall(W/2,0,W,0,0,-1,(i,n)=>back[Math.min(i,n-1-i)%4]);
    wall(0,D/2,D,half,-1,0,i=>sideBays[i%3]);wall(W,D/2,D,-half,1,0,(i,n)=>sideBays[(n-1-i)%3]);
    wall(W/2,D,W,Math.PI,0,1,i=>['panel','door','drape'][i%3]);
    // ---- entrance front, built from the gate, recess and sign objects of the layout
    if(front)entrance();
    function entrance(){
        const h=clamp(HW*.55,150,240),gw=h*2.6/3,k=h/3,centres=doors.map(o=>o.layoutX+o.layoutWidth/2).sort((a,b)=>a-b),modules=[];
        let x=0;const fill=to=>{const n=Math.max(1,Math.round((to-x)/gw)),w=(to-x)/n;if(to-x>6)for(let i=0;i<n;i++)modules.push({x0:x+i*w-W/2,x1:x+(i+1)*w-W/2,tile:1});};
        for(const c of centres){fill(c-gw/2);modules.push({x0:Math.max(x,c-gw/2)-W/2,x1:c+gw/2-W/2,tile:0});x=c+gw/2;}
        fill(W);
        const rows=[[0,0],[.905,0],[.905,.27*k],[.953,.33*k],[.953,.38*k],[1,.38*k]];
        const mesh=new T.Mesh(keep(wallRun(modules,2,h,rows,{width:.21*k,u:.21/2.6,depth:.26*k,top:.905},{depth:22,v:.985,shade:1,fade:1})),gateArt);
        mesh.position.set(W/2,0,front);scene.add(mesh);
        const inner=new T.Mesh(keep(new T.PlaneGeometry(W,h)),basic({color:0x2c231b}));inner.position.set(W/2,h/2,front-24.5);inner.rotation.y=Math.PI;scene.add(inner);
        for(const m of modules)lamps.push(m.x0+W/2,h*.585,front+.4*k);
        // The band above leans back, so the lit names read from the overview as well as from the lobby.
        const lean=.86,band=h*.32,zf=front+.38*k,yc=h+Math.sin(lean)*band/2,zc=zf-Math.cos(lean)*band/2;
        const plaster=(c,cw,ch)=>{const g=c.createLinearGradient(0,0,0,ch);g.addColorStop(0,'#a49079');g.addColorStop(1,'#7f6d5a');c.fillStyle=g;c.fillRect(0,0,cw,ch);
            for(const [y,color,t] of [[.035,'#cdb89c',.05],[.09,'#594a3c',.018],[.91,'#5b4b3d',.02],[.955,'#c3ad8f',.05]]){c.fillStyle=color;c.fillRect(0,ch*(y-t/2),cw,ch*t);}};
        const leaning=(cx,w,map,out)=>{const m=new T.Mesh(keep(new T.PlaneGeometry(w,band)),basic({map}));m.position.set(cx,yc+out*Math.cos(lean),zc+out*Math.sin(lean));m.rotation.x=lean-half;scene.add(m);return m;};
        leaning(W/2,W,canvas(16,128,(c,cw,ch)=>{plaster(c,cw,ch);c.fillStyle='rgba(20,12,6,.30)';c.fillRect(0,0,cw,ch);}),0);
        const ridge=new T.Mesh(box,basic({color:0x75665a}));ridge.scale.set(W,7,9);ridge.position.set(W/2,h+Math.sin(lean)*band,zf-Math.cos(lean)*band);scene.add(ridge);
        for(const o of signs){
            const w=Math.min(o.layoutWidth*.96,460),cx=o.layoutX+o.layoutWidth/2;
            leaning(cx,w,canvas(1024,Math.round(1024*band/w),(c,cw,ch)=>{
                plaster(c,cw,ch);
                const g=c.createRadialGradient(cw/2,ch/2,0,cw/2,ch/2,cw*.5);g.addColorStop(0,'rgba(255,196,120,.42)');g.addColorStop(.6,'rgba(255,180,100,.16)');g.addColorStop(1,'rgba(255,180,100,0)');c.fillStyle=g;c.fillRect(0,ch*.1,cw,ch*.8);
                c.strokeStyle='#cdb89c';c.lineWidth=ch*.022;c.strokeRect(ch*.10,ch*.17,cw-ch*.20,ch*.66);c.strokeStyle='#5e4e40';c.lineWidth=ch*.010;c.strokeRect(ch*.12,ch*.195,cw-ch*.24,ch*.61);
                c.textAlign='center';c.textBaseline='middle';c.font='600 '+ch*.43+'px "Segoe UI", Roboto, "Noto Naskh Arabic", sans-serif';
                c.shadowColor='#ffae52';c.fillStyle='#fff2d4';for(const blur of [.34,.12]){c.shadowBlur=ch*blur;c.fillText(o.label,cw/2,ch*.515,cw*.86);}
            }),.8);
            // Reception desks for the hosted entrances.
            if(/vip/i.test(o.label))for(const [m,g] of [[matte,'matte'],[metal,'metal'],[lamp,'glow']])place(geo('desk',g),m,cx,0,front+92,M*1.1,0);
        }
        const mids=signs.map(o=>o.layoutX+o.layoutWidth/2).sort((a,b)=>a-b),plants=mids.slice(1).map((m,i)=>(m+mids[i])/2);
        for(const x of [44,...plants,W-44])for(const [m,g] of [[matte,'matte'],[leaf,'leaf']])place(geo('plant',g),m,x,0,front+52,M*1.45,x);
        const red=new T.Color('#8f1226');
        for(const c of centres)for(const side of [-1,1]){
            const px0=c+side*56;for(let i=0;i<4;i++){
                const z=front+52+i*56;place(geo('post','metal'),metal,px0,0,z,M*.92);
                if(i<3)place(geo('rope','fabric'),fabric,px0,0,z+28,[56,M*.92,M*.92],half,red);
            }
        }
    }

    // ---- ceiling, only seen from inside
    const coffer=image('ceiling.webp',true);coffer.repeat.set(Math.max(1,Math.round(W/(HW*BAY))),Math.max(1,Math.round(D/(HW*BAY))));
    const roof=new T.Mesh(flat,basic({map:coffer,side:T.BackSide}));roof.scale.set(W,1,D);roof.position.set(W/2,HW,D/2);scene.add(roof);

    // ---- chandeliers
    const dust=canvas(128,128,c=>{const g=c.createRadialGradient(64,64,0,64,64,64);g.addColorStop(0,'#fff');g.addColorStop(.08,'#ffe9c4');g.addColorStop(.28,'#ffb35c66');g.addColorStop(.6,'#ff8c2a1c');g.addColorStop(1,'#ff800000');c.fillStyle=g;c.fillRect(0,0,128,128);});
    const bloom=(tint,opacity)=>keep(new T.SpriteMaterial({map:dust,color:tint,opacity,transparent:true,blending:T.AdditiveBlending,depthWrite:false,toneMapped:false}));
    const shine=bloom(0xffd3a0,.62),pendants=new T.Group();
    const gems=keep(crystal.clone());gems.color.set(0xe8dccb);gems.envMapIntensity=2.4;
    function chandelier(parent,list,s){
        for(const [group,m] of [['metal',metal],['matte',matte],['crystal',gems],['glow',lamp]]){
            const mesh=keep(new T.InstancedMesh(geo('chandelier',group),m,list.length));
            list.forEach(([x,y,z],i)=>{dummy.position.set(x,y,z);dummy.rotation.set(0,i*.7,0);dummy.scale.setScalar(s);dummy.updateMatrix();mesh.setMatrixAt(i,dummy.matrix);});
            mesh.frustumCulled=false;parent.add(mesh);
        }
        for(const [x,y,z,rope] of list){
            const spark=new T.Sprite(shine);spark.position.set(x,y+s*.9,z);spark.scale.set(s*6.2,s*5.2,1);parent.add(spark);
            const chain=new T.Mesh(rodGeo,metal);chain.scale.set(1.1,rope,1.1);chain.position.set(x,y+1.95*s+rope/2,z);parent.add(chain);
        }
    }
    const size=clamp(HW*.20,36,88),hang=HW-size*2.15;
    chandelier(scene,[[W*.165,HW*.52,118,HW*.75],[W*.835,HW*.52,118,HW*.75]],size);
    const nx=clamp(Math.round(W/780),1,5),nz=clamp(Math.round(D/620),1,3),grid=[];
    for(let i=0;i<nx;i++)for(let j=0;j<nz;j++)grid.push([W*(i+.5)/nx,hang,D*(j+.62)/nz,size*.2]);
    chandelier(pendants,grid,size);scene.add(pendants);

    // ---- stage
    let aim=null;
    const beams=[];
    if(stage)buildStage();
    function buildStage(){
        const {o,points,path}=stage,{span,left,row,mid:m0,angle}=set,DECK=26;
        const shape=new T.Shape(points.map(v=>new T.Vector2(v.x,-v.y)));
        const deck=new T.Mesh(keep(new T.ExtrudeGeometry(shape,{depth:DECK,bevelEnabled:false}).rotateX(-half)),[basic({color:0x0c0a0e}),standard({color:0x141015,roughness:.5,envMapIntensity:.8})]);
        deck.receiveShadow=true;scene.add(deck);blockers.push(deck);
        const xs=points.map(p=>p.x),zs=points.map(p=>p.y),x0=Math.min(...xs),z0=Math.min(...zs),w=Math.max(...xs)-x0,d=Math.max(...zs)-z0;
        const art=canvas(Math.round(clamp(w*.8,256,768)),Math.round(clamp(w*.8,256,768)*d/w),(c,cw,ch)=>{
            const k=cw/w,PX=p=>[(p.x-x0)*k,(p.y-z0)*k];
            c.fillStyle='#17131a';c.fillRect(0,0,cw,ch);
            for(let y=0;y<ch;y+=11*k){c.fillStyle='rgba(255,220,190,'+(.012+.02*((y*7)%3)/3)+')';c.fillRect(0,y,cw,10*k);}
            c.globalCompositeOperation='lighter';
            const back0=rotate(o,left+span/2,row),glow=(x,z,rx,rz,color)=>{c.save();c.translate((x-x0)*k,(z-z0)*k);c.scale(rx*k,rz*k);const g=c.createRadialGradient(0,0,0,0,0,1);g.addColorStop(0,color);g.addColorStop(1,'rgba(0,0,0,0)');c.fillStyle=g;c.fillRect(-1,-1,2,2);c.restore();};
            const f=new T.Vector2(-Math.sin(-angle)*-1,Math.cos(angle)),depth=Math.min(o.h,span*.34);
            glow(back0.x,back0.y,span*.46,depth*.75,'rgba(214,120,86,.62)');glow(back0.x,back0.y+depth*.2,span*.5,depth,'rgba(120,48,110,.42)');
            [[-.36,.55,'rgba(80,120,255,.60)'],[-.19,.62,'rgba(255,170,90,.60)'],[0,.55,'rgba(235,238,255,.62)'],[.19,.62,'rgba(255,170,90,.60)'],[.36,.55,'rgba(80,120,255,.60)']].forEach(([u,v,color])=>glow(back0.x+u*span*Math.cos(angle)+f.x*v*depth,back0.y-u*span*Math.sin(angle)+f.y*v*depth,span*.13,depth*.30,color));
            c.lineJoin='round';
            for(const [lw,color] of [[46,'rgba(120,140,220,.07)'],[18,'rgba(190,200,240,.10)'],[3.2,'rgba(255,240,218,.70)']]){c.strokeStyle=color;c.lineWidth=lw*k;c.beginPath();points.forEach((p,i)=>c[i?'lineTo':'moveTo'](...PX(p)));c.closePath();c.stroke();}
        });
        const top=keep(new T.ShapeGeometry(shape).rotateX(-half)),uv=top.attributes.uv,pos=top.attributes.position;
        for(let i=0;i<pos.count;i++)uv.setXY(i,(pos.getX(i)-x0)/w,1-(pos.getZ(i)-z0)/d);
        const surface=new T.Mesh(top,basic({map:art}));surface.position.y=DECK+.4;scene.add(surface);
        // backdrop with the stage name on its screen
        const bh=Math.min(span*6.7/13.46,HW-DECK-14),c=Math.cos(angle),s=Math.sin(angle),at=(u,v)=>{const p=rotate(o,left+span/2+u,row+v);return p;};
        const b=at(0,-6),screen=new T.Mesh(keep(new T.PlaneGeometry(span,bh)),basic({map:image('stage.webp'),side:T.DoubleSide}));
        screen.position.set(b.x,DECK+bh/2,b.y);screen.rotation.y=angle;scene.add(screen);blockers.push(screen);
        const title=canvas(768,240,(q0,cw,ch)=>{
            q0.textAlign='center';q0.textBaseline='middle';q0.font='600 142px Georgia, "Noto Naskh Arabic", serif';q0.fillStyle='#fff6e6';
            for(const [blur,color] of [[45,'#ff9ad0'],[20,'#ffd7a0'],[6,'#ffffff']]){q0.shadowColor=color;q0.shadowBlur=blur;q0.fillText(o.name,cw/2,ch/2,cw*.9);}
        });
        const tp=at(0,-3.5),text=new T.Mesh(keep(new T.PlaneGeometry(span*.36,span*.36*240/768)),basic({map:title,transparent:true,depthWrite:false}));
        text.position.set(tp.x,DECK+bh*.47,tp.y);text.rotation.y=angle;scene.add(text);
        aim=new T.Vector3(m0.x,DECK+bh*.36,m0.y);
        // box truss: front span, two returns and four legs
        const depth=Math.min(o.h*.9,span*.17),reach=Math.min(o.h*.95,span*.29),ty=DECK+bh*.90,V=(p,y)=>new T.Vector3(p.x,y,p.y),r=.9;
        function truss(a,b2,n){
            const dir=b2.clone().sub(a),len=dir.length();dir.normalize();const vertical=Math.abs(dir.y)>.9;
            const u=vertical?new T.Vector3(1,0,0):new T.Vector3().crossVectors(dir,Y).normalize(),v=new T.Vector3().crossVectors(dir,u).normalize(),g=8.5;
            const corner=(p,i)=>p.clone().addScaledVector(u,(i&1?1:-1)*g).addScaledVector(v,(i&2?1:-1)*g);
            for(let i=0;i<4;i++)rod(corner(a,i),corner(b2,i),r*1.25,steel);
            for(let i=0;i<n;i++){const p=a.clone().addScaledVector(dir,len*i/n),p2=a.clone().addScaledVector(dir,len*(i+1)/n);for(const [e,f0] of [[0,1],[2,3],[0,2]])rod(corner(i%2?p2:p,e),corner(i%2?p:p2,f0),r*.62,steel);}
        }
        const hw=span/2+6,FL=at(-hw,depth),FR=at(hw,depth),BL=at(-hw,2),BR=at(hw,2);
        truss(V(FL,ty),V(FR,ty),26);truss(V(FL,ty),V(BL,ty),7);truss(V(FR,ty),V(BR,ty),7);
        for(const p of [FL,FR,BL,BR])truss(V(p,0),V(p,ty+9),11);
        // moving heads and their beams
        const cool=[.56,.70,1],amber=[1,.70,.38],pink=[1,.50,.72],pale=[.92,.94,1],heads=9;
        const bodyGeo=geo('head','matte'),lensGeo=geo('head','glow');
        const turnTo=(from,to)=>new T.Matrix4().compose(from,new T.Quaternion().setFromUnitVectors(new T.Vector3(0,-1,0),to.clone().sub(from).normalize()),new T.Vector3(M,M,M));
        function fixture(from,to,color,r1,alpha,reach=1){
            const m=turnTo(from,to);push(bodyGeo,matte,m);push(lensGeo,lamp,m,new T.Color(...color));
            const dir=to.clone().sub(from),start=from.clone().addScaledVector(dir.clone().normalize(),M*.42);
            beams.push({from:start,to:from.clone().addScaledVector(dir,reach),r:r1,color,alpha});flares.push([start,color]);
        }
        const flares=[];
        for(let i=0;i<heads;i++){
            const u=(i/(heads-1)-.5)*span*.92,p=at(u,depth),t=at(u*.30+(i%2?-1:1)*span*.13,reach*(i%2?.9:.55));
            fixture(V(p,ty-8),V(t,DECK),[cool,amber,pale,cool,amber,cool,pale,amber,cool][i],span*.085,i%2?.17:.13);
        }
        for(const side of [-1,1])for(const [u,v,a] of [[.55,1.0,.22],[-.10,1.5,.17]])fixture(V(at(side*hw*.97,depth*(u>0?.95:.55)),ty-10),V(at(-side*span*.16*u,reach*v),DECK*.7),[.80,.88,1],span*.095,a);
        // runway lights shine out across the tables
        const run=runway(path,o,row,span);
        if(run)for(const side of [-1,1])for(let v=run.from+46;v<run.to-20;v+=132){
            const p=rotate(o,run.mid+side*(run.width/2+9),v),e=rotate(o,run.mid+side*(run.width/2+330),v+18);
            fixture(new T.Vector3(p.x,13,p.y),new T.Vector3(e.x,175,e.y),pale,78,.15,.95);
        }
        for(const [p,color] of flares){const f=new T.Sprite(bloom(new T.Color(...color),p.y<60?.42:.62));f.position.copy(p);f.scale.setScalar(p.y<60?64:58);scene.add(f);}
        for(const side of [-1,1]){const p=at(side*(hw+20),depth+4);place(geo('speaker','matte'),matte,p.x,ty-14,p.y,M*1.05,angle+Math.PI);}
        const kitAt=at(0,reach*.36);place(geo('band','matte'),matte,kitAt.x,DECK,kitAt.y,M*1.05,angle);place(geo('band','metal'),metal,kitAt.x,DECK,kitAt.y,M*1.05,angle);
        // flowers along the front lip
        for(let i=0;i<22;i++){const side=i%2?1:-1,u=side*(span*.5-14-(i>>1)*15),p=at(u,reach*.96);if(insideZone(path,{x:left+span/2+u,y:row+4}))place(bouquet,petals,p.x,DECK+6,p.y,11+3*Math.sin(i*2.3),i,white);}
        for(const [u,y,sx,sy,color,a] of [[0,.42,1.25,1.1,0xb06cff,.15],[-.3,.5,.8,.9,0x5f86ff,.17],[.3,.5,.8,.9,0x5f86ff,.17],[0,.12,1.45,.6,0xffa56a,.11]]){
            const p=at(u*span,depth*.55),f=new T.Sprite(bloom(color,a));f.position.set(p.x,DECK+bh*y,p.y);f.scale.set(span*sx,bh*sy*1.6,1);scene.add(f);
        }
        void c;void s;
    }
    if(beams.length){
        const cone=keep(new T.CylinderGeometry(.10,1,1,28,1,true).translate(0,-.5,0));
        const shaft=keep(new T.ShaderMaterial({transparent:true,depthWrite:false,blending:T.AdditiveBlending,side:T.DoubleSide,
            vertexShader:'attribute vec4 tone;varying vec3 vN;varying vec3 vV;varying float vT;varying vec4 vC;void main(){mat4 m=modelViewMatrix*instanceMatrix;vec4 p=m*vec4(position,1.);vN=normalize(mat3(m)*vec3(normal.x,0.,normal.z));vV=normalize(-p.xyz);vT=-position.y;vC=tone;gl_Position=projectionMatrix*p;}',
            fragmentShader:'varying vec3 vN;varying vec3 vV;varying float vT;varying vec4 vC;void main(){float e=pow(abs(dot(normalize(vN),normalize(vV))),2.4);float f=pow(1.-vT,1.35)*(1.+1.4*exp(-vT*10.));gl_FragColor=vec4(vC.rgb*vC.a*e*f,1.);}'}));
        const mesh=keep(new T.InstancedMesh(cone,shaft,beams.length)),tone=new Float32Array(beams.length*4);
        beams.forEach(({from,to,r,color,alpha},i)=>{
            const dir=to.clone().sub(from),len=dir.length();
            mesh.setMatrixAt(i,new T.Matrix4().compose(from,new T.Quaternion().setFromUnitVectors(new T.Vector3(0,-1,0),dir.divideScalar(len)),new T.Vector3(r,len,r)));
            tone.set([...color,alpha],i*4);
        });
        cone.setAttribute('tone',new T.InstancedBufferAttribute(tone,4));mesh.frustumCulled=false;mesh.renderOrder=6;scene.add(mesh);
    }

    // ---- warm sparks on candles and sconces, one draw call each
    for(const [list,s,color,o] of [[flames,17,0xffb765,.80],[lamps,HW*.42,0xffa75a,.34]]){
        const g=keep(new T.BufferGeometry());g.setAttribute('position',new T.Float32BufferAttribute(list,3));
        const points=new T.Points(g,keep(new T.PointsMaterial({map:dust,size:s*2,color,opacity:o,transparent:true,blending:T.AdditiveBlending,depthWrite:false,toneMapped:false})));
        points.renderOrder=4;scene.add(points);
    }
    // ---- turn the lists into instanced meshes
    const lod=[],compact=new Map();
    if(seats.length>200&&ctx.adaptiveDetail){
        compact.set(seatPad,keep(miniatureChair(false)));
        compact.set(seatFrame,keep(miniatureChair(true)));
        compact.set(glass,null);
        compact.set(cup,null);
    }
    // Keep nearby tables detailed without submitting every distant chair.
    function clusters(g,list){
        if(!compact.has(g))return [list];
        const cells=new Map(),span=Math.max(W,H)/4;
        for(const item of list){
            const e=item.matrix.elements,key=Math.floor(e[12]/span)+':'+Math.floor(e[14]/span);
            if(!cells.has(key))cells.set(key,[]);
            cells.get(key).push(item);
        }
        return cells.values();
    }
    for(const [m,by] of batches)for(const [g,list] of by)for(const items of clusters(g,list)){
        const mesh=keep(new T.InstancedMesh(g,m,items.length));
        items.forEach((it,i)=>mesh.setMatrixAt(i,it.matrix));
        if(items.some(it=>it.tint))items.forEach((it,i)=>mesh.setColorAt(i,it.tint??white));
        if(items[0].seatId!=null){mesh.userData.ids=items.map(it=>it.seatId);mesh.userData.frame=g===seatFrame;targets.push(mesh);}
        if(m===linen){
            blockers.push(mesh);
            tableSurfaces.push({mesh,ids:items.map(it=>it.tableId),tints:items.map(it=>it.tint)});
            for(const it of items)if(it.tableId!=null){const hit=new T.Mesh(g,m);hit.userData.tableId=it.tableId;hit.matrixAutoUpdate=false;hit.matrix.copy(it.matrix);hit.matrixWorld.copy(it.matrix);blockers.push(hit);}
        }
        mesh.castShadow=!noShadow.has(m);mesh.receiveShadow=!noShadow.has(m)||m===china||m===satin;
        if(compact.has(g)){
            mesh.computeBoundingSphere();
            const low=compact.get(g);
            // Use the detailed silhouette for taps even in the overview.
            if(low){
                const hit=mesh.raycast;
                mesh.raycast=function(ray,hits){
                    const visibleGeometry=this.geometry;
                    this.geometry=g;
                    try{hit.call(this,ray,hits);}finally{this.geometry=visibleGeometry;}
                };
            }
            lod.push({mesh,low,full:g,near:true});
        }
        if(m===china)mesh.renderOrder=1;if(m===stemware)mesh.renderOrder=3;
        scene.add(mesh);
    }
    for(const g of layoutGroups){
        if(g.o.kind!=='section')continue;
        const p=rotate(g.o,g.o.w/2,12);
        label(g.o.name,p.x,96,p.y,Math.min(g.o.w*.42,126)).userData.section=g;
    }
    void groups;void appearance;
    // Outline used to fit the overview; the lobby counts, the dark margin around it does not.
    const outline=[];
    for(const x of [0,W]){outline.push(new T.Vector3(x,HW,0),new T.Vector3(x,0,0),new T.Vector3(x,front?300:HW,front??D));if(front)outline.push(new T.Vector3(x,0,front+150));}
    const typicalWidth=seats.reduce((sum,s)=>sum+s.w,0)/Math.max(1,seats.length);
    function updateDetail(eye,pixel){
        for(const batch of lod){
            const {mesh,low,full}=batch;
            const distance=Math.max(1,mesh.boundingSphere.distanceToPoint(eye));
            const near=typicalWidth/(distance*pixel)>(batch.near?16:20);
            if(batch.near===near)continue;
            batch.near=near;
            if(low)mesh.geometry=near?full:low;
            else mesh.visible=near;
        }
    }
    return {aim,pendants,updateDetail,depth:D,frame:{center:new T.Vector3(W/2,9,D*.53),outline}};
}

// Widest straight run across the stage polygon: that is where the backdrop stands.
function stageSpan({o,path}){
    let span=0,left=0,row=0;
    for(let i=1;i<=18;i++){
        const y=i*o.h/20,xs=[];
        path.forEach((p,k)=>{const q=path[(k+1)%path.length];if((p.y>y)!==(q.y>y))xs.push(p.x+(q.x-p.x)*(y-p.y)/(q.y-p.y));});
        xs.sort((a,b)=>a-b);
        for(let k=1;k<xs.length;k+=2)if(xs[k]-xs[k-1]>span+.5){span=xs[k]-xs[k-1];left=xs[k-1];row=y;}
    }
    row=Math.min(row,o.h*.06);
    return {span,left,row,mid:rotate(o,left+span/2,row),angle:-o.angle*Math.PI/180};
}
// A narrow tongue in front of the main stage, if there is one.
function runway(path,o,row,span){
    const at=y=>{const xs=[];path.forEach((p,k)=>{const q=path[(k+1)%path.length];if((p.y>y)!==(q.y>y))xs.push(p.x+(q.x-p.x)*(y-p.y)/(q.y-p.y));});xs.sort((a,b)=>a-b);return xs.length===2?xs:null;};
    let from=null,to=null,edge=null;
    for(let i=1;i<60;i++){const y=o.h*i/60,xs=at(y);if(xs&&xs[1]-xs[0]<span*.4){from??=y;to=y;edge=xs;}}
    return edge&&to-from>60?{from,to,mid:(edge[0]+edge[1])/2,width:edge[1]-edge[0]}:null;
}
