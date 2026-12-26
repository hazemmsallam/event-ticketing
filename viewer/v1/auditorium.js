import * as T from './vendor/three/three.module.min.js';

const half=Math.PI/2;

// Old auditorium drawings stored only occupied rows. When a manual edit has
// removed that pattern, the opposite, exactly mirrored straight wing still
// describes the platform. Never borrow ticket IDs or change the plan's seats.
export function restoreWingSurfaces(groups){
    const wings=groups.filter(g=>!g.o.angle&&!g.o.standKey&&g.tierPlan?.setting==='INDOOR'&&
        g.tierPlan.mode==='TIERED'&&Math.abs(g.tierPlan.angle)===90&&g.points?.length>=10);
    for(const g of wings){
        const plan=g.tierPlan,outline=g.points;
        if(!g.chairs.length||g.balcony&&!g.chairs.some(s=>s.w>g.balcony.pitch))continue;
        if(!g.balcony&&Object.keys(plan.heights||{}).length)continue;
        const twins=wings.filter(other=>other.balcony&&other.tierPlan.angle===-plan.angle&&
            other.tierPlan.base===plan.base&&other.tierPlan.rise===plan.rise&&
            other.points.length===outline.length&&other.points.every((p,j)=>
                p.y===outline[j].y&&p.x+outline[j].x===other.points[0].x+outline[0].x));
        if(twins.length!==1)continue;
        const twin=twins[0],{edges,heights,pitch}=g.balcony??twin.balcony;
        if(!g.balcony&&heights.some((h,i)=>h!==plan.base+i*plan.rise))continue;
        const sum=outline[0].x+twin.points[0].x;
        const mirrored=g.balcony?edges:edges.map(line=>line.map(p=>({x:sum-p.x,y:p.y})));
        const front=mirrored[0],back=mirrored.at(-1);
        if(!front.every((p,i)=>p.y===back[i].y&&back[i].x-p.x===back[0].x-front[0].x&&
            (!i||p.y<front[i-1].y)))continue;
        const step=(back[0].x-front[0].x)/heights.length;
        const rows=g.chairs.map(seat=>{
            const y=g.o.y+seat.y+seat.h/2,x=g.o.x+seat.x+seat.w/2;
            const i=front.findIndex(p=>p.y<=y);
            if(i<1)return null;
            const a=front[i-1],b=front[i],edge=a.x+(b.x-a.x)*(y-a.y)/(b.y-a.y);
            const index=Math.floor((x-edge)/step);
            return {index,center:edge+(index+.5)*step-g.o.x};
        });
        if(rows.some(row=>!row||row.index<0||row.index>=heights.length))continue;
        if(!g.balcony){
            g.balcony={edges:mirrored,heights,pitch};
            g.tiers=twin.tiers.map(t=>({...t,x:sum-t.x,angle:-t.angle}));
        }
        const widths=twin.chairs.map(s=>s.w).sort((a,b)=>a-b);
        const standard=widths[Math.floor(widths.length/2)]??pitch*.8;
        for(const [i,seat] of g.chairs.entries()){
            seat.elevation=heights[rows[i].index];
            if(seat.w>pitch){
                // Keep all four feet on the tread. Picking uses the same centre.
                seat.renderWidth=Math.min(standard,pitch*.8);
                seat.renderCenterX=rows[i].center;
            }
        }
    }
}


// Shared by the V2 editor and the live viewer. All dimensions use layout units.
// Seat parts stay in the caller's seat batches for picking and availability.
export function theatreChair(part,box,soft,fabric,frame){
    for(const side of [-1,1]){
        part(box,frame,side*.41,.28,.06,.062,.55,.37);
        part(soft,frame,side*.46,.63,.025,.1,.12,.78);
    }
    part(soft,fabric,0,.48,-.055,.86,.24,.81);
    part(soft,fabric,0,.86,.345,.935,.99,.195);
    part(soft,fabric,0,.98,.236,.83,.65,.13);
}

// Locate the proscenium on an uninterrupted line through the back of the
// saved stage. Concave stages can have several separate spans on a line.
export function stageSpan(points){
    const ys=points.map(p=>p.y);
    const back=Math.min(...ys),depth=Math.max(...ys)-back;
    let best;
    for(const fraction of [.22,.3,.38]){
        const z=back+depth*fraction,xs=[];
        points.forEach((p,i)=>{
            const q=points[(i+1)%points.length];
            if((p.y>z)!==(q.y>z))xs.push(p.x+(q.x-p.x)*(z-p.y)/(q.y-p.y));
        });
        xs.sort((a,b)=>a-b);
        for(let i=1;i<xs.length;i+=2){
            const width=xs[i]-xs[i-1];
            if(!best||width>best.width)best={x:(xs[i]+xs[i-1])/2,z,width,depth};
        }
    }
    return best;
}

// ---- finishes ----------------------------------------------------------------
// Oak, slats and stone are computed here once per hall, so the auditorium asks
// the server for no pictures. Surfaces are mapped from their world position.
const GRAIN=128,SLAB=256;                     // layout units covered by one repeat

function dice(seed){return ()=>(seed=seed*16807%2147483647)/2147483647;}

// Value noise that repeats after gx by gy cells.
function noise(size,gx,gy,next){
    const grid=Float32Array.from({length:gx*gy},()=>next()*2-1),out=new Float32Array(size*size);
    const ease=t=>t*t*(3-2*t),left=new Uint16Array(size),right=new Uint16Array(size),blend=new Float32Array(size);
    for(let x=0;x<size;x++){
        const u=x*gx/size,i=Math.floor(u);
        left[x]=i;right[x]=(i+1)%gx;blend[x]=ease(u-i);
    }
    for(let y=0,k=0;y<size;y++){
        const v=y*gy/size,j=Math.floor(v),t=ease(v-j),a=j*gx,b=(j+1)%gy*gx;
        for(let x=0;x<size;x++,k++){
            const p=left[x],q=right[x],s=blend[x];
            const u=grid[a+p]+(grid[a+q]-grid[a+p])*s,w=grid[b+p]+(grid[b+q]-grid[b+p])*s;
            out[k]=u+(w-u)*t;
        }
    }
    return out;
}
function texture(keep,data,width,height,{srgb=true,repeat=true,format=T.RGBAFormat,anisotropy=1}={}){
    const map=keep(new T.DataTexture(data,width,height,format));
    map.magFilter=T.LinearFilter;map.minFilter=repeat?T.LinearMipmapLinearFilter:T.LinearFilter;
    map.generateMipmaps=repeat;
    if(repeat)map.wrapS=map.wrapT=T.RepeatWrapping;
    if(srgb)map.colorSpace=T.SRGBColorSpace;
    map.anisotropy=anisotropy;map.needsUpdate=true;
    return map;
}
// Light oak veneer, and the same boards cut into slats.
function oak(keep,anisotropy){
    const size=512,leaf=size/8,next=dice(41),mask=4095;
    // Growth rings: a long line of streaks, looked up sideways and bent by slow noise.
    const raw=Float32Array.from({length:mask+1},()=>next()*2-1),streak=new Float32Array(mask+1);
    for(const [radius,weight] of [[1,.7],[3,.8],[10,.7]]){
        let sum=0;
        for(let i=-radius;i<=radius;i++)sum+=raw[i&mask];
        for(let i=0;i<=mask;i++){
            streak[i]+=weight*sum/Math.sqrt(2*radius+1);
            sum+=raw[i+radius+1&mask]-raw[i-radius&mask];
        }
    }
    const sway=noise(size,8,2,next),cloud=noise(size,5,3,next),pore=noise(size,size/2,16,next);
    const boards=Array.from({length:8},()=>({at:next()*mask,tone:(next()-.5)*.14,figure:next()<.4?3+next()*7:0}));
    const wood=new Uint8Array(size*size*4),slats=new Uint8Array(size*size*4),profile=new Float32Array(16);
    // One slat every 16 pixels: a dark gap, a lit edge, a flat face.
    for(let i=0;i<16;i++)profile[i]=i<5?[.42,.30,.30,.40,.70][i]:i<7?1.03:.97-.012*(i-7);
    for(let y=0,i=0;y<size;y++){
        const wave=Math.cos(y/size*2*Math.PI);
        for(let x=0;x<size;x++,i++){
            const board=boards[x/leaf|0],u=x%leaf,c=2*u/leaf-1;
            const at=board.at+u*1.3+sway[i]*4+board.figure*wave*(1-c*c)+4096;
            const j=Math.floor(at),f=at-j,line=streak[j&mask]*(1-f)+streak[j+1&mask]*f;
            let t=.55+.075*line+.06*cloud[i]+board.tone;
            if(pore[i]>.5)t-=.22*(pore[i]-.5);
            if(u<1)t-=.22;
            t=Math.max(0,Math.min(1,t));
            const r=158+t*62,g=122+t*68,b=84+t*68,k=i*4,s=profile[x&15];
            wood[k]=r;wood[k+1]=g;wood[k+2]=b;slats[k]=r*s;slats[k+1]=g*s;slats[k+2]=b*s;
            wood[k+3]=slats[k+3]=255;
        }
    }
    return {wood:texture(keep,wood,size,size,{anisotropy}),slats:texture(keep,slats,size,size,{anisotropy})};
}
// Honed stone: 32 by 64 slabs in a running bond, each cut from another place.
function stone(keep,anisotropy){
    const size=512,next=dice(77),data=new Uint8Array(size*size*4),mask=size-1;
    const broad=noise(size,7,7,next),cloud=noise(size,19,19,next),mist=noise(size,58,58,next),grit=noise(size,200,200,next);
    const slabs=Array.from({length:32},()=>({x:next()*size|0,y:next()*size|0,tone:(next()-.5)*13,warm:(next()-.5)*4}));
    for(let y=0,i=0;y<size;y++){
        const row=y>>6,shift=(row*52)&mask;
        for(let x=0;x<size;x++,i++){
            const u=x+shift&mask,slab=slabs[row*4+(u>>7)],j=((y+slab.y)&mask)*size+((x+slab.x)&mask);
            const bend=broad[j]+cloud[j]*.45+mist[j]*.18,vein=Math.max(0,1-Math.abs(bend)*13);
            let t=207+slab.tone+11*broad[j]+8*cloud[j]+4*mist[j]+2*grit[i]+10*vein;
            if((y&63)<1||(u&127)<1)t-=24;
            const k=i*4;
            data[k]=t+slab.warm*.4;data[k+1]=t*.96;data[k+2]=t*.905-slab.warm;data[k+3]=255;
        }
    }
    return texture(keep,data,size,size,{anisotropy});
}

// How much open air every spot of the floor plan sees, the warm light it gets
// from the lamps and the spill of the stage. It is a small picture of the plan,
// sampled by all finishes, so distant corners and pits darken by themselves.
function roomLight(keep,{W,H,ceiling,areas,seats,lamps,stage}){
    const cell=Math.max(W,H)/388,gw=Math.ceil(W/cell),gh=Math.ceil(H/cell),height=new Float32Array(gw*gh);
    for(const {points,h} of areas){
        const ys=points.map(p=>p.y),first=Math.max(0,Math.ceil(Math.min(...ys)/cell-.5)),last=Math.min(gh-1,Math.floor(Math.max(...ys)/cell-.5));
        for(let j=first;j<=last;j++){
            const y=(j+.5)*cell,cuts=[];
            points.forEach((p,i)=>{
                const q=points[(i+1)%points.length];
                if(p.y>y!==q.y>y)cuts.push(p.x+(q.x-p.x)*(y-p.y)/(q.y-p.y));
            });
            cuts.sort((a,b)=>a-b);
            for(let i=1;i<cuts.length;i+=2){
                const from=Math.max(0,Math.ceil(cuts[i-1]/cell-.5)),to=Math.min(gw-1,Math.floor(cuts[i]/cell-.5));
                for(let x=from;x<=to;x++)if(height[j*gw+x]<h)height[j*gw+x]=h;
            }
        }
    }
    const at=(x,z)=>{
        const i=Math.floor(x/cell),j=Math.floor(z/cell);
        return i<0||j<0||i>=gw||j>=gh?ceiling*.6:height[j*gw+i];
    };
    const step=cell*2,nw=Math.ceil(gw/2),nh=Math.ceil(gh/2),sky=new Float32Array(nw*nh),warm=new Float32Array(nw*nh);
    const rays=[];
    for(let i=0;i<12;i++)for(const d of [7,16,32,62,118,215,390]){
        const a=(i+(d%2?.5:0))*Math.PI/6;
        rays.push([Math.cos(a)*d,Math.sin(a)*d,d]);
    }
    for(let j=0,k=0;j<nh;j++)for(let i=0;i<nw;i++,k++){
        const x=(i+.5)*step,z=(j+.5)*step,base=at(x,z)+3;
        let open=0;
        for(let r=0;r<rays.length;r+=7){
            let slope=0;
            for(let n=r;n<r+7;n++)slope=Math.max(slope,(at(x+rays[n][0],z+rays[n][1])-base)/rays[n][2]);
            open+=1/(1+slope*slope);
        }
        sky[k]=open/12;
    }
    for(const {path,reach,power,side} of lamps)for(let i=1;i<path.length;i++){
        const a=path[i-1],b=path[i],dx=b.x-a.x,dz=b.y-a.y,len=dx*dx+dz*dz;
        if(len<.01)continue;
        for(let j=Math.max(0,Math.floor((Math.min(a.y,b.y)-reach)/step));j<Math.min(nh,(Math.max(a.y,b.y)+reach)/step);j++)
            for(let n=Math.max(0,Math.floor((Math.min(a.x,b.x)-reach)/step));n<Math.min(nw,(Math.max(a.x,b.x)+reach)/step);n++){
                const x=(n+.5)*step-a.x,z=(j+.5)*step-a.y;
                if(side&&(x*side.x+z*side.y)<0)continue;
                const t=Math.max(0,Math.min(1,(x*dx+z*dz)/len)),d=Math.hypot(x-dx*t,z-dz*t);
                if(d<reach)warm[j*nw+n]=Math.max(warm[j*nw+n],power*(1-d/reach)**2);
            }
    }
    const data=new Uint8Array(nw*nh*4);
    for(let j=0,k=0;j<nh;j++)for(let i=0;i<nw;i++,k++){
        // A small blur hides the direction pattern of the rays.
        let sum=0,count=0;
        for(let v=-1;v<2;v++)for(let u=-1;u<2;u++)if(i+u>=0&&i+u<nw&&j+v>=0&&j+v<nh){sum+=sky[k+u+v*nw];count++;}
        const x=(i+.5)*step,z=(j+.5)*step;
        const d=stage?Math.hypot(Math.max(0,Math.abs(x-stage.x)-stage.width*.36),Math.max(0,z-stage.z)):1e9;
        data[k*4]=255*sum/count;data[k*4+1]=255*Math.min(1,warm[k]);
        data[k*4+2]=stage&&z>stage.z-90?255*Math.exp(-d/stage.reach):0;data[k*4+3]=255*Math.min(1,at(x,z)/ceiling);
    }
    // Soft contact shadows of the chairs, two units per pixel.
    const pixel=2,sw=Math.ceil(W/pixel),sh=Math.ceil(H/pixel),shade=new Uint8Array(sw*sh).fill(255);
    for(const {x,z,w} of seats){
        const r=w*1.08/pixel,cx=x/pixel,cz=z/pixel;
        for(let j=Math.max(0,Math.ceil(cz-r));j<=Math.min(sh-1,cz+r);j++)for(let i=Math.max(0,Math.ceil(cx-r));i<=Math.min(sw-1,cx+r);i++){
            const d=((i-cx)**2+(j-cz)**2)/(r*r);
            if(d<1)shade[j*sw+i]*=1-.55*(1-d)**1.2;
        }
    }
    return {at,field:texture(keep,data,nw,nh,{srgb:false,repeat:false}),
        shade:texture(keep,shade,sw,sh,{srgb:false,repeat:false,format:T.RedFormat})};
}

