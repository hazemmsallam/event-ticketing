import {stadiumScreen,seatClearance,mountStadiumControl} from './stadium-screen-v1.js';
// Amman International Stadium: a two-tier bowl around an athletics track with a roofed main stand.
// The model is in metres from the centre spot: x along the pitch, z toward the south stand, y up.
// The saved layout places it (its stage is the pitch) and owns every section, price and numbered seat.
export const version=1;

const PI=Math.PI,half=PI/2;
const A=42.2;                                       // half of the straight between the two bends
const ROW=1.25,LOW=10,HIGH=10;
const IN=54.5,SEAT=56,WALK=SEAT+LOW*ROW,UP=WALK+1.7,LAST=UP+HIGH*ROW,RIM=85.2,OUT=86.2;
const DECK=6,LOFT=12.4,TOP=14,lowY=i=>1.75+.42*i,highY=i=>7.3+.53*i;
const HALL=64,BACK=86.5,UNDER=10,REAR=BACK+UNDER*ROW+.6,underY=i=>15.2+.38*i;   // the bank under the main roof
const PITCH=.5635;                                  // seat spacing

// Stations run clockwise: 0–1 main straight, 1–2 right bend, 2–3 south straight, 3–4 (or -1–0) left bend.
// Between PODIUM and START + 4 an open passage leads from outside to the track.
const GATE=-.8435,START=-.828,WEST=-.5,DOOR_L=-.128,LEFT=-.081,RIGHT=1.081,DOOR_R=1.128,EAST=1.5,SOUTH=1.945,SIDE=2.5,END=2.985,PODIUM=3.1405;
const VIP=[.5-13/(2*A),.5+13/(2*A)];
const bend=k=>((k%2)+2)%2===1;

/** Point and outward normal at a station, a given distance from the spine of the bowl. */
export function spot(t,r){
    const k=((Math.floor(t)%4)+4)%4,f=t-Math.floor(t);
    if(k===0)return [2*A*f-A,-r,0,-1];
    if(k===2)return [A-2*A*f,r,0,1];
    const a=(f-.5)*PI+(k===3?PI:0),c=Math.cos(a),s=Math.sin(a);
    return [(k===1?A:-A)+r*c,r*s,c,s];
}
/** The station and distance of a point on the ground. */
export function station(x,z){
    if(Math.abs(x)<=A)return z<0?{t:(x+A)/(2*A),r:-z}:{t:2+(A-x)/(2*A),r:z};
    if(x>0)return {t:1.5+Math.atan2(z,x-A)/PI,r:Math.hypot(x-A,z)};
    let a=Math.atan2(z,x+A);
    if(a<0)a+=2*PI;
    const t=2.5+a/PI;
    return {t:t>GATE+4?t-4:t,r:Math.hypot(x+A,z)};
}
const rate=(k,r)=>bend(k)?PI*r:2*A;
/** Walk a signed number of metres along the row at distance r. */
export function along(t,s,r){
    for(let i=0;i<9&&Math.abs(s)>1e-9;i++){
        const k=Math.floor(t+(s>0?1e-9:-1e-9)),end=s>0?k+1:k,left=(end-t)*rate(k,r);
        if(Math.abs(s)<=Math.abs(left))return t+s/rate(k,r);
        t=end;s-=left;
    }
    return t;
}
export function reach(a,b,r){
    let s=0;
    for(let t=a;b-t>1e-9;){const k=Math.floor(t+1e-9),e=Math.min(b,k+1);s+=(e-t)*rate(k,r);t=e;}
    return s;
}

// ---- the seating plan: each run lists its ends and the aisles between them
const first=[[LEFT,-.005,.165,VIP[0]],[VIP[1],.835,1.005,RIGHT]];
const lower={
    second:[[START,-.748,-.664,-.578,WEST],[WEST,-.4,-.313,-.229,DOOR_L],[DOOR_L,LEFT]],first,
    north:[[RIGHT,DOOR_R],[DOOR_R,1.229,1.313,1.4,EAST],[EAST,1.578,1.669,1.763,1.857,SOUTH]],
    south:[[SOUTH,2.06,2.284,SIDE],[SIDE,2.777,END]]
};
const upper={
    second:[[START,-.748,-.664,-.578,-.49,-.4,-.313,-.232,-.15,LEFT]],first,
    north:[[RIGHT,1.15,1.232,1.313,1.398,1.49,1.578,1.666,1.76,1.85,SOUTH]],
    south:[[SOUTH,2.06,2.284,2.54,2.777,END]]
};
const terrace=[3.054,3.107,PODIUM],TERRACE=60.5,TERRACES=10,terraceY=i=>1.9+.4*i;   // two blocks by the passage
const doors=[[DOOR_L,7],[WEST,6],[DOOR_R,7],[EAST,6]];         // from the track to the back of the lower tier
const pits=[[.5,5.4],[SIDE,5.4]],PIT=5;                        // shorter ones, five rows deep
const MOUTH=3.9,DEEP=4,plain=[1.232,1.398,1.578];              // entrances of the upper tier
const inner=runs=>runs.flatMap(run=>run.slice(1,-1));
const mouths=[...Object.values(upper).flatMap(inner),SOUTH].filter(t=>!plain.includes(t)).sort((a,b)=>a-b);
const walls=[LEFT,RIGHT],ends=[START,END];
const doorAt=t=>doors.find(d=>d[0]===t),pitAt=t=>pits.find(d=>d[0]===t);
const narrow=(t,side)=>t===DOOR_L&&side>0||t===DOOR_R&&side<0;  // the short blocks beside the main stand
function margin(t,tier,row,side){
    if(walls.includes(t))return 1.3;
    if(ends.includes(t)||VIP.includes(t))return .5;
    if(tier)return mouths.includes(t)&&row<DEEP?MOUTH/2+1.5:1.12;
    const door=doorAt(t),pit=pitAt(t);
    return door?door[1]/2+(narrow(t,side)?.5:1.6):pit&&row<PIT?pit[1]/2+.5:.88;
}
const roofBays=[-HALL+.8,-52,-36,-15.5,15.5,36,52,HALL-.8];     // stairs of the bank under the roof
/** The VIP places, in nines between the stairs: ten rows below the walkway and nine above it. */
const LOUNGE=.8125;                                 // from one armchair to the next
function podium(visit,gap=LOUNGE){
    const row=(tier,i,r,centres)=>{for(const c of centres)for(let k=0;k<9;k++)visit({x:c+(k-4)*gap,z:-r,tier,row:i,centre:c});};
    for(let i=0;i<LOW;i++)row(0,i,SEAT+i*ROW+.74,i<PIT?[-8.6,8.6]:[-8.6,0,8.6]);
    for(let i=0;i<HIGH;i++)if(i!==5)row(1,i,UP+i*ROW+.74,[-8.6,0,8.6]);
}
/** Every place, front to back and row by row. The VIP block comes last; most layouts have numbered seats there. */
export function places(visit,aerial=false){
    let line=0;                                     // places with the same line stand next to each other
    function fill(a,b,ma,mb,r,y,tier,row,cls){
        const from=along(a,ma,r),to=along(b,-mb,r),length=to>from?reach(from,to,r):0;
        const n=Math.floor(length/PITCH+1e-6),lead=(length-n*PITCH)/2;
        line++;
        for(let k=0;k<n;k++){
            const [x,z,nx,nz]=spot(along(from,lead+(k+.5)*PITCH,r),r);
            visit({x,z,y,a:Math.atan2(nx,nz),cls,tier,row,line});
        }
    }
    for(const [tier,plan,rows,start,y] of [[0,lower,LOW,SEAT,lowY],[1,upper,HIGH,UP,highY]])
        for(const [cls,runs] of Object.entries(plan))for(const all of runs){
            const run=aerial?all.filter(t=>tier?t>=TOPS[0]&&t<=TOPS[1]:t>=WEST&&t<=EAST):all;
            for(let j=1;j<run.length;j++)for(let i=0;i<rows;i++)
                fill(run[j-1],run[j],margin(run[j-1],tier,i,1),margin(run[j],tier,i,-1),start+i*ROW+.74,y(i),tier,i,cls);
        }
    if(aerial)openBanks.forEach((bank,k)=>{         // the same rule as the numbered seats of these banks
        const south=k===2,off=(t,i)=>t===EAST||t===WEST?4.8:t===SIDE&&i<PIT?3.6:t===SOUTH?2.6:1.23;
        for(let j=1;j<bank.length;j++)for(let i=0;i<LOW;i++)
            fill(bank[j-1],bank[j],off(bank[j-1],i),off(bank[j],i),(south?TERRACE:SEAT)+i*ROW+.74,(south?terraceY:lowY)(i),0,i,south?'south':'open');
    });
    else for(let j=1;j<3;j++)for(let i=0;i<TERRACES;i++)
        fill(terrace[j-1],terrace[j],j===1?.3:.85,j===1?.85:.6,TERRACE+i*ROW+.74,terraceY(i),0,i,'south');
    for(let i=0;i<UNDER;i++)for(let j=1;j<roofBays.length;j++){
        if(j===4)continue;                          // the press desks behind the VIP block
        const from=roofBays[j-1]+(j===1?0:1.5),to=roofBays[j]-(j===roofBays.length-1?0:1.5),n=Math.floor((to-from)/PITCH),lead=(to-from-n*PITCH)/2;
        line++;
        for(let k=0;k<n;k++)visit({x:from+lead+(k+.5)*PITCH,z:-(BACK+i*ROW+.74),y:underY(i),a:PI,cls:'first',tier:2,row:i,line});
    }
    let centre;
    podium(p=>{
        if(p.centre!==centre||p.x<p.centre-3.9*LOUNGE)line++;
        centre=p.centre;
        visit({x:p.x,z:p.z,y:(p.tier?highY:lowY)(p.row),a:PI,cls:'vip',tier:p.tier,row:p.row,line,half:LOUNGE/2});
    });
}
/** The numbered VIP places, for writing a layout. */
export function numbered(gap=LOUNGE){
    const seats=[],letters='ABCDEFGHIJKLMNOPQRSTUVW';
    let row=-1,last,number;
    podium(({x,z})=>{
        if(z!==last){last=z;row++;number=1;}
        seats.push({x,z,row:letters[row],number:number++});
    },gap);
    return seats;
}
/** Height of the floor a visitor stands on. */
export function level(x,z){
    const {t,r}=station(x,z),row=(from,n)=>Math.max(0,Math.min(n-1,Math.floor((r-from)/ROW)));
    if(z<0&&Math.abs(x)<HALL&&-z>=BACK-2.5)return -z<REAR?underY(Math.max(0,Math.min(UNDER-1,Math.floor((-z-BACK)/ROW)))):0;
    if(r<IN||r>OUT)return 0;
    const open=(at,w)=>Math.abs(at-t)<.1&&Math.abs(t>at?reach(at,t,r):reach(t,at,r))<w/2;
    if(t>PODIUM||t<START)return r<81.5?3.1*(r-IN)/27:0;
    if(t>END)return r<TERRACE?1.75:r<TERRACE+TERRACES*ROW?terraceY(row(TERRACE,TERRACES)):r<80.5?6.2:0;
    if(r<WALK-1&&doors.some(([at,w])=>open(at,w))||r<SEAT+PIT*ROW&&pits.some(([at,w])=>open(at,w)))return 0;
    if(r<WALK)return r<SEAT?lowY(0):lowY(row(SEAT,LOW));
    if(r<UP)return DECK;
    if(r>LAST)return LOFT;
    return r<UP+DEEP*ROW&&mouths.some(at=>open(at,MOUTH))?DECK:highY(row(UP,HIGH));
}
// The backrest is on local +Z. Keep straight rows parallel and fan the
// bends around their own centres, independent of clockwise 2D rotation.
export function seatYaw(x,z){
    if(z<=-BACK&&Math.abs(x)<HALL)return PI;
    return Math.atan2(x-Math.max(-A,Math.min(A,x)),z);
}
/** Paired front and back arcs of a stand, for the layout's surfaces. */
export function band(a,b,front,back,step=1/24){
    const stops=[a];
    for(let t=a;;){
        const k=Math.floor(t+1e-9),next=bend(k)?(Math.floor(t/step+1e-6)+1)*step:k+1;
        t=Math.min(next,k+1,b);
        if(b-t<1e-9){stops.push(b);break;}
        stops.push(t);
    }
    const line=r=>stops.map(t=>{const [x,z]=spot(t,r);return {x,z};});
    return [...line(front),...line(back).reverse()];
}
export const stations={START,WEST,LEFT,RIGHT,EAST,SOUTH,END,PODIUM,GATE,VIP};
export const sizes={IN,SEAT,WALK,UP,LAST,RIM,OUT,BACK,REAR,HALL,ROW,LOW,HIGH,DECK,LOFT,UNDER,lowY,highY,underY};

