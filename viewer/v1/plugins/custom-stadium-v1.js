import {stadiumScreen,seatClearance,mountStadiumControl} from './stadium-screen-v1.js';
// A stadium built from choices: its shape and, for each side, the blocks, tiers, rows, roof and what every block sells.
// The model is in metres from the centre spot: x along the pitch, z toward the opposite stand, y up.
// The same formulas place the numbered seats of the layout and draw the steps under them.
export const version=1;

const PI=Math.PI,half=PI/2;
export const SCALE=16;                              // layout units in a metre
export const PITCH=.5625,WIDE=.8125;                // spacing of the seats, and of the VIP places
const ROW=1,FRONT=1.3,AISLE=1.24,WALK=2.2,LIFT=2.9; // a row, the walk before the first one, stairs, the walk between tiers and the wall above it
const RIM=1.6,WALL=.35,BASE=1.6,RISES=[.42,.53,.62];// the walk behind the last row, its wall, height of the first row, steps of each tier
const SITS=.56,LEAST=5;                             // where a seat stands on its row; the narrowest block on average

export const SHAPES=['oval','round','four'],KINDS=['seats','vip','ga','none'];
export const SIDES=['n','e','s','w'],CORNERS=['ne','es','ws','nw'];
export const LIMITS={blocks:[1,14],tiers:[0,3],rows:[4,20]};
const WIDTHS={narrow:.6,wide:1.6};
export const CUTS=['up','down','half'];              // narrower at the top, narrower at the pitch, or its lower rows only
const TAPER=.22;                                    // what each side of a tapered block loses at its narrow end
const PLACE=/^(n|e|s|w|ne|es|ws|nw)-[0-2]-(\d|1[0-3])$/;

/** Every choice within its limits, whatever was saved. */
export function tidy(raw){
    const {shape,track,sides={},kinds={},blocks={},widths={},cuts={}}=raw??{};
    const whole=(v,[a,b],d)=>Number.isInteger(v)?Math.min(b,Math.max(a,v)):d;
    const only=(map,allowed)=>Object.fromEntries(Object.entries(map).filter(([k,v])=>PLACE.test(k)&&allowed.includes(v)));
    return {version:1,shape:SHAPES.includes(shape)?shape:'oval',track:track!==false,
        sides:Object.fromEntries(SIDES.map(k=>{
            const {blocks:b,tiers,rows,roof}=sides[k]??{};
            return [k,{blocks:whole(b,LIMITS.blocks,7),tiers:whole(tiers,LIMITS.tiers,1),rows:whole(rows,LIMITS.rows,10),roof:roof===true}];
        })),
        kinds:Object.fromEntries([...SIDES,...CORNERS].map(k=>[k,KINDS.includes(kinds[k])?kinds[k]:'seats'])),
        blocks:only(blocks,KINDS),widths:only(widths,Object.keys(WIDTHS)),cuts:only(cuts,CUTS)};
}

// A run is one side of the bowl: a straight or a bend. Its u goes from 0 to 1 clockwise, d outward from the pitch wall.
function straight(side,x0,z0,x1,z1){
    const length=Math.hypot(x1-x0,z1-z0),a=(x1-x0)/length,b=(z1-z0)/length;
    return {side,bend:0,len:()=>length,
        at:(u,d)=>[x0+a*length*u+b*d,z0+b*length*u-a*d,b,-a],
        find:(x,z)=>({u:((x-x0)*a+(z-z0)*b)/length,d:(x-x0)*b-(z-z0)*a})};
}
function curve(side,cx,cz,r,from){
    return (to=>({side,bend:to-from,len:d=>(r+d)*(to-from),
        at:(u,d)=>{const t=from+(to-from)*u,c=Math.cos(t),s=Math.sin(t);return [cx+(r+d)*c,cz+(r+d)*s,c,s];},
        find:(x,z)=>{
            let t=Math.atan2(z-cz,x-cx)-from-(to-from)/2;
            t-=2*PI*Math.round(t/(2*PI));
            return {u:.5+t/(to-from),d:Math.hypot(x-cx,z-cz)-r};
        }}));
}
function sidesOf({shape,track}){
    if(shape==='oval'){
        const a=track?42.2:28,r=track?54:47;
        return [straight('n',-a,-r,a,-r),curve('e',a,0,r,-half)(half),straight('s',a,r,-a,r),curve('w',-a,0,r,half)(3*half)];
    }
    const X=track?96:61,Z=track?54:42,c=shape==='four'?4:track?28:14,x=X-c,z=Z-c;
    const n=straight('n',-x,-Z,x,-Z),e=straight('e',X,-z,X,z),s=straight('s',x,Z,-x,Z),w=straight('w',-X,z,-X,-z);
    if(shape==='four')return [n,e,s,w];
    return [n,curve('ne',x,-z,c,-half)(0),e,curve('es',x,z,c,0)(half),s,curve('ws',-x,z,c,half)(PI),w,curve('nw',-x,-z,c,PI)(3*half)];
}

/** The whole stadium of a design: runs with their tiers, and every block with its place and number. */
export function plan(raw){
    const design=tidy(raw),{shape,track,sides}=design,runs=sidesOf(design),blocks=[];
    for(const run of runs){
        const [a,b]=sides[run.side]?[sides[run.side]]:[...run.side].map(k=>sides[k]),other=b??a;
        run.rows=Math.min(a.rows,other.rows);run.roof=a.roof&&other.roof;run.tiers=[];
        const count=Math.min(b?(track?3:2):a.blocks,Math.max(1,Math.floor(run.len(FRONT)/LEAST)));
        let d=FRONT,y=BASE;
        for(let t=0;t<Math.min(a.tiers,other.tiers);t++){
            const {rows}=run,rise=RISES[t],tier={run,t,rows,d,y,rise,back:d+rows*ROW,deck:y+rows*rise};
            const keys=Array.from({length:count},(_,k)=>[run.side,t,k].join('-'));
            const shares=keys.map(key=>WIDTHS[design.widths[key]]??1),total=shares.reduce((n,v)=>n+v,0);
            let u=0;
            tier.blocks=keys.map((key,k)=>{
                const from=u;
                u=k===count-1?1:u+shares[k]/total;
                return {key,k,run,tier,from,to:u,kind:design.blocks[key]??design.kinds[run.side],cut:design.cuts[key]};
            });
            run.tiers.push(tier);
            d=tier.back+WALK;y=tier.deck+LIFT;
        }
    }
    // Blocks are numbered clockwise from the left of the main stand: 101, 102 … and 201 … above them.
    for(let t=0;t<3;t++){
        let n=0;
        for(const run of runs)for(const block of run.tiers[t]?.blocks??[]){block.number=(t+1)*100+ ++n;blocks.push(block);}
    }
    const closed=shape!=='four';
    runs.forEach((run,i)=>{run.next=closed?runs[(i+1)%runs.length]:null;run.prev=closed?runs[(i+runs.length-1)%runs.length]:null;});
    return {design,runs,blocks,level:(x,z)=>level(runs,x,z)};
}
const built=block=>!!block&&block.kind!=='none';
const blockAt=(tier,u)=>tier?.blocks.find(b=>u<=b.to)??null;

/** Height of the floor under a point: a row, a walk between the tiers, or the ground. */
function level(runs,x,z){
    for(const {tiers,find} of runs){
        const {u,d}=find(x,z);
        if(u<0||u>1||d<0)continue;
        for(let t=tiers.length-1;t>=0;t--){
            const tier=tiers[t];
            if(d<tier.d-(t?0:FRONT)||!built(blockAt(tier,u)))continue;
            if(d<tier.back)return tier.y+Math.max(0,Math.floor((d-tier.d)/ROW))*tier.rise;
            if(d<tier.back+(built(blockAt(tiers[t+1],u))?WALK:RIM))return tier.deck;
        }
    }
    return 0;
}
/** The rows of a block that sell places. */
export const rowsOf=({tier,cut})=>cut==='half'?Math.ceil(tier.rows/2):tier.rows;
/** Metres a tapered block loses on each side at a place between its first row (0) and its last (1). */
const taper=({run,tier,from,to,cut},f)=>cut==='up'||cut==='down'?TAPER*run.len(tier.d)*(to-from)*(cut==='up'?f:1-f):0;
/** Where the places of a block start and end at a distance from the pitch, between its stairs. */
export function ends(block,d){
    const {run,tier,from,to}=block,m=(AISLE/2+taper(block,(d-tier.d)/(tier.rows*ROW)))/run.len(d);
    return [from+m,to-m];
}
/** The ground of a block between its stairs: the front edge, then the back edge reversed. */
export function outline(block){
    const {run,tier,from,to,cut}=block,n=run.bend?Math.ceil(run.bend*(to-from)/.05):1,rows=rowsOf(block);
    const edge=d=>{const [a,b]=ends(block,d);return Array.from({length:n+1},(_,i)=>run.at(a+(b-a)*i/n,d));};
    // On a bend the slanted sides follow the rows, so the seats at the ends stay inside.
    const slant=end=>run.bend&&(cut==='up'||cut==='down')?Array.from({length:rows-1},(_,i)=>{const d=tier.d+(i+1)*ROW;return run.at(ends(block,d)[end],d);}):[];
    return [...edge(tier.d),...slant(1),...edge(tier.d+rows*ROW).reverse(),...slant(0).reverse()].map(([x,z])=>({x,z}));
}
/** Every place of a block, row by row from the front and clockwise along it. */
export function places(block,gap=PITCH){
    const {run,tier,from,to,cut}=block,list=[];
    for(let row=0;row<rowsOf(block);row++){
        // a slanted side is measured at the corner of the seat that is nearest to it
        const lost=2*taper(block,Math.max(0,Math.min(1,(row+SITS+(cut==='up'?.27:-.27))/tier.rows)));
        const d=tier.d+(row+SITS)*ROW,length=run.len(d),n=Math.max(0,Math.floor((length*(to-from)-AISLE-.12-lost)/gap+1e-6));
        for(let k=0;k<n;k++){
            const u=(from+to)/2+(k-(n-1)/2)*gap/length,[x,z,nx,nz]=run.at(u,d);
            list.push({x,z,nx,nz,u,row,n:k+1,y:tier.y+row*tier.rise});
        }
    }
    return list;
}

// ---- colours shared with the Amman stadium
const paper=0xf0efeb,slab=0xebe7dd,concrete=0xd2cfc6,pale=0xe3e0d7,step=0xc4c2ba,cool=0xa3adb5,shade=0x8d8d88,dark=0x3a3b3d,night=0x2a2a29;
const roofing=0xf3f3ef,steel=0x9ca09f,frost=0xd3d3cf,yellow=0xdcc07a,glazing=0x5b6f7e;
const blue=0x5f8fc4,sky=0xa9bccb,white=0xf1f3f2;
const lawn=0x7c8c51,lawnDark=0x466327,lawnLight=0x658431,tartan=0xb06550,tartanDark=0xbb705d,sand=0xd8c5a2;