// One small shader extension for every finish of the hall.
// self: 0 = lit by its place in the plan, 1 = evenly lit (ceiling, curtains).
function paint(material,light,{map,repeat=GRAIN,self=0,sheen=0,gloss=0,contact=true}={}){
    const uniforms={planLight:light.plan,planShade:light.shade,planSize:light.size,planBounce:light.bounce,lampColor:light.lamp,stageColor:light.stage,
        finishMap:{value:map??null},finishRepeat:{value:1/repeat},finishSelf:{value:self},finishSheen:{value:sheen},finishGloss:{value:gloss}};
    material.onBeforeCompile=shader=>{
        Object.assign(shader.uniforms,uniforms);
        shader.vertexShader=shader.vertexShader.replace('#include <common>',`#include <common>
attribute float glow;varying vec3 vPlace;varying vec3 vFace;varying float vGlow;`)
            .replace('#include <begin_vertex>',`#include <begin_vertex>
vec4 place=vec4(transformed,1.);vec3 face=objectNormal;
#ifdef USE_INSTANCING
place=instanceMatrix*place;
mat3 turn=mat3(instanceMatrix);
face=turn*(face/vec3(dot(turn[0],turn[0]),dot(turn[1],turn[1]),dot(turn[2],turn[2])));
#endif
vPlace=(modelMatrix*place).xyz;vFace=mat3(modelMatrix)*face;vGlow=glow;`);
        shader.fragmentShader=shader.fragmentShader.replace('#include <common>',`#include <common>
uniform sampler2D planLight;uniform sampler2D planShade;uniform sampler2D finishMap;uniform vec3 planSize;uniform vec3 planBounce;
uniform vec3 lampColor;uniform vec3 stageColor;uniform float finishRepeat;uniform float finishSelf;uniform float finishSheen;uniform float finishGloss;
varying vec3 vPlace;varying vec3 vFace;varying float vGlow;`)
            .replace('#include <color_fragment>',`#include <color_fragment>
vec3 facing=normalize(vFace);
#ifdef FINISH_MAP
vec3 side=abs(facing);
vec2 spot=side.y>.6?vPlace.xz:side.x>side.z?vPlace.zy:vPlace.xy;
diffuseColor.rgb*=texture2D(finishMap,spot*finishRepeat).rgb;
#endif`)
            .replace('#include <aomap_fragment>',`
vec4 plan=texture2D(planLight,(vPlace.xz+facing.xz*9.)/planSize.xz);
// A wall sees more open air the higher it rises above the floor in front of it.
float open=mix(1.-(1.-plan.r)*exp(-max(0.,vPlace.y-plan.a*planSize.y)/75.),1.,finishSelf);
plan.gb*=1.-finishSelf;
float tight=1.;
#ifdef FINISH_CONTACT
tight=mix(1.,texture2D(planShade,vPlace.xz/planSize.xz).r,clamp(facing.y,0.,1.)*(1.-finishSelf));
#endif
float rim=1.-clamp(dot(normal,normalize(vViewPosition)),0.,1.);
reflectedLight.indirectDiffuse*=mix(planBounce,vec3(1.),open)*(1.+finishSheen*rim*rim);
reflectedLight.indirectDiffuse+=BRDF_Lambert(diffuseColor.rgb)*(lampColor*(plan.g+vGlow)+stageColor*plan.b);
reflectedLight.indirectDiffuse*=tight;
reflectedLight.directDiffuse*=mix(1.,tight,.75);
totalEmissiveRadiance+=finishGloss*(.04+.6*rim*rim*rim*rim*rim)*open*tight*vec3(1.,.97,.92);`);
    };
    material.defines={...material.defines,...(map&&{FINISH_MAP:1}),...(contact&&{FINISH_CONTACT:1})};
    material.customProgramCacheKey=()=>'auditorium'+(map?1:0)+(contact?1:0);
    return material;
}

// Flat pieces with a tint and a share of lamp light in every corner. Each piece
// names the direction it faces, so all of them can be drawn single sided.
function sheet(){
    const P=[],N=[],C=[],G=[],I=[];
    return {
        get size(){return I.length;},
        quad(corners,facing,tint,glow=0,normals){
            const [a,b,,d]=corners,base=P.length/3;
            const ux=b[0]-a[0],uy=b[1]-a[1],uz=b[2]-a[2],vx=d[0]-a[0],vy=d[1]-a[1],vz=d[2]-a[2];
            let x=uy*vz-uz*vy,y=uz*vx-ux*vz,z=ux*vy-uy*vx;
            const size=Math.hypot(x,y,z);
            if(size<1e-6)return;
            const flip=x*facing[0]+y*facing[1]+z*facing[2]<0?-1:1;
            x*=flip/size;y*=flip/size;z*=flip/size;
            for(let i=0;i<4;i++){
                const shade=Array.isArray(tint[0])?tint[i]:tint;
                P.push(...corners[i]);N.push(...normals?.[i]??[x,y,z]);C.push(shade[0],shade[1],shade[2]);
                G.push(Array.isArray(glow)?glow[i]:glow);
            }
            if(flip>0)I.push(base,base+1,base+2,base,base+2,base+3);
            else I.push(base,base+2,base+1,base,base+3,base+2);
        },
        geometry(){
            const g=new T.BufferGeometry();
            g.setAttribute('position',new T.Float32BufferAttribute(P,3));
            g.setAttribute('normal',new T.Float32BufferAttribute(N,3));
            g.setAttribute('color',new T.Float32BufferAttribute(C,3));
            g.setAttribute('glow',new T.Float32BufferAttribute(G,1));
            g.setIndex(I);
            return g;
        }
    };
}
const scale=(tint,k)=>[tint[0]*k,tint[1]*k,tint[2]*k];
const linear=hex=>new T.Color(hex).toArray();

// ---- stands ------------------------------------------------------------------
// White banks for the saved rows, with stone treads and lit aisle steps. They keep
// the elevations of the plan, only the finish differs from the generic balconies.
function buildStands(groups,look,ground){
    const bands=groups.map(g=>g.balcony).filter(Boolean);
    if(!bands.length)return null;
    const body=sheet(),floor=sheet(),leds=sheet(),{white,cream,paving,step,trim,edge,lamp}=look;
    const gap=(a,b)=>Math.hypot(a.x-b.x,a.y-b.y);
    const mix=(a,b,t)=>({x:a.x+(b.x-a.x)*t,y:a.y+(b.y-a.y)*t});
    const at=(p,h)=>[p.x,h,p.y],UP=[0,1,0];
    // Horizontal direction from one path to another, averaged at every point.
    const towards=(from,to)=>from.map((p,i)=>{
        const a=from[Math.max(0,i-1)],b=from[Math.min(from.length-1,i+1)],q=to[i]??to.at(-1);
        let x=b.y-a.y,y=a.x-b.x;
        const l=Math.hypot(x,y)||1;
        if(x*(q.x-p.x)+y*(q.y-p.y)<0){x=-x;y=-y;}
        return {x:x/l,y:y/l};
    });
    const shift=(path,dirs,d)=>path.map((p,i)=>({x:p.x+dirs[i].x*d,y:p.y+dirs[i].y*d}));
    // A level strip between two paths; tint and light may differ front and back.
    function flat(target,a,b,h,tint,glow=0){
        const t=Array.isArray(tint[0])?tint:[tint,tint],g=Array.isArray(glow)?glow:[glow,glow];
        for(let i=1;i<a.length;i++)target.quad([at(a[i-1],h),at(a[i],h),at(b[i],h),at(b[i-1],h)],UP,
            [t[0],t[0],t[1],t[1]],[g[0],g[0],g[1],g[1]]);
    }
    // stops: [height, shade, lamp light], from bottom to top
    function wall(path,dirs,stops,tint=white){
        const n=dirs.map(d=>[d.x,0,d.y]);
        for(let s=1;s<stops.length;s++){
            const [y0,k0,g0]=stops[s-1],[y1,k1,g1]=stops[s];
            if(y1-y0<.02)continue;
            const low=scale(tint,k0),high=scale(tint,k1);
            for(let i=1;i<path.length;i++)body.quad([at(path[i-1],y0),at(path[i],y0),at(path[i],y1),at(path[i-1],y1)],n[i],
                [low,low,high,high],[g0,g0,g1,g1],[n[i-1],n[i],n[i],n[i-1]]);
        }
    }
    function line(path,dirs,low,high,out=.12,bright=1){
        const p=shift(path,dirs,out),c=scale(lamp,bright);
        for(let i=1;i<p.length;i++)leds.quad([at(p[i-1],low),at(p[i],low),at(p[i],high),at(p[i-1],high)],[dirs[i].x,0,dirs[i].y],c);
    }
    function nose(a,b,back,backB,h){           // the lit edge of a step
        const u=mix(a,back,Math.min(.5,1.3/(gap(a,back)||1))),v=mix(b,backB,Math.min(.5,1.3/(gap(b,backB)||1)));
        leds.quad([at(a,h+.16),at(b,h+.16),at(v,h+.16),at(u,h+.16)],UP,lamp);
    }
    const lamps=[],areas=[];
    for(const band of bands){
        const {edges,heights,pitch}=band,terrace=band.admission&&edges[0].length===2;
        const stalls=!terrace&&heights[0]<=pitch*.25,last=heights.length-1;
        const out=towards(edges[0],edges[1]).map(d=>({x:-d.x,y:-d.y})),rear=towards(edges.at(-1),edges.at(-2)).map(d=>({x:-d.x,y:-d.y}));
        for(const [i,h] of heights.entries()){
            const front=edges[i],back=edges[i+1],low=heights[i-1]??0,face=towards(front,back).map(d=>({x:-d.x,y:-d.y}));
            areas.push({points:[...front,...[...back].reverse()],h});
            if(stalls){
                flat(floor,front,back,h,paving);
                wall(front,face,[[low,.8,0],[h,1,0]],cream);
            }else{
                const heel=front.map((p,j)=>mix(p,back[j],.7));
                flat(terrace?floor:body,front,heel,h,terrace?paving:cream);
                flat(terrace?floor:body,heel,back,h,[terrace?paving:cream,scale(terrace?paving:cream,i<last?.66:.9)]);
                if(i||terrace)wall(front,face,terrace?[[low,.48,0],[low+(h-low)*.5,.62,0],[h,.76,0]]:[[low,.52,0],[low+(h-low)*.5,.74,0],[h,.92,0]],terrace?cream:white);
            }
            for(const side of [0,-1]){          // end walls of the bank
                const p=front.at(side),q=back.at(side),inner=front.at(side?-2:1);
                const n=[p.x-inner.x,0,p.y-inner.y],knee=Math.min(h,40);
                for(const [y0,k0,y1,k1] of [[0,.72,knee,.96],[knee,.96,h,1]])if(y1-y0>.02)
                    body.quad([at(p,y0),at(q,y0),at(q,y1),at(p,y1)],n,[scale(white,k0),scale(white,k0),scale(white,k1),scale(white,k1)]);
            }
            if(terrace){                        // the centre aisle of the standing terrace
                const l=mix(front[0],front[1],.48),r=mix(front[0],front[1],.52),l2=mix(back[0],back[1],.48),r2=mix(back[0],back[1],.52);
                // A darker edge keeps the levels readable from behind and above.
                flat(body,front,front.map((p,j)=>mix(p,back[j],.09)),h+.05,scale(cream,.56));
                body.quad([at(l,h+.1),at(r,h+.1),at(r2,h+.1),at(l2,h+.1)],UP,[step,step,scale(step,.7),scale(step,.7)]);
                nose(l,r,l2,r2,h+.05);
            }
        }
        const top=heights[last],foot=heights[0];
        if(!stalls&&!terrace&&foot>pitch*.5){
            // The front of a balcony: a lit wall, a fascia above it and a slim metal rail.
            const rim=foot+pitch*.28,middle=edges[0][edges[0].length>>1],d=out[edges[0].length>>1];
            const base=Math.min(foot-4,ground?.(middle.x+d.x*7,middle.y+d.y*7)??0),open=rim-base;
            const inside=out.map(v=>({x:-v.x,y:-v.y})),cap=shift(edges[0],out,1.9),lip=shift(edges[0],inside,1.5);
            if(open>30){
                const led=rim-Math.min(19,open*.36),fall=Math.min(led-base,46);
                wall(edges[0],out,[[0,.72,0],[Math.max(0,led-fall),.9,.01],[led-fall*.5,1,.07],[led-fall*.2,1,.24],[led-2,1,.85]]);
                line(edges[0],out,led-2,led-.5);
                flat(body,edges[0],cap,led-.5,scale(white,.5));
                wall(cap,out,[[led-.5,.86,.05],[rim,1,0]]);
                lamps.push({path:shift(edges[0],out,4),reach:46,power:.16,side:d});
            }else{
                wall(edges[0],out,[[0,.72,0],[foot*.6,.95,0],[rim-1.2,1,0]],trim);
                flat(body,edges[0],cap,rim,trim);
                wall(cap,out,[[rim-1.2,1,.2],[rim,1,.2]],trim);
            }
            flat(body,cap,lip,rim+.05,edge,.1);
            wall(lip,inside,[[foot,.75,0],[rim,.95,0]]);
        }else if(!terrace&&!stalls)wall(edges[0],out,[[0,.72,0],[foot,.95,0]],trim);
        // The outer wall follows the last row down to the floor.
        wall(edges.at(-1),rear,stalls?[[0,.8,0],[top,1,0]]:[[0,.98,0],[Math.min(top*.4,16),1.1,0],[Math.min(top*.8,60),1.18,0],[top,1.18,0]],stalls?cream:white);
        if(!stalls)flat(body,shift(edges.at(-1),rear,-1.4),edges.at(-1),top+.12,edge,.05);
    }
    const landingFrom=new Map();
    for(const a of bands)for(const b of bands){
        const last=a.edges.at(-1),first=b.edges[0];
        if(a.heights.at(-1)<b.heights[0]&&last.length===first.length&&
            last.every((p,j)=>gap(p,first[j])>.25*a.pitch&&gap(p,first[j])<2.25*a.pitch)){
            const h=a.heights.at(-1);
            flat(floor,last,first,h,[paving,scale(paving,.8)]);
            areas.push({points:[...last,...[...first].reverse()],h});
            for(const side of [0,-1]){
                const p=last.at(side),q=first.at(side),inner=last.at(side?-2:1);
                body.quad([at(p,0),at(q,0),at(q,h),at(p,h)],[p.x-inner.x,0,p.y-inner.y],[scale(white,.72),scale(white,.72),white,white]);
            }
            landingFrom.set(b,a);
        }
    }
    const wing=band=>band.edges.every(path=>path[0].y-path.at(-1).y>Math.abs(path[0].x-path.at(-1).x));
    // Aisles between two banks, exactly where the generic balconies join them.
    for(const a of bands)for(const b of bands){
        if(a===b)continue;
        const near=(x,y)=>gap(x,y)>.25*a.pitch&&gap(x,y)<2.25*a.pitch;
        const count=Math.min(a.heights.length,b.heights.length);
        if(a.edges[0].length===2||b.edges[0].length===2||a.heights.slice(0,count).some((h,i)=>h!==b.heights[i])||
            !a.edges.slice(0,count+1).every((e,i)=>near(e.at(-1),b.edges[i][0])))continue;
        const continuous=wing(a)&&wing(b)&&a.heights.length===b.heights.length,stalls=a.heights[0]<=a.pitch*.25;
        const below=landingFrom.get(a),other=landingFrom.get(b);
        const up=(p,q)=>[p.x-q.x,0,p.y-q.y];
        const riser=(p,q,low,high,n)=>{if(high-low>.02)body.quad([at(p,low),at(q,low),at(q,high),at(p,high)],n,
            [scale(stalls?cream:step,.62),scale(stalls?cream:step,.62),scale(stalls?cream:step,.86),scale(stalls?cream:step,.86)]);};
        const plate=(p,q,r,s,h)=>{
            const t=stalls?paving:step;
            (stalls?floor:body).quad([at(p,h),at(q,h),at(r,h),at(s,h)],UP,[t,t,scale(t,stalls?1:.74),scale(t,stalls?1:.74)],stalls?0:[.1,.1,0,0]);
            areas.push({points:[p,q,r,s],h});
        };
        let previous=0;
        if(below&&other&&below.heights.at(-1)===other.heights.at(-1)){
            previous=below.heights.at(-1);
            plate(below.edges.at(-1).at(-1),other.edges.at(-1)[0],b.edges[0][0],a.edges[0].at(-1),previous);
        }
        for(const [i,h] of a.heights.slice(0,count).entries()){
            const l=a.edges[i].at(-1),r=b.edges[i][0],x=a.edges[i+1].at(-1),y=b.edges[i+1][0];
            const steps=continuous||h-previous<=2?1:i===0?Math.min(5,Math.max(2,Math.ceil((h-previous)/(a.pitch*.32)))):2;
            for(let j=0;j<steps;j++){
                const t=j/steps,next=(j+1)/steps,high=previous+(h-previous)*next;
                const u=mix(l,x,t),v=mix(r,y,t),w=mix(r,y,next),z=mix(l,x,next);
                riser(u,v,previous+(h-previous)*t,high,up(u,z));
                plate(u,v,w,z,high);
                if(!stalls)nose(u,v,z,w,high);
            }
            previous=h;
            if(i===count-1)body.quad([at(x,0),at(y,0),at(y,h),at(x,h)],up(x,l),[white,white,scale(white,1.18),scale(white,1.18)]);
        }
    }
    return {body,floor,leds,lamps,areas};
}