// ---- colours sampled from the reference drawing
const paper=0xf0efeb,slab=0xebe7dd,concrete=0xd2cfc6,pale=0xe3e0d7,step=0xc4c2ba,cool=0xa3adb5,shade=0x8d8d88,dark=0x3a3b3d,night=0x2a2a29;
const roofing=0xf3f3ef,steel=0x9ca09f,frost=0xd3d3cf,yellow=0xdcc07a,desk=0xf0f0ec;
const blue=0x5f8fc4,sky=0xa9bccb,white=0xf1f3f2,red=0xb4585a,scarlet=0xb8484c,black=0x4d4846;
const lawn=0x7c8c51,lawnDark=0x466327,lawnLight=0x658431,tartan=0xb06550,tartanDark=0xbb705d,sand=0xd8c5a2;

// The aerial layout has two banks only on the grandstand half. The layout
// generator uses these same aisle stations for both polygons and numbered seats.
export const openBanks=[
    [EAST,1.589,1.678,1.767,1.856,SOUTH],
    [SOUTH,2.052,2.201,2.35,SIDE,2.662,END],
    [END,3.038,3.09,PODIUM],
    [START,-.773,-.718,-.663,-.608,-.553,WEST]
];
const TOPS=[-.49,1.49];                             // where its upper tier begins and ends
const blocks=run=>run.slice(1).map((b,i)=>[run[i],b]),twin=([a,b],far=.003)=>e=>Math.abs(e[0]-a)<far&&Math.abs(e[1]-b)<far;
const closed=[...Object.values(lower),...Object.values(upper)].flat().concat([terrace]).flatMap(blocks);
const openOnly=openBanks.flatMap(blocks).filter(e=>!closed.some(twin(e,.012)));      // blocks that no full bowl has
export function build({THREE:T,surfaces=[],scene,root,keep,width:W,height:H,appearance={},stagePoints=[],renderer,request,label,sections=[],furniture=[],targets=[],blockers=[],chairs}){
    if(!label||!scene)throw Error('The stadium needs the whole-venue viewer');
    const xs=stagePoints.map(p=>p.x),zs=stagePoints.map(p=>p.y),mid=v=>(Math.min(...v)+Math.max(...v))/2;
    const S=xs.length>2?(Math.max(...xs)-Math.min(...xs))/105:W/264,X=xs.length>2?mid(xs):W/2,Z=xs.length>2?mid(zs):H*.536;
    const openBank=({points})=>{
        if(!(points?.length>2))return false;
        const t=points.map(p=>station((p.x-X)/S,(p.y-Z)/S).t);
        return openOnly.some(twin([Math.min(...t),Math.max(...t)]));
    };
    const aerial=surfaces.some(o=>o.standKey?.startsWith('amman-open-'))||sections.some(openBank);
    const fromTop=aerial?TOPS[0]:START,toTop=aerial?TOPS[1]:END;
    const inTop=t=>t>fromTop&&t<toTop;
    const portals=mouths.filter(inTop);
    root.position.set(X,0,Z);root.scale.setScalar(S);
    let seed=20417;
    const rand=()=>((seed=seed*16807%2147483647)/2147483647);
    const v3=(x,y,z)=>new T.Vector3(x,y,z);

    // ---- light: a high sun over the south-east corner, as the shadows of the masts show
    scene.background=new T.Color(paper);
    const sunward=v3(.32,.78,-.64).normalize();
    scene.add(new T.HemisphereLight(0xfbfcff,0x6e6a62,1.68));
    const sun=keep(new T.DirectionalLight(0xfff6e6,1.95));
    sun.target.position.set(X-6*S,0,Z-4*S);
    sun.position.copy(sun.target.position).addScaledVector(sunward,300*S);
    sun.castShadow=true;
    const pixels=Math.min(2048,renderer.capabilities.maxTextureSize),reachOf=160*S;
    sun.shadow.mapSize.set(pixels,pixels);
    Object.assign(sun.shadow.camera,{left:-reachOf,right:reachOf,top:reachOf,bottom:-reachOf,near:60*S,far:560*S});
    sun.shadow.camera.updateProjectionMatrix();
    sun.shadow.bias=-.0004;sun.shadow.normalBias=.12*S;sun.shadow.radius=2.4;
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
    const at=(t,r,o,y)=>{const [x,z,nx,nz]=spot(t,r);return [x-nz*o,y,z+nx*o];};   // a point beside a station
    function stopsOf(a,b,per=36){
        const stops=[a];
        for(let t=a;b-t>1e-9;){
            const k=Math.floor(t+1e-9);
            stops.push(t=Math.min(bend(k)?(Math.floor(t*per+1e-6)+1)/per:k+1,k+1,b));
        }
        return stops;
    }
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
        /** Sweep a profile of [distance, height] pairs along the bowl. Outward and upward faces look in and up. */
        function ring(a,b,profile,hex,shades=[]){
            if(b-a<1e-6)return;
            const stops=stopsOf(a,b);
            for(let i=1;i<stops.length;i++)for(let j=1;j<profile.length;j++){
                const [p,h]=profile[j-1],[q,k]=profile[j],s=shades[j-1]??1,e=shades[j]??s;
                const [x0,z0]=spot(stops[i-1],p),[x1,z1]=spot(stops[i],p),[x2,z2]=spot(stops[i],q),[x3,z3]=spot(stops[i-1],q);
                quad([x0,h,z0],[x1,h,z1],[x2,k,z2],[x3,k,z3],hex,s,s,e,e);
            }
        }
        /** The same for the straight parts of the main stand, between two x. */
        function bank(x0,x1,profile,hex,shades=[]){
            for(let j=1;j<profile.length;j++){
                const [p,h]=profile[j-1],[q,k]=profile[j],s=shades[j-1]??1,e=shades[j]??s;
                quad([x0,h,-p],[x1,h,-p],[x1,k,-q],[x0,k,-q],hex,s,s,e,e);
            }
        }
        /** Upright plate across the bowl: tunnel sides, end walls. The polygon runs counterclockwise in (distance, height). */
        function plate(t,o,thick,poly,hex,s=1,foot=s){
            const lift=y=>y<1?foot:s,shape=poly.map(p=>new T.Vector2(p[0],p[1]));
            for(const [i,j,k] of T.ShapeUtils.triangulateShape(shape,[]))for(const [sgn,order] of [[1,[i,j,k]],[-1,[k,j,i]]])
                face(order.map(n=>at(t,poly[n][0],o+sgn*thick/2,poly[n][1])),hex,order.map(n=>lift(poly[n][1])));
            poly.forEach((p,i)=>{
                const q=poly[(i+1)%poly.length];
                quad(at(t,p[0],o-thick/2,p[1]),at(t,q[0],o-thick/2,q[1]),at(t,q[0],o+thick/2,q[1]),at(t,p[0],o+thick/2,p[1]),hex,s);
            });
        }
        /** A panel facing the pitch, or away from it. */
        function panel(t,r,o0,o1,y0,y1,hex,s0=1,s1=s0,out=false){
            const p=[at(t,r,o0,y0),at(t,r,o1,y0),at(t,r,o1,y1),at(t,r,o0,y1)];
            if(out)quad(p[1],p[0],p[3],p[2],hex,s0,s0,s1,s1);else quad(...p,hex,s0,s0,s1,s1);
        }
        const pad=(t,o0,o1,r0,r1,y0,y1,hex,s0=1,s1=s0)=>quad(at(t,r0,o0,y0),at(t,r0,o1,y0),at(t,r1,o1,y1),at(t,r1,o0,y1),hex,s0,s0,s1,s1);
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
        return {face,quad,twoSided,ring,bank,plate,panel,pad,box,beam,sheet,make};
    }
    const matte=(options={})=>keep(new T.MeshLambertMaterial({map:grain,vertexColors:true,...options}));
    const over=n=>({polygonOffset:true,polygonOffsetFactor:-n,polygonOffsetUnits:-4*n});

    // ---- the field, in layers that never fight for depth
    const turf=mesher(1/5),paint=mesher(1/5),lines=mesher(),FULL=[GATE,GATE+4];
    turf.ring(...FULL,[[46,.02],[IN-.2,.02]],lawn);
    for(const [a,b] of [[1,2],[3,4]])turf.ring(a,b,[[0,.03],[36.6,.03]],tartanDark);
    const flat=(m,x0,x1,z0,z1,y,hex,s=1)=>m.quad([x0,y,z1],[x1,y,z1],[x1,y,z0],[x0,y,z0],hex,s);
    flat(turf,-A,A,-36.6,36.6,.03,tartanDark);
    for(let i=0;i<18;i++)for(let j=0;j<12;j++){
        const dz=72.8/12;
        flat(paint,-54+i*6,-48+i*6,-36.4+j*dz,-36.4+(j+1)*dz,.05,
            i%2?lawnLight:lawnDark,j%2?.9:1.06);
    }
    // red corners lead from the track to the doors and the passage
    const ground=(t,r,y=.045)=>{const [x,z]=spot(t,r);return [x,y,z];};
    for(const [a,b,c,d,r] of [[.985,1.098,1.158,1.215,51],[1.462,1.478,1.522,1.538,51],[-.215,-.158,-.098,.015,51],[-.538,-.522,-.478,-.462,51],[-.94,-.853,-.838,-.752,54]]){
        paint.quad(ground(a,45.5),ground(d,45.5),ground(c,r),ground(b,r),tartan);
        for(const [p,q,e] of [[a,b,1],[d,c,-1]]){const u=ground(p,46.2,.06),v=ground(q,r,.06),l=Math.hypot(v[0]-u[0],v[2]-u[2]),nx=(v[2]-u[2])/l*.09*e,nz=-(v[0]-u[0])/l*.09*e;
            lines.quad(...(e>0?[[u[0]-nx,.06,u[2]-nz],[u[0]+nx,.06,u[2]+nz],[v[0]+nx,.06,v[2]+nz],[v[0]-nx,.06,v[2]-nz]]:[[u[0]+nx,.06,u[2]+nz],[u[0]-nx,.06,u[2]-nz],[v[0]-nx,.06,v[2]-nz],[v[0]+nx,.06,v[2]+nz]]),0xe2d2c6);}
    }
    for(const [x,z,w] of [[-31,-51,9],[31.3,-50.6,9],[-32,51,11],[32.5,50.6,9]])flat(paint,x-w/2,x+w/2,z-1.9,z+1.9,.06,sand);
    flat(paint,-26.5,28,50,51.2,.05,tartan);
    flat(paint,-2.7,2.7,-IN,-46,.05,tartan);
    for(const [t,w] of doors)paint.pad(t,-w/2-.5,w/2+.5,50.6,IN+.2,.06,.06,frost);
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
        // run-ups, pads and arcs of the field events on the red ends
        const b=(x0,x1,z0,z1,y,hex,m=paint)=>flat(m,Math.min(s*x0,s*x1),Math.max(s*x0,s*x1),z0,z1,y,hex);
        for(const z of [-15,15]){for(const e of [-.65,.65])b(56,72,z+e-.06,z+e+.06,.06,0xe0c8bc,lines);b(71.5,74.5,z-1.4,z+1.4,.06,0xd9ccbc);}
        circle(s*55,0,15,s<0?PI-.9:-.9,s<0?PI+.9:.9,.07,0xe0c8bc);
    }
    turf.make(matte(),{cast:false});paint.make(matte(over(1)),{cast:false});lines.make(matte({...over(3),map:null}),{cast:false});
    // the eight lanes, drawn on a strip that repeats along the track
    const lanes=picture(256,256,(ctx,w,h)=>{
        ctx.fillStyle='#bb6d58';ctx.fillRect(0,0,w,h);
        const px=ctx.getImageData(0,0,w,h);
        for(let i=0;i<w*h;i++){const n=(rand()-.5)*15;for(let k=0;k<3;k++)px.data[i*4+k]+=n;}
        ctx.putImageData(px,0,0);
        ctx.fillStyle='rgba(240,224,212,.66)';
        for(let i=0;i<=8;i++)ctx.fillRect(3+i*(w-6)/8-(i%8?1.6:2.6),0,i%8?3.2:5.2,h);
    });
    lanes.wrapT=T.RepeatWrapping;
    const oval=mesher(),marks=stopsOf(...FULL,48);
    for(let i=1,s=0;i<marks.length;i++){
        const a=marks[i-1],b=marks[i],e=s+reach(a,b,41.2)/9.8,p=(t,r)=>{const [x,z]=spot(t,r);return [x,.04,z];};
        oval.face([p(a,36.5),p(b,36.5),p(b,46.3),p(a,46.3)],0xffffff,null,[[0,s],[0,e],[1,e],[1,s]]);
        s=e;
    }
    oval.make(matte({...over(2),map:lanes}),{cast:false});

    // ---- the bowl
    const bowl=mesher();
    function spans(from,to,r,cuts){
        const out=[];let a=from;
        for(const [t,w] of cuts){
            const p=along(t,-w/2,r),q=along(t,w/2,r);
            if(q<=a||p>=to)continue;
            if(p>a)out.push([a,p]);
            a=Math.max(a,q);
        }
        if(a<to)out.push([a,to]);
        return out;
    }
    const byStation=(a,b)=>a[0]-b[0],allCuts=[...doors,...pits].sort(byStation),doorCuts=doors.slice().sort(byStation);
    const front=(a,b)=>bowl.ring(a,b,[[IN-.4,0],[IN-.4,2],[IN,2],[IN,lowY(0)],[SEAT,lowY(0)]],concrete,[.62,.9,1.04,.86,.95]);
    for(const [a,b] of spans(START,END,IN,allCuts))front(a,b);
    for(let i=0;i<LOW;i++){
        const r=SEAT+i*ROW,y=lowY(i);
        for(const [a,b] of spans(START,END,r,i<PIT?allCuts:doorCuts))bowl.ring(a,b,[[r,i?lowY(i-1):y-.01],[r,y],[r+.4,y],[r+ROW,y]],cool,[.5,.94,.86,.42]);
    }
    bowl.ring(START,END,[[WALK,lowY(LOW-1)],[WALK,DECK+.35],[WALK+.3,DECK+.35],[WALK+.3,DECK],[UP,DECK]],concrete,[.55,1,1.04,.8,.82]);
    const highCuts=portals.map(t=>[t,MOUTH]);
    for(const [a,b] of spans(fromTop,toTop,UP,highCuts))bowl.ring(a,b,[[UP,DECK],[UP,8.15],[UP+.25,8.15],[UP+.25,highY(0)]],concrete,[.5,.84,1.04,.7]);
    for(let i=0;i<HIGH;i++){
        const r=UP+i*ROW,y=highY(i);
        for(const [a,b] of spans(fromTop,toTop,r,i<DEEP?highCuts:[]))bowl.ring(a,b,[[r,i?highY(i-1):y-.01],[r,y],[r+.4,y],[r+ROW,y]],step,[.6,1,.94,.5]);
    }
    // the rim: a walk behind the last row, its parapet, a deep edge beam and the soffit
    bowl.ring(fromTop,toTop,[[LAST,highY(HIGH-1)],[LAST,LOFT],[RIM,LOFT]],concrete,[.6,.9,.8]);
    const outer=[[fromTop,LEFT],[RIGHT,toTop]];
    if(aerial){
        for(const [a,b] of [[START,fromTop],[toTop,END]]){
            bowl.ring(a,b,[[UP,DECK],[73,DECK],[73,7.05],[73.35,7.05],[73.35,5.48],[WALK,5.48],[WALK,0]],
                pale,[.85,1,.9,1,.7,.4,.2]);
            bowl.ring(a,b,[[73.35,5.48],[73.35,0],[86,0]],concrete,[.8,.42,.8]);
        }
    }
    for(const [a,b] of outer){
        bowl.ring(a,b,[[RIM,LOFT],[RIM,TOP],[OUT,TOP],[OUT,10.8]],pale,[.62,.8,.98,.95]);
        bowl.ring(a,b,[[OUT,10.8],[RIM-1.2,10.6],[UP+1,5]],concrete,[.5,.24,.1]);
        bowl.ring(a,b,[[76,.03],[85.4,.03]],concrete,[.1,.5]);
        bowl.ring(a,b,[[76,7],[76,0]],shade,[.1,.16]);
        bowl.ring(a,b,[[85,5.4],[85,3],[84.6,3]],pale,[.98,.92,.4]);
        bowl.ring(a,b,[[76,3.05],[84.6,3.05],[84.6,5.4],[85,5.4]],concrete,[.1,.42,.4,.95]);
        bowl.ring(a,b,[[84.6,3],[76,3]],concrete,[.3,.1]);
    }
    // frames under the upper tier, with walls and barred openings between some of them
    for(const [a,b] of outer){
        const n=Math.round(reach(a,b,85)/9.3);
        for(let i=0;i<=n;i++){
            const t=along(a,Math.min(reach(a,b,85)-.5,Math.max(.5,reach(a,b,85)*i/n)),85),[x,z,nx,nz]=spot(t,85),yaw=Math.atan2(nx,nz);
            bowl.box(x,0,z,1.15,11,1.3,yaw,concrete,1,.9);
            bowl.beam(at(t,84.6,0,10),at(t,73,0,5),.8,1.5,concrete,.3);
            const [mx,mz]=spot(t,OUT+.08);
            bowl.box(mx,10.1,mz,.55,3.95,.3,yaw,pale,1,.94,true);                    // brackets of the edge beam
            if(i===n)break;
            const m=along(t,reach(a,b,85)/n/2,85),w=reach(a,b,85)/n-1.1,kind=(i*5+(a>0?2:4))%6;
            if(kind===0||kind===4)bowl.panel(m,83.2,-w/2-.2,w/2+.2,0,3,concrete,.86,.62,true);
            if(kind===1||kind===3){
                bowl.panel(m,82.6,-w/2-.2,w/2+.2,0,3,night,1,.7,true);
                for(let k=-4;k<=4;k++)bowl.beam(at(m,84,k*w*.105,0),at(m,84,k*w*.105,3),.42,.36,concrete,.92);
            }
        }
    }
    // stairs between the blocks: pale below, yellow above
    function stairs(t,o,w,r0,from,to,y,hex,tint=1){
        for(let i=from;i<to;i++){
            const r=r0+i*ROW,h=y(i),rise=i?h-y(i-1):0,cut=i+1<to?.42:0;
            bowl.pad(t,o-w/2,o+w/2,r,r+ROW-cut,h+.02,h+.02,hex,tint,tint*.94);
            if(!i)continue;
            bowl.panel(t,r-.42,o-w/2,o+w/2,h-rise,h-rise/2,hex,.62*tint,.78*tint);
            bowl.pad(t,o-w/2,o+w/2,r-.42,r,h-rise/2,h-rise/2,hex,tint*1.03,tint*.96);
            bowl.panel(t,r-.004,o-w/2,o+w/2,h-rise/2,h,hex,.64*tint,.8*tint);
        }
    }
    const lowerAisles=aerial?[...Object.values(lower).flatMap(inner).filter(t=>t>WEST&&t<EAST),
        ...inner([openBanks[0],openBanks[1],openBanks[3]]),SOUTH]:[...Object.values(lower).flatMap(inner),SOUTH,SIDE];
    for(const t of new Set(lowerAisles))stairs(t,0,aerial&& !inTop(t)?2.15:1.55,SEAT,t===SIDE?PIT:0,LOW,lowY,frost);
    for(const [t,w] of doors)for(const s of [-1,1])if(!narrow(t,s))stairs(t,s*(w/2+1),1.15,SEAT,0,LOW,lowY,frost);
    for(const t of new Set([...Object.values(upper).flatMap(inner),SOUTH])){
        if(!inTop(t))continue;
        if(plain.includes(t)){stairs(t,0,2.05,UP,0,HIGH,highY,yellow);continue;}
        for(const s of [-1,1])stairs(t,s*(MOUTH/2+.95),1.05,UP,0,DEEP,highY,yellow);
        stairs(t,0,2.05,UP,DEEP,HIGH,highY,yellow);
    }
    for(const x of [-4.3,4.3]){const t=.5+x/(2*A);stairs(t,0,.85,SEAT,0,LOW,lowY,frost);stairs(t,0,.85,UP,0,HIGH,highY,frost);}
    bowl.bank(-13,13,[[UP+5*ROW,highY(5)+.02],[UP+6*ROW-.1,highY(5)+.02]],pale,[.98,.98]);
    // doors from the track, with their dark way under the stand
    for(const [t,w] of [...doors,...pits]){
        const short=!!pitAt(t),deep=short?SEAT+PIT*ROW:WALK-1,top=short?lowY(PIT)+1.1:DECK+.95,door=short?2.6:4.3,floor=short?.05:.35;
        for(const s of [-1,1])bowl.plate(t,s*(w/2+.18),.36,[[IN-.42,0],[deep,0],[deep,top],[SEAT+.4,2.75],[IN-.42,2.75]],pale,.97,.72);
        bowl.pad(t,-w/2,w/2,IN-.5,deep,.05,floor,frost,1,.62);
        bowl.panel(t,deep-.02,-w/2,w/2,door,top,pale,.7,.92);
        bowl.pad(t,-w/2-.36,w/2+.36,deep-.02,deep+(short?.4:1.3),top,top,pale,1.02);
        bowl.panel(t,deep,-w/2,w/2,floor,door,night,.9,.3);
    }
    // entrances of the upper tier
    for(const t of portals){
        const deep=UP+DEEP*ROW,top=highY(DEEP)+.75,w=MOUTH/2;
        for(const s of [-1,1])bowl.plate(t,s*(w+.2),.4,[[UP-.1,DECK],[deep,DECK],[deep,top],[UP+.5,8.55],[UP-.1,8.55]],pale,.98,.98);
        bowl.pad(t,-w,w,UP,deep-1,DECK+.01,DECK+.01,concrete,.8,.4);
        bowl.panel(t,deep-1,-w,w,DECK,top-1.05,night,.8,.35);
        bowl.panel(t,deep-1.01,-w,w,top-1.05,top,concrete,.7,.9);
        bowl.pad(t,-w-.4,w+.4,deep-1.01,deep+.12,top,top,pale,1.02);
    }
    // double walls where the bends meet the main stand
    const crest=[[IN-.4,.5],[UP,5],[LAST,11.8],[84.6,11.8],[84.6,13.6],[LAST-.2,13.4],[UP+.2,8.35],[WALK,7],[SEAT+.4,2.8],[IN-.4,2.8]];
    for(const t of walls)for(const s of [-1,1])bowl.plate(t,s*1,.32,crest,pale,.97,.8);
    for(const t of VIP)bowl.plate(t,0,.42,crest,pale,.97,.8);

    // the upper tier ends in the air beside the low south-west terrace
    const under=[[OUT,10.8],[OUT,TOP],[RIM,TOP],[RIM,13.3],[LAST,13.1],[UP+.2,8.3],[UP-.2,7],[WALK,7],[SEAT+.4,2.75],[IN-.4,2.75]];
    if(aerial){
        for(const t of [fromTop,toTop])bowl.plate(t,0,.44,[[UP,5],[OUT,5],[OUT,TOP],[RIM,TOP],[LAST,13],[UP,8.2]],pale,.95,.8);
        for(const t of [START,END])bowl.plate(t,0,.32,[[IN-.4,0],[73.35,0],[73.35,7],[WALK,7],[SEAT,2.8],[IN-.4,2.8]],pale,.97,.85);
    }else{
        bowl.plate(START,.2,.5,[[IN-.4,0],[84.4,0],[84.4,10.8],...under],pale,.98,.85);
        bowl.plate(END,-.2,.5,[[IN-.4,0],[72.4,0],[72.4,5.2],[84.6,10.8],...under],pale,.95,.85);
        bowl.plate(END,-4,.1,[[72,0],[85,0],[85,10.6],[72,5]],shade,.3,.36);
        for(const y of [2.6,5.7])bowl.plate(END,-2,4,[[72.4,y],[84.6,y],[84.6,y+.45],[72.4,y+.45]],pale,.86);
        for(const r of [72.7,84.5])bowl.plate(END,-.65,1.3,[[r-.6,0],[r+.6,0],[r+.6,r>80?10.6:5.4],[r-.6,r>80?10.3:5]],pale,.92);
    }
    const deck=80.5,podium=[END,PODIUM];
    front(...podium);
    bowl.ring(...podium,[[SEAT,lowY(0)],[TERRACE,lowY(0)]],concrete,[.95,.95]);
    for(let i=0;i<TERRACES;i++){const r=TERRACE+i*ROW,y=terraceY(i);bowl.ring(...podium,[[r,i?terraceY(i-1):1.7],[r,y],[r+ROW,y]],i?step:concrete,[.7,1,.92]);}
    bowl.ring(...podium,[[73,terraceY(TERRACES-1)],[73,6.2],[deck,6.2],[deck,5.6],[72,5.6]],pale,[.7,1,1.02,.92,.12]);
    bowl.ring(...podium,[[72,3.1],[deck,3.1],[deck,2.6],[72,2.6]],pale,[.12,.66,.9,.12]);
    bowl.ring(...podium,[[72,.3],[deck,.3],[deck,-.02]],pale,[.12,.72,.9]);
    bowl.ring(...podium,[[72,5.6],[72,0]],shade,[.12,.18]);
    for(const t of (aerial?openBanks[2]:terrace).slice(1,-1))stairs(t,0,1.3,TERRACE,0,TERRACES,terraceY,frost);
    for(const t of [podium[0]+.002,3.0215,3.062,3.1045,PODIUM-.0025]){const [x,z,nx,nz]=spot(t,deck-.6);bowl.box(x,0,z,1.05,5.7,1.2,Math.atan2(nx,nz),pale,.95,.88);}
    bowl.plate(PODIUM,-.2,.4,[[IN-.4,0],[deck,0],[deck,6.9],[73,6.9],[TERRACE,2.85],[IN-.4,2.75]],pale,.98,.78);
    // the passage climbs from the track to its own bridge over the lower floor
    const way=[PODIUM,START+4];
    bowl.ring(...way,[[IN-.6,.05],[59,.1],[81.6,3.1]],frost,[1,1,.98]);
    bowl.ring(...way,[[81.6,3.1],[81.6,2.5],[72,2.5]],pale,[1,.95,.12]);
    bowl.ring(...way,[[73,2.6],[73,0]],shade,[.12,.2]);
    bowl.ring(...way,[[73,.3],[81.6,.3],[81.6,-.02]],pale,[.12,.72,.9]);

    // ---- main stand: glazed boxes, the bank above them and its roof
    const glass=84.9;
    for(const side of [-1,1]){                              // floor between the curved last row and the straight glass
        const s=stopsOf(1,RIGHT,72).map(t=>{const [x,z]=spot(t,LAST+1);return [x,z];});
        for(let i=1;i<s.length;i++){
            const [a,b]=[s[i-1],s[i]],q=[[side*a[0],LOFT+.01,a[1]],[side*b[0],LOFT+.01,b[1]],[side*b[0],LOFT+.01,-glass],[side*a[0],LOFT+.01,-glass]];
            bowl.quad(...(side>0?q:q.reverse()),concrete,.82);
        }
    }
    bowl.bank(-HALL,HALL,[[glass,LOFT],[glass,13]],pale,[.62,.86]);
    bowl.bank(-HALL,HALL,[[glass,13],[glass+.5,13],[glass+.5,14.7]],dark,[.9,.7,1]);
    for(let x=-HALL+1;x<HALL;x+=2)bowl.box(x,13,-glass-.25,.16,1.7,.3,0,shade,.8);
    bowl.bank(-HALL,HALL,[[glass+.5,14.4],[glass-.9,14.4],[glass-.9,16.3],[glass-.45,16.3],[glass-.45,15.2],[BACK,15.2]],pale,[.3,.5,.98,1.03,.74,.8]);
    for(let i=0;i<UNDER;i++){
        const p=BACK+i*ROW,y=underY(i);
        bowl.bank(-HALL,HALL,[[p,i?underY(i-1):y-.01],[p,y],[p+ROW,y]],cool,[.36,.62,.32]);
    }
    bowl.bank(-HALL,HALL,[[REAR,underY(UNDER-1)],[REAR,22.2]],concrete,[.5,.3]);
    for(const x of roofBays.slice(1,-1)){                   // stair wells between the upper blocks
        const z=-(BACK+3.6*ROW),d=4.2*ROW;
        bowl.box(x,underY(1),z,2.3,1.35,d,0,night,.8);
        for(const s of [-1,1])bowl.box(x+s*1.3,underY(0),z,.32,3,d+.3,0,pale,.92);
        bowl.box(x,underY(5),z-d/2,2.9,1.9,.35,0,pale,.9);
        for(let i=0;i<2;i++)bowl.quad([x-.9,underY(i)+.02,-(BACK+i*ROW)],[x+.9,underY(i)+.02,-(BACK+i*ROW)],[x+.9,underY(i)+.02,-(BACK+(i+1)*ROW)],[x-.9,underY(i)+.02,-(BACK+(i+1)*ROW)],frost,.95);
    }
    for(let i=0;i<5;i++){                                   // press desks with their chairs behind
        const z=-(BACK+i*ROW+.38);
        bowl.box(0,underY(i)+.7,z,27.4,.1,.7,0,desk,1,1,true);
        bowl.box(0,underY(i)+.06,z+.3,27.2,.64,.06,0,desk,.86,.66);
        for(let x=-12.8;x<=12.9;x+=1.6)bowl.box(x,underY(i)+.4,z-.62,.5,.5,.1,0,dark,.9);
    }
    bowl.bank(-13.8,13.8,[[BACK+6.2*ROW,underY(6)],[BACK+6.2*ROW,21.9]],dark,[.6,1.1]);
    for(let x=-13;x<=13;x+=2.6)bowl.box(x,underY(6),-(BACK+6.15*ROW),.14,3.6,.16,0,shade,.9);
    // the building behind, with its closed ends and raking legs
    bowl.bank(-HALL,HALL,[[REAR+.5,22],[REAR+.5,0]],concrete,[.95,.8]);
    for(const s of [-1,1]){
        const t=s<0?0:1,o=s*(HALL-A);
        bowl.plate(t,o,.9,[[glass-.9,14.4],[BACK+1,13.4],[REAR+.6,16.5],[REAR+.6,21.6],[REAR-2.5,21.2],[BACK+3,18],[glass-.9,16.9]],pale,.95);
        bowl.plate(t,o-s*.6,.5,[[84.4,0],[REAR+.4,0],[REAR+.4,17],[BACK+1,13.6],[84.4,12.6]],concrete,.72,.6);
        for(let k=0;k<4;k++)bowl.box(s*(HALL-.32),1+k*2.8,-92.5,.12,1.7,9,0,night,1);
        bowl.beam([s*(HALL+1),0,-95],[s*(HALL+4.4)+3,23,-102.6],1.1,1.4,concrete,.7);
        bowl.beam([s*(HALL+1),2.5,-94.4],[s*(HALL+1.6)+1.5,24,-88],.95,1.2,concrete,.8);
    }
    const bowlMesh=bowl.make(matte());

    // The roof spreads toward the back and lifts a little in the middle of its front edge.
    const roof=mesher(1/12),BAYS=26,BEHIND=107;
    const SHIFT=3.6,LIFT=1.7,eave=u=>1-u*u,edge=u=>[60.8*u+SHIFT,25+LIFT+1.5*eave(u),-76.8-2.4*eave(u)],ridge=u=>[70.5*u+SHIFT,21.7+LIFT+.5*eave(u),-BEHIND+2];
    const lerp=(a,b,f)=>a.map((v,i)=>v+(b[i]-v)*f),over3=(p,dy)=>[p[0],p[1]+dy,p[2]];
    const onRoof=(u,f)=>lerp(ridge(u),edge(u),f);           // f = 0 at the back, 1 at the front
    for(let i=0;i<BAYS;i++){
        const u=-1+2*i/BAYS,v=-1+2*(i+1)/BAYS;
        for(let k=0;k<3;k++)roof.quad(onRoof(u,(k+1)/3),onRoof(v,(k+1)/3),onRoof(v,k/3),onRoof(u,k/3),roofing,1);
        roof.quad(over3(edge(u),-.5),over3(edge(v),-.5),edge(v),edge(u),roofing,.86,.95);
        roof.quad(over3(ridge(v),-.9),over3(ridge(u),-.9),ridge(u),ridge(v),roofing,.7,.8);
        roof.quad(over3(ridge(u),-.9),over3(ridge(v),-.9),over3(edge(v),-.5),over3(edge(u),-.5),concrete,.2,.5);
    }
    for(const s of [-1,1]){                                 // the deep tapering beam at each end
        const top=[0,.3,.6,1].map(f=>onRoof(s,f)),low=[1,2.7,2.2,.5].map((d,i)=>over3(top[i],-d));
        for(let i=1;i<4;i++){
            const q=[low[i-1],low[i],top[i],top[i-1]];
            roof.quad(...(s<0?q:q.slice().reverse()),concrete,.92);
            const back=q.map(p=>[p[0]-s*.7,p[1],p[2]]);
            roof.quad(...(s<0?back.reverse():back),concrete,.3);
            roof.quad(...(s<0?[low[i],low[i-1],back[s<0?3:0],back[s<0?2:1]]:[low[i-1],low[i],back[1],back[0]]),concrete,.4);
        }
    }
    for(let i=0;i<14;i++){
        const x=-63.7+9.8*i+SHIFT,uAt=f=>(x-SHIFT)/(70.5-9.7*f);
        const foot=onRoof(uAt(.17),.17),rod=onRoof(uAt(.66),.66),tip=onRoof(uAt(1),1),wide=Math.abs(uAt(1))<=1;
        roof.box(foot[0],foot[1]-.3,foot[2],2.3,5.9,1.35,0,pale,1.02,.92);
        const reachTo=Math.abs(uAt(.66))<=1?rod:onRoof(Math.sign(x)*.985,.6);
        roof.beam([foot[0],foot[1]+5.2,foot[2]+.6],over3(reachTo,.05),.2,.2,steel,.62);
        if(wide){
            for(let k=0;k<4;k++){const [f,g]=[k/4,(k+1)/4],p=over3(onRoof(uAt(f),f),.03),q=over3(onRoof(uAt(g),g),.03);
                roof.quad([q[0]-.09,q[1],q[2]],[q[0]+.09,q[1],q[2]],[p[0]+.09,p[1],p[2]],[p[0]-.09,p[1],p[2]],concrete,.95);}
            roof.beam(over3(onRoof(uAt(0),.04),-1.3),over3(tip,-.95),.4,.9,concrete,.42);
            roof.box(tip[0],tip[1]-1.05,tip[2]+.1,.7,.5,.6,0,roofing,1,1,true);
        }
        roof.beam([x,0,-REAR-1.2],[x,21+LIFT,-REAR-2],1,1.3,concrete,.85);
    }
    const roofMesh=roof.make(matte());

    // ---- the raised plate the stadium stands on, with its cut corner
    const around=mesher(1/11);
    const curb=stopsOf(END+.02,START+4-.002,36).map(t=>spot(t,81.6).slice(0,2));
    const [nx1,nz1]=spot(START-.002,93);
    const outline=[[-132,-104],[122,-104],[122,100],[-43.5,100],[-43.5,curb[0][1]+.6],...curb,[nx1,nz1],[-91.5,78.5],[-132,78.5]];
    around.sheet(outline,-.02,slab);
    outline.forEach(([x,z],i)=>{
        const [u,v]=outline[(i+1)%outline.length];
        around.quad([u,-4,v],[x,-4,z],[x,-.02,z],[u,-.02,v],slab,.93,.93,.98,.98);
    });
    const under0=stopsOf(END+.02,START+4-.002,36);
    for(let i=1;i<under0.length;i++){const p=(t,r)=>{const [x,z]=spot(t,r);return [x,-.03,z];};around.quad(p(under0[i-1],70),p(under0[i],70),p(under0[i],81.6),p(under0[i-1],81.6),slab,.5);}
    /** A concrete way with side walls, through pairs of edge points [left, right, height]. */
    function ramp(line,{wall=1.05,sides=[1,1],legs=[]}={}){
        const p=(q,s,y)=>[q[s][0],q[2]+y,q[s][1]];
        for(let i=1;i<line.length;i++){
            const [a,b]=[line[i-1],line[i]];
            around.twoSided([p(a,1,0),p(b,1,0),p(b,0,0),p(a,0,0)],pale,.98,.3);
            [0,1].forEach(s=>{
                const foot=q=>Math.max(-.02,q[2]-.75),lo=(q)=>[q[s][0],foot(q),q[s][1]];
                const h=sides[s]?wall:0,f=[lo(a),lo(b),p(b,s,h),p(a,s,h)];
                around.twoSided(f,pale,.93,.86);
                if(h){const inn=(q,y)=>{const o=q[1-s],l=Math.hypot(o[0]-q[s][0],o[1]-q[s][1]);return [q[s][0]+(o[0]-q[s][0])*.32/l,q[2]+y,q[s][1]+(o[1]-q[s][1])*.32/l];};
                    around.twoSided([p(a,s,h),p(b,s,h),inn(b,h),inn(a,h)],pale,1.04,.5);
                    around.twoSided([inn(a,0),inn(b,0),inn(b,h),inn(a,h)],pale,.86,.86);}
            });
        }
        for(const [x,z,y,w=1] of legs)around.box(x,0,z,w,y,w,0,concrete,.8,.85);
    }
    const near=(t,r)=>spot(t,r).slice(0,2);
    ramp([[near(-.612,84.8),[-127.3,30.3],5.55],[[-117.8,37],[-123.4,38.8],5.5],[[-112.3,51],[-118.2,54.3],2.75],[[-106.3,65.2],[-112.6,69.7],.02]],{legs:[[-126.6,31.2,4.8,1.3],[-123.3,40.2,4.4,1.2],[-120,49.2,3,1.1],[-118.4,29.6,4.8,1.2]]});
    ramp([.0,.2,.4,.6,.8,1].map(f=>{const t=-.232-f*.108;return [near(t,95.4-7.4*f),near(t,102.4-10*f),.02+6.1*f];}),{});
    ramp([[near(-.34,88),near(-.34,92.4),6.12],[near(-.366,84.9),near(-.366,92),6.15]],{legs:[[...near(-.363,91),5.4,1.3],[...near(-.33,92),4.9,1.1],[...near(-.363,86.5),5.4,1.1]]});
    ramp([[near(1.717,84.9),near(1.717,94.6),6.2],...[0,.2,.4,.6,.8,1].map(f=>{const t=1.735+f*.1;return [near(t,88+9.6*f),near(t,94.6+9.4*f),6.1-6.08*f];})],{legs:[[...near(1.722,93.6),5.4,1.2],[...near(1.722,88),5.4,1.1]]});
    function landing(x0,x1,z0,z1,y,open){                  // a platform against the stand
        around.box((x0+x1)/2,y-.6,(z0+z1)/2,x1-x0,.6,z1-z0,0,pale,1,.85,true);
        for(const [x,z] of [[x0+.6,z1-.6],[x1-.6,z1-.6]])around.box(x,0,z,1.1,y-.5,1.1,0,concrete,.85,.88);
        around.box((x0+x1)/2,y,z1-.16,x1-x0,1.05,.32,0,pale,1.03,.95);
        for(const [x,s] of [[x0+.16,-1],[x1-.16,1]])if(s!==open)around.box(x,y,(z0+z1)/2,.32,1.05,z1-z0,0,pale,1.03,.95);
        else around.box(x,y,(z0+z1)/2-(z1-z0)*.3,.32,1.05,(z1-z0)*.4,0,pale,1.03,.95);
    }
    function flight(x0,x1,z0,z1,y,n){                      // steps along the stand, from x0 at the top to x1
        const s=Math.sign(x1-x0),d=(x1-x0)/n;
        for(let i=0;i<n;i++)around.box(x0+d*(i+.5),y-(i+1)*y/n,(z0+z1)/2,Math.abs(d),y/n,z1-z0,0,i%2?concrete:shade,i%2?1:1.1,.6);
        for(const z of [z0-.15,z1+.15,(z0+z1)/2]){const q=(x,y)=>[x,y,z],h=z===(z0+z1)/2?.55:1,f=[q(x0,z===(z0+z1)/2?y:y-1.1),q(x1,0),q(x1,h),q(x0,y+h)];around.twoSided(f,pale,.95,.9);
            around.twoSided([q(x0,y+h),q(x1,h),[x1,h,z+.3],[x0,y+h,z+.3]],pale,1.04,.6);}
        return s;
    }
    landing(39.6,47.4,85.2,97.2,5,-1);flight(39.6,29.6,91.8,97,5,18);
    landing(-31.4,-24.2,85.2,97.2,5.4,1);flight(-24.2,-15.4,92.8,97,5.4,18);
    // goals, benches, chairs beside the pitch
    for(const s of [-1,1]){
        const x=s*52.5,g=3.8,f=0xffffff;
        for(const z of [-g,g]){around.box(x,0,z,.17,2.6,.17,0,f);around.beam([x,2.55,z],[x+s*1.1,2.5,z],.1,.1,f);around.beam([x+s*1.1,2.5,z],[x+s*2.3,0,z],.1,.1,f);}
        around.beam([x,2.55,-g],[x,2.55,g],.17,.17,f);around.beam([x+s*1.1,2.5,-g],[x+s*1.1,2.5,g],.1,.1,f);around.beam([x+s*2.3,.06,-g],[x+s*2.3,.06,g],.1,.1,f);
        for(const z of [-34,34])around.box(x,0,z,.07,1.5,.07,0,0xf4f1c8);
        const bx=s*13.3,bz=-50.6;
        around.box(bx,0,bz-.75,11,2,.1,0,frost,1,.8);
        around.twoSided([[bx-5.5,2.05,bz-.05],[bx+5.5,2.05,bz-.05],[bx+5.5,2.2,bz-.8],[bx-5.5,2.2,bz-.8]],frost,1,.6);
        for(const u of [-5.5,-1.8,1.8,5.5])around.box(bx+u,0,bz-.2,.09,2,1.1,0,frost,.95);
        for(let k=0;k<14;k++){const x=bx-5+k*.77;around.box(x,.1,bz+.35,.6,.5,.62,0,k%4===3?sky:blue,1,.7);around.box(x,.5,bz-.02,.6,.62,.14,0,k%4===3?sky:blue,.94,.8);}
        for(let k=0;k<18;k++)around.box(s*(22+k*.86+(k>8?9:0)),0,-IN+.9,.56,.78,.46,0,k%3?blue:dark,1,.8);
    }
    /** The flag of Jordan in a light wind, seen from both sides. */
    function flag(x,y,z,w,h){
        const at=(u,v)=>[x+w*u*.9,y-h*v-.2*h*u-.05*w*Math.sin(u*5),z+w*(u*.34+.05*Math.sin(u*6))],n=6;
        const strip=(v0,v1,hex)=>{for(let i=0;i<n;i++){const a=i/n,b=(i+1)/n,s=.94+.1*Math.cos(a*6);around.twoSided([at(a,v1),at(b,v1),at(b,v0),at(a,v0)],hex,s,s*.92);}};
        strip(0,1/3,0x232325);strip(1/3,2/3,0xf6f6f3);strip(2/3,1,0x23804c);
        for(let i=0;i<3;i++)for(const o of [.02,-.02]){                          // the red triangle follows the same folds
            const a=i/6,b=(i+1)/6,q=[at(a,1-a),at(b,1-b),at(b,b),at(a,a)].map(p=>[p[0],p[1],p[2]+o*w]);
            around.face(o>0?q:q.reverse(),0xcb2b3a);
        }
        // Centre the seven-point star on the fold at the triangle's centroid.
        for(const side of [-1,1]){
            const centre=at(1/6,.5),foldZ=centre[2];
            centre[2]+=side*.023*w;
            const edge=Array.from({length:14},(_,i)=>{
                const a=i*PI/7,r=h*(i%2?.041:.088),dx=r*Math.sin(a);
                const adjacent=at(dx<0?0:2/6,.5);
                const dz=(adjacent[2]-foldZ)*Math.abs(dx)*6/(.9*w);
                return [centre[0]+dx,centre[1]+r*Math.cos(a),centre[2]+dz];
            });
            edge.forEach((p,i)=>around.face([centre,p,edge[(i+14-side)%14]],0xffffff));
        }
    }
    for(const t of [-.186,-.148,1.126,1.162,1.198,1.234,1.274,1.308,1.344,1.382,1.526,1.604,1.646,1.69,1.732,1.775,1.82,1.862]){
        if(!inTop(t))continue;
        const [x,z]=spot(t,RIM+.4),h=5.6;
        around.box(x,TOP,z,.1,h,.1,0,steel,1.1);
        if([-.148,1.126,1.274,1.646].includes(t))flag(x,TOP+h,z,2,1.25);
    }
    const [fx,fz]=spot(aerial?1.43:1.584,RIM-1);
    around.box(fx,LOFT,fz,.26,16.2,.26,0,steel,1.05);flag(fx,LOFT+16,fz,6.6,4.3);

    // ---- score boards at both ends, behind the outer wall on legs of their own
    const boards=[1,-1].map(s=>{
        const x=s*seatClearance(furniture,X,Z,S,s,A+OUT+5),z=0,foot=-4.1; // both supports are beyond the raised apron
        for(const u of [-5.2,5.2]){
            around.box(x,foot,z+u,1.3,16.2-foot,1.5,0,concrete,1.02,.86);
            around.box(x,foot,z+u,2.3,.8,2.7,0,pale,1,.86);
        }
        for(const y of [6.6,14.5])around.box(x,y,z,.8,.9,9,0,concrete,1,.9,true);
        for(const u of [-1,1])around.beam([x,7.4,z-u*4.5],[x,14.6,z+u*4.5],.34,.34,steel,.95);
        around.box(x,16.1,z,1.3,10.3,18.6,0,frost,1.04,1,true);
        // the back, which the opening view shows: a grey panel under a steel frame
        around.box(x+s*.68,16.6,z,.1,9.3,17.6,0,shade,.86,.72);
        for(const u of [-7.6,-3.8,0,3.8,7.6])around.box(x+s*.84,16.4,z+u,.3,9.7,.32,0,steel,1.12,.95,true);
        for(const y of [17.9,21.1,24.3])around.box(x+s*1.02,y,z,.14,.28,17.4,0,steel,1.16,1,true);
        return {x:x-s*.68,z,yaw:-s*half};
    });
    const screen=picture(1024,560,(ctx,w,h)=>{
        const g=ctx.createLinearGradient(0,0,w,h);g.addColorStop(0,'#2c2f31');g.addColorStop(.5,'#1f2223');g.addColorStop(1,'#25292a');
        ctx.fillStyle=g;ctx.fillRect(0,0,w,h);
        ctx.strokeStyle='#8d9698';ctx.lineWidth=6;ctx.beginPath();ctx.arc(166,168,78,0,2*PI);ctx.stroke();
        ctx.beginPath();for(let i=0;i<14;i++){const a=i*PI/7-half,r=i%2?21:50;ctx.lineTo(166+r*Math.cos(a),168+r*Math.sin(a));}ctx.closePath();ctx.stroke();
        ctx.textAlign='center';ctx.fillStyle='#b9c0c1';ctx.font='600 44px "Segoe UI",sans-serif';ctx.fillText('ستاد عمّان',166,318);ctx.fillText('الدولي',166,372);
        ctx.fillStyle='#858d8f';ctx.font='500 25px "Segoe UI",sans-serif';ctx.fillText('AMMAN',166,424);ctx.fillText('INTERNATIONAL STADIUM',166,458,300);
        ctx.fillStyle='#ffffff0d';ctx.fillRect(330,30,3,h-60);
    });
    const face=keep(new T.MeshBasicMaterial({map:screen})),faceShape=keep(new T.PlaneGeometry(17.7,9.5));
    const media=[...surfaces,...sections.map(g=>g.o)].find(o=>o.source?.stadiumMedia)?.source.stadiumMedia;
    const screens=boards.map(b=>{
        const mesh=new T.Mesh(faceShape,face);
        mesh.position.set(b.x,21.25,b.z);mesh.rotation.y=b.yaw;root.add(mesh);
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

    // ---- floodlight masts
    const lamps=[];
    for(const [x,z,H0] of [[-88.5,-90,44],[90,76.4,46.4],[97,-84,44]]){
        const yaw=Math.atan2(-x,-z),c=Math.cos(yaw),s=Math.sin(yaw),tip=.21;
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
    // Chairs belong to numbered seats only. A section without them sells standing places,
    // unless it is said to be empty or its seats are still to be placed: then its steps stay bare.
    const areas=sections.filter(g=>g.o.points&&!g.chairs.length&&!['EMPTY','SEATED'].includes(g.o.source?.bookingMode));
    const lots=new Map(areas.map(g=>[g,[]]));
    let home;                                       // neighbours nearly always share a section
    if(areas.length)places(p=>{
        const x=X+p.x*S,y=Z+p.z*S;
        if(!home||!inside(home.points,x,y))home=areas.find(g=>inside(g.points,x,y));
        if(home)lots.get(home).push(p);
    },aerial);
    const walkers=[...lots].filter(([,list])=>list.length);
    // General admission: no chairs. The steps are painted in the colour of their section.
    const painted=mesher(1/3),coats=new Map();
    let corners=0;
    const facet=(t,r)=>{                            // on the flat faces of the bowl, which cut the corners of a bend
        const from=Math.floor(t*36+1e-6)/36,f=(t-from)*36;
        if(!bend(Math.floor(t+1e-9))||f<1e-5)return spot(t,r);
        const [x,z]=spot(from,r),[u,w]=spot(from+1/36,r);
        return [x+(u-x)*f,z+(w-z)*f];
    };
    for(const [g,list] of walkers){
        const from=corners,rows=new Map(),hex=new T.Color(g.o.color??blue).getHex(),edge=new T.Color(hex).lerp(new T.Color(white),.42).getHex();
        for(const p of list){if(!rows.has(p.line))rows.set(p.line,[]);rows.get(p.line).push(p);}
        for(const row of rows.values()){
            const p=row[0],q=row.at(-1),{y,tier,row:i}=p,start=tier===1&&!i?.27:-.012,rise=i?[.42,.53,.38][tier]:0;
            const terraced=!tier&&station(p.x,p.z).t>END;
            const deep=d=>(tier===2?BACK:tier===1?UP:terraced?TERRACE:SEAT)+i*ROW+d;
            let stops,place;
            if(tier===2){stops=[q.x+PITCH/2,p.x-PITCH/2].sort((a,b)=>a-b);place=(x,d,h)=>[x,h,-deep(d)];}
            else{
                const r=deep(.74);
                const half=p.half??PITCH/2;
                stops=stopsOf(along(station(p.x,p.z).t,-half,r),along(station(q.x,q.z).t,half,r));
                place=(t,d,h)=>{const [x,z]=facet(t,deep(d));return [x,h,z];};
            }
            for(let k=1;k<stops.length;k++){
                const u=stops[k-1],v=stops[k],wear=.97+.06*(corners*.618%1);
                const strip=(a,h0,b,h1,tone,s0,s1)=>{painted.quad(place(u,a,h0),place(v,a,h0),place(v,b,h1),place(u,b,h1),tone,s0*wear,s0*wear,s1*wear,s1*wear);corners+=4;};
                if(rise)strip(-.012,y-rise,-.012,y+.014,hex,.56,.84);
                strip(start,y+.014,start+.13,y+.014,edge,1.04,1.04);
                strip(start+.13,y+.014,.97,y+.014,hex,1,.86);
            }
        }
        coats.set(g,{from,to:corners,chosen:false});
    }
    const coat=corners?painted.make(matte({...over(1),polygonOffsetFactor:0}),{cast:false}):null;     // a slope factor would show steps through their parapet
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
    for(const [g,list] of walkers){
        const mean=k=>list.reduce((n,p)=>n+p[k],0)/list.length,x=mean('x'),z=mean('z'),off=p=>Math.hypot(p.x-x,p.z-z);
        const p=list.reduce((a,b)=>off(b)<off(a)?b:a),name=String(g.o.name??'').replace(/ *[(][^)]*[)]/g,'').trim(),number=/[0-9]+$/.exec(name)?.[0];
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
    const WIDE=.8125/PITCH;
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
        return m.make(WIDE);
    };
    const fullLounge=lounge(0,[-1,-.93,-.6,0,.6,.93,1],[0,1,2,3,4,5,6,7],[0,1,2,3,4,5,6,7,8,9,10],[[0,0,1],[.010,.012,.95],[.011,.085,.55]]);
    const midLounge=lounge(1,[-1,0,1],[1,3,7],[0,3,5,7,9],[[0,0,.95],[.011,.075,.62]]);
    const farSeat=(()=>{
        const m=modeller(-1),w=PITCH/2+.005,q=([z,y,s],[k,h,t])=>m.patch([[[-w,y,z],[w,y,z]],[[-w,h,k],[w,h,k]]],j=>j?t:s);    // neighbours overlap by a hair
        q([-.42,.04,.24],[-.345,.41,.56]);q([-.345,.425,1.10],[.175,.445,.76]);q([.175,.445,.76],[.275,.912,1.24]);
        return m.make();
    })();
    function shape(parts){
        const pos=[],nor=[],col=[],index=[];
        for(const [corners,normal,shades] of parts){const n=pos.length/3;corners.forEach((c,i)=>{pos.push(...c);nor.push(...normal);col.push(shades[i],shades[i],shades[i]);});index.push(n,n+1,n+2,n,n+2,n+3);}
        const g=keep(new T.BufferGeometry());
        g.setAttribute('position',new T.Float32BufferAttribute(pos,3));g.setAttribute('normal',new T.Float32BufferAttribute(nor,3));g.setAttribute('color',new T.Float32BufferAttribute(col,3));
        g.setAttribute('kind',new T.Float32BufferAttribute(new Float32Array(pos.length/3*2),2));g.setIndex(index);return g;
    }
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
    plastic.customProgramCacheKey=()=>'stadium-shell';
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
    const own=furniture.filter(f=>!f.t.shape&&f.t.seatId!=null).map(({p,t,color})=>{
        const x=(p.x-X)/S,z=(p.y-Z)/S,y=level(x,z),angle=seatYaw(x,z),inVip=z<0&&Math.abs(x)<13.2;
        const hex=color??blue;
        const w=t.renderWidth??t.w;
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
        const vip=list[0].inVip,far=batch(farSeat,list,vip?WIDE:1),pair=[far,batch(vip?midLounge:midSeat,list,1,far)];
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
    blockers.push(bowlMesh,roofMesh,aroundMesh);

    // ---- what is only there for the overview, and what is only there at eye level
    // The surrounding sports district is decorative, outside the picking layer.
    const district=mesher(1/8),trees=[];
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
                    const x=i+1.5,k=z+row*7;
                    district.box(x,-4,k,2,1,4.4,0,[0xdedfd8,0x474e56,0xbab3ac,0x637380,0x813e36][Math.floor(rand()*5)]);
                    district.box(x,-3,k,1.8,.61,2.6,0,0x464e53);
                }
            }
        }
        const fade=ctx.createRadialGradient(0,0,160,0,0,235);
        fade.addColorStop(0,'rgba(240,239,235,0)');fade.addColorStop(1,'#f0efeb');
        ctx.fillStyle=fade;ctx.fillRect(-240,-240,480,480);
    });
    const land=new T.Mesh(keep(new T.PlaneGeometry(480,480).rotateX(-half)),keep(new T.MeshBasicMaterial({map:groundMap})));
    land.position.y=-4.09;root.add(land);
    for(const side of [-1,1]){
        for(let i=-11;i<=11;i++){
            const x=i*8+rand()*3;
            trees.push([x,side>0?108:-114],[x,side*161]);
        }
        for(let i=-10;i<=10;i++){
            trees.push([side*(137+rand()*2),i*6],[side*(160+rand()*5),i*7]);
        }
        for(let i=-2;i<=2;i++){
            const x=i*32,z=side*179,h=6+rand()*6;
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
    const floor=new T.Mesh(keep(new T.PlaneGeometry(900,900).rotateX(-half)),keep(new T.ShadowMaterial({color:0x3f4a5c,opacity:.34})));
    floor.position.y=-4;floor.receiveShadow=true;root.add(floor);
    const soft=picture(512,512,(ctx,w,h)=>{
        const k=w/420,q=([x,z])=>[(x+210)*k,(z+210)*k];
        for(const [blur,alpha] of [[34,.3],[12,.34]]){ctx.save();ctx.shadowColor='rgba(70,76,88,'+alpha+')';ctx.shadowBlur=blur;ctx.shadowOffsetX=w*2;ctx.beginPath();outline.forEach((p,i)=>{const [x,y]=q(p);ctx[i?'lineTo':'moveTo'](x-w*2,y);});ctx.closePath();ctx.fill();ctx.restore();}
    });
    const halo=new T.Mesh(keep(new T.PlaneGeometry(420,420).rotateX(-half)),keep(new T.MeshBasicMaterial({map:soft,transparent:true,depthWrite:false})));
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
    const hallFrame=[...outline.flatMap(([x,z])=>[[x,-4,z],[x,0,z]]),[-88.5,57,-90],[90,59,76.4],[97,57,-84]];
    for(let i=0;i<24;i++){const [x,z]=spot(i/6,OUT);hallFrame.push([x,TOP,z]);}
    const mapFrame=[-1,1].flatMap(s=>[[s*(A+OUT),TOP,-20],[s*(A+OUT),TOP,20],[s*64,22,-REAR],[s*50,TOP,OUT]]);
    const aim=world(0,1.2,0);
    let wasTop=null,wasInside=null,roofOverride=null;
    const roofControl=document.createElement('button');
    roofControl.type='button';
    const arabic=document.documentElement.lang==='ar';
    Object.assign(roofControl.style,{position:'absolute',top:'10px',right:'12px',zIndex:'5',
        background:'#211c29ed',color:'#ffdec0',border:'1px solid #ffffff40',borderRadius:'12px',
        padding:'0 14px',minHeight:'42px',fontSize:'13px',fontWeight:'600',touchAction:'manipulation'});
    function setRoof(visible){
        roofControl.textContent=visible?(arabic?'إخفاء سقف VIP':'Hide VIP roof'):(arabic?'إظهار سقف VIP':'Show VIP roof');
        if(roofMesh.visible===visible)return;
        roofMesh.visible=visible;
        // Raycaster can still hit invisible meshes. Remove the roof from picking too.
        const index=blockers.indexOf(roofMesh);
        if(!visible&&index!==-1)blockers.splice(index,1);
        if(visible&&index===-1)blockers.push(roofMesh);
        renderer.shadowMap.needsUpdate=true;
    }
    for(const type of ['pointerdown','pointermove','pointerup','pointercancel','dblclick'])
        roofControl.addEventListener(type,event=>event.stopPropagation());
    roofControl.onclick=event=>{
        event.stopPropagation();
        roofOverride=!roofMesh.visible;
        setRoof(roofOverride);
        request();
    };
    mountStadiumControl(renderer.domElement.parentElement,roofControl,keep);
    keep({dispose:()=>roofControl.remove()});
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
        aim,ceiling:63*S,depth:H,near:3,fov:24,frame:frameOf(hallFrame,4,-3),topFrame:frameOf(mapFrame,0,-6),
        direction:aspect=>v3(-.598,aspect<1?.8:.464,.654),
        eyes:{seated:1.25*S,standing:1.7*S,fov:58},
        floor:(x,z)=>level((x-X)/S,(z-Z)/S)*S,
        entry:()=>({x:X-44*S,z:Z+35.4*S,yaw:.46,pitch:.05,fov:62}),       // on the grass, in front of the advert panels
        updateDetail,admission
    };
}