export function build({THREE:T,surfaces=[],scene,root,keep,width:W,height:H,stagePoints=[],renderer,request,label,sections=[],furniture=[],targets=[],blockers=[],chairs}){
    if(!label||!scene)throw Error('The stadium needs the whole-venue viewer');
    const note=key=>[...sections.map(g=>g.o),...surfaces].find(o=>o.source?.[key])?.source[key];
    const saved=note('stadiumDesign');
    if(!saved)return null;                          // a layout without its choices is drawn by the default room
    const {design,runs,blocks,level:floorAt}=plan(saved),{track}=design;
    const xs=stagePoints.map(p=>p.x),zs=stagePoints.map(p=>p.y),mid=v=>(Math.min(...v)+Math.max(...v))/2;
    const S=xs.length>2?(Math.max(...xs)-Math.min(...xs))/105:SCALE,X=xs.length>2?mid(xs):W/2,Z=xs.length>2?mid(zs):H/2;
    root.position.set(X,0,Z);root.scale.setScalar(S);
    let seed=20417;
    const rand=()=>((seed=seed*16807%2147483647)/2147483647);
    const v3=(x,y,z)=>new T.Vector3(x,y,z);

    // ---- what is built: unbroken stretches of every tier, closed by a wall where they end
    const mate=(tier,end)=>{
        const run=end?tier.run.next:tier.run.prev,other=run?.rows===tier.rows?run.tiers[tier.t]:null;
        return other?{tier:other,block:end?other.blocks[0]:other.blocks.at(-1)}:null;
    };
    const stretches=(tier,has)=>{
        const list=[];
        for(const block of tier.blocks)if(has(block)){
            const {from,to}=block,last=list.at(-1);
            if(last?.to===from)last.to=to;else list.push({from,to});
        }
        return list;
    };
    for(const run of runs){
        run.top=run.tiers.findLast(t=>t.blocks.some(built))??null;
        run.out=run.top?run.top.back+RIM+WALL:0;
        run.crest=run.top?run.top.deck+1.1:1.2;
        run.covered=run.roof&&!!run.top;
        // Under a roof an upper tier has no hole in it: what is left empty between two of its blocks is the press box.
        const roofed=run.covered&&run.top.t?run.top.blocks:[],first=roofed.findIndex(built),last=roofed.findLastIndex(built);
        const press=block=>block.k>first&&block.k<last&&roofed.includes(block)&&!built(block);
        run.press=run.top?stretches(run.top,press):[];
        for(const tier of run.tiers){
            tier.spans=stretches(tier,block=>built(block)||press(block));
            for(const s of tier.spans){s.first=s.from>0||!built(mate(tier,0)?.block);s.last=s.to<1||!built(mate(tier,1)?.block);}
        }
    }
    const byPlace=Object.fromEntries(runs.map(r=>[r.side,r])),crest=Math.max(...runs.map(r=>r.crest));
    const line=(d,n=24)=>runs.flatMap(run=>Array.from({length:n+1},(_,i)=>run.at(i/n,typeof d==='function'?d(run):d).slice(0,2)));
    const rim=line(r=>r.out),EX=Math.max(62,...rim.map(p=>Math.abs(p[0]))),EZ=Math.max(44,...rim.map(p=>Math.abs(p[1])));
    const PX=EX+15,PZ=EZ+15;                        // half of the raised plate under the building

    // ---- light: a high sun over the south-east corner
    scene.background=new T.Color(paper);
    const sunward=v3(.32,.78,-.64).normalize();
    scene.add(new T.HemisphereLight(0xfbfcff,0x6e6a62,1.68));
    const sun=keep(new T.DirectionalLight(0xfff6e6,1.95)),far=Math.max(150,Math.hypot(PX,PZ)*1.02);
    sun.target.position.set(X,0,Z);
    sun.position.copy(sun.target.position).addScaledVector(sunward,2*far*S);
    sun.castShadow=true;
    const pixels=Math.min(2048,renderer.capabilities.maxTextureSize);
    sun.shadow.mapSize.set(pixels,pixels);
    Object.assign(sun.shadow.camera,{left:-far*S,right:far*S,top:far*S,bottom:-far*S,near:.6*far*S,far:3.4*far*S});
    sun.shadow.camera.updateProjectionMatrix();
    sun.shadow.bias=-.0004;sun.shadow.normalBias=.12*S*far/160;sun.shadow.radius=2.4;
    const fill=new T.DirectionalLight(0xf3f6ff,.5);
    fill.position.set(.1,.3,1);
    scene.add(sun,sun.target,fill);

    // ---- one fine grain for concrete and grass
    function picture(w,h,paint,srgb=true){
        const c=document.createElement('canvas');c.width=w;c.height=h;paint(c.getContext('2d'),w,h);
        const map=keep(new T.CanvasTexture(c));
        if(srgb)map.colorSpace=T.SRGBColorSpace;
        map.anisotropy=Math.min(8,renderer.capabilities.getMaxAnisotropy());
        return map;
    }
    const grain=picture(256,256,(ctx,w,h)=>{
        const px=ctx.createImageData(w,h),soft=new Float32Array(w*h);
        for(const [cells,gain] of [[8,5],[21,5],[64,7]]){
            const g=Float32Array.from({length:cells*cells},()=>rand()-.5);
            for(let y=0;y<h;y++)for(let x=0;x<w;x++){
                const u=x*cells/w,v=y*cells/h,i=Math.floor(u),j=Math.floor(v),a=u-i,b=v-j,n=(i,j)=>g[(j%cells)*cells+i%cells];
                const fa=a*a*(3-2*a),fb=b*b*(3-2*b);
                soft[y*w+x]+=gain*((n(i,j)*(1-fa)+n(i+1,j)*fa)*(1-fb)+(n(i,j+1)*(1-fa)+n(i+1,j+1)*fa)*fb);
            }
        }
        for(let i=0;i<w*h;i++){const v=247+soft[i]*1.3+(rand()-.5)*12;px.data.set([v,v,v,255],i*4);}
        ctx.putImageData(px,0,0);
    });
    grain.wrapS=grain.wrapT=T.RepeatWrapping;

    // ---- flat faces collected into a few large meshes
    const tints=new Map(),linear=hex=>{if(!tints.has(hex)){const c=new T.Color(hex);tints.set(hex,[c.r,c.g,c.b]);}return tints.get(hex);};
    const facets=run=>run.bend?Math.round(run.bend*36/PI):1;
    /** A point of the flat faces of a run, which cut the corners of a bend. */
    function facet(run,u,d){
        const n=facets(run),from=Math.floor(u*n+1e-6),f=u*n-from;
        if(!run.bend||f<1e-5)return run.at(u,d);
        const [x,z]=run.at(from/n,d),[p,q]=run.at((from+1)/n,d);
        return [x+(p-x)*f,z+(q-z)*f];
    }
    function stops(run,a,b){
        const n=facets(run),list=[a];
        if(n>1)for(let i=Math.floor(a*n+1e-6)+1;i<b*n-1e-6;i++)list.push(i/n);
        list.push(b);
        return list;
    }
    /** A point beside a place of the run: o metres clockwise of it. */
    const at=(run,u,d,o,y)=>{const [x,z]=facet(run,u,d),[,,nx,nz]=run.at(u,d);return [x-nz*o,y,z+nx*o];};
    function mesher(scale=1/7){
        const pos=[],nor=[],col=[],uv=[],index=[];
        /** Three or four corners, counterclockwise seen from the front, each with its own shade. */
        function face(points,hex,shades,uvs){
            const [a,b,c,d]=points,n=pos.length/3,[p,q]=d?[d,b]:[c,b];
            const ux=d?c[0]-a[0]:b[0]-a[0],uy=d?c[1]-a[1]:b[1]-a[1],uz=d?c[2]-a[2]:b[2]-a[2];
            const vx=d?p[0]-q[0]:c[0]-a[0],vy=d?p[1]-q[1]:c[1]-a[1],vz=d?p[2]-q[2]:c[2]-a[2];
            let x=uy*vz-uz*vy,y=uz*vx-ux*vz,z=ux*vy-uy*vx;
            const l=Math.hypot(x,y,z)||1;x/=l;y/=l;z/=l;
            const [r,g,bl]=linear(hex),up=Math.abs(y)>.6,side=Math.abs(x)>Math.abs(z);
            points.forEach((p,i)=>{
                const s=shades?.[i]??1;
                pos.push(p[0],p[1],p[2]);nor.push(x,y,z);col.push(r*s,g*s,bl*s);
                if(uvs)uv.push(...uvs[i]);else uv.push((up||!side?p[0]:p[2])*scale,(up?p[2]:p[1])*scale);
            });
            index.push(n,n+1,n+2);
            if(d)index.push(n,n+2,n+3);
        }
        const quad=(a,b,c,d,hex,s0=1,s1=s0,s2=s1,s3=s0)=>face([a,b,c,d],hex,[s0,s1,s2,s3]);
        const twoSided=(points,hex,s=1,back=s)=>{face(points,hex,points.map(()=>s));face(points.slice().reverse(),hex,points.map(()=>back));};
        /** Sweep a profile of [distance, height] pairs along a run. Outward and upward faces look in and up. */
        function ring(run,a,b,profile,hex,shades=[]){
            if((b-a)*run.len(0)<1e-4)return;
            const list=stops(run,a,b);
            for(let j=1;j<profile.length;j++){
                const [p,h]=profile[j-1],[q,k]=profile[j],s=shades[j-1]??1,e=shades[j]??s;
                const near=list.map(u=>facet(run,u,p)),back=list.map(u=>facet(run,u,q));
                for(let i=1;i<list.length;i++){
                    const [x0,z0]=near[i-1],[x1,z1]=near[i],[x2,z2]=back[i],[x3,z3]=back[i-1];
                    quad([x0,h,z0],[x1,h,z1],[x2,k,z2],[x3,k,z3],hex,s,s,e,e);
                }
            }
        }
        /** Upright plate across a run. The polygon goes counterclockwise in (distance, height). */
        function plate(run,u,o,thick,poly,hex,s=1,foot=s){
            const lift=y=>y<1?foot:s,shape=poly.map(p=>new T.Vector2(p[0],p[1]));
            for(const [i,j,k] of T.ShapeUtils.triangulateShape(shape,[]))for(const [sgn,order] of [[1,[i,j,k]],[-1,[k,j,i]]])
                face(order.map(n=>at(run,u,poly[n][0],o+sgn*thick/2,poly[n][1])),hex,order.map(n=>lift(poly[n][1])));
            poly.forEach((p,i)=>{
                const q=poly[(i+1)%poly.length];
                quad(at(run,u,p[0],o-thick/2,p[1]),at(run,u,q[0],o-thick/2,q[1]),at(run,u,q[0],o+thick/2,q[1]),at(run,u,p[0],o+thick/2,p[1]),hex,s);
            });
        }
        /** A panel that looks at the pitch, or away from it. */
        function panel(run,u,d,o0,o1,y0,y1,hex,s0=1,s1=s0,out=false){
            const p=[at(run,u,d,o0,y0),at(run,u,d,o1,y0),at(run,u,d,o1,y1),at(run,u,d,o0,y1)];
            if(out)quad(p[1],p[0],p[3],p[2],hex,s0,s0,s1,s1);else quad(...p,hex,s0,s0,s1,s1);
        }
        const pad=(run,u,o0,o1,d0,d1,y0,y1,hex,s0=1,s1=s0)=>quad(at(run,u,d0,o0,y0),at(run,u,d0,o1,y0),at(run,u,d1,o1,y1),at(run,u,d1,o0,y1),hex,s0,s0,s1,s1);
        /** An upright post on a run, turned with it. */
        function post(run,u,d,o,y,w,h,depth,hex,s=1,foot=s,bottom=false){
            const [x,,z]=at(run,u,d,o,0),[,,nx,nz]=run.at(u,d);
            box(x,y,z,w,h,depth,Math.atan2(nx,nz),hex,s,foot,bottom);
        }
        function box(x,y,z,w,h,d,yaw,hex,s=1,foot=s,bottom=false){
            const c=Math.cos(yaw),n=Math.sin(yaw),p=(u,v,k)=>[x+u*w*c+k*d*n,y+v*h,z+k*d*c-u*w*n],e=.5;
            quad(p(-e,0,e),p(e,0,e),p(e,1,e),p(-e,1,e),hex,foot,foot,s,s);
            quad(p(e,0,-e),p(-e,0,-e),p(-e,1,-e),p(e,1,-e),hex,foot,foot,s,s);
            quad(p(e,0,e),p(e,0,-e),p(e,1,-e),p(e,1,e),hex,foot,foot,s,s);
            quad(p(-e,0,-e),p(-e,0,e),p(-e,1,e),p(-e,1,-e),hex,foot,foot,s,s);
            quad(p(-e,1,e),p(e,1,e),p(e,1,-e),p(-e,1,-e),hex,s);
            if(bottom)quad(p(-e,0,-e),p(e,0,-e),p(e,0,e),p(-e,0,e),hex,foot*.8);
        }
        /** A straight member between two points. */
        function beam(p,q,w,h,hex,s=1){
            const d=v3(q[0]-p[0],q[1]-p[1],q[2]-p[2]).normalize(),side=Math.abs(d.y)>.999?v3(1,0,0):v3(0,1,0).cross(d).normalize().negate();
            const up=v3().crossVectors(side,d).normalize();
            const c=(o,u,k)=>[o[0]+side.x*u*w/2+up.x*k*h/2,o[1]+side.y*u*w/2+up.y*k*h/2,o[2]+side.z*u*w/2+up.z*k*h/2];
            const ends=[[-1,-1],[1,-1],[1,1],[-1,1]];
            ends.forEach(([u,k],i)=>{const [v,m]=ends[(i+1)%4];quad(c(p,v,m),c(p,u,k),c(q,u,k),c(q,v,m),hex,i===0?s*.7:s);});
            quad(...ends.map(([u,k])=>c(q,u,k)),hex,s);quad(...ends.map(([u,k])=>c(p,u,k)).reverse(),hex,s);
        }
        /** A flat outline seen from above, given clockwise or not. */
        function sheet(points,y,hex,s=1){
            const shape=points.map(([x,z])=>new T.Vector2(x,-z));
            for(const ids of T.ShapeUtils.triangulateShape(shape,[])){
                const [a,b,c]=ids.map(i=>shape[i]),order=(b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x)>0?ids:ids.slice().reverse();
                face(order.map(i=>[points[i][0],y,points[i][1]]),hex,[s,s,s]);
            }
        }
        function make(material,{cast=true,receive=true}={}){
            const g=keep(new T.BufferGeometry());
            g.setAttribute('position',new T.Float32BufferAttribute(pos,3));
            g.setAttribute('normal',new T.Float32BufferAttribute(nor,3));
            g.setAttribute('color',new T.Float32BufferAttribute(col,3));
            g.setAttribute('uv',new T.Float32BufferAttribute(uv,2));
            g.setIndex(index);
            const mesh=new T.Mesh(g,material);
            mesh.castShadow=cast;mesh.receiveShadow=receive;
            root.add(mesh);
            return mesh;
        }
        return {face,quad,twoSided,ring,plate,panel,pad,post,box,beam,sheet,make,size:()=>pos.length/3};
    }
    const matte=(options={})=>keep(new T.MeshLambertMaterial({map:grain,vertexColors:true,...options}));
    const over=n=>({polygonOffset:true,polygonOffsetFactor:-n,polygonOffsetUnits:-4*n});

    // ---- the field, in layers that never fight for depth
    const turf=mesher(1/5),red=mesher(1/5),paint=mesher(1/5),lines=mesher();
    const flat=(m,x0,x1,z0,z1,y,hex,s=1)=>m.quad([x0,y,z1],[x1,y,z1],[x1,y,z0],[x0,y,z0],hex,s);
    turf.sheet(line(-.1,36),.02,lawn);
    const lap=sidesOf({shape:'oval',track:true}),lane=r=>r-54;             // the four parts of the running track
    if(track)for(const part of lap)red.ring(part,0,1,[[lane(0),.03],[lane(36.6),.03]],tartanDark);
    for(let i=0;i<18;i++)for(let j=0;j<12;j++){
        const dz=72.8/12;
        flat(paint,-54+i*6,-48+i*6,-36.4+j*dz,-36.4+(j+1)*dz,.05,i%2?lawnLight:lawnDark,j%2?.9:1.06);
    }
    const mark=(x0,x1,z0,z1,y=.07)=>flat(lines,x0,x1,z0,z1,y,0xf0f2e6),L=.1;
    const circle=(x,z,r,a,b,w=L,hex=0xf0f2e6)=>{for(let i=0,n=Math.ceil((b-a)/(PI/30));i<n;i++){
        const u=a+(b-a)*i/n,v=a+(b-a)*(i+1)/n,p=(k,q)=>[x+q*Math.cos(k),.07,z+q*Math.sin(k)];lines.quad(p(u,r+w),p(u,Math.max(0,r-w)),p(v,Math.max(0,r-w)),p(v,r+w),hex);}};
    for(const z of [-34,34])mark(-52.5-L,52.5+L,z-L,z+L);
    for(const x of [-52.5,0,52.5])mark(x-L,x+L,-34,34);
    circle(0,0,9.15,0,2*PI);circle(0,0,.2,0,2*PI,.2);
    for(const s of [-1,1]){
        for(const [d,w] of [[16.5,20.16],[5.5,9.16]]){
            const x=s*(52.5-d);
            mark(x-L,x+L,-w,w);
            for(const z of [-w,w])mark(Math.min(x,s*52.5),Math.max(x,s*52.5),z-L,z+L);
        }
        const a=Math.acos(5.5/9.15);
        circle(s*41.5,0,9.15,s<0?-a:PI-a,s<0?a:PI+a);circle(s*41.5,0,.2,0,2*PI,.2);
        for(const z of [-34,34])circle(s*52.5,z,1,s<0?(z<0?0:-half):(z<0?half:PI),s<0?(z<0?half:0):(z<0?PI:3*half),L);
        if(!track)continue;
        // run-ups, pads and arcs of the field events on the red ends
        const b=(x0,x1,z0,z1,y,hex,m=paint)=>flat(m,Math.min(s*x0,s*x1),Math.max(s*x0,s*x1),z0,z1,y,hex);
        for(const z of [-15,15]){for(const e of [-.65,.65])b(56,72,z+e-.06,z+e+.06,.06,0xe0c8bc,lines);b(71.5,74.5,z-1.4,z+1.4,.06,0xd9ccbc);}
        circle(s*55,0,15,s<0?PI-.9:-.9,s<0?PI+.9:.9,.07,0xe0c8bc);
        flat(paint,s*31.5-4.5,s*31.5+4.5,48.6,52.4,.06,sand);
    }
    turf.make(matte(),{cast:false});if(track)red.make(matte(over(1)),{cast:false});
    paint.make(matte(over(2)),{cast:false});lines.make(matte({...over(4),map:null}),{cast:false});
    if(track){                                      // the eight lanes, drawn on a strip that repeats along the track
    const lanes=picture(256,256,(ctx,w,h)=>{
        ctx.fillStyle='#bb6d58';ctx.fillRect(0,0,w,h);
        const px=ctx.getImageData(0,0,w,h);
        for(let i=0;i<w*h;i++){const n=(rand()-.5)*15;for(let k=0;k<3;k++)px.data[i*4+k]+=n;}
        ctx.putImageData(px,0,0);
        ctx.fillStyle='rgba(240,224,212,.66)';
        for(let i=0;i<=8;i++)ctx.fillRect(3+i*(w-6)/8-(i%8?1.6:2.6),0,i%8?3.2:5.2,h);
    });
    lanes.wrapT=T.RepeatWrapping;
        const oval=mesher();
        let s=0;
        for(const part of lap){
            const list=part.bend?Array.from({length:49},(_,i)=>i/48):[0,1];
            for(let i=1;i<list.length;i++){
                const [a,b]=[list[i-1],list[i]],e=s+part.len(lane(41.2))*(b-a)/9.8,p=(u,r)=>{const [x,z]=part.at(u,lane(r));return [x,.04,z];};
                oval.face([p(a,36.5),p(b,36.5),p(b,46.3),p(a,46.3)],0xffffff,null,[[0,s],[0,e],[1,e],[1,s]]);
                s=e;
            }
        }
        oval.make(matte({...over(3),map:lanes}),{cast:false});
    }

    // ---- the bowl
    const bowl=mesher();
    /** The parts of a stretch that have, or lack, another tier above or below them. */
    function split({from,to},others=[]){
        const marks=[from,...others.flatMap(o=>[o.from,o.to]).filter(u=>u>from&&u<to),to].sort((a,b)=>a-b);
        return marks.slice(1).map((b,i)=>({from:marks[i],to:b,on:others.some(o=>o.from<(marks[i]+b)/2&&(marks[i]+b)/2<o.to)})).filter(p=>p.to-p.from>1e-9);
    }
    /** Where the pillars of a run stand: the wall and the roof use the same places. */
    const bays=(run,d)=>{const n=Math.max(2,Math.round(run.len(d)/7.6));return Array.from({length:n+1},(_,i)=>i/n);};
    /** Outer wall of a stretch: a parapet, then storeys of glass between the edges of their slabs, down to the ground. */
    function facade(run,{from,to},tier,opens,goesOn){
        const {back,deck}=tier,out=back+RIM+WALL,floors=Math.max(1,Math.round(deck/4.3)),h=deck/floors,deep=1.5,edge=.85;
        let high=deck-edge;
        bowl.ring(run,from,to,[[back+RIM,deck],[back+RIM,deck+1.1],[out,deck+1.1],[out,high]],pale,[.62,.8,.98,.95]);
        for(let i=floors-1;i>=0;i--){
            const low=i*h;
            bowl.ring(run,from,to,[[out,high],[out-deep,high]],concrete,[.5,.16]);
            bowl.ring(run,from,to,[[out-deep,high],[out-deep,low]],i?glazing:shade,[.42,i?.9:.72]);
            bowl.ring(run,from,to,[[out-deep,low],[out,low]],concrete,[.3,.75]);
            if(!i)break;
            high=low-edge;
            bowl.ring(run,from,to,[[out,low],[out,high]],pale,[1,.93]);
        }
        const width=run.len(out),grid=[from,...bays(run,out).filter(u=>(u-from)*width>3.4&&(to-u)*width>3.4),to];
        grid.forEach((u,i)=>{
            const last=i===grid.length-1;
            if(!last||!goesOn)bowl.post(run,u,out-.5,i?last?-.42:0:opens?0:.42,0,.82,deck+.5,1.42,pale,.97,.84);
            if(!last&&i%3===1&&(grid[i+1]-u)*width>5)bowl.panel(run,(u+grid[i+1])/2,out-deep+.04,-1.9,1.9,0,Math.min(3.1,h-1.1),night,1,.6,true);
        });
    }
    const WIDTH=AISLE-.08;                          // of a flight of steps
    /** Half a flight beside a place of a tier, clockwise of it or before it. */
    function steps(tier,u,side){
        const {run,d,y,rise,rows,t}=tier,hex=t?yellow:frost;
        for(let i=0;i<rows;i++){
            const e=d+i*ROW,h=y+i*rise,w=side*WIDTH/2/run.len(e),[a,b]=side>0?[u,u+w]:[u+w,u];
            bowl.ring(run,a,b,[[t&&!i?e+.26:e,h+.02],[e+ROW-(i+1<rows?.42:0),h+.02]],hex,[1,.94]);
            if(!i)continue;
            bowl.ring(run,a,b,[[e-.42,h-rise],[e-.42,h-rise/2]],hex,[.62,.78]);
            bowl.ring(run,a,b,[[e-.42,h-rise/2],[e,h-rise/2]],hex,[1.03,.96]);
            bowl.ring(run,a,b,[[e-.006,h-rise/2],[e-.006,h+.02]],hex,[.64,.8]);
        }
    }
    for(const run of runs)for(const tier of run.tiers){
        const {t,d,y,rise,rows,back,deck,spans}=tier,below=run.tiers[t-1],above=run.tiers[t+1],last=y+(rows-1)*rise,out=back+RIM+WALL;
        for(const s of spans){
            const [from,to]=[s.from,s.to];
            if(!t)bowl.ring(run,from,to,[[-.4,0],[-.4,2],[0,2],[0,y],[d,y]],concrete,[.62,.9,1.04,.86,.95]);
            else for(const p of split(s,below.spans))
                bowl.ring(run,p.from,p.to,[[d,p.on?below.deck:0],[d,y+.85],[d+.25,y+.85],[d+.25,y]],concrete,[p.on?.52:.4,.9,1.04,.7]);
            for(let i=0;i<rows;i++){
                const e=d+i*ROW,h=y+i*rise;
                bowl.ring(run,from,to,[[e,i?h-rise:h-.01],[e,h],[e+.35,h],[e+ROW,h]],t?step:cool,t?[.6,1,.94,.5]:[.5,.94,.86,.42]);
            }
            for(const p of split(s,above?.spans)){
                bowl.ring(run,p.from,p.to,[[back,last],[back,deck],[back+(p.on?WALK:RIM),deck]],concrete,[.55,.96,.72]);
                if(!p.on)facade(run,p,tier,p.from===0&&!s.first,p.to===1&&!s.last);
            }
            // walls that close the stretch, with the slope of the rows
            const poly=t?[[d,0],[out,0],[out,deck+1.1],[back+RIM-.3,deck+1.1],[d+.5,y+1.05],[d,y+1.05]]
                :[[-.4,0],[out,0],[out,deck+1.1],[back+RIM-.3,deck+1.1],[d+.2,y+1],[-.4,2.1]];
            if(s.first)bowl.plate(run,from,.21-.02*t,.42,poly,pale,.96,.82);
            if(s.last)bowl.plate(run,to,-.21+.02*t,.42,poly,pale,.96,.82);
        }
        tier.blocks.forEach((block,k)=>{
            const other=k?{tier,block:tier.blocks[k-1]}:mate(tier,0);
            if(!built(block)||!built(other?.block))return;
            steps(tier,block.from,1);steps(other.tier,k?block.from:1,-1);
        });
        // doors from the building to the walk under the next tier, at its stairs and under the middle of its blocks
        if(t)for(const [k,block] of tier.blocks.entries()){
            if(!built(block))continue;
            for(const u of [...(built(tier.blocks[k-1])?[block.from]:[]),(block.from+block.to)/2]){
                if(!built(blockAt(below,u-.003))||!built(blockAt(below,u+.003)))continue;
                const w=.95,h=2.15,foot=below.deck;
                bowl.panel(run,u,d-.03,-w,w,foot,foot+h,night,.95,.4);
                for(const s of [-1,1])bowl.post(run,u,d-.07,s*(w+.09),foot,.18,h,.16,pale,1,.8);
                bowl.post(run,u,d-.12,0,foot+h,2*w+.36,.2,.28,pale,1.03,.9,true);
            }
        }
    }
    // Where the lowest tier leaves a gap, a way leads from the pitch: through a gate under the upper tier, or straight out.
    for(const run of runs){
        const [low,high]=run.tiers;
        if(!low)continue;
        for(const block of low.blocks){
            if(built(block))continue;
            const u=(block.from+block.to)/2,covered=built(blockAt(high,u)),deep=covered?high.d:run.out+4;
            bowl.ring(run,block.from,block.to,[[-.5,.04],[deep,.04]],frost,[1,covered?.7:1]);
            if(!covered)continue;
            const w=Math.min(3.4,run.len(high.d)*(block.to-block.from)/2-1),h=Math.min(4.8,high.y-1.2);
            bowl.panel(run,u,high.d-.03,-w,w,.04,h,night,1,.45);
            for(const s of [-1,1])bowl.post(run,u,high.d-.2,s*(w+.25),0,.5,h,.4,pale,1,.8);
            bowl.post(run,u,high.d-.25,0,h,2*w+1,.6,.5,pale,1.03,.9,true);
        }
    }
    // A side without a stand is closed by a low wall.
    for(const run of runs)if(!run.top)bowl.ring(run,0,1,[[-.3,0],[-.3,1.1],[0,1.1],[0,0]],pale,[.7,.95,1.04,.7]);
    if(design.shape==='four')runs.forEach((run,i)=>{                        // and so is every open corner
        const next=runs[(i+1)%runs.length],a=run.at(1,-.15),b=next.at(0,-.15);
        bowl.beam([a[0],.55,a[1]],[b[0],.55,b[1]],.3,1.1,pale,.95);
    });
    // The press box: desks on the lower rows, then a room with a glass front that reaches up to the roof.
    for(const run of runs)for(const {from,to} of run.press){
        const {d,y,rise,rows,deck}=run.top,k=Math.ceil(rows/2),e=d+k*ROW,floor=y+k*rise,ceiling=deck+4.55,out=run.out-WALL,gap=AISLE/2;
        const u0=from+gap/run.len(e),u1=to-gap/run.len(e),width=run.len(e)*(u1-u0);
        for(let i=0;i<k;i++){
            const f=d+i*ROW+.12,h=y+i*rise;
            bowl.ring(run,from+gap/run.len(f),to-gap/run.len(f),[[f,h],[f,h+.74],[f+.42,h+.74],[f+.42,h]],frost,[.8,1,1.04,.7]);
        }
        bowl.ring(run,u0,u1,[[e,floor-rise],[e,floor+.5]],pale,[.86,.98]);
        const glass=[floor+.5,ceiling-.45],bar=glass[0]+.34*(glass[1]-glass[0]);
        bowl.ring(run,u0,u1,[[e+.12,glass[0]],[e+.12,glass[1]]],glazing,[.62,.3]);
        bowl.ring(run,u0,u1,[[e-.02,bar-.09],[e-.02,bar+.09]],dark,[1.25]);
        bowl.ring(run,u0,u1,[[e-.18,ceiling-.45],[e-.18,ceiling],[out,ceiling]],pale,[.92,1,1]);
        bowl.ring(run,u0,u1,[[e+.12,ceiling-.45],[e-.18,ceiling-.45]],pale,[.4,.55]);
        const panes=Math.max(2,Math.round(width/1.9));
        for(let i=0;i<=panes;i++)bowl.post(run,u0+(u1-u0)*i/panes,e+.06,i?i===panes?-.07:0:.07,glass[0],.14,glass[1]-glass[0],.16,dark,1.1,.95);
        const wall=[[e,floor-rise],[out,floor-rise],[out,ceiling],[e,ceiling]];
        bowl.plate(run,u0,-.11,.22,wall,pale,.94);bowl.plate(run,u1,.11,.22,wall,pale,.94);
    }
    const bowlMesh=bowl.make(matte());

    // ---- roofs: a thin canopy on ribs, held by masts behind the last row
    const roof=mesher(1/12);
    const cover=run=>{
        const deep=run.out+1,reach=Math.max(9,Math.min(38,deep*.7)),high=run.top.deck+5.6;
        return {front:Math.max(1.5,deep-reach),deep,high,lip:high+1.9+.035*reach};
    };
    const alike=(run,other)=>other?.rows===run.rows&&other.top?.t===run.top.t;
    const canopies=[];
    for(const run of runs){
        if(!run.covered)continue;
        canopies.push({run,from:0,to:1});
        // A top tier that ends a few blocks round the bend keeps the roof up to there.
        for(const other of [run.next,run.prev]){
            if(!alike(run,other)||other.covered)continue;
            const span=other===run.next?other.top.spans.find(s=>s.from===0&&s.to<1):other.top.spans.find(s=>s.to===1&&s.from>0);
            if(span)canopies.push({run:other,from:span.from,to:span.to});
        }
    }
    for(const {run,from,to} of canopies){
        const meet=end=>{                                                      // does the roof go on without a step
            const other=end?run.next:run.prev;
            return (end?to===1:from===0)&&alike(run,other)&&canopies.some(c=>c.run===other&&(end?c.from===0:c.to===1));
        };
        const {front,deep,high,lip}=cover(run),y=f=>lip+(high-lip)*f,d=f=>front+(deep-front)*f,out=run.out;
        roof.ring(run,from,to,[[front,lip-.5],[front,lip]],roofing,[.86,.95]);
        for(let k=0;k<3;k++)roof.ring(run,from,to,[[d(k/3),y(k/3)],[d((k+1)/3),y((k+1)/3)]],roofing);
        roof.ring(run,from,to,[[deep,high],[deep,high-.9],[front,lip-.5]],concrete,[.8,.3,.52]);
        for(const [u,o,end] of [[from,.16,0],[to,-.16,1]])if(!meet(end))roof.plate(run,u,o,.34,[[front,lip-.52],[deep,high-.92],[deep,high+.03],[front,lip+.03]],roofing,.92);
        // glass between the last row and the roof
        const foot=run.crest;
        roof.ring(run,from,to,[[out-.24,foot],[out-.24,high-.6]],glazing,[.9,.5]);
        roof.ring(run,from,to,[[out-.06,high-.6],[out-.06,foot]],glazing,[.7,1]);
        const ribs=bays(run,out).filter(u=>to-from===1||(u-from)*run.len(out)>3.4&&(to-u)*run.len(out)>3.4);
        if(to-from<1){ribs.unshift(from);ribs.push(to);}
        const n=ribs.length-1;
        for(const [i,u] of ribs.entries()){
            const o=i?i===n?meet(1)?0:-.7:0:meet(0)?0:.7,p=(f,dy)=>at(run,u,d(f),o,y(f)+dy);
            if(i===n&&meet(1))break;                                           // the next side draws the shared rib
            roof.post(run,u,deep-.35,o,0,.8,high-.4,1.1,concrete,.95,.85);
            roof.beam(p(.96,-1),p(.05,-.72),.34,.78,concrete,.5);
            roof.post(run,u,d(.82),o,y(.82)-.2,.62,5.4,.8,pale,1.02,.92);
            const top=at(run,u,d(.82),o,y(.82)+4.9);
            roof.beam(top,p(.3,.05),.18,.18,steel,.62);
            roof.beam(top,at(run,u,deep+.2,o,high-1.4),.18,.18,steel,.62);
        }
        const mullions=Math.max(2,Math.round(run.len(out)*(to-from)/2.9));
        for(let i=1;i<mullions;i++)roof.post(run,from+(to-from)*i/mullions,out-.15,0,foot,.1,high-.6-foot,.26,dark,.9);
    }
    const covered=roof.size()>0,roofMesh=covered?roof.make(matte()):null;

    // ---- the raised plate the stadium stands on
    const around=mesher(1/11),cutX=PX-26,cutZ=PZ-26;
    const outline=[[-cutX,-PZ],[cutX,-PZ],[PX,-cutZ],[PX,cutZ],[cutX,PZ],[-cutX,PZ],[-PX,cutZ],[-PX,-cutZ]];
    around.sheet(outline,-.02,slab);
    outline.forEach(([x,z],i)=>{
        const [u,v]=outline[(i+1)%outline.length];
        around.quad([u,-4,v],[x,-4,z],[x,-.02,z],[u,-.02,v],slab,.93,.93,.98,.98);
    });
    // goals, benches, chairs beside the pitch
    const wall=-byPlace.n.at(.5,0)[1];
    // The team benches stand where they hide the least of the block numbers, as seen from the pitch.
    const plaques=blocks.filter(b=>b.run===byPlace.n&&!b.tier.t&&built(b)).map(b=>Math.abs(b.run.at((b.from+b.to)/2,0)[0]));
    const hides=x=>plaques.reduce((n,v)=>n+Math.min(1.1,Math.max(0,6.85-Math.abs(v-1.06*x))),0);
    let bench=13.3;
    for(let k=1;k<=24;k++)for(const x of [13.3-k*.5,13.3+k*.5])if(x>7&&x<26&&hides(x)<hides(bench)-.01)bench=x;
    for(const s of [-1,1]){
        const x=s*52.5,g=3.8,f=0xffffff;
        for(const z of [-g,g]){around.box(x,0,z,.17,2.6,.17,0,f);around.beam([x,2.55,z],[x+s*1.1,2.5,z],.1,.1,f);around.beam([x+s*1.1,2.5,z],[x+s*2.3,0,z],.1,.1,f);}
        around.beam([x,2.55,-g],[x,2.55,g],.17,.17,f);around.beam([x+s*1.1,2.5,-g],[x+s*1.1,2.5,g],.1,.1,f);around.beam([x+s*2.3,.06,-g],[x+s*2.3,.06,g],.1,.1,f);
        for(const z of [-34,34])around.box(x,0,z,.07,1.5,.07,0,0xf4f1c8);
        const bx=s*bench,bz=2.9-wall;
        around.box(bx,0,bz-.75,11,2,.1,0,frost,1,.8);
        around.twoSided([[bx-5.5,2.05,bz-.05],[bx+5.5,2.05,bz-.05],[bx+5.5,2.2,bz-.8],[bx-5.5,2.2,bz-.8]],frost,1,.6);
        for(const u of [-5.5,-1.8,1.8,5.5])around.box(bx+u,0,bz-.2,.09,2,1.1,0,frost,.95);
        for(let k=0;k<14;k++){const x=bx-5+k*.77;around.box(x,.1,bz+.35,.6,.5,.62,0,k%4===3?sky:blue,1,.7);around.box(x,.5,bz-.02,.6,.62,.14,0,k%4===3?sky:blue,.94,.8);}
    }

    // ---- score boards at both ends, behind the outer wall on legs of their own
    const boards=['e','w'].map(side=>{
        const run=byPlace[side],s=side==='e'?1:-1,top=run.covered?run.top:run.tiers.findLast(t=>built(blockAt(t,.5)));       // what stands at its own place
        const d=top?top.back+RIM+WALL+1.5+(run.covered?2:0):7,x=s*seatClearance(furniture,X,Z,S,s,Math.abs(run.at(.5,d)[0])+4),z=0;
        const base=top?(run.covered?cover(run).high+4:top.deck+1.1)+2.1:3.4,foot=Math.abs(x)>PX-1?-4.1:-.03;
        for(const u of [-5.2,5.2]){
            around.box(x,foot,z+u,1.3,base+.1-foot,1.5,0,concrete,1.02,.86);
            around.box(x,foot,z+u,2.3,.8,2.7,0,pale,1,.86);
        }
        if(base>9){
            for(const y of [base*.42,base-1.6])around.box(x,y,z,.8,.9,9,0,concrete,1,.9,true);
            for(const u of [-1,1])around.beam([x,base*.42+.8,z-u*4.5],[x,base-1.5,z+u*4.5],.34,.34,steel,.95);
        }
        around.box(x,base,z,1.3,10.3,18.6,0,frost,1.04,1,true);
        // the back, which the opening view shows: a grey panel under a steel frame
        around.box(x+s*.68,base+.5,z,.1,9.3,17.6,0,shade,.86,.72);
        for(const u of [-7.6,-3.8,0,3.8,7.6])around.box(x+s*.84,base+.3,z+u,.3,9.7,.32,0,steel,1.12,.95,true);
        for(const y of [1.8,5,8.2])around.box(x+s*1.02,base+y,z,.14,.28,17.4,0,steel,1.16,1,true);
        return {x:x-s*.68,y:base+5.15,z,yaw:-s*half,top:base+10.3,back:x};
    });
    const arabic=document.documentElement.lang==='ar';
    const screen=picture(1024,560,(ctx,w,h)=>{
        const g=ctx.createLinearGradient(0,0,w,h);g.addColorStop(0,'#2c2f31');g.addColorStop(.5,'#1f2223');g.addColorStop(1,'#25292a');
        ctx.fillStyle=g;ctx.fillRect(0,0,w,h);
        ctx.strokeStyle='#8d9698';ctx.lineWidth=6;
        ctx.strokeRect(312,96,400,220);ctx.beginPath();ctx.moveTo(512,96);ctx.lineTo(512,316);ctx.stroke();ctx.beginPath();ctx.arc(512,206,46,0,2*PI);ctx.stroke();
        for(const x of [312,650])ctx.strokeRect(x,146,62,120);
        ctx.textAlign='center';ctx.fillStyle='#b9c0c1';ctx.font='600 58px "Segoe UI",sans-serif';ctx.fillText('أهلاً وسهلاً',512,412);
        ctx.fillStyle='#858d8f';ctx.font='500 40px "Segoe UI",sans-serif';ctx.fillText('WELCOME',512,476);
    });
    const board=keep(new T.MeshBasicMaterial({map:screen})),boardShape=keep(new T.PlaneGeometry(17.7,9.5));
    const media=note('stadiumMedia');
    const screens=boards.map(b=>{
        const mesh=new T.Mesh(boardShape,board);
        mesh.position.set(b.x,b.y,b.z);mesh.rotation.y=b.yaw;root.add(mesh);
        return mesh;
    });
    screens.forEach(s=>s.userData.poster=s.material);
    // Use the same texture for the scoreboard and the repeated pitch-side panels.
    const panelShape=keep(new T.PlaneGeometry(4.3,1.97));
    const panelPose=new T.Object3D();
    const adverts=(media?.images??[]).slice(0,4);
    adverts.forEach((encoded,index)=>{
        if(typeof encoded!=='string'||encoded.length>85000)return;
        const img=new Image();
        keep({dispose:()=>{img.onload=null;}});
        img.onload=()=>{
            const map=keep(new T.Texture(img));
            map.colorSpace=T.SRGBColorSpace;map.needsUpdate=true;
            const material=keep(new T.MeshBasicMaterial({map}));
            screens.forEach((mesh,i)=>{if(i%adverts.length===index){if(mesh.material===mesh.userData.poster)mesh.material=material;mesh.userData.poster=material;}});
            const slots=[];
            for(const side of [-1,1]){
                for(let i=0;i<22;i++)if(i%adverts.length===index)
                    slots.push([(i-10.5)*4.4,1.01,side*37.2,side>0?PI:0]);
                for(let i=0;i<14;i++)if(i%adverts.length===index&&i!==6&&i!==7)
                    slots.push([side*56,1.01,(i-6.5)*4.4,-side*half]);
            }
            // A second face for the stands behind each panel, so the advert is never read in reverse.
            slots.push(...slots.map(([x,y,z,yaw])=>[x,y,z,yaw+PI]));
            const panels=keep(new T.InstancedMesh(panelShape,material,slots.length));
            slots.forEach(([x,y,z,yaw],i)=>{
                panelPose.position.set(x,y,z);panelPose.rotation.y=yaw;
                panelPose.updateMatrix();panels.setMatrixAt(i,panelPose.matrix);
            });
            root.add(panels);request();
        };
        img.src='data:image/jpeg;base64,'+encoded;
    });

    // ---- floodlight masts, all but the one the opening view would look through
    const lamps=[],masts=[],TALL=Math.max(30,crest+27);
    const beyond=(...sides)=>Math.max(...sides.map(k=>byPlace[k]?.out??0))+8;
    for(const [sx,sz,sides,run,u] of [[-1,-1,['n','w'],byPlace.nw??byPlace.w,byPlace.nw?.5:.75],[1,-1,['n','e'],byPlace.ne??byPlace.e,byPlace.ne?.5:.25],[1,1,['s','e'],byPlace.es??byPlace.e,byPlace.es?.5:.75]]){
        const [x,z]=design.shape==='four'?[sx*(track?104:69),sz*(track?62:50)]:run.at(u,beyond(...sides,run.side));
        masts.push([x,z]);
        const yaw=Math.atan2(-x,-z),c=Math.cos(yaw),s=Math.sin(yaw),tip=.21,H0=TALL;
        for(let k=0;k<9;k++){const w=1.72-.1*k,e=H0/9+.3;around.box(x,k*(H0+1)/9,z,w,e,w,yaw+PI/4,0xaeb2b0,1,1);around.box(x,k*(H0+1)/9,z,w,e,w,yaw,0xaeb2b0,.96,.96);}
        around.box(x,0,z,4,.7,4,yaw,concrete,1,.9);
        around.beam([x-s*1.4,1,z-c*1.4],[x-s*1,H0,z-c*1],.42,.12,steel,.95);             // the ladder
        const p=(u,v,w)=>{const y=v*Math.cos(tip)-w*Math.sin(tip),d=w*Math.cos(tip)+v*Math.sin(tip);return [x+u*c+d*s,H0+y,z-u*s+d*c];};
        for(let k=0;k<8;k++){const v=.9+k*1.42;around.beam(p(-4,v,.2),p(4,v,.2),.16,.2,steel,.85);for(let u=0;u<8;u++)lamps.push([p((u-3.5)*1.06,v,.62),yaw]);}
        for(const u of [-2.7,2.7])around.beam(p(u,-.2,-.05),p(u,11.6,-.05),.3,.3,steel,.75);
        around.beam(p(-3.8,0,-.6),p(3.8,0,-.6),1.9,.25,steel,.8);                                // its service gallery
        for(const v of [.55,1.15])around.beam(p(-3.8,v,-1.5),p(3.8,v,-1.5),.07,.07,steel,.9);
        for(const u of [-3.8,-1.3,1.3,3.8])around.beam(p(u,0,-1.5),p(u,1.15,-1.5),.08,.08,steel,.9);
    }
    const lampShape=keep(new T.CylinderGeometry(.5,.36,.6,9).rotateX(half+.3)),lampMesh=keep(new T.InstancedMesh(lampShape,[],lamps.length));
    const shell=keep(new T.MeshLambertMaterial({color:0x7e8485}));
    lampMesh.material=[shell,keep(new T.MeshLambertMaterial({color:0xe9ece6,emissive:0x2c2f30})),shell];
    const pose=new T.Object3D();
    lamps.forEach(([p,yaw],i)=>{pose.position.set(...p);pose.rotation.set(0,yaw,0);pose.updateMatrix();lampMesh.setMatrixAt(i,pose.matrix);});
    root.add(lampMesh);
    const aroundMesh=around.make(matte());

    // ---- nets
    const netting=picture(64,64,(ctx,w,h)=>{ctx.clearRect(0,0,w,h);ctx.strokeStyle='#fff';ctx.lineWidth=5;ctx.strokeRect(0,0,w,h);});
    netting.wrapS=netting.wrapT=T.RepeatWrapping;
    const net=keep(new T.BufferGeometry()),np=[],nu=[];
    for(const s of [-1,1]){
        const x=s*52.5,g=3.8,add=(a,b,c,d,u,v)=>{for(const [p,q] of [[a,[0,0]],[b,[u,0]],[c,[u,v]],[a,[0,0]],[c,[u,v]],[d,[0,v]]]){np.push(...p);nu.push(...q);}};
        add([x+s*2.3,0,-g],[x+s*2.3,0,g],[x+s*1.1,2.5,g],[x+s*1.1,2.5,-g],20,7);add([x,2.55,-g],[x,2.55,g],[x+s*1.1,2.5,g],[x+s*1.1,2.5,-g],20,3);
        for(const z of [-g,g])add([x,0,z],[x+s*2.3,0,z],[x+s*1.1,2.5,z],[x,2.55,z],6,7);
    }
    net.setAttribute('position',new T.Float32BufferAttribute(np,3));net.setAttribute('uv',new T.Float32BufferAttribute(nu,2));
    root.add(new T.Mesh(net,keep(new T.MeshBasicMaterial({map:netting,transparent:true,opacity:.75,side:T.DoubleSide,depthWrite:false}))));

    // ---- seats
    const inside=(points,x,y)=>{let hit=false;for(let i=0,j=points.length-1;i<points.length;j=i++){const a=points[i],b=points[j];if((a.y>y)!==(b.y>y)&&x<(b.x-a.x)*(y-a.y)/(b.y-a.y)+a.x)hit=!hit;}return hit;};
    const zones=sections.filter(g=>g.o.points),zoneAt=(x,z,list=zones)=>list.find(g=>inside(g.points,X+x*S,Z+z*S));
    // The number of every block on the wall below it, on a plate in the colour of its section.
    const digits=picture(640,64,(ctx,w,h)=>{
        ctx.clearRect(0,0,w,h);ctx.fillStyle='#fff';ctx.font='700 58px "Segoe UI",Roboto,sans-serif';ctx.textAlign='center';ctx.textBaseline='middle';
        for(let i=0;i<10;i++)ctx.fillText(i,i*64+32,h*.54);
    });
    const plates=mesher(),figures=mesher();
    for(const block of blocks){
        const {run,tier,from,to,number}=block;
        if(!built(block))continue;
        const u=(from+to)/2,[x,z]=run.at(u,(tier.d+tier.back)/2),zone=zoneAt(x,z);
        if(!zone)continue;
        const text=String(number),t=tier.t,below=run.tiers[t-1],tall=t?1.05:1.2,d=(t?tier.d:-.4)-.05,w=.62*tall;
        const middle=t?tier.y+.18:1.05,half0=text.length*w/2+.35;
        plates.panel(run,u,d,-half0,half0,middle-tall/2-.1,middle+tall/2+.1,new T.Color(zone.o.color??blue).getHex(),.8,.95);
        [...text].forEach((c,i)=>{
            const a=(i-text.length/2)*w,b=a+w,y0=middle-tall/2,y1=middle+tall/2,k=+c;
            figures.face([at(run,u,d-.02,a,y0),at(run,u,d-.02,b,y0),at(run,u,d-.02,b,y1),at(run,u,d-.02,a,y1)],0xffffff,null,[[(k+.12)/10,0],[(k+.88)/10,0],[(k+.88)/10,1],[(k+.12)/10,1]]);
        });
    }
    if(plates.size()){
        plates.make(matte({map:null}),{cast:false});
        figures.make(keep(new T.MeshLambertMaterial({map:digits,transparent:true,alphaTest:.3,...over(2)})),{cast:false,receive:false});
    }
    // Chairs belong to numbered seats only. A section without them sells standing places,
    // unless it is said to be empty or its seats are still to be placed: then its steps stay bare.
    const areas=zones.filter(g=>!g.chairs.length&&!['EMPTY','SEATED'].includes(g.o.source?.bookingMode));
    const lots=new Map(areas.map(g=>[g,[]]));
    let home;                                       // neighbours nearly always share a section
    if(areas.length)for(const block of blocks)if(built(block))for(const p of places(block)){
        if(!home||!inside(home.points,X+p.x*S,Z+p.z*S))home=zoneAt(p.x,p.z,areas);
        if(!home)continue;
        const rows=lots.get(home),last=rows.at(-1);
        if(last?.block===block&&last.row===p.row&&last.list.at(-1).n===p.n-1)last.list.push(p);else rows.push({block,row:p.row,list:[p]});
    }
    // General admission: no chairs. The steps, or a part of the pitch, are painted in the colour of their section.
    const painted=mesher(1/3),coats=new Map(),signs=[];
    for(const [g,rows] of lots){
        const from=painted.size(),hex=new T.Color(g.o.color??blue).getHex(),edge=new T.Color(hex).lerp(new T.Color(white),.42).getHex();
        for(const {block:{run,tier},row,list} of rows){
            const y=tier.y+row*tier.rise,first=tier.t&&!row?.27:-.012,length=run.len(tier.d+row*ROW+SITS),margin=PITCH/2/length;
            const marks=stops(run,list[0].u-margin,list.at(-1).u+margin),spot=(u,d,h)=>{const [x,z]=facet(run,u,tier.d+row*ROW+d);return [x,h,z];};
            for(let k=1;k<marks.length;k++){
                const u=marks[k-1],v=marks[k],wear=.97+.06*(painted.size()*.618%1);
                const strip=(a,h0,b,h1,tone,s0,s1)=>painted.quad(spot(u,a,h0),spot(v,a,h0),spot(v,b,h1),spot(u,b,h1),tone,s0*wear,s0*wear,s1*wear,s1*wear);
                if(row)strip(-.012,y-tier.rise,-.012,y+.014,hex,.56,.84);
                strip(first,y+.014,first+.12,y+.014,edge,1.04,1.04);
                strip(first+.12,y+.014,ROW-.03,y+.014,hex,1,.86);
            }
        }
        const all=rows.flatMap(r=>r.list);
        if(all.length){
            const mean=k=>all.reduce((n,p)=>n+p[k],0)/all.length,x=mean('x'),z=mean('z'),off=p=>Math.hypot(p.x-x,p.z-z);
            signs.push([g,all.reduce((a,b)=>off(b)<off(a)?b:a)]);
        }else{                                      // standing room on the grass
            const points=g.points.map(p=>[(p.x-X)/S,(p.y-Z)/S]),x=mid(points.map(p=>p[0])),z=mid(points.map(p=>p[1]));
            if(runs.some(r=>{const {u,d}=r.find(x,z);return u>=0&&u<=1&&d>0;}))continue;
            painted.sheet(points,.09,hex,.96);
            signs.push([g,{x,z,y:.2}]);
        }
        coats.set(g,{from,to:painted.size(),chosen:false});
    }
    const coat=painted.size()?painted.make(matte({...over(1),polygonOffsetFactor:0}),{cast:false}):null;     // a slope factor would show steps through their parapet
    // A sign over every general admission block: its number from afar, its name up close.
    const NEARBY=250*S;                             // the distance at which one sign replaces the other
    const plate=(width,least,most,font,short)=>({width,height:80,least,most,paint(pen,text,quantity){
        pen.clearRect(0,0,width,80);
        pen.beginPath();
        if(pen.roundRect)pen.roundRect(4,4,width-8,72,18);else pen.rect(4,4,width-8,72);
        pen.fillStyle=quantity?'#ff992e':'#fffdf8f2';pen.fill();
        pen.lineWidth=4;pen.strokeStyle=quantity?'#fff3ce':'#3a3b3d66';pen.stroke();
        pen.font='700 '+font+'px Segoe UI,Roboto,sans-serif';pen.textAlign='center';pen.textBaseline='middle';
        pen.fillStyle='#2b2422';pen.fillText(quantity?(short?'':text+' ')+'× '+quantity:text,width/2,43,width-24);
    }});
    for(const [g,p] of signs){
        const name=String(g.o.name??'').replace(/ *[(][^)]*[)]/g,'').trim(),number=/[0-9]+$/.exec(name)?.[0];
        const sign=(text,wide,limit,hideNear,card)=>{label(text,X+p.x*S,(p.y+1.4)*S,Z+p.z*S,wide*S,limit,hideNear,card).userData.section=g;};
        if(number)sign(number,10,Infinity,NEARBY,plate(number.length>2?144:112,18,32,56,true));
        sign(name,16,number?NEARBY:Infinity,0,plate(400,84,132,46));
    }
    // Three models of every seat: a full one next to the eye, a light one around it, and three faces for the rest of the bowl.
    // Lines of the shell, from under the front lip over the pan to the top of the back: depth (front is -z), height, half width, shade.
    const LINES=[[-.205,.378,.160,.52],[-.236,.383,.182,.68],[-.256,.399,.200,.88],[-.259,.422,.213,1.02],[-.243,.440,.223,1.07],
        [-.200,.446,.232,1.03],[-.120,.438,.238,.98],[-.030,.427,.240,.94],[.060,.422,.239,.87],[.122,.428,.237,.78],
        [.165,.449,.235,.70],[.193,.487,.235,.71],[.213,.548,.237,.82],[.230,.632,.239,.93],[.245,.716,.239,1],
        [.257,.786,.233,1.03],[.265,.836,.220,1.05],[.271,.874,.198,1.08],[.275,.899,.170,1.11],[.277,.911,.140,1.14]];
    const seatSmooth=(a,b,x)=>{x=Math.min(1,Math.max(0,(x-a)/(b-a)));return x*x*(3-2*x);};
    /** Faces with their own normals and shades. kind: 1 is bare steel; the second number is 1 for the light model and -1 for the far one. */
    function modeller(size=0){
        const pos=[],nor=[],col=[],kind=[],index=[];
        /** Rows of points from front to back, each from left to right, with smooth normals. */
        function patch(rows,shade,steel=0){
            const n=pos.length/3,k=rows[0].length,normals=rows.flat().map(()=>[0,0,0]);
            const add=(i,j,l)=>{
                const [a,b,c]=[i,j,l].map(m=>rows[Math.floor(m/k)][m%k]),u=b.map((v,m)=>v-a[m]),v=c.map((v,m)=>v-a[m]);
                const x=[u[1]*v[2]-u[2]*v[1],u[2]*v[0]-u[0]*v[2],u[0]*v[1]-u[1]*v[0]];
                for(const m of [i,j,l])x.forEach((q,o)=>normals[m][o]+=q);
                index.push(n+i,n+j,n+l);
            };
            for(let j=1;j<rows.length;j++)for(let i=1;i<k;i++){const a=(j-1)*k+i-1,b=a+1,c=j*k+i,d=c-1;add(a,d,c);add(a,c,b);}
            rows.forEach((row,j)=>row.forEach((p,i)=>{
                const q=normals[j*k+i],l=Math.hypot(...q)||1,s=typeof shade==='function'?shade(j,i):shade;
                pos.push(...p);nor.push(q[0]/l,q[1]/l,q[2]/l);col.push(s,s,s);kind.push(steel,size);
            }));
        }
        /** A bar along a path in the side plane: its far face and its two flanks. */
        function bar(path,x0,x1,shade,steel){
            for(let i=1;i<path.length;i++){
                const [a,b,c,d]=path[i-1],[e,f,g,h]=path[i];                  // near and far edge, each as depth and height
                patch([[[x1,d,c],[x0,d,c]],[[x1,h,g],[x0,h,g]]],shade,steel);
                patch([[[x1,b,a],[x1,d,c]],[[x1,f,e],[x1,h,g]]],shade*.8,steel);
                patch([[[x0,d,c],[x0,b,a]],[[x0,h,g],[x0,f,e]]],shade*.8,steel);
            }
        }
        /** Walls and lid of a block; low is the shade at its foot. */
        function block(x0,x1,y0,y1,z0,z1,shade,low=shade,steel=1){
            const wall=(a,b,s)=>patch([[[a[0],y0,a[1]],[b[0],y0,b[1]]],[[a[0],y1,a[1]],[b[0],y1,b[1]]]],j=>(j?shade:low)*s,steel);
            wall([x0,z0],[x1,z0],.9);wall([x1,z0],[x1,z1],.75);wall([x1,z1],[x0,z1],.85);wall([x0,z1],[x0,z0],.75);
            patch([[[x0,y1,z0],[x1,y1,z0]],[[x0,y1,z1],[x1,y1,z1]]],shade*1.1,steel);
        }
        function make(narrow=1){
            const g=keep(new T.BufferGeometry());
            for(let i=0;i<pos.length;i+=3){pos[i]/=narrow;nor[i]*=narrow;const l=Math.hypot(nor[i],nor[i+1],nor[i+2])||1;for(let k=0;k<3;k++)nor[i+k]/=l;}
            g.setAttribute('position',new T.Float32BufferAttribute(pos,3));g.setAttribute('normal',new T.Float32BufferAttribute(nor,3));
            g.setAttribute('color',new T.Float32BufferAttribute(col,3));g.setAttribute('kind',new T.Float32BufferAttribute(kind,2));
            g.setIndex(index);return g;
        }
        return {patch,bar,block,make};
    }
    /** A moulded or padded face and, around its whole outline, an edge that turns back: [outward, backward, shade]. */
    function mould(m,lines,across,edge,rise=.026,wrap=.045,upright=z=>seatSmooth(.1,.21,z)){
        const at=([z,y,w],u)=>{const c=Math.abs(u)**2.6,b=upright(z);return [u*w,y+rise*c*(1-b)*seatSmooth(-.27,-.08,z),z-wrap*c*b];};
        const rows=lines.map(l=>across.map(u=>at(l,u))),k=across.length-1,n=rows.length-1;
        m.patch(rows,(j,i)=>lines[j][3]*(1-.10*across[i]**4));
        const loop=[];                                                            // up the right side, over the top, down the left, along the lip
        for(let j=0;j<=n;j++)loop.push([j,k]);
        for(let i=k-1;i>=0;i--)loop.push([n,i]);
        for(let j=n-1;j>=0;j--)loop.push([j,0]);
        for(let i=1;i<k;i++)loop.push([0,i]);
        const rings=edge.map(()=>[]),total=loop.length;
        loop.push(loop[0]);
        loop.forEach(([j,i],q)=>{
            const p=rows[j][i],[a,b]=loop[(q+total-1)%total],[c,d]=loop[(q+1)%total];
            const dz=lines[Math.min(n,j+1)][0]-lines[Math.max(0,j-1)][0],dy=lines[Math.min(n,j+1)][1]-lines[Math.max(0,j-1)][1],l=Math.hypot(dy,dz);
            const over=[0,dz/l,-dy/l],run=rows[c][d].map((v,o)=>v-rows[a][b][o]);                                          // out of the seated face, and along the outline
            const out=[run[1]*over[2]-run[2]*over[1],run[2]*over[0]-run[0]*over[2],run[0]*over[1]-run[1]*over[0]],g=Math.hypot(...out)||1;
            edge.forEach(([o,e],r)=>rings[r].push(p.map((v,x)=>v+out[x]/g*o-over[x]*e)));
        });
        for(let e=1;e<edge.length;e++)m.patch([rings[e-1],rings[e]],(r,q)=>lines[loop[q][0]][3]*edge[e-1+r][2]);
    }
    const fullSeat=(()=>{
        const m=modeller(),rail=PITCH/2;
        mould(m,LINES,[-1,-.86,-.6,-.3,0,.3,.6,.86,1],[[0,0,1.04],[.006,.007,1],[.007,.030,.66]]);
        for(const [z,t] of [[-.0025,1],[.003,-1]])                                                                  // the grip in the back, seen from both sides
            m.patch([.779,.793,.807].map((y,i)=>[-t,t].map(u=>[u*[.044,.056,.044][i],y,.2555+(y-.779)*.17+z])),.13);
        m.patch([[[-.017,.4245,.060],[.017,.4245,.060]],[[-.017,.4250,.076],[.017,.4250,.076]]],.12);                  // and the drain
        for(const s of [-1,1])m.bar([[.205,.51,.213,.505],[.241,.652,.260,.648],[.264,.80,.275,.80]],s*.085-.007,s*.085+.007,.8,0);   // two ribs behind the back
        m.bar([[.028,.372,.028,.350],[.194,.424,.212,.408],[.232,.60,.252,.598]],-.024,.024,1,1);                                    // the bracket that carries it
        m.block(-rail,rail,.342,.386,-.034,.028,1,.7);                                                                               // the rail of the whole row, its leg and foot
        m.block(-.026,.026,0,.342,-.030,.024,.9,.5);
        m.block(-.075,.075,0,.012,-.075,.070,.95,.6);
        return m.make();
    })();
    const midSeat=(()=>{
        const m=modeller(1),q=(x,y0,y1,z,s)=>m.patch([[[-x,y0,z],[x,y0,z]],[[-x,y1,z],[x,y1,z]]],j=>j?s:s*.6,1);
        mould(m,[1,4,7,10,12,15,17,19].map(i=>LINES[i]),[-1,-.55,0,.55,1],[[0,0,.95],[.007,.026,.70]]);
        q(PITCH/2,.345,.386,-.02,.9);q(.03,0,.345,0,.8);
        return m.make();
    })();
    // The VIP places are padded armchairs. They stand wider apart, and share the stretched places of the far model.
    const STRETCH=WIDE/PITCH;
    const PAD=[[-.262,.345,.244,.55],[-.283,.375,.252,.80],[-.284,.420,.256,1],[-.262,.450,.258,1.07],[-.200,.462,.258,1.04],[-.080,.458,.258,1],[.040,.450,.258,.92],[.130,.446,.258,.72]];
    const REST=[[.125,.452,.255,.64],[.146,.500,.256,.80],[.158,.570,.256,.95],[.174,.660,.256,.99],[.194,.750,.256,.93],[.209,.800,.256,.80],[.211,.828,.256,.95],[.224,.905,.255,1.04],[.238,.960,.249,1.10],[.255,.988,.238,1.14],[.275,.995,.222,1.10]];
    const lounge=(size,across,pad,rest,edge)=>{
        const m=modeller(size),B=[[.212,.38],[.244,.57],[.282,.77],[.318,.930],[.322,.955]];
        mould(m,pad.map(i=>PAD[i]),across,edge,-.020,0,()=>0);
        mould(m,rest.map(i=>REST[i]),across,edge,0,-.020,()=>1);
        for(let i=B.length-1;i>0;i--)m.patch([B[i],B[i-1]].map(([z,y])=>[-1,1].map(u=>[u*(y>.94?.225:.250),y,z])),.95,1);           // the hard shell behind it
        for(const s of [-1,1]){
            const [a,b]=s>0?[.268,.322]:[-.322,-.268],[c,d]=s>0?[.282,.308]:[-.308,-.282];
            if(size)m.block(a,b,.600,.648,-.235,.215,1.5,1.1);
            else m.patch([[-.226,.604,0],[-.246,.606,0],[-.250,.622,.3],[-.238,.640,.8],[-.205,.650,1],[.200,.650,1],[.216,.636,.5],[.216,.604,0]].map(([z,y,f])=>[[a,.036],[a+.005,.012],[(a+b)/2,0],[b-.005,.012],[b,.036]].map(([x,d])=>[x,y-d*f,z])),1.55,1);
            m.block(c,d,0,.612,-.135,.115,.9,.5);
        }
        m.block(-.25,.25,.30,.36,-.21,.13,.5,.4);
        return m.make(STRETCH);
    };
    const fullLounge=lounge(0,[-1,-.93,-.6,0,.6,.93,1],[0,1,2,3,4,5,6,7],[0,1,2,3,4,5,6,7,8,9,10],[[0,0,1],[.010,.012,.95],[.011,.085,.55]]);
    const midLounge=lounge(1,[-1,0,1],[1,3,7],[0,3,5,7,9],[[0,0,.95],[.011,.075,.62]]);
    const farSeat=(()=>{
        const m=modeller(-1),w=PITCH/2+.005,q=([z,y,s],[k,h,t])=>m.patch([[[-w,y,z],[w,y,z]],[[-w,h,k],[w,h,k]]],j=>j?t:s);    // neighbours overlap by a hair
        q([-.42,.04,.24],[-.345,.41,.56]);q([-.345,.425,1.10],[.175,.445,.76]);q([.175,.445,.76],[.275,.912,1.24]);
        return m.make();
    })();
    // Plastic with a soft shine. Inside closeTo (a place in metres and a distance) the light model leaves its place to the full one.
    const closeTo={value:new T.Vector4(0,0,0,0)};
    const plastic=keep(new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}));
    plastic.onBeforeCompile=shader=>{
        Object.assign(shader.uniforms,{closeTo});
        shader.vertexShader='attribute vec2 kind;\nuniform vec4 closeTo;\nvarying vec3 vSeat;\n'+shader.vertexShader
            .replace('#include <color_vertex>','#include <color_vertex>\nvColor.rgb=mix(vColor.rgb,color.rgb*vec3(.105,.115,.130),kind.x);')
            .replace('#include <begin_vertex>',`#include <begin_vertex>
        vSeat=vec3(position.xy,kind.y);
        #ifdef USE_INSTANCING
        if(kind.y>0.&&distance(instanceMatrix[3].xyz,closeTo.xyz)<closeTo.w)transformed=vec3(0.);
        #endif`);
        shader.fragmentShader='varying vec3 vSeat;\n'+shader.fragmentShader
            .replace('#include <color_fragment>',`#include <color_fragment>
        float px=max(fwidth(vSeat.x),.003);
        if(!gl_FrontFacing)diffuseColor.rgb*=mix(vec3(.88,.84,.84),diffuseColor.r>2.*diffuseColor.b?vec3(.67,.44,.26):vec3(.68,.60,.62),vSeat.z<-.5?1.:smoothstep(.012,.05,px));
        if(vSeat.z<-.5){                         // the far model is one strip per row: gaps and round shoulders are drawn, and fade evenly with distance
            float up=max(vSeat.y-.80,0.),w=.045+.11-sqrt(max(.0121-up*up,0.));
            diffuseColor.rgb*=1.-.72*clamp((w-.2818+abs(vSeat.x))/px+.5,0.,1.)*min(1.,2.*w/px);
        }`)
            .replace('#include <opaque_fragment>',`
        {   vec3 toEye=normalize(vViewPosition);
            float sunny=clamp(dot(reflectedLight.directDiffuse,vec3(1.))/max(dot(diffuseColor.rgb,vec3(1.)),.02),0.,1.);
            outgoingLight+=vec3(1.,.93,.82)*.30*sunny*pow(max(dot(normal,normalize(directionalLights[0].direction+toEye)),0.),24.);
            outgoingLight+=vec3(.55,.66,.80)*.10*pow(1.-max(dot(normal,toEye),0.),4.);
        }
        #include <opaque_fragment>`);
    };
    plastic.customProgramCacheKey=()=>'custom-stadium-shell';
    /** Seats of one block; a second model can share the places and colours of the first. */
    function batch(geometry,list,wide=1,twin=null){
        const mesh=keep(new T.InstancedMesh(geometry,plastic,Math.max(1,list.length)));
        mesh.count=list.length;
        if(twin){mesh.instanceMatrix=twin.instanceMatrix;mesh.instanceColor=twin.instanceColor;}
        else list.forEach((p,i)=>{pose.position.set(p.x,p.y,p.z);pose.rotation.set(0,p.a,0);pose.scale.set(wide,1,1);pose.updateMatrix();mesh.setMatrixAt(i,pose.matrix);mesh.setColorAt(i,p.color);});
        pose.scale.setScalar(1);
        mesh.receiveShadow=true;
        root.add(mesh);
        return mesh;
    }
    const orange=new T.Color(0xff831e);

    // numbered seats keep their saved position; their height comes from the step they stand on
    const facing=(x,z)=>{
        for(const run of runs){const {u,d}=run.find(x,z);if(u>=0&&u<=1&&d>0){const [,,nx,nz]=run.at(u,d);return Math.atan2(nx,nz);}}
        return Math.atan2(x,z);
    };
    const own=furniture.filter(f=>!f.t.shape&&f.t.seatId!=null).map(({p,t,color})=>{
        const x=(p.x-X)/S,z=(p.y-Z)/S,y=floorAt(x,z),angle=facing(x,z),w=t.renderWidth??t.w,inVip=t.w/S>.5,hex=color??blue;
        chairs.set(t.seatId,{x:p.x,z:p.y,w,base:y*S,angle,color:new T.Color(hex),label:t.label,top:1.15*S});
        return {id:t.seatId,x,y,z,a:angle,inVip,color:new T.Color(hex)};
    });
    // Detail changes by small local blocks, so a close view never draws the whole bowl at full resolution.
    const cells=new Map();
    for(const p of own){
        const key=[Math.floor(p.x/12),Math.floor(p.z/12),p.inVip].join('/');
        if(!cells.has(key))cells.set(key,[]);
        cells.get(key).push(p);
    }
    const fine=Array.from(cells.values(),list=>{
        const vip=list[0].inVip,far=batch(farSeat,list,vip?STRETCH:1),pair=[far,batch(vip?midLounge:midSeat,list,1,far)];
        for(const mesh of pair){mesh.userData.ids=list.map(p=>p.id);targets.push(mesh);}
        const c={};
        for(const k of ['x','y','z'])c[k]=list.reduce((n,p)=>n+p[k],0)/list.length;
        return {c,pair,list,vip,size:Math.max(...list.map(p=>Math.hypot(p.x-c.x,p.y-c.y,p.z-c.z)))};
    });
    // The seats nearest to the eye are drawn with the full model, using the current section or booking colour.
    const small=/Android|iPhone|iPad/i.test(navigator.userAgent),CLOSE_SEATS=small?240:640;
    const nearest=[fullSeat,fullLounge].map(g=>{
        const mesh=keep(new T.InstancedMesh(g,plastic,CLOSE_SEATS));
        mesh.setColorAt(0,orange);mesh.count=0;mesh.frustumCulled=false;mesh.receiveShadow=true;root.add(mesh);
        return mesh;
    });
    const lens=new T.Matrix4(),seen=new T.Frustum();
    let lastLens=[],lastPaint=-1;
    function sharpen(eye,size,camera){
        camera.updateMatrixWorld();                 // a jump to a seat has not turned the matrices of the camera yet
        lens.multiplyMatrices(camera.projectionMatrix,camera.matrixWorldInverse);
        const paint=fine.reduce((n,{pair})=>n+pair[0].instanceColor.version,0);
        if(paint===lastPaint&&lens.elements.every((v,i)=>v===lastLens[i]))return;
        lastPaint=paint;lastLens=lens.elements.slice();
        const x=(eye.x-X)/S,y=eye.y/S,z=(eye.z-Z)/S,reach=size(S)/15,found=[],middle=v3();
        // only the four sides of the view: the host moves its near and far planes after this
        const shows=(p,r)=>{middle.set(X+p.x*S,p.y*S,Z+p.z*S);return seen.planes.every((q,i)=>i>3||q.distanceToPoint(middle)>-r*S);};
        seen.setFromProjectionMatrix(lens);
        for(const cell of fine){
            const {c,pair,list}=cell;
            if(!pair[1].visible||Math.hypot(c.x-x,c.y-y,c.z-z)>reach+cell.size||!shows(c,cell.size+1.2))continue;
            list.forEach((p,i)=>{const d=Math.hypot(p.x-x,p.y-y,p.z-z);if(d<reach&&shows(p,1.2))found.push([d,cell,i,p]);});
        }
        found.sort((a,b)=>a[0]-b[0]);
        const n=Math.min(CLOSE_SEATS,found.length);
        for(const mesh of nearest)mesh.count=0;
        for(let i=0;i<n;i++){
            const [,{pair:[far],vip},k]=found[i],mesh=nearest[vip?1:0],j=mesh.count++;
            mesh.instanceMatrix.array.set(far.instanceMatrix.array.subarray(k*16,k*16+16),j*16);
            mesh.instanceColor.array.set(far.instanceColor.array.subarray(k*3,k*3+3),j*3);
        }
        for(const mesh of nearest)if(mesh.count)mesh.instanceMatrix.needsUpdate=mesh.instanceColor.needsUpdate=true;
        closeTo.value.set(x,y,z,found.length>n?(found[n-1][0]+found[n][0])/2:n?reach:0);
    }
    blockers.push(bowlMesh,aroundMesh);
    if(covered)blockers.push(roofMesh);

    // ---- what is only there for the overview, and what is only there at eye level
    // The surrounding district is decorative, outside the picking layer. It moves out with a larger stadium.
    const FX=Math.max(.8,PX/132),FZ=Math.max(.8,PZ/104),district=mesher(1/8),trees=[];
    const groundMap=picture(1024,1024,(ctx,w)=>{
        ctx.translate(w/2,w/2);ctx.scale(w/480,w/480);
        ctx.fillStyle='#b6a27c';ctx.fillRect(-240,-240,480,480);
        for(let i=0;i<2600;i++){
            ctx.fillStyle=rand()<.55?'rgba(103,114,56,.12)':'rgba(222,205,164,.14)';
            ctx.beginPath();ctx.arc(rand()*460-230,rand()*460-230,rand()*10,0,PI*2);ctx.fill();
        }
        const road=(x,z,width,height)=>{
            ctx.beginPath();ctx.roundRect(x,z,width,height,48);
            ctx.strokeStyle='#ddd2b9';ctx.lineWidth=15;ctx.stroke();
            ctx.strokeStyle='#606367';ctx.lineWidth=10;ctx.stroke();
            ctx.strokeStyle='#d8cfb9';ctx.lineWidth=.42;ctx.setLineDash([3,4]);ctx.stroke();ctx.setLineDash([]);
        };
        road(-149,-124,298,242);
        for(const side of [-1,1]){
            const z=side*142;
            ctx.fillStyle='#858581';ctx.fillRect(-89,z-10,178,20);
            for(let i=-86;i<=86;i+=3){
                ctx.fillStyle='#bbb8a7';ctx.fillRect(i,z-10,.25,6);ctx.fillRect(i,z+4,.25,6);
                for(const row of [-1,1])if(rand()<.72){
                    const x=(i+1.5)*FX,k=(z+row*7)*FZ;
                    district.box(x,-4,k,2,1,4.4,0,[0xdedfd8,0x474e56,0xbab3ac,0x637380,0x813e36][Math.floor(rand()*5)]);
                    district.box(x,-3,k,1.8,.61,2.6,0,0x464e53);
                }
            }
        }
        const fade=ctx.createRadialGradient(0,0,160,0,0,235);
        fade.addColorStop(0,'rgba(240,239,235,0)');fade.addColorStop(1,'#f0efeb');
        ctx.fillStyle=fade;ctx.fillRect(-240,-240,480,480);
    });
    const land=new T.Mesh(keep(new T.PlaneGeometry(480*FX,480*FZ).rotateX(-half)),keep(new T.MeshBasicMaterial({map:groundMap})));
    land.position.y=-4.09;root.add(land);
    for(const side of [-1,1]){
        for(let i=-11;i<=11;i++){
            const x=(i*8+rand()*3)*FX;
            trees.push([x,side>0?PZ+6:-PZ-8],[x,side*161*FZ]);
        }
        for(let i=-10;i<=10;i++)trees.push([side*(PX+5+rand()*2),i*6*FZ],[side*(160+rand()*5)*FX,i*7*FZ]);
        for(let i=-2;i<=2;i++){
            const x=i*32*Math.max(1,FX),z=side*179*FZ,h=6+rand()*6;
            district.box(x,-4,z,28,h,17,0,0xd7c9af,1,.65);
            district.box(x,h-4,z,29,.55,18,0,0xe5dfce);
            for(let k=-3;k<=3;k++)district.box(x+k*3.6,h-3.4,z,3.25,.3,12,0,0x40546a);
        }
    }
    const leaves=keep(new T.InstancedMesh(keep(new T.IcosahedronGeometry(1,1)),keep(new T.MeshLambertMaterial({flatShading:true})),trees.length*4));
    const branch=new T.Object3D();
    trees.forEach(([x,z],i)=>{
        const r=2+rand()*2.1;
        district.box(x,-4,z,.48,r+2,.48,0,0x6d503b);
        for(let k=0;k<4;k++){
            const a=k*2.094,d=k===3?0:r*.55;
            branch.position.set(x+Math.cos(a)*d,r-2+(k===3?r*.65:0),z+Math.sin(a)*d);
            branch.rotation.y=rand()*PI;
            branch.scale.set(r*.83,r*(.85+.45*rand()),r*.85);branch.updateMatrix();
            leaves.setMatrixAt(i*4+k,branch.matrix);
            leaves.setColorAt(i*4+k,new T.Color([0x415729,0x707737,0x465c39,0x647233][i%4]).multiplyScalar(.8+rand()*.4));
        }
    });
    leaves.castShadow=leaves.receiveShadow=true;root.add(leaves);
    const surroundings=district.make(matte());
    const spread=Math.max(FX,FZ);
    const floor=new T.Mesh(keep(new T.PlaneGeometry(900*spread,900*spread).rotateX(-half)),keep(new T.ShadowMaterial({color:0x3f4a5c,opacity:.34})));
    floor.position.y=-4;floor.receiveShadow=true;root.add(floor);
    const REACH=Math.max(PX,PZ)*1.6;
    const soft=picture(512,512,(ctx,w)=>{
        const k=w/(2*REACH),q=([x,z])=>[(x+REACH)*k,(z+REACH)*k];
        for(const [blur,alpha] of [[34,.3],[12,.34]]){ctx.save();ctx.shadowColor='rgba(70,76,88,'+alpha+')';ctx.shadowBlur=blur;ctx.shadowOffsetX=w*2;ctx.beginPath();outline.forEach((p,i)=>{const [x,y]=q(p);ctx[i?'lineTo':'moveTo'](x-w*2,y);});ctx.closePath();ctx.fill();ctx.restore();}
    });
    const halo=new T.Mesh(keep(new T.PlaneGeometry(2*REACH,2*REACH).rotateX(-half)),keep(new T.MeshBasicMaterial({map:soft,transparent:true,depthWrite:false})));
    halo.position.y=-3.98;root.add(halo);
    const heavens=picture(1024,512,(ctx,w,h)=>{
        const g=ctx.createLinearGradient(0,0,0,h);
        for(const [o,c] of [[0,'#4f86bf'],[.26,'#7aa9d3'],[.42,'#b7d1e4'],[.495,'#e4ebec'],[.503,'#cfc9bb'],[.56,'#d8d2c5'],[1,'#d8d2c5']])g.addColorStop(o,c);
        ctx.fillStyle=g;ctx.fillRect(0,0,w,h);
        for(let i=0;i<46;i++){
            const x=rand()*w,y=h*(.1+.33*rand()),n=6+Math.floor(rand()*9),s=(8+26*rand())*(.5+(.45-y/h)*1.6);
            for(let k=0;k<n;k++)for(const dx of [-w,0,w]){
                const u=x+(k-n/2)*s*.62+dx,v=y+(rand()-.5)*s*.5,r=s*(.5+rand()*.6),c=ctx.createRadialGradient(u,v,0,u,v,r);
                c.addColorStop(0,'rgba(255,255,255,.2)');c.addColorStop(1,'rgba(255,255,255,0)');ctx.fillStyle=c;ctx.fillRect(u-r,v-r,2*r,2*r);
            }
        }
        for(let k=0;k<2;k++){                                  // the low hills of the city on the horizon
            ctx.fillStyle=k?'#c3baa7':'#cdc8bd';ctx.beginPath();ctx.moveTo(0,h*.503);
            for(let x=0;x<=w;x+=4)ctx.lineTo(x,h*(.492-.016*(1+Math.sin(x*2*PI*(3+k*2)/w+k*2)*.6+Math.sin(x*2*PI*(7+k*4)/w)*.35)*(k?.55:1)));
            ctx.lineTo(w,h*.503);ctx.fill();
        }
        for(let i=0;i<900;i++){const x=rand()*w,y=h*(.485+.017*rand());ctx.fillStyle=['#e6dfd0','#d5cbb8','#b9ae9a','#efeadf'][i%4];ctx.fillRect(x,y,1+rand()*2.5,1+rand()*2.4);}
    });
    const dome=new T.Mesh(keep(new T.SphereGeometry(1500,48,24)),keep(new T.MeshBasicMaterial({map:heavens,side:T.BackSide,depthWrite:false})));
    dome.position.y=8;dome.renderOrder=-1;dome.visible=false;root.add(dome);

    // ---- camera facts for the host, in layout units
    const world=(x,y,z)=>v3(X+x*S,y*S,Z+z*S),frameOf=(points,y=3,z=0)=>({center:world(0,y,z),outline:points.map(p=>world(...p))});
    const hallFrame=[...outline.flatMap(([x,z])=>[[x,-4,z],[x,0,z]]),...masts.map(([x,z])=>[x,TALL+13,z]),...line(r=>r.out,6).map(([x,z])=>[x,crest,z])];
    const mapFrame=[...line(r=>r.out,8).map(([x,z])=>[x,crest,z]),...boards.flatMap(b=>[[b.back,b.top,-12],[b.back,b.top,7]])];
    const aim=world(0,1.2,0);
    let wasTop=null,wasInside=null,roofOverride=null;
    const guard=button=>{for(const type of ['pointerdown','pointermove','pointerup','pointercancel','dblclick'])button.addEventListener(type,event=>event.stopPropagation());};
    const knob=text=>{
        const button=document.createElement('button');
        button.type='button';button.textContent=text;
        Object.assign(button.style,{position:'absolute',top:'10px',right:'12px',zIndex:'5',
            background:'#211c29ed',color:'#ffdec0',border:'1px solid #ffffff40',borderRadius:'12px',
            padding:'0 14px',minHeight:'42px',fontSize:'13px',fontWeight:'600',touchAction:'manipulation'});
        guard(button);mountStadiumControl(renderer.domElement.parentElement,button,keep);
        keep({dispose:()=>button.remove()});
        return button;
    };
    const roofControl=covered?knob(''):null;
    function setRoof(visible){
        if(!covered)return;
        roofControl.textContent=visible?(arabic?'إخفاء السقف':'Hide roof'):(arabic?'إظهار السقف':'Show roof');
        if(roofMesh.visible===visible)return;
        roofMesh.visible=visible;
        // Raycaster can still hit invisible meshes. Remove the roof from picking too.
        const index=blockers.indexOf(roofMesh);
        if(!visible&&index!==-1)blockers.splice(index,1);
        if(visible&&index===-1)blockers.push(roofMesh);
        renderer.shadowMap.needsUpdate=true;
    }
    if(covered)roofControl.onclick=event=>{
        event.stopPropagation();
        roofOverride=!roofMesh.visible;
        setRoof(roofOverride);
        request();
    };
    const updateScreen=stadiumScreen({T,media,screens,renderer,keep,request,arabic,blockers});
    function updateDetail(eye,pixel,{camera,eyeLevel,top}){
        updateScreen(camera);
        dome.visible=eyeLevel;land.visible=leaves.visible=surroundings.visible=floor.visible=halo.visible=!eyeLevel;
        // The surroundings go away at eye level, and their shadows with them: draw the shadows again both ways.
        if(eyeLevel!==wasInside){wasInside=eyeLevel;renderer.shadowMap.needsUpdate=true;}
        const lifted=top&&!eyeLevel;
        if(lifted!==wasTop){wasTop=lifted;setRoof(roofOverride??!lifted);}
        const size=d=>.52*S/(pixel*d);
        for(const {c,pair} of fine){const d=Math.hypot(X+c.x*S-eye.x,c.y*S-eye.y,Z+c.z*S-eye.z),close=size(Math.max(1,d-16*S))>10;pair[0].visible=!close;pair[1].visible=close;}
        sharpen(eye,size,camera);
    }
    const base=coat&&coat.geometry.attributes.color.array.slice();
    function admission(g,quantity){                 // a chosen stand turns orange
        const steps=coats.get(g);
        if(!steps||steps.chosen===!!quantity)return;
        const {color}=coat.geometry.attributes,own=linear(new T.Color(g.o.color??blue).getHex()),lead=own.indexOf(Math.max(...own));
        steps.chosen=!!quantity;
        for(let i=steps.from*3;i<steps.to*3;i+=3){
            const shade=base[i+lead]/(own[lead]||1);
            if(steps.chosen)orange.toArray(color.array,i);
            for(let k=0;k<3;k++)color.array[i+k]=steps.chosen?color.array[i+k]*shade:base[i+k];
        }
        color.needsUpdate=true;
    }
    return {
        aim,ceiling:Math.max(63,TALL+16)*S,depth:H,near:3,fov:24,frame:frameOf(hallFrame,4),topFrame:frameOf(mapFrame,0),
        direction:aspect=>v3(-.598,aspect<1?.8:.52,.654),
        eyes:{seated:1.25*S,standing:1.7*S,fov:58},
        floor:(x,z)=>floorAt((x-X)/S,(z-Z)/S)*S,
        entry:()=>({x:X-44*S,z:Z+35.4*S,yaw:.46,pitch:.05,fov:62}),       // on the grass, in front of the advert panels
        updateDetail,admission
    };
}