// A raised rectangular gallery behind three seating banks, flanked by two
// split wings. Work in distances from the respective side wall. Never infer
// the venue from an event ID, a section name or a particular seat count.
function auditoriumRoutes(groups,W,H,ceiling){
    const bands=groups.filter(g=>g.balcony);
    // Identify physical banks by their edges, independently of what is sold.
    const terraces=bands.filter(g=>g.balcony.edges[0].length===2);
    if(terraces.length!==1)return null;
    const terrace=terraces[0].balcony;
    const {edges,heights,pitch}=terrace,[a,b]=edges[0],end=edges.at(-1)[0].y;
    const near=(u,v)=>Math.abs(u-v)<1;
    if(pitch<8||heights.length<2||b.x-a.x<8*pitch||heights[0]<8||
        !edges.every(([l,r],i)=>near(l.x,a.x)&&near(r.x,b.x)&&near(l.y,r.y)&&near(l.y,a.y+i*pitch))||
        end+2*pitch>H||heights[0]+100>=ceiling)return null;
    const middle=(a.x+b.x)/2;
    const span=path=>[Math.min(...path.map(p=>p.x)),Math.max(...path.map(p=>p.x))];
    const alongWall=g=>g.balcony.edges.every(e=>e[0].y-e.at(-1).y>Math.abs(e[0].x-e.at(-1).x));
    const banks=bands.filter(g=>g!==terraces[0]&&!alongWall(g));
    const last=g=>g.balcony.edges.at(-1);
    const centre=banks.filter(g=>{
        const [l,r]=span(last(g));
        return l<middle&&middle<r;
    }).sort((g,h)=>last(h)[0].y-last(g)[0].y)[0];
    if(!centre||!last(centre).every(p=>p.y<a.y&&p.y>a.y-4*pitch)||
        centre.balcony.heights.at(-1)>heights[0])return null;
    const boxSpan=span(last(centre));
    const approach=centre.balcony.heights.length===1&&banks.find(g=>g!==centre&&
        span(last(g)).every((x,i)=>near(x,boxSpan[i]))&&g.balcony.heights.at(-1)<centre.balcony.heights[0]&&
        last(g).every(p=>p.y<centre.balcony.edges[0][0].y&&p.y>centre.balcony.edges[0][0].y-3*pitch));
    const used=new Set([terraces[0],centre]);
    const sides=[];
    for(const left of [true,false]){
        const X=x=>left?x:W-x;
        const edge=X(left?a.x:b.x);
        const outer=edge-Math.min(48,2.55*pitch);
        const inward=path=>path.map(p=>({x:X(p.x),z:p.y})).sort((p,q)=>p.x-q.x);
        const bank=banks.find(g=>g!==centre&&near(inward(last(g))[0].x,edge)&&
            last(g).every(p=>p.y<a.y&&p.y>a.y-6*pitch));
        if(!bank||outer<90||bank.balcony.heights.at(-1)>heights[0])return null;
        const wings=bands.filter(g=>alongWall(g)&&
            last(g)[0].y>g.balcony.edges[0][0].y+pitch&&
            g.balcony.edges.every(e=>X(e[0].x)<edge&&e[0].y>e.at(-1).y))
            .sort((g,h)=>last(g)[0].y-last(h)[0].y);
        if(wings.length!==2)return null;
        const [lower,upper]=wings;
        const rear=inward(last(bank)),tip=last(lower)[0],toe=upper.balcony.edges[0][0];
        const landing=Math.max(a.y-51,last(upper)[0].y+3);
        const branch=X(toe.x)+10;
        if(landing>a.y-30||landing<=rear[0].z||toe.y<=tip.y||toe.y>=landing||
            outer-branch<22||X(tip.x)>outer||X(last(upper)[0].x)<38||
            ![lower,upper].every(wing=>wing.balcony.edges.every((e,i,all)=>!i||e[0].y>all[i-1][0].y))||
            rear.at(-1).x>=inward(last(centre))[0].x)return null;
        used.add(bank);used.add(lower);used.add(upper);
        sides.push({left,X,edge,outer,rear,landing,bank:bank.balcony,
            lower:lower.balcony,upper:upper.balcony,centre:inward(last(centre))[0]});
    }
    // Keep a hand-edited aisle free of scenery if another group occupies it.
    if(groups.some(g=>!used.has(g)&&g.points?.some(p=>p.y>=Math.min(...sides.map(s=>s.landing)))))return null;
    return {terrace,sides,centreHeight:centre.balcony.heights.at(-1),
        boxBank:approach?centre.balcony:null,approach:approach?.balcony};
}

// Circulation is scenery. Only the saved seats and the original GA polygon
// participate in booking. The walk camera reads the same tread elevations.
export function buildAuditoriumAccess({scene,keep,box,groups,W,H,ceiling,appearance={},blockers,shell}){
    const routes=auditoriumRoutes(groups,W,H,ceiling);
    if(!routes)return null;
    const {terrace,sides,centreHeight,boxBank,approach}=routes;
    const z0=terrace.edges[0][0].y,z1=terrace.edges.at(-1)[0].y;
    const base=terrace.heights[0],top=terrace.heights.at(-1);
    const look=shell?.look??palette(appearance);
    const ink=c=>new T.Color(...c),white=ink(look.white),cream=ink(look.cream),step=ink(look.step),oak=ink(look.door),pale=ink(look.trim);
    const brass=ink(look.edge),rail=ink(look.metal),dark=ink(look.dark),light='light';
    const parts=[],glowing=[],floor=[],pose=new T.Object3D(),up=new T.Vector3(0,1,0);
    function piece(x,y,z,w,h,d,color){
        pose.position.set(x,y,z);pose.scale.set(w,h,d);pose.quaternion.identity();
        pose.updateMatrix();(color===light?glowing:parts).push([pose.matrix.clone(),color]);
    }
    function guard(x,z,y,u,v,h,height=19.5){
        const a=new T.Vector3(x,y,z),b=new T.Vector3(u,h,v),axis=b.clone().sub(a);
        const length=axis.length(),count=Math.ceil(length/36);
        if(length<.01)return;
        for(let i=0;i<=count;i++){
            const p=a.clone().lerp(b,i/count);
            piece(p.x,p.y+height/2-.65,p.z,1.2,height+2,1.2,rail);
        }
        pose.quaternion.setFromUnitVectors(up,axis.normalize());
        for(const [dy,size,color] of [[height,1.7,brass],[4,.8,rail],[height*.56,.8,rail]]){
            pose.position.lerpVectors(a,b,.5);pose.position.y+=dy;
            pose.scale.set(size,length,size);pose.updateMatrix();parts.push([pose.matrix.clone(),color]);
        }
    }
    function deck(x,u,z,v,y,color=white,top=cream){
        const width=Math.abs(u-x),mid=(x+u)/2;
        if(width<.1||v<=z||y<=0)return;
        floor.push({l:Math.min(x,u),r:Math.max(x,u),z,v,y});
        if(y>2.5)piece(mid,(y-2.5)/2,(z+v)/2,width,y-2.5,v-z,color);
        piece(mid,y-1.25,(z+v)/2,width,2.5,v-z,top);
    }
    function door({X,left},z,y){
        // The return wall and bronze-lined double doors mark each side entrance.
        const cx=X(19),face=left?1:-1;
        function p(a,b,s,w,h,d,c){piece(cx+face*a,y+b,z+s,w,h,d,c)}
        p(0,47,0,10,94,128,oak);
        p(1,94,0,16,3,131,pale);
        p(2,96,0,19,2,132,brass);
        p(6,34,0,4,68,62,dark);
        for(const dir of [-1,1]){
            p(9,32,14.5*dir,4,64,28,pale);
            for(const i of [17,48])p(11.2,i,14.5*dir,1,24,22,oak);
            p(12,36,3.5*dir,1.8,14,1.4,brass);
            p(8,35,34*dir,10,70,5,oak);
            p(13,35,32*dir,2,70,1.7,brass);
            p(7,42,50*dir,6,25,4,rail);
            p(10,43,50*dir,4,20,3,light);
            p(10,54,50*dir,5,1.8,5,brass);
            p(10,32,50*dir,5,1.8,5,brass);
        }
        p(9,69,0,12,4,78,oak);p(10,67,0,12,1.8,65,light);
        p(6,81,0,3,18,85,brass);p(8,81,0,3,16.5,83,rail);
        if(typeof document==='undefined')return;
        const sign=left?'LEFT WING':'RIGHT WING';
        const c=document.createElement('canvas');c.width=600;c.height=112;
        const ctx=c.getContext('2d');if(!ctx)return;
        ctx.fillStyle='#d9c8ad';ctx.fillRect(0,0,600,112);
        ctx.fillStyle='#4c342a';ctx.font='bold 55px Arial';ctx.textAlign='center';ctx.fillText(sign,300,76);
        const tex=keep(new T.CanvasTexture(c));tex.colorSpace=T.SRGBColorSpace;
        const panel=new T.Mesh(keep(new T.PlaneGeometry(81,15.2)),keep(new T.MeshBasicMaterial({map:tex})));
        panel.rotation.y=face*Math.PI/2;panel.position.set(cx+face*10,y+81,z);scene.add(panel);
    }
    for(const side of sides){
        const {X,edge,outer,rear,bank,upper,lower,landing,centre}=side;
        function fence(x,z,y,u,v,h){guard(X(x),z,y,X(u),v,h);}
        function tread(l,r,z,v,y){
            if(v<=z||r<=l||y<1)return;
            deck(X(l),X(r),z,v,y,white,step);
            piece(X((l+r)/2),y+.1,z+.8,r-l,.3,1.5,light);
        }
        function steps(l,r,z,v,from,to){
            const n=Math.max(1,Math.ceil(Math.abs(to-from)/5.5));
            const dz=(v-z)/n;
            for(let i=0;i<n;i++)tread(l,r,z+i*dz,z+(i+1)*dz,from+(to-from)*(i+1)/n);
        }

        // Half-steps alongside each standing level, ending at a shared rear landing.
        terrace.heights.forEach((height,i)=>{
            const z=terrace.edges[i][0].y,v=terrace.edges[i+1][0].y;
            const next=terrace.heights[i+1]??height;
            tread(outer,edge,z,(z+v)/2,height);
            tread(outer,edge,(z+v)/2,v,(height+next)/2);
            piece(X(outer-.4),base*.44,(z+v)/2,.9,base*.87,1.5,white);
        });
        fence(outer+2,z0,base,outer+2,z1,top);
        fence(edge-2,z0+6,base,edge-2,z1-10,top);

        const wingEnd=upper.edges.at(-1)[0];
        deck(X(10),X(edge),landing,z0,base);
        door(side,(landing+z0)/2,base);
        fence(30,landing+2,base,X(wingEnd.x)+3,landing+2,base);
        fence(28,z0-1,base,outer+1,z0-1,base);
        for(let x=32;x<outer-8;x+=27)piece(X(x),base*.495,z0+.4,1.1,base-4,1.2,white);

        // Keep the single straight access stair completely outside the curved
        // wings. Its constant width is limited by the closest saved row end.
        const rim=[lower,upper].flatMap(({edges,heights})=>edges.map((path,i)=>({
            x:X(path[0].x),z:path[0].y,h:Math.min(base,heights[Math.max(0,i-1)])
        })));
        const inner=Math.max(edge-2*terrace.pitch,...rim.map(p=>p.x));
        const start=Math.min(...bank.edges[0].map(p=>p.y)),first=bank.heights[0];
        if(edge-inner>=8){
            const dz=Math.min(2*terrace.pitch,start*.1);
            steps(inner,edge,start-1.5*dz,start-.5*dz,0,first);
            deck(X(inner),X(edge),start-.5*dz,start,first);
            steps(inner,edge,start,landing,first,base);
            // The low return follows the changing outer edge of each bank.
            // It terminates flush with the entrance; no flight crosses a wing.
            rim.push({x:rim.at(-1).x,z:landing,h:base});
            for(let i=1;i<rim.length;i++){
                const a=rim[i-1],b=rim[i];
                const n=Math.max(1,Math.ceil(Math.abs(b.x-a.x)/3));
                for(let j=0;j<n;j++){
                    const t=j/n,u=(j+1)/n;
                    const x=a.x+(b.x-a.x)*t;
                    deck(X(x),X(inner),a.z+(b.z-a.z)*t,a.z+(b.z-a.z)*u,a.h+(b.h-a.h)*t);
                }
                fence(inner-1,a.z,a.h,inner-1,b.z,b.h);
            }
        }


        // Bridge the tapered gap behind the last seated row to the terrace.
        const rearHeight=bank.heights.at(-1),join=rear.at(-1).z+(z0-rear.at(-1).z)*.1;
        for(let i=1;i<rear.length;i++){
            const a=rear[i-1],b=rear[i];
            const cuts=Math.max(1,Math.ceil((b.x-a.x)/5));
            for(let k=0;k<cuts;k++){
                const x=a.x+(b.x-a.x)*k/cuts;
                deck(X(x),X(x+(b.x-a.x)/cuts),a.z+(b.z-a.z)*k/cuts,join,rearHeight);
            }
            fence(a.x,a.z+2,rearHeight,b.x,b.z+2,rearHeight);
        }
        // From the shorter centre stand, two flights rise to open side
        // landings at box floor height, then continue to the rear gallery.
        if(boxBank){
            const x=rear.at(-1).x,end=rear.at(-1).z;
            const landingZ=approach.edges.at(-1).at(side.left?0:-1).y;
            const shoulder=bank.edges[approach.heights.length]?.at(side.left?-1:0);
            const start=Math.min(landingZ,shoulder?.y??landingZ);
            const front=boxBank.edges[0][0].y,depth=centre.z-front;
            const entry=front+depth*.25,exit=front+depth*.75;
            if(x<centre.x&&start<entry&&exit<end&&centreHeight<=rearHeight){
                steps(x,centre.x,start,entry,approach.heights.at(-1),centreHeight);
                deck(X(x),X(centre.x),entry,exit,centreHeight);
                steps(x,centre.x,exit,end,centreHeight,rearHeight);
            }
        }

        deck(X(rear.at(-1).x),X(centre.x),rear.at(-1).z,join,rearHeight);
        steps(edge,centre.x,join,z0,rearHeight,base);
    }
    const [l,r]=sides;
    if(boxBank){
        // A shallow white screen and a quarter-depth canopy sit behind the
        // row. Keep both side entrances and the overhead picking area clear.
        const x=l.centre.x,u=r.X(r.centre.x),mid=(x+u)/2,width=u-x;
        const back=l.centre.z,depth=back-boxBank.edges[0][0].y;
        const canopy=depth/4,height=Math.min(40,ceiling-centreHeight-8),roof=centreHeight+height;
        const planks=Math.max(1,Math.round(width/8)),pitch=width/planks;
        const shades=[1,.985,1.01,.99,1.005].map(k=>ink(scale(look.white,k)));
        piece(mid,roof-height/2,back-1.5,width,height,2.8,white);
        for(let i=0;i<planks;i++){
            const centre=x+(i+.5)*pitch;
            piece(centre,roof-height/2,back-3.25,pitch-.24,height-1,.72,shades[i%shades.length]);
        }
        for(const side of [x+1.5,u-1.5]){
            piece(side,roof-height/2,back-canopy*.5,3,height,canopy,white);
            piece(side,roof-height/2,back-canopy,1.4,height,.4,brass);
        }
        piece(mid,centreHeight+2.5,back-4,width,5,1.8,pale);
        piece(mid,centreHeight+5,back-4.7,width,.65,.85,brass);
        piece(mid,roof-2,back-5,width,3,3.5,white);
        piece(mid,roof-.55,back-6,width,.8,1.4,brass);
        piece(mid,roof+1,back-canopy/2,width+4,2.2,canopy,white);
        piece(mid,roof+2.35,back-canopy/2,width+5,.8,canopy+.5,brass);
        piece(mid,roof+2.93,back-canopy/2,width+3,.65,canopy,white);
        piece(mid,roof+.1,back-canopy,width+5,3.1,1.45,pale);
        piece(mid,roof-.97,back-canopy-.73,width+5,.65,.42,brass);
        piece(mid,roof-1.15,back-canopy+1.3,width-5,.45,1,light);
        for(let i=-2;i<=2;i++){
            piece(mid+i*width/5,roof-.4,back-canopy*.72,4.4,1,3.1,rail);
            piece(mid+i*width/5,roof-.99,back-canopy*.72,3.5,.35,2.5,light);
        }
    }

    const n=Math.max(1,Math.ceil((base-centreHeight)/5.5));
    const dz=(z0-l.centre.z)/n;
    for(let i=0;i<n;i++)deck(l.centre.x,r.X(r.centre.x),l.centre.z+i*dz,l.centre.z+(i+1)*dz,
        centreHeight+(base-centreHeight)*(i+1)/n);

    const left=l.outer,right=r.X(r.outer),back=Math.min(H-12,z1+62);
    deck(left,right,z1,back,top);
    for(const x of [left+2,right-2])guard(x,z1,top,x,back-3,top);
    guard(left+2,back-3,top,right-2,back-3,top);
    guard(l.edge+2,z1+1,top,r.X(r.edge)-2,z1+1,top,15);
    for(let x=left+9;x<right;x+=28)piece(x,top/2,back+.3,1,top-11,1,cream);
    piece((left+right)/2,top-10,back+.4,right-left,2.1,1.8,pale);
    piece((left+right)/2,top-4,back+.4,right-left,1.4,2,brass);

    const mesh=keep(new T.InstancedMesh(box,shell?.boards??keep(new T.MeshStandardMaterial({roughness:.74})),parts.length));
    mesh.name='Auditorium access';
    parts.forEach(([matrix,color],i)=>{
        mesh.setMatrixAt(i,matrix);
        mesh.setColorAt(i,color);
    });
    mesh.castShadow=mesh.receiveShadow=true;
    scene.add(mesh);
    blockers?.push(mesh);
    const lines=keep(new T.InstancedMesh(box,shell?.lit??keep(new T.MeshBasicMaterial({color:look.glow})),glowing.length));
    lines.name='Auditorium step lights';
    glowing.forEach(([matrix],i)=>lines.setMatrixAt(i,matrix));
    scene.add(lines);
    shell?.occupy(floor);
    return (x,z)=>{
        let height=0;
        for(const p of floor)if(x>=p.l&&x<=p.r&&z>=p.z&&z<=p.v)height=Math.max(height,p.y);
        return height;
    };
}

// ---- palette -----------------------------------------------------------------
// Linear tints: white plaster, honed stone and pale metal, with oak kept for the
// walls. A saved finish colours all of them; metal, lamps and curtains are its own.
function palette({finish,metal,lighting,night}={}){
    const wash=(tint,hex,k)=>finish?tint.map((v,i)=>v*linear(hex)[i]/k):tint;
    const wall=t=>wash(t,finish?.wall,.8),ground=t=>wash(t,finish?.trim,.92);
    return {
        white:wall([.785,.755,.71]),cream:ground([.80,.73,.63]),paving:ground([1.34,1.35,1.33]),slab:ground([.88,.84,.80]),
        step:ground([.90,.765,.59]),trim:wall([.66,.49,.315]),door:wall([.47,.305,.175]),oak:[1.08,1.07,1.12],
        edge:metal?linear(metal).map(v=>v*1.1):[.64,.47,.27],metal:metal?linear(metal).map(v=>v*.7):[.47,.35,.20],
        dark:[.035,.031,.029],cap:wall([.885,.87,.825]),
        lamp:linear(lighting?.lamp??0xffe3b4),glow:lighting?.lamp??0xffe3b4,night
    };
}

function box8(s,x0,x1,y0,y1,z0,z1,tint,glow=0,skip=''){
    const dark=scale(tint,.7);
    if(!skip.includes('f'))s.quad([[x0,y0,z1],[x1,y0,z1],[x1,y1,z1],[x0,y1,z1]],[0,0,1],[dark,dark,tint,tint],glow);
    if(!skip.includes('b'))s.quad([[x0,y0,z0],[x1,y0,z0],[x1,y1,z0],[x0,y1,z0]],[0,0,-1],[dark,dark,tint,tint],glow);
    if(!skip.includes('l'))s.quad([[x0,y0,z0],[x0,y0,z1],[x0,y1,z1],[x0,y1,z0]],[-1,0,0],[dark,dark,tint,tint],glow);
    if(!skip.includes('r'))s.quad([[x1,y0,z0],[x1,y0,z1],[x1,y1,z1],[x1,y1,z0]],[1,0,0],[dark,dark,tint,tint],glow);
    if(!skip.includes('t'))s.quad([[x0,y1,z0],[x1,y1,z0],[x1,y1,z1],[x0,y1,z1]],[0,1,0],tint,glow);
    if(skip.includes('u'))s.quad([[x0,y0,z0],[x1,y0,z0],[x1,y0,z1],[x0,y0,z1]],[0,-1,0],dark,glow);
}
function can(s,x,z,y0,y1,r,tint,n=8){           // a small lamp housing
    for(let i=0;i<n;i++){
        const a=i/n*2*Math.PI,b=(i+1)/n*2*Math.PI,m=(a+b)/2;
        s.quad([[x+Math.cos(a)*r,y0,z+Math.sin(a)*r],[x+Math.cos(b)*r,y0,z+Math.sin(b)*r],
            [x+Math.cos(b)*r*.8,y1,z+Math.sin(b)*r*.8],[x+Math.cos(a)*r*.8,y1,z+Math.sin(a)*r*.8]],[Math.cos(m),0,Math.sin(m)],tint);
    }
}
// A plane cut into a grid, so lamp light can fade smoothly across it.
function pane(target,cuts,levels,place,facing,tint,glow=()=>0){
    for(let i=1;i<cuts.length;i++){
        const u=cuts[i-1],v=cuts[i],p=levels(u),q=levels(v);
        for(let r=1;r<p.length;r++)target.quad([place(u,p[r-1]),place(v,q[r-1]),place(v,q[r]),place(u,p[r])],facing,tint,
            [glow(u,p[r-1]),glow(v,q[r-1]),glow(v,q[r]),glow(u,p[r])]);
    }
}
const between=(list,from,to)=>[...new Set([from,...list.filter(v=>v>from+.5&&v<to-.5),to])].sort((a,b)=>a-b);

function bytes(text){
    const raw=atob(text),out=new Uint8Array(raw.length);
    for(let i=0;i<raw.length;i++)out[i]=raw.charCodeAt(i);
    return out;
}
function chairPart(name,group){
    const {s,p,n,c,i}=chairKit[name][group],g=new T.BufferGeometry();
    g.setAttribute('position',new T.BufferAttribute(Float32Array.from(new Int16Array(bytes(p).buffer),v=>v/32767*s),3));
    g.setAttribute('normal',new T.BufferAttribute(Float32Array.from(new Int8Array(bytes(n).buffer),v=>v/127),3));
    g.setAttribute('color',new T.BufferAttribute(Float32Array.from(bytes(c),v=>(v/255)**2.2),3));
    g.setIndex(new T.BufferAttribute(new Uint16Array(bytes(i).buffer),1));
    return g;
}
// Section colours stay recognisable, but read as deep velvet instead of paint.
export function velvet(color){
    const c=new T.Color(color),{h,s}=c.getHSL({},T.SRGBColorSpace),wine=new T.Color(0x90243b);
    const red=s>.15&&(h>.86||h<.03);
    return red?c.lerp(wine,.8):c.multiplyScalar(.85);
}

export function auditoriumShell({scene,keep,walls,box,plane,cylinder,add,material,W,H,ceiling,groups,appearance={},renderer}){
    const aniso=Math.min(8,renderer?.capabilities.getMaxAnisotropy()??1),power=appearance.intensity??1;
    const look=palette(appearance),stain=appearance.finish?.wood??0xffffff,routes=auditoriumRoutes(groups,W,H,ceiling);
    const light={plan:{value:null},shade:{value:null},size:{value:new T.Vector3(W,ceiling,H)},bounce:{value:new T.Vector3(.47,.425,.37)},
        lamp:{value:new T.Color().setRGB(1,.73,.44).multiply(new T.Color(appearance.lighting?.lamp??0xffffff)).multiplyScalar(2.1*power)},
        stage:{value:new T.Color(1,.9,.76).multiplyScalar(.28*power)}};
    const {wood:grain,slats:ribs}=oak(keep,aniso),paving=stone(keep,aniso);
    const lambert=(options,extra)=>paint(keep(new T.MeshLambertMaterial({shadowSide:T.DoubleSide,...options})),light,extra);
    const wood=lambert({color:stain,vertexColors:true},{map:grain,contact:false}),slats=lambert({color:stain,vertexColors:true},{map:ribs,contact:false});
    const mineral=lambert({vertexColors:true},{map:paving,repeat:SLAB,gloss:.10}),plaster=lambert({vertexColors:true});
    const boards=lambert({});
    const lit=keep(new T.MeshBasicMaterial({color:look.glow,toneMapped:false}));
    const lines=keep(new T.MeshBasicMaterial({vertexColors:true,toneMapped:false}));
    const C=ceiling,LED=C*.62,areas=[],lamps=[],seats=[],pools=[];
    let stageSpot=null;
    const body=sheet(),timber=sheet(),ribbed=sheet(),leds=sheet(),solid=sheet();
    function mesh(s,mat,parent=scene,shadow=true){
        const m=new T.Mesh(keep(s.geometry()),mat);
        m.castShadow=shadow;m.receiveShadow=mat!==lines;
        if(s.size)parent.add(m);
        return m;
    }

    // White panels between oak posts, a line of light all around and an oak foot.
    // Each wall stays one group so orbiting past it hides it.
    function wall(x,z,length,angle,nx,nz){
        const root=new T.Group(),s=angle?-nx:-nz,face=s*5,back=-s*4,n=[0,0,s],a=-length/2,b=length/2,foot=C*.165,fit=Math.min(1,length/1200);
        root.position.set(x,0,z);root.rotation.y=angle;
        const white=sheet(),oaks=sheet(),slim=sheet(),strip=sheet(),cap=sheet(),on=(u,y,d=0)=>[u,y,face+s*d];
        // A side entrance always gets its own post; the others keep an even rhythm.
        const door=routes&&(routes.sides[0].landing+routes.terrace.edges[0][0].y)/2;
        const posts=(angle?[[H/2-(door??H*.745),(door?134:80)*fit],[0,56*fit],[H*.3,88*fit]]:[-.321,-.107,.107,.321].map(f=>[f*length,68*fit]))
            .map(([c,w])=>({l:c-w/2,r:c+w/2})).sort((p,q)=>p.l-q.l);
        const glow=(u,y)=>{
            const d=y-LED;
            let g=d>0?1.05*Math.exp(-d/5)+.42*Math.exp(-d/17)+.07*Math.exp(-d/60):.55*Math.exp(d/4)+.16*Math.exp(d/18);
            for(const p of posts){const e=Math.max(0,p.l-u,u-p.r);g+=.62*Math.exp(-e/4)+.24*Math.exp(-e/14);}
            return g;
        };
        const end=86*fit,bays=posts.map((p,i)=>[i?posts[i-1].r:a,p.l]).concat([[posts.at(-1).r,b]]);
        for(const [l,r] of bays){
            if(r-l<4)continue;
            const spread=[3,8,18,40].flatMap(d=>[...(l>a?[l+d]:[]),...(r<b?[r-d]:[])]);
            const l2=l===a?Math.min(r,a+end):l,r2=r===b?Math.max(l2,b-end):r;
            pane(white,between(spread,l,r),()=>[LED+.8,LED+4,LED+10,LED+22,LED+48,C-2],on,n,look.white,glow);
            if(r2-l2>4)pane(white,between(spread,l2,r2),()=>[foot,LED-34,LED-15,LED-7,LED-4.2],on,n,look.white,glow);
            for(const [p,q] of [[l,l2],[r2,r]])if(q-p>1)pane(slim,[p,q],()=>[foot,LED-15,LED-4.2],on,n,look.oak,glow);
            pane(oaks,between(spread,l,r),()=>[0,12,foot],on,n,look.oak,(u,y)=>glow(u,y)*.6);
            const lip=(u,y)=>on(u,y,.5);
            pane(oaks,[l,r],()=>[LED-4.2,LED-1.8],lip,n,scale(look.oak,.9),()=>.5);
            oaks.quad([on(l,foot),on(r,foot),on(r,foot,.8),on(l,foot,.8)],[0,1,0],scale(look.oak,1.1));
            strip.quad([on(l,LED-1.8,.5),on(r,LED-1.8,.5),on(r,LED+.8,.5),on(l,LED+.8,.5)],n,look.lamp);
            // Panel joints, and one group of three fine grooves in the wide bays.
            const count=Math.max(1,Math.round((r-l)/105)),joints=[];
            for(let i=1;i<count;i++)joints.push([l+(r-l)*i/count,1.8]);
            if(r-l>180)for(const d of [-5,0,5])joints.push([l+(r-l)*(1-.36/count)+d,1.4]);
            for(const [u,w] of joints)for(const [y0,y1] of [[foot,LED-4.2],[LED+.8,C-2]])if(y0>foot||u>l2+2&&u<r2-2)
                white.quad([on(u-w/2,y0,.12),on(u+w/2,y0,.12),on(u+w/2,y1,.12),on(u-w/2,y1,.12)],n,scale(look.white,.80),glow(u,y0>foot?y0+30:y0)*.4);
        }
        for(const {l,r} of posts){
            const d=3.4;
            pane(oaks,[l,r],()=>[0,LED-20,LED+30,C-1],(u,y)=>on(u,y,d),n,look.oak,()=>.03);
            for(const [u,v,k] of [[l,l-1.9,-1],[r,r+1.9,1]]){
                oaks.quad([on(u,0),on(u,0,d),on(u,C-1,d),on(u,C-1)],[k,0,0],look.oak,.8);
                strip.quad([on(u,0,.3),on(v,0,.3),on(v,C-2,.3),on(u,C-2,.3)],n,look.lamp);
            }
            oaks.quad([on(l,C-1),on(r,C-1),on(r,C-1,d),on(l,C-1,d)],[0,1,0],look.oak);
        }
        const inner=face+s*.9;
        cap.quad([[a-4,C+1,inner],[b+4,C+1,inner],[b+4,C+1,back],[a-4,C+1,back]],[0,1,0],look.cap);
        cap.quad([[a,C-2,inner],[b,C-2,inner],[b,C+1,inner],[a,C+1,inner]],n,scale(look.white,.82));
        for(const [u,d] of [[a-4,-1],[b+4,1]])cap.quad([[u,-11,inner],[u,-11,back],[u,C+1,back],[u,C+1,inner]],[d,0,0],look.white);
        // The wood is always the second child: a saved finish stains it.
        mesh(white,plaster,root,false);mesh(oaks,wood,root,false);mesh(slim,slats,root,false);mesh(strip,lines,root,false);mesh(cap,plaster,root,false);
        scene.add(root);walls.push({mesh:root,x:nx,z:nz});
    }
    wall(W/2,0,W,0,0,-1);wall(W/2,H,W,0,0,1);
    wall(0,H/2,H,Math.PI/2,-1,0);wall(W,H/2,H,Math.PI/2,1,0);
    for(const path of [[{x:0,y:0},{x:W,y:0}],[{x:0,y:H},{x:W,y:H}],[{x:0,y:0},{x:0,y:H}],[{x:W,y:0},{x:W,y:H}]])lamps.push({path,reach:80,power:.07});

    // The stone slab on a pale table top with one soft shadow.
    solid.quad([[-4,0,-4],[W+4,0,-4],[W+4,0,H+4],[-4,0,H+4]],[0,1,0],look.slab);
    box8(solid,-4,W+4,-11,0,-4,H+4,scale(look.slab,1.05),0,'t');
    function table(){
        const n=160,span=[-W*.9,-H*.9,W*2.8,H*2.8],data=new Uint8Array(n*n*4),night=appearance.night;
        const paper=night?[22,25,34]:[241,240,236],soft=(d,r)=>.5+.5*Math.tanh(d/r);
        for(let j=0,k=0;j<n;j++)for(let i=0;i<n;i++,k+=4){
            const x=span[0]+(i+.5)/n*span[2],z=span[1]+(j+.5)/n*span[3];
            const near=Math.hypot(Math.max(0,-x,x-W),Math.max(0,-z,z-H));
            const cast=(lx,lz,r)=>soft(x-lx,r)*soft(W+lx-x,r)*soft(z-lz,r)*soft(H+lz-z,r);
            const shade=1-.12*cast(W*.10,-H*.03,W*.06)-.09*Math.exp(-near/(W*.03))-.07*cast(W*.05,0,W*.18);
            data[k]=paper[0]*shade;data[k+1]=paper[1]*shade;data[k+2]=paper[2]*(shade-.012*(1-shade));data[k+3]=255;
        }
        const map=texture(keep,data,n,n,{repeat:false}),top=new T.Mesh(plane,keep(new T.MeshBasicMaterial({map,toneMapped:false})));
        // The picture's first row is the far edge of the plan.
        top.position.set(span[0]+span[2]/2,-11.2,span[1]+span[3]/2);top.scale.set(span[2],1,-span[3]);
        top.material.side=T.DoubleSide;
        scene.add(top);scene.background=new T.Color().setRGB(...paper.map(v=>v/255),T.SRGBColorSpace);
    }
    if(renderer)table();

    // Brighter paving fills the stalls, up to the banks that stand around them.
    const bands=groups.map(g=>g.balcony).filter(Boolean);
    const flat=bands.filter(b=>!b.admission&&b.heights[0]<=b.pitch*.25),raised=bands.filter(b=>!flat.includes(b)&&!(b.admission&&b.edges[0].length===2));
    function stalls(front){
        const points=flat.flatMap(b=>b.edges.flat());
        if(!points.length)return;
        const xs=points.map(p=>p.x),ys=points.map(p=>p.y),x0=Math.min(...xs),x1=Math.max(...xs),z1=Math.max(...ys),margin=2*flat[0].pitch;
        const fronts=raised.map(b=>b.edges[0]),left=fronts.filter(e=>e.every(p=>p.x<x0+margin)),right=fronts.filter(e=>e.every(p=>p.x>x1-margin));
        const rear=fronts.filter(e=>e.every(p=>p.y>z1-margin)),near=rear.length?Math.min(...rear.map(e=>Math.min(...e.map(p=>p.y)))):0;
        const l=left.length?Math.max(...left.map(e=>Math.min(...e.map(p=>p.x)))):Math.max(8,x0-margin);
        const r=right.length?Math.min(...right.map(e=>Math.max(...e.map(p=>p.x)))):Math.min(W-8,x1+margin);
        const end=rear.length?Math.max(...rear.filter(e=>Math.min(...e.map(p=>p.y))<near+6*flat[0].pitch).flat().map(p=>p.y))+4:Math.min(H-8,z1+margin);
        solid.quad([[l,.35,front],[r,.35,front],[r,.35,end],[l,.35,end]],[0,1,0],look.paving);
    }

    // Low walls behind the last row of the stalls.
    for(const b of flat){
        const back=b.edges.at(-1),base=b.heights.at(-1),h=b.pitch*.62;
        if(b.heights.length<2)continue;
        for(let i=1;i<back.length;i++){
            const p=back[i-1],q=back[i],dx=q.x-p.x,dz=q.y-p.y,l=Math.hypot(dx,dz)||1,nx=-dz/l,nz=dx/l,s=nz<0?-1:1,o=1.1;
            const A=(e,k,y)=>[e.x+nx*k,y,e.y+nz*k],dark=scale(look.white,.8);
            body.quad([A(p,o*s,0),A(q,o*s,0),A(q,o*s,base+h),A(p,o*s,base+h)],[nx*s,0,nz*s],[dark,dark,look.white,look.white]);
            body.quad([A(p,-o*s,base),A(q,-o*s,base),A(q,-o*s,base+h),A(p,-o*s,base+h)],[-nx*s,0,-nz*s],[dark,dark,look.white,look.white]);
            body.quad([A(p,1.5,base+h),A(q,1.5,base+h),A(q,-1.5,base+h),A(p,-1.5,base+h)],[0,1,0],look.trim,.05);
        }
    }

    // Seen only from inside: a white ceiling, small lamps and three sound reflectors.
    const soffit=new T.Group();
    scene.add(soffit);
    function top(){
        const roof=sheet(),glowing=sheet();
        roof.quad([[0,C,0],[W,C,0],[W,C,H],[0,C,H]],[0,-1,0],scale(look.white,1.32),.12);
        const nx=Math.max(3,Math.min(16,Math.round(W/150))),nz=Math.max(2,Math.min(10,Math.round(H/165)));
        for(let j=0;j<nz;j++){
            const z=(j+.5)*H/nz;
            for(let i=0;i<nx;i++){
                const x=(i+.5)*W/nx;
                roof.quad([[x-7,C-.3,z-7],[x+7,C-.3,z-7],[x+7,C-.3,z+7],[x-7,C-.3,z+7]],[0,-1,0],scale(look.white,.5));
                glowing.quad([[x-4.4,C-.5,z-4.4],[x+4.4,C-.5,z-4.4],[x+4.4,C-.5,z+4.4],[x-4.4,C-.5,z+4.4]],[0,-1,0],look.lamp);
            }
            if(j)for(const d of [-1.1,1.1])roof.quad([[0,C-.3,j*H/nz+d*1.6-.6],[W,C-.3,j*H/nz+d*1.6-.6],[W,C-.3,j*H/nz+d*1.6+.6],[0,C-.3,j*H/nz+d*1.6+.6]],[0,-1,0],scale(look.white,.62));
        }
        if(stageSpot)for(let k=0;k<3;k++){
            const half=stageSpot.width*(.62-.05*k),z=stageSpot.z+110+k*118,depth=66,n=14,y=u=>C-24-k*3-22*u*u;
            for(let i=0;i<n;i++){
                const u=i/n*2-1,v=(i+1)/n*2-1,x=stageSpot.x,p=[x+u*half,y(u)],q=[x+v*half,y(v)];
                roof.quad([[...p,z],[...q,z],[...q,z+depth],[...p,z+depth]],[0,-1,0],look.cap,[.05,.05,.32,.32]);
                roof.quad([[...p,z+depth],[...q,z+depth],[q[0],q[1]+5,z+depth],[p[0],p[1]+5,z+depth]],[0,0,1],look.cap,.1);
                glowing.quad([[p[0],p[1]-.2,z+depth],[q[0],q[1]-.2,z+depth],[q[0],q[1]+1.1,z+depth+.2],[p[0],p[1]+1.1,z+depth+.2]],[0,0,1],look.lamp);
            }
        }
        mesh(roof,lambert({vertexColors:true},{self:1,contact:false}),soffit,false);mesh(glowing,lines,soffit,false);
    }

    function drape(x,z,y,width,height,color,folds,{front=T.DoubleSide,low=0,high=0,columns=0}={}){
        const geo=keep(new T.PlaneGeometry(width,height,folds*8,6)),pos=geo.attributes.position,tone=[],glow=[];
        const deep=Math.min(3.1,width/folds*.22);
        for(let i=0;i<pos.count;i++){
            const u=pos.getX(i)/width+.5,v=pos.getY(i)/height,wave=Math.sin(u*folds*2*Math.PI);
            pos.setZ(i,wave*deep*(1-.15*v));
            const k=(.42+.58*(.5+.5*wave)**.8)*(.72+.28*(v+.5));
            tone.push(k,k,k);
            const beam=columns?.35+.65*Math.max(0,Math.cos(u*columns*2*Math.PI))**2:1;
            glow.push(low*beam*Math.max(0,.5-v)**2.4+high*Math.max(0,.5+v)**3);
        }
        geo.computeVertexNormals();
        // One-sided cloth is flat behind its shading, so no fold shows from the back.
        if(front!==T.DoubleSide)for(let i=0;i<pos.count;i++)pos.setZ(i,0);
        geo.setAttribute('color',new T.Float32BufferAttribute(tone,3));
        geo.setAttribute('glow',new T.Float32BufferAttribute(glow,1));
        const cloth=paint(keep(new T.MeshStandardMaterial({color,roughness:.97,side:front,vertexColors:true})),light,{sheen:.7,self:.55,contact:false});
        const m=new T.Mesh(geo,cloth);
        m.position.set(x,y,z);m.receiveShadow=true;scene.add(m);
    }

    function stage(points){
        const span=stageSpan(points);
        if(!span)return;
        const {x,z,width:w,depth}=span,h=Math.min(C-36,w*.44);
        const portal=z+Math.min(depth*.44,w*.155);
        // Keep the backdrop local to the stage when it is surrounded by seats.
        const endStage=portal<H*.2&&!groups.some(g=>g.chairs.some(c=>g.o.y+c.y<portal));
        stalls(endStage?portal-6:Math.max(8,z));
        if(h<20){top();return new T.Vector3(x,28,z);}
        const opening=w*.72,reveal=endStage?Math.min(w*.47,W*.2):0;
        // The upstage curtain is set back from two velvet legs and a flown header.
        drape(x,z,24+h*.5,w,h,appearance.stage?.curtain??0x252329,56,{front:T.FrontSide,low:4,columns:7});
        const wing=Math.max(0,Math.min(reveal,x-w/2,W-x-w/2)),a=w*.45,k=w*.575,b=w/2+wing,fall=Math.min(C*.2,Math.max(0,b-k)*.27);
        const ridge=u=>C-(b>k?fall*Math.max(0,Math.abs(u)-k)/(b-k):0),head=24+h;
        stageSpot={x,z:portal,width:w};
        for(const sign of [-1,1])drape(x+sign*(opening*.5+w*.043),portal-2,24+h*.5,w*.094,h,appearance.stage?.legs??0x6a1633,8,{high:.35});
        if(endStage){
            // A white wall with an oak frame around the opening: a wide architrave, a
            // line of light, a slim post and a second line, the same on both faces.
            const thick=12,rear=portal-thick,wide=wing>90,p1=wide?a+w*.158:b,p2=p1+w*.086,E=look.oak;
            for(const [zz,n] of [[portal,1],[rear,-1]]){
                const N=[0,0,n],on=d=>(u,y)=>[x+u,y,zz+d*n];
                const top=u=>ridge(u)-8,rows=u=>[0,30,top(u)-46,top(u)-16,top(u)-5,top(u)];
                const wash=(u,y)=>n>0?.5*Math.exp(-(top(u)-y)/7)+.2*Math.exp(-(top(u)-y)/26):.03;
                const side=(u,y)=>wash(u,y)+(wide?.5*Math.exp(-Math.abs(Math.abs(u)-p2)/5)+.22*Math.exp(-Math.abs(Math.abs(u)-p2)/18):0);
                for(const sign of [-1,1]){
                    const cuts=(from,to,list=[])=>between([...list,k],from,to).map(u=>u*sign);
                    pane(timber,cuts(a,p1),rows,on(3),N,E,wash);
                    if(wide){
                        pane(timber,cuts(p1+2.2,p2),rows,on(1),N,E,(u,y)=>wash(u,y)+.12);
                        for(const u of [p1,p2])leds.quad([on(.3)(u*sign,.4),on(.3)((u+2.2)*sign,.4),on(.3)((u+2.2)*sign,top(u+2.2)),on(.3)(u*sign,top(u))],N,look.lamp);
                        timber.quad([on(.3)(p1*sign,0),on(3)(p1*sign,0),on(3)(p1*sign,top(p1)),on(.3)(p1*sign,top(p1))],[sign,0,0],E,.9);
                        timber.quad([on(.3)(p2*sign,0),on(1)(p2*sign,0),on(1)(p2*sign,top(p2)),on(.3)(p2*sign,top(p2))],[sign,0,0],E,.9);
                        pane(body,cuts(p2+2.2,b,[p2+6,p2+14,p2+32]),u=>[24,...rows(u).slice(1)],on(0),N,look.white,side);
                        pane(timber,cuts(p2+2.2,b),()=>[0,24],on(.4),N,E,(u,y)=>side(u,y)*.6);
                        for(let i=1;i<3;i++){
                            const u=p2+(b-p2)*i/3;
                            body.quad([on(.12)((u-.9)*sign,24),on(.12)((u+.9)*sign,24),on(.12)((u+.9)*sign,top(u+.9)),on(.12)((u-.9)*sign,top(u-.9))],N,scale(look.white,.80));
                        }
                    }
                }
                const over=u=>[head-4,head+(C-head)*.4,top(u)-16,top(u)-5,top(u)];
                pane(timber,[-a,0,a],over,on(3),N,E,wash);
                if(n>0){
                    const rim=b>k?[-b,-k,k,b]:[-b,b];
                    for(let i=1;i<rim.length;i++)leds.quad([on(3.2)(rim[i-1],top(rim[i-1])-1.4),on(3.2)(rim[i],top(rim[i])-1.4),on(3.2)(rim[i],top(rim[i])),on(3.2)(rim[i-1],top(rim[i-1]))],N,look.lamp);
                }
                if(wide&&n>0)for(const sign of [-1,1]){             // side doors, in the same oak
                    const c=sign*(w/2+22),plate=(l,r,y0,y1,d,tint,glow=0,target=body)=>target.quad([on(d)(c+l,y0),on(d)(c+r,y0),on(d)(c+r,y1),on(d)(c+l,y1)],N,tint,glow);
                    plate(-19,19,.4,64,3.2,scale(look.door,.5));plate(-17,-.4,.4,62,3.5,E,0,timber);plate(.4,17,.4,62,3.5,E,0,timber);
                    for(const d of [-3.4,2.2])plate(d,d+1.2,24,36,3.9,look.edge);
                    leds.quad([on(3.5)(c-7,67),on(3.5)(c+7,67),on(3.5)(c+7,70),on(3.5)(c-7,70)],N,look.lamp);
                }
            }
            for(const sign of [-1,1]){
                timber.quad([[x+sign*a,24,rear-3],[x+sign*a,24,portal+3],[x+sign*a,head,portal+3],[x+sign*a,head,rear-3]],[-sign,0,0],scale(E,.85));
                body.quad([[x+sign*b,0,rear],[x+sign*b,0,portal],[x+sign*b,ridge(b),portal],[x+sign*b,ridge(b),rear]],[sign,0,0],[scale(look.white,.8),scale(look.white,.8),look.white,look.white]);
            }
            timber.quad([[x-a,head-4,rear-3],[x+a,head-4,rear-3],[x+a,head-4,portal+3],[x-a,head-4,portal+3]],[0,-1,0],scale(E,.7));
            // The white coping follows the sloping shoulders.
            const f=portal+13,r=rear-13,path=b>k?[-b-5,-k,k,b+5]:[-b-5,b+5],c=look.cap;
            for(let i=1;i<path.length;i++){
                const u=path[i-1],v=path[i],p=ridge(u),q=ridge(v);
                body.quad([[x+u,p+9,r],[x+v,q+9,r],[x+v,q+9,f],[x+u,p+9,f]],[0,1,0],c);
                for(const [zz,n] of [[f,1],[r,-1]])body.quad([[x+u,p-7,zz],[x+v,q-7,zz],[x+v,q+9,zz],[x+u,p+9,zz]],[0,0,n],c);
                for(const [z0,z1] of [[portal,f],[r,rear]])body.quad([[x+u,p-7,z0],[x+v,q-7,z0],[x+v,q-7,z1],[x+u,p-7,z1]],[0,-1,0],scale(c,.8),z0===portal?.3:0);
            }
            for(const [u,d] of [[-b-5,-1],[b+5,1]])body.quad([[x+u,ridge(u)-7,r],[x+u,ridge(u)-7,f],[x+u,ridge(u)+9,f],[x+u,ridge(u)+9,r]],[d,0,0],c);
            areas.push({points:[{x:x-b,y:rear},{x:x-a,y:rear},{x:x-a,y:portal},{x:x-b,y:portal}],h:C*.8},{points:[{x:x+a,y:rear},{x:x+b,y:rear},{x:x+b,y:portal},{x:x+a,y:portal}],h:C*.8});
        }
        // The front edge of the drawn stage sets the depth of each stair.
        for(const sign of [-1,1]){
            const u=x+sign*w*.302,stairWidth=Math.min(43,w*.09);
            let front=-Infinity;
            for(let i=0;i<points.length;i++){
                const p=points[i],q=points[(i+1)%points.length];
                if((p.x>u)!==(q.x>u))front=Math.max(front,p.y+(q.y-p.y)*(u-p.x)/(q.x-p.x));
            }
            if(!endStage||w<250||!Number.isFinite(front)||front+32>=H||
                groups.some(g=>g.o.kind!=='stage'&&g.points.some(p=>Math.abs(p.x-u)<stairWidth&&p.y>front&&p.y<front+33)))continue;
            for(let i=0;i<4;i++){
                const foot=front+i*7,level=20-i*5;
                box8(body,u-stairWidth/2,u+stairWidth/2,0,level,foot-5,foot+5,look.step,.04,'b');
                leds.quad([[u-stairWidth/2,level+.2,foot+3.8],[u+stairWidth/2,level+.2,foot+3.8],[u+stairWidth/2,level+.2,foot+5],[u-stairWidth/2,level+.2,foot+5]],[0,1,0],look.lamp);
                areas.push({points:[{x:u-stairWidth/2,y:foot-5},{x:u+stairWidth/2,y:foot-5},{x:u+stairWidth/2,y:foot+5},{x:u-stairWidth/2,y:foot+5}],h:level});
                for(const side of [-1,1]){
                    const xx=u+side*stairWidth*.49;
                    box8(body,xx-.5,xx+.5,level,level+16,foot-.5,foot+.5,look.metal);
                    if(i)body.quad([[xx-.8,level+21,foot-7],[xx+.8,level+21,foot-7],[xx+.8,level+16,foot],[xx-.8,level+16,foot]],[0,1,.6],look.edge,.05);
                }
            }
            box8(body,x+sign*w*.16-8,x+sign*w*.16+8,24,33,front-13,front-5,look.dark);
        }
        drape(x,portal+4,24+h*.924,opening+w*.18,h*.152,appearance.stage?.header??0x761c3a,40,{high:.3});
        const rig=24+h*.75;
        for(const y of [rig,rig+9])box8(body,x-opening/2,x+opening/2,y-.9,y+.9,portal-19,portal-16,look.dark,0,'u');
        for(let i=0;i<19;i++){
            const u=x+opening*((i+.5)/19-.5);
            box8(body,u-.8,u+.8,rig,rig+9,portal-18.3,portal-16.7,look.dark);
            can(body,u,portal-17.5,rig-11,rig-1,3.6,look.dark);
            leds.quad([[u-2.6,rig-10.8,portal-20],[u+2.6,rig-10.8,portal-20],[u+2.6,rig-10.8,portal-15],[u-2.6,rig-10.8,portal-15]],[0,-1,0],look.lamp);
        }
        for(let i=0;i<5;i++)pools.push([x+opening*(i-2)*.19,24.7,z+(portal-z)*.5,150,.03]);
        for(const u of [-.22,0,.22])pools.push([x+w*u,24.6,portal-8,300,.010]);
        top();
        return new T.Vector3(x,24+h*.23,portal+depth*.19);
    }
    // Black lacquer boards, a pale apron and a line of light under the lip.
    function deck(points){
        const apron=sheet(),h=24,shape=new T.Shape(points.map(v=>new T.Vector2(v.x,-v.y)));
        const area=points.reduce((n,p,i)=>{const q=points[(i+1)%points.length];return n+p.x*q.y-q.x*p.y;},0)>0?1:-1;
        const colour=appearance.stage?.deck!=null?linear(appearance.stage.deck).map(v=>v*.6):[.024,.0215,.0195];
        points.forEach((p,i)=>{
            const q=points[(i+1)%points.length],n=[(q.y-p.y)*area,0,(p.x-q.x)*area],l=Math.hypot(n[0],n[2])||1;
            const at=(e,y,d=0)=>[e.x+n[0]/l*d,y,e.y+n[2]/l*d];
            for(const [y0,k0,g0,y1,k1,g1] of [[0,.72,0,12,.95,.06],[12,.95,.06,18.4,1,.75]])apron.quad([at(p,y0),at(q,y0),at(q,y1),at(p,y1)],n,
                [scale(look.trim,k0),scale(look.trim,k0),scale(look.trim,k1),scale(look.trim,k1)],[g0,g0,g1,g1]);
            leds.quad([at(p,18.4,.1),at(q,18.4,.1),at(q,19.8,.1),at(p,19.8,.1)],n,look.lamp);
            apron.quad([at(p,19.8,1.6),at(q,19.8,1.6),at(q,h,1.6),at(p,h,1.6)],n,scale(look.trim,1.1));
            apron.quad([at(p,19.8),at(q,19.8),at(q,19.8,1.6),at(p,19.8,1.6)],[0,-1,0],scale(look.trim,.6));
            apron.quad([at(p,h,1.6),at(q,h,1.6),at(q,h,-1.6),at(p,h,-1.6)],[0,1,0],look.trim);
        });
        areas.push({points,h});
        lamps.push({path:[...points,points[0]],reach:40,power:.14});
        const geo=keep(new T.ShapeGeometry(shape).rotateX(-half)),count=geo.attributes.position.count;
        geo.setAttribute('color',new T.Float32BufferAttribute(Array.from({length:count},()=>colour).flat(),3));
        const surface=new T.Mesh(geo,lambert({vertexColors:true},{gloss:.24}));
        surface.position.y=h;surface.receiveShadow=true;scene.add(surface);
        return [surface,mesh(apron,plaster)];
    }
    function stands(){
        const built=buildStands(groups,look);
        if(!built)return [];
        lamps.push(...built.lamps);areas.push(...built.areas);
        mesh(built.leds,lines,scene,false);
        return [mesh(built.body,plaster),mesh(built.floor,mineral)];
    }
    function occupy(decks){
        for(const {l,r,z,v,y} of decks)areas.push({points:[{x:l,y:z},{x:r,y:z},{x:r,y:v},{x:l,y:v}],h:y});
    }

    // Rows close up to their real spacing. Far banks switch to a light chair, taps
    // always use the detailed one.
    const lod=[];
    function chairs(list,targets){
        if(!list.length)return;
        const parts=[['fabric',lambert({vertexColors:true},{sheen:.9,contact:false})],['frame',lambert({vertexColors:true},{contact:false})]];
        const kits=parts.map(([name])=>[keep(chairPart('chair',name)),keep(chairPart('low',name))]);
        const span=Math.max(W,H)/4,cells=new Map(),pose=new T.Object3D(),grid=new Map(),size=40;
        for(const c of list){
            const key=Math.floor(c.x/size)+':'+Math.floor(c.z/size);
            if(!grid.has(key))grid.set(key,[]);
            grid.get(key).push(c);
        }
        for(const c of list){
            // The nearest neighbours decide how wide and how deep the chair may be.
            let near=1.32*c.w,row=22;
            const i=Math.floor(c.x/size),j=Math.floor(c.z/size),cos=Math.cos(c.angle),sin=Math.sin(c.angle);
            for(let u=-1;u<2;u++)for(let v=-1;v<2;v++)for(const o of grid.get((i+u)+':'+(j+v))??[]){
                if(o===c||Math.abs(o.base-c.base)>1)continue;
                const dx=o.x-c.x,dz=o.z-c.z,along=Math.abs(dx*cos-dz*sin),across=Math.abs(dx*sin+dz*cos);
                if(across<.55*c.w&&along>.5*c.w)near=Math.min(near,along);
                else if(along<.7*c.w&&across>c.w)row=Math.min(row===22?99:row,across);
            }
            c.width=Math.max(.9*c.w,near*.985);
            c.depth=T.MathUtils.clamp(row*.62,1.06*c.w,1.32*c.w);
            const key=Math.floor(c.x/span)+':'+Math.floor(c.z/span);
            if(!cells.has(key))cells.set(key,[]);
            cells.get(key).push(c);
        }
        seats.push(...list);
        for(const cell of cells.values())parts.forEach(([name,mat],p)=>{
            const [full,low]=kits[p],m=keep(new T.InstancedMesh(full,mat,cell.length));
            cell.forEach((c,i)=>{
                pose.position.set(c.x,c.base,c.z);pose.rotation.set(0,c.angle,0);pose.scale.set(c.width,c.w,c.depth);
                pose.updateMatrix();m.setMatrixAt(i,pose.matrix);
            });
            m.userData.ids=cell.map(c=>c.id);m.userData.frame=name==='frame';
            m.castShadow=m.receiveShadow=true;m.computeBoundingSphere();
            const hit=m.raycast;
            m.raycast=function(ray,hits){
                const shown=this.geometry;
                this.geometry=full;
                try{hit.call(this,ray,hits);}finally{this.geometry=shown;}
            };
            lod.push({mesh:m,full,low,near:true,width:cell[0].w});
            targets.push(m);scene.add(m);
        });
    }
    function updateDetail(eye,pixel){
        for(const batch of lod){
            const distance=Math.max(1,batch.mesh.boundingSphere.distanceToPoint(eye));
            const near=batch.width/(distance*pixel)>(batch.near?17:21);
            if(batch.near===near)continue;
            batch.near=near;batch.mesh.geometry=near?batch.full:batch.low;
        }
    }
    // Everything is placed: draw the merged pieces and work out the light of the plan.
    function finish(){
        if(body.size)mesh(body,plaster);
        if(timber.size)mesh(timber,wood);
        if(ribbed.size)mesh(ribbed,slats);
        mesh(solid,mineral);mesh(leds,lines,scene,false);
        const n=64,data=new Uint8Array(n*n*4);
        for(let j=0,k=0;j<n;j++)for(let i=0;i<n;i++,k+=4){
            const d=Math.min(1,Math.hypot(i-31.5,j-31.5)/31.5),v=255*(1-d*d)**3.2;
            data[k]=data[k+1]=data[k+2]=v;data[k+3]=255;
        }
        if(pools.length){
            const halo=keep(new T.MeshBasicMaterial({map:texture(keep,data,n,n,{srgb:false,repeat:false}),transparent:true,depthWrite:false,
                blending:T.AdditiveBlending,toneMapped:false,side:T.DoubleSide})),pose=new T.Object3D(),tint=new T.Color();
            const spots=keep(new T.InstancedMesh(plane,halo,pools.length));
            pools.forEach(([px,y,pz,size,strength],i)=>{
                pose.position.set(px,y,pz);pose.scale.set(size,1,size);pose.updateMatrix();
                spots.setMatrixAt(i,pose.matrix);spots.setColorAt(i,tint.set(appearance.lighting?.lamp??0xffdcb8).multiplyScalar(strength*power));
            });
            spots.renderOrder=2;scene.add(spots);
        }
        const plan=roomLight(keep,{W,H,ceiling:C,areas,seats,lamps,stage:stageSpot&&{...stageSpot,reach:150}});
        light.plan.value=plan.field;light.shade.value=plan.shade;
    }
    return {stage,soffit,look,boards,lit,stands,occupy,deck,chairs,updateDetail,finish};
}

// Generated: the velvet chair with soft shading in its corner colours, one chair width wide.
const chairKit={"chair":{"fabric":{"s":1.3818,"p":"LCTZIgwEkCBVIqYNmhgTImUSAAD/IeYTZucTImUScN9VIqYN1NvZIgwE1Nt6JLnlcN/+JB/cZudAJWDXAABUJd/VmhhAJWDXkCD+JB/cLCR6JLnl5SZVKTAFBCPRKIMPdBqPKJ4UAAB7KDsWjOWPKJ4U/NzRKIMPG9lVKTAFG9n2KpXk/Nx6K0HajOW8KyfVAADQK4rTdBq8KyfVBCN6K0Ha5Sb2KpXkgSaYMgYFqiIUMj8PMBrTMUwUAAC+MeYV0OXTMUwUVt0UMj8Pf9mYMgYFf9k6NL7kVt2+NIba0OX/NHjVAAAUNd/TMBr/NHjVqiK+NIbagSY6NL7kOiLgNzsD0B5cN1EMRxcaN88QAAAGNzsSuegaN88QMOFcN1EMxt3gNzsDxt2BOYrmMOEFOnPduehHOvbYAABbOorXRxdHOvbY0B4FOnPdOiKBOYrmgRG6OTn8wg82Od4A5wv1OCoDAADgOOQDGfT1OCoDPvA2Od4Af+66OTn8f+5bO4ztPvDgO+foGfQhPJvmAAA2POHl5wshPJvmwg/gO+fogRFbO4ztAAAZOuL0AACVOeL0AABTOeL0AAA/OeL0AAC6O+L0AAA+POL0AACAPOL0AACUPOL0AAAaVYAfJBhfY9ci7hV+a2sk+hBlby0lAACfcGolBu9lby0lEup+a2sk3OdfY9ci3OegRkAdEuqBPqwbBu+ZOuoaAABfOa0a+hCZOuoa7hWBPqwbJBigRkAdNiTraYIn5SAaduApdxn2ewQrAADMfV8rieb2ewQrG98aduApytvraYInytvNPiEfG9+eMsIciebDLJ8bAADtKkMbdxnDLJ8b5SCeMsIcNiTNPiEf7yafao0sXyO5dxkvYhsFflMwAAD/f7UwnuQFflMwody5dxkvEdmfao0sEdlDPIojodwpL/4gnuTdKMUfAADjJmMfYhvdKMUfXyMpL/4g7yZDPIoj/STCaPcvmyE0dWIyAxove4wzAAAQfekz/eUve4wzZd40dWIyA9vCaPcvA9u2PGcnZd5EMPwk/eVJKtIjAABoKHUjAxpJKtIjmyFEMPwk/SS2PGcnahVGX0EvdBN6ZqcwDw/xaVQxAAAHa4ox8fDxaVQxjOx6ZqcwlupGX0EvlurGRUwqjOyRPuUo8fAbOzkoAAAEOgMoDw8bOzkodBORPuUoahXGRUwqAAB9UvUs","n":"c80SWMpJINBxANV34NBxqMpJjc0Sjszrqcq14dCPANWJH9CPV8q1cszre+kWYOhPJ+p3AO192ep3oOhPhekWhenooeiw2uuJAO2CJuuJX+iwe+nodC4YWi5NJCpyACh53Cpypi5NjC4Yiy3spC612yuPACiHJSuPXC61dS3sPG8QLm0tEGtCAGxE8GtC0m0txG8QwG78zW7a7WzAAGy9E2zAM27aQG78AH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AAH8AABiDExqFDyCGBSiHACiI+yiH8SCG7RqF7RaE8RCD+wiBAAiBBQiBDxCDExaEThygQDujGlipAF2p5lipwDujshygsgqcwOyU5s+OAMuNGs+OQOyUTgqcfhMCaUcMMXQUAH0Wz3QUl0cMghMCgu76l7rwz43oAITmMY3oabrwfu76R/RpPBBvGCx1AC536Cx1xBBvufRpueRmxMhg6KtbAKldGKtbPMhgR+RmBeh9BOp9Aex9AOx9/+x9/Op9++h9++d8/OZ8/+R8AON8AeR8BOZ8Bed8AOh9","c":"SkpKU1NTSUlJZ2dnSUlJUlJSSkpKXl5ef39/hISEhYWFh4eHgICAXl5eTExMYGBgcHBwV1dXb29vX19fSkpKfn5+l5eXmZmZl5eXmZmZl5eXeXl5Xl5ed3d3hISEcXFxgoKCfHx8YWFhn5+fxsbGycnJxcXFy8vLw8PDm5ubwcHBx8fHxcXFwMDAwsLCxcXFv7+/2dnZ8fHx+Pj4+Pj49/f38fHx1tbW4eHh4ODg4ODg4ODg4ODg4eHh4eHh4uLi4+Pj4+Pj4+Pj4+Pj4+Pj4uLi0NDQzs7Oy8vL1tbWzMzMz8/P19fX4+PjysrKzMzM0NDQ1dXV1dXV1dXV0NDQy8vLxMTEubm5sbGxsrKysbGxuLi4xMTEy8vL4ODg8/Pz9fX18/Pz39/fy8vLnJycdXV1WlpaUVFRWlpad3d3nJycwMDA5ubm////////////5ubmwMDAjY2NZ2dnWlpaWlpaW1tbZ2dnjo6OqqqqwcHB09PT1NTU09PTwMDAqamplJSUgYGBbGxsZ2dna2trgICAlZWVn5+foqKipKSkpqampKSko6Ojn5+fmJiYk5OTlJSUk5OTk5OTlJSUl5eXnZ2d","i":"DgABAAAAAQAQAAIAAgARAAMAEQAEAAMAEgAFAAQABQAUAAYAFAAHAAYAFQAIAAcACAAXAAkACQAYAAoAGAALAAoAGQAMAAsADAAbAA0ADQAOAAAADgAdAA8ADwAeABAAHgARABAAEQAgABIAIAATABIAIQAUABMAIgAVABQAIwAWABUAJAAXABYAJQAYABcAGAAnABkAGQAoABoAGgApABsAGwAcAA4AHAArAB0AKwAeAB0ALAAfAB4AHwAuACAAIAAvACEALwAiACEAMAAjACIAIwAyACQAMgAlACQAMwAmACUAJgA1ACcAJwA2ACgANgApACgAKQAqABwAKgA5ACsAOQAsACsAOgAtACwALQA8AC4ALgA9AC8APQAwAC8APgAxADAAMQBAADIAQAAzADIAQQA0ADMANABDADUANQBEADYARAA3ADYANwA4ACoAOABHADkARwA6ADkAOgBJADsASQA8ADsAPABHAD0ARwA+AD0ARgA/AD4APwBLAEAASwBBAEAATABCAEEAQgBMAEMAQwBLAEQASwBFAEQARQBGADgADgAPAAEAAQAPABAAAgAQABEAEQASAAQAEgATAAUABQATABQAFAAVAAcAFQAWAAgACAAWABcACQAXABgAGAAZAAsAGQAaAAwADAAaABsADQAbAA4ADgAcAB0ADwAdAB4AHgAfABEAEQAfACAAIAAhABMAIQAiABQAIgAjABUAIwAkABYAJAAlABcAJQAmABgAGAAmACcAGQAnACgAGgAoACkAGwApABwAHAAqACsAKwAsAB4ALAAtAB8AHwAtAC4AIAAuAC8ALwAwACIAMAAxACMAIwAxADIAMgAzACUAMwA0ACYAJgA0ADUAJwA1ADYANgA3ACkAKQA3ACoAKgA4ADkAOQA6ACwAOgA7AC0ALQA7ADwALgA8AD0APQA+ADAAPgA/ADEAMQA/AEAAQABBADMAQQBCADQANABCAEMANQBDAEQARABFADcANwBFADgAOABGAEcARwBIADoAOgBIAEkASQBIADwAPABIAEcARwBGAD4ARgBKAD8APwBKAEsASwBMAEEATABNAEIAQgBNAEwAQwBMAEsASwBKAEUARQBKAEYATgBQAE8ATgBRAFAATgBSAFEATgBTAFIATgBUAFMATgBVAFQATgBWAFUATgBXAFYATgBYAFcATgBZAFgATgBaAFkATgBbAFoATgBcAFsATgBPAFwAUABdAE8AUQBeAFAAUQBgAF8AUwBgAFIAUwBiAGEAVABjAGIAVQBkAGMAVwBkAFYAWABlAFcAWABnAGYAWgBnAFkAWgBpAGgAWwBqAGkATwBqAFwAXgBrAF0AXwBsAF4AXwBuAG0AYQBuAGAAYQBwAG8AYgBxAHAAYwByAHEAZQByAGQAZgBzAGUAZgB1AHQAaAB1AGcAaAB3AHYAaQB4AHcAXQB4AGoAawB6AHkAbAB7AHoAbgB7AG0AbgB9AHwAcAB9AG8AcQB+AHAAcgB/AHEAcgCBAIAAcwCCAIEAdQCCAHQAdQCEAIMAdwCEAHYAeACFAHcAeAB5AIYAeQCIAIcAegCJAIgAfACJAHsAfACLAIoAfgCLAH0AfwCMAH4AgACNAH8AgACPAI4AgQCQAI8AgwCQAIIAgwCSAJEAhQCSAIQAhgCTAIUAeQCUAIYAhwCIAJUAiACJAJUAiQCKAJUAigCLAJUAiwCMAJUAjACNAJUAjQCOAJUAjgCPAJUAjwCQAJUAkACRAJUAkQCSAJUAkgCTAJUAkwCUAJUAlACHAJUAUABeAF0AUQBfAF4AUQBSAGAAUwBhAGAAUwBUAGIAVABVAGMAVQBWAGQAVwBlAGQAWABmAGUAWABZAGcAWgBoAGcAWgBbAGkAWwBcAGoATwBdAGoAXgBsAGsAXwBtAGwAXwBgAG4AYQBvAG4AYQBiAHAAYgBjAHEAYwBkAHIAZQBzAHIAZgB0AHMAZgBnAHUAaAB2AHUAaABpAHcAaQBqAHgAXQBrAHgAawBsAHoAbABtAHsAbgB8AHsAbgBvAH0AcAB+AH0AcQB/AH4AcgCAAH8AcgBzAIEAcwB0AIIAdQCDAIIAdQB2AIQAdwCFAIQAeACGAIUAeABrAHkAeQB6AIgAegB7AIkAfACKAIkAfAB9AIsAfgCMAIsAfwCNAIwAgACOAI0AgACBAI8AgQCCAJAAgwCRAJAAgwCEAJIAhQCTAJIAhgCUAJMAeQCHAJQA"},"frame":{"s":0.771,"p":"K6sAAM4xK6vaembvK6sAAGbvzbPaembvzbMAAM4xzbMAAGbvK6vaembvzbMAAGbvK6sAAGbvzbMAAM4xK6vaes4xK6sAAM4xK6sAAM4xK6vaes4xK6vaembvzbPaembvzbPaes4xzbMAAM4xK6vaembvzbPaembvzbMAAGbvzbMAAM4xzbPaes4xK6vaes4xrqcFejzEcKtTfpi93qkFepi9cKtTfpi9GrX/fzzEh7NTfpi9h7NTfpi9SbcFejzEGrUFepi9rqcFeoYk3qn/fzzErqcFejzE3qn/f4YkGrX/fzzE3qn/fzzEGrX/f4YkSbcFejzEGrX/fzzErqcFeoYk/arNftMs3qn/f4Yk/arNftMsGrX/f4Yk3qn/f4Yk+rPNftMsSbcFeoYkGrX/f4YkcKtTfpi9GrUFepi93qkFepi9+rPNftMsPqkFetMsurUFetMsGrUFepi9rqcFejzE3qkFepi9SbcFeoYkrqcFejzESbcFejzEurUFetMsrqcFeoYkSbcFeoYkrqcFejzE3qn/fzzEcKtTfpi9cKtTfpi93qn/fzzEGrX/fzzEh7NTfpi9GrX/fzzESbcFejzErqcFeoYk3qn/f4Yk3qn/fzzE3qn/f4YkGrX/f4YkGrX/fzzEGrX/f4YkSbcFeoYkSbcFejzErqcFeoYkPqkFetMs/arNftMs/arNftMs+rPNftMsGrX/f4Yk+rPNftMsurUFetMsSbcFeoYkcKtTfpi9h7NTfpi9GrUFepi9+rPNftMs/arNftMsPqkFetMsGrUFepi9SbcFejzErqcFejzESbcFeoYkrqcFeoYkrqcFejzEurUFetMsPqkFetMsrqcFeoYkM0wAAM4xM0zaembvM0wAAGbv1VTaembv1VQAAM4x1VQAAGbvM0zaembv1VQAAGbvM0wAAGbv1VQAAM4xM0zaes4xM0wAAM4xM0wAAM4xM0zaes4xM0zaembv1VTaembv1VTaes4x1VQAAM4xM0zaembv1VTaembv1VQAAGbv1VQAAM4x1VTaes4xM0zaes4xt0gFejzEeUxTfpi95koFepi95kr/fzzEkFRTfpi9eUxTfpi9kFRTfpi9UlgFejzEIlYFepi9t0gFeoYk5kr/fzzEt0gFejzE5kr/f4YkIlb/fzzE5kr/fzzEIlb/f4YkUlgFejzEIlb/fzzEt0gFeoYkBkzNftMs5kr/f4YkBkzNftMsIlb/f4Yk5kr/f4YkA1XNftMsUlgFeoYkIlb/f4Yk5koFepi9kFRTfpi9IlYFepi9wlYFetMsBkzNftMsRkoFetMsUlgFejzE5koFepi9IlYFepi9UlgFeoYkt0gFejzEUlgFejzEwlYFetMst0gFeoYkUlgFeoYkt0gFejzE5kr/fzzEeUxTfpi95kr/fzzEIlb/fzzEkFRTfpi9kFRTfpi9Ilb/fzzEUlgFejzEt0gFeoYk5kr/f4Yk5kr/fzzE5kr/f4YkIlb/f4YkIlb/fzzEIlb/f4YkUlgFeoYkUlgFejzEt0gFeoYkRkoFetMsBkzNftMsBkzNftMsA1XNftMsIlb/f4YkA1XNftMswlYFetMsUlgFeoYk5koFepi9eUxTfpi9kFRTfpi9wlYFetMsA1XNftMsBkzNftMsUlgFejzEt0gFejzE5koFepi9UlgFeoYkt0gFeoYkt0gFejzEwlYFetMsRkoFetMst0gFeoYkS7XJNoYkS7VoQjzES7XJNjzEtUpoQjzEtUrJNoYktUrJNjzEtUrJNjzES7XJNoYkS7XJNjzES7VoQjzEtUrJNjzES7XJNjzEtUrJNoYkS7VoQoYkS7XJNoYkS7XJNoYkS7VoQoYkS7VoQjzEtUpoQjzEtUpoQoYktUrJNoYktUrJNjzEtUrJNoYkS7XJNoYkS7VoQjzEtUpoQjzEtUrJNjzEtUrJNoYktUpoQoYkS7VoQoYk","n":"gQAAgQAAgQAAfwAAfwAAfwAAAACBAACBAACBAAB/AAB/AAB/gQAAgQAAgQAAfwAAfwAAfwAAAACBAACBAACBAAB/AAB/AAB/jirbjirbjirbAHvhAHvhAHvhcirbcirbcirbiSwAiSwAiSwAAH8AAH8AAH8AdywAdywAdywAiysWiysWiysWAH4SAH4SAH4SdSsWdSsWdSsWAACBAACBAACBAAB/AAB/AAB/AIEAAIEAAIEAAIEAAIEAAIEAAIEAAIEAAIEAjirbjirbjirbAHvhAHvhAHvhcirbcirbcirbiSwAiSwAiSwAAH8AAH8AAH8AdywAdywAdywAiysWiysWiysWAH4SAH4SAH4SdSsWdSsWdSsWAACBAACBAACBAAB/AAB/AAB/AIEAAIEAAIEAAIEAAIEAAIEAAIEAAIEAAIEAgQAAgQAAgQAAfwAAfwAAfwAAAACBAACBAACBAAB/AAB/AAB/gQAAgQAAgQAAfwAAfwAAfwAAAACBAACBAACBAAB/AAB/AAB/jirbjirbjirbAHvhAHvhAHvhcirbcirbcirbiSwAiSwAiSwAAH8AAH8AAH8AdywAdywAdywAiysWiysWiysWAH4SAH4SAH4SdSsWdSsWdSsWAACBAACBAACBAAB/AAB/AAB/AIEAAIEAAIEAAIEAAIEAAIEAAIEAAIEAAIEAjirbjirbjirbAHvhAHvhAHvhcirbcirbcirbiSwAiSwAiSwAAH8AAH8AAH8AdywAdywAdywAiysWiysWiysWAH4SAH4SAH4SdSsWdSsWdSsWAACBAACBAACBAAB/AAB/AAB/AIEAAIEAAIEAAIEAAIEAAIEAAIEAAIEAAIEAgQAAgQAAgQAAfwAAfwAAfwAAAIEAAIEAAIEAAACBAACBAACBAAB/AAB/AAB/gQAAgQAAgQAAfwAAfwAAfwAAAIEAAIEAAIEAAACBAACBAACBAAB/AAB/AAB/","c":"fnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyycnJ0NDQzMzM////////////0NDQzs7Oz8/Pt7e3z8/Px8fH+fn5////////urq6zc3Nzs7OtbW1vr6+v7+/8vLy8fHx8/PzsrKysbGxtra2tra2tLS0tbW1ra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tycnJz8/P0NDQ////////////0NDQz8/Pzs7Ot7e3wcHBz8/P+fn59/f3////urq6uLi4zc3NtbW1uLi4vr6+8vLy8PDw8fHxsrKyr6+vsbGxtra2tbW1tLS0ra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyfnhyz8/P0NDQ0NDQ////////////z8/PycnJzc3NuLi4zs7Ozc3N9/f3////////wsLCxsbGz8/PsrKysrKytbW18fHx9PT08/PzvLy8tbW1vLy8tbW1tra2tbW1ra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tz8/P0NDQ0NDQ////////////z8/P0NDQycnJuLi4u7u7zs7O9/f3+Pj4////wsLCtbW1xsbGsrKyrq6usrKy8fHx8/Pz9PT0vLy8tra2tbW1tbW1tra2tra2ra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2tVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBNVVBN","i":"AAABAAIAAwAEAAUABgAHAAgACQAKAAsADAANAA4ADwAQABEAEgATABQAFQAWABcAGAAZABoAGwAcAB0AHgAfACAAIQAiACMAJAAlACYAJwAoACkAKgArACwALQAuAC8AMAAxADIAMwA0ADUANgA3ADgAOQA6ADsAPAA9AD4APwBAAEEAQgBDAEQARQBGAEcASABJAEoASwBMAE0ATgBPAFAAUQBSAFMAVABVAFYAVwBYAFkAWgBbAFwAXQBeAF8AYABhAGIAYwBkAGUAZgBnAGgAaQBqAGsAbABtAG4AbwBwAHEAcgBzAHQAdQB2AHcAeAB5AHoAewB8AH0AfgB/AIAAgQCCAIMAhACFAIYAhwCIAIkAigCLAIwAjQCOAI8AkACRAJIAkwCUAJUAlgCXAJgAmQCaAJsAnACdAJ4AnwCgAKEAogCjAKQApQCmAKcAqACpAKoAqwCsAK0ArgCvALAAsQCyALMAtAC1ALYAtwC4ALkAugC7ALwAvQC+AL8AwADBAMIAwwDEAMUAxgDHAMgAyQDKAMsAzADNAM4AzwDQANEA0gDTANQA1QDWANcA2ADZANoA2wDcAN0A3gDfAOAA4QDiAOMA5ADlAOYA5wDoAOkA6gDrAOwA7QDuAO8A8ADxAPIA8wD0APUA"}},"low":{"fabric":{"s":1.38491,"p":"uNglNRnUSCf4JJDUuNj4JJDUptyYOvXbSCclNRnUuNglNRnUS9pNOXwSWiOYOvXbptyYOvXbuNj4JHwSS9pNOXwSptyYOvXbWiOYOvXbtSVNOXwSSCf4JHwSuNglNRnUSCclNRnUSCf4JJDUptyYOvXbWiOYOvXbSCclNRnUS9pNOXwStSVNOXwSWiOYOvXbuNglNRnUuNj4JJDUptyYOvXbuNj4JJDUuNj4JHwSptyYOvXbSCf4JHwSSCf4JJDUWiOYOvXbSCf4JJDUSCclNRnUWiOYOvXbuNjUeRwoSCcnKQ0YuNgnKQ0YON7/f7MsSCfUeRwouNjUeRwoON7wfiQyyCH/f7MsON7/f7MsuNibd4szyCHwfiQyON7wfiQyuNjKJjYkSCebd4szuNibd4szuNjKJjYkuNjUeRwouNgnKQ0YuNibd4szON7/f7MsuNjUeRwoSCcnKQ0YSCebd4szSCfKJjYkyCH/f7MsSCebd4szSCfUeRwouNjUeRwoSCfUeRwoSCcnKQ0YON7/f7MsyCH/f7MsSCfUeRwoON7wfiQyyCHwfiQyyCH/f7MsuNibd4szSCebd4szyCHwfiQyuNjKJjYkSCfKJjYkSCebd4szuNjKJjYkuNibd4szuNjUeRwouNibd4szON7wfiQyON7/f7MsSCcnKQ0YSCfUeRwoSCebd4szyCH/f7MsyCHwfiQySCebd4sz","n":"APyBAPyBAPyBAGi4AGi4AGi4AH8DAH8DAH8DgQr7gQr7gQr7fwr7fwr7fwr7APyBAPyBAPyBAGi4AGi4AGi4AH8DAH8DAH8DjgI4jgI4jgI4gxcAgxcAgxcAfRcAfRcAfRcAcgI4cgI4cgI4ABmDABmDABmDAEyaAEyaAEyaAH0YAH0YAH0YABh9ABh9ABh9AOh9AOh9AOh9gQAAgQAAgQAAnU0PnU0PnU0PfwAAfwAAfwAAY00PY00PY00PABmDABmDABmDAEyaAEyaAEyaAH0YAH0YAH0YABh9ABh9ABh9AOh9AOh9AOh9gQAAgQAAgQAAnU0PnU0PnU0PfwAAfwAAfwAAY00PY00PY00P","c":"qqqqoqKio6Oj8vLy8vLy8fHxwsLC9vb29fX1SEhIU1NTm5ubm5ubT09PSEhIqqqqq6uroqKi8vLy8/Pz8vLywsLCwsLC9vb2k5OThoaGhoaGoaGhTU1NoqKiTU1NoqKioKCghISEk5OTg4ODzMzMaWlpbm5u6+vr6+vr6+vr////////////xcXFxsbGxsbGkZGRpqampqamjIyMurq6TExM6urq6+vr6urqS0tLubm5kJCQ6+vr6urq6urqzMzMzMzMaWlp6+vr6+vr6+vr////////////xcXFxcXFxsbGkZGRkZGRpqamjIyMuLi4urq66urq6+vr6+vrS0tLubm5ubm56+vr6urq6urq","i":"AAABAAIAAwAEAAUABgAHAAgACQAKAAsADAANAA4ADwAQABEAEgATABQAFQAWABcAGAAZABoAGwAcAB0AHgAfACAAIQAiACMAJAAlACYAJwAoACkAKgArACwALQAuAC8AMAAxADIAMwA0ADUANgA3ADgAOQA6ADsAPAA9AD4APwBAAEEAQgBDAEQARQBGAEcASABJAEoASwBMAE0ATgBPAFAAUQBSAFMAVABVAFYAVwBYAFkA"},"frame":{"s":0.775,"p":"eKgAAJgseKj/fz7BeKgAAD7BVbf/fz7BVbcAAJgsVbcAAD7BeKj/f5gsVbf/fz7BeKj/fz7BeKj/fz7BVbcAAD7BeKgAAD7BVbcAAJgseKj/f5gseKgAAJgseKgAAJgseKj/f5gseKj/fz7BVbf/fz7BVbf/f5gsVbcAAJgseKj/f5gsVbf/f5gsVbf/fz7BeKj/fz7BVbf/fz7BVbcAAD7BVbcAAJgsVbf/f5gseKj/f5gsq0gAAJgsq0j/fz7Bq0gAAD7BiFf/fz7BiFcAAJgsiFcAAD7Bq0j/f5gsiFf/fz7Bq0j/fz7Bq0j/fz7BiFcAAD7Bq0gAAD7BiFcAAJgsq0j/f5gsq0gAAJgsq0gAAJgsq0j/f5gsq0j/fz7BiFf/fz7BiFf/f5gsiFcAAJgsq0j/f5gsiFf/f5gsiFf/fz7Bq0j/fz7BiFf/fz7BiFcAAD7BiFcAAJgsiFf/f5gsq0j/f5gs","n":"gQAAgQAAgQAAfwAAfwAAfwAAAH8AAH8AAH8AAACBAACBAACBAAB/AAB/AAB/gQAAgQAAgQAAfwAAfwAAfwAAAH8AAH8AAH8AAACBAACBAACBAAB/AAB/AAB/gQAAgQAAgQAAfwAAfwAAfwAAAH8AAH8AAH8AAACBAACBAACBAAB/AAB/AAB/gQAAgQAAgQAAfwAAfwAAfwAAAH8AAH8AAH8AAACBAACBAACBAAB/AAB/AAB/","c":"npiToZyWnpiToJuVnpiTnpiT3tbP7ube7+bep6GbnpiTnpiTnpiTnpiTnpiTnpiTnpiToZyWoJuVnpiTnpiT3tbP29PM7ubep6Gbp6GbnpiTnpiTnpiTnpiTnpiToZuWnpiToZyWnpiTnpiT29PM7+be7ubep6GbnpiTnpiTnpiTnpiTnpiTnpiTnpiToZuWoZyWnpiTnpiT29PM3tbO7+bep6Gbp6GbnpiTnpiTnpiTnpiT","i":"AAABAAIAAwAEAAUABgAHAAgACQAKAAsADAANAA4ADwAQABEAEgATABQAFQAWABcAGAAZABoAGwAcAB0AHgAfACAAIQAiACMAJAAlACYAJwAoACkAKgArACwALQAuAC8AMAAxADIAMwA0ADUANgA3ADgAOQA6ADsA"}}};
