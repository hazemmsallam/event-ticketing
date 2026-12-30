import * as T from './vendor/three/three.module.min.js';
import {OrbitControls} from './vendor/three/OrbitControls.js';
import {RoundedBoxGeometry} from './vendor/three/RoundedBoxGeometry.js';
import {studioFromHall,rotate,insideZone,usesBallroom} from './studio-link.js';
import {admissionPanels} from './seating-tiers.js';
import {selectionModel,sectionTaps,pickedSeat} from './seat-input.js';
import {nearestSeatId,seatedPose,standingPose,hallEntry} from './stage-guide.js';
import {theatreView,ammanPlan,buildBalconies} from './amman-theatre.js';

const byId=id=>document.getElementById(id);
const up=new T.Vector3(0,1,0);
const half=Math.PI/2;

// Finish changes the materials of the saved venue, never the room model.
const finishes={
    GOLD:{carpet:'#765342',hue:28,wall:0xe7d2b4,trim:0xf2dfbf,sky:0xfff8ee,
        wood:0xffdfa9,stone:0xffe4b3,arena:0x4c3930},
    ROSE:{carpet:'#743847',hue:346,wall:0xe5afb5,trim:0xffddd9,sky:0xffe5ee,
        wood:0xffa9b4,stone:0xf8b5b4,arena:0x442534},
    NIGHT:{carpet:'#2b3451',hue:226,wall:0x526080,trim:0x909ebd,sky:0xc5d5ff,
        wood:0x646fa1,stone:0x8ba2d2,arena:0x141d34}
};
const metals={GOLD:0xd9a253,SILVER:0xc4cad3};
const fabrics={BURGUNDY:0x9b2648,NAVY:0x254777,EMERALD:0x10725e};
const lighting={
    WARM:{sky:0xffebd2,ground:0xd5a17c,key:0xffddb1,rim:0xffb16b,lamp:0xffd599,
        spots:[0xffa15c,0xffdb9c,0xffbd95]},
    COOL:{sky:0xd4eaff,ground:0x919fc4,key:0xf1f8ff,rim:0x80caff,lamp:0xc8eaff,
        spots:[0x77cbff,0xbdaaff,0x9ffff0]},
    CONCERT:{sky:0xb3bafa,ground:0x966fa1,key:0xd6dcff,rim:0xf485cf,lamp:0xe4a3ff,
        spots:[0x835aff,0x43e4ff,0xff57ad]}
};
const stages={
    VELVET:{gradient:['#200818','#721337','#b74745'],ink:'#fff1d5',foil:'#ffbf78',
        curtain:0x4b0c23,legs:0x971d3a,header:0xb4294b,deck:0x653442},
    MIDNIGHT:{gradient:['#04091d','#162857','#325784'],ink:'#f1f8ff',foil:'#90cafa',
        curtain:0x101937,legs:0x233f71,header:0x345183,deck:0x293655},
    IVORY:{gradient:['#f9efde','#fff8e8','#dbb78d'],ink:'#432b32',foil:'#a26e3c',
        curtain:0xfff1d6,legs:0xc8ab82,header:0xe7cfab,deck:0xc3a988}
};

export function venueAppearance(venueStyle,settings){
    const [base,trim]=(venueStyle||'GOLD-GOLD').split('-');
    const preset=(options,value)=>typeof value==='string'&&Object.hasOwn(options,value)?options[value]:undefined;
    const finish=preset(finishes,settings?.finish);
    const metal=preset(metals,settings?.trim);
    const intensity=settings?.intensity;
    return {
        palette:finish??preset(finishes,base)??finishes.GOLD,
        night:finish===finishes.NIGHT,
        finish,metal,trim:metal??(trim==='SILVER'?metals.SILVER:metals.GOLD),
        upholstery:preset(fabrics,settings?.upholstery),
        stage:preset(stages,settings?.stage),
        lighting:preset(lighting,settings?.lighting),
        intensity:Number.isInteger(intensity)&&intensity>=50&&intensity<=150?intensity/100:1
    };
}

// Reuse the existing light rig, including the auditorium's local stage lights.
// The stage beams and their spots share one tint when the rig is constructed.
export function applyVenueLighting(scene,{lighting,intensity}){
    if(!lighting&&intensity===1)return;
    for(const light of scene.children){
        if(!light.isLight)continue;
        light.intensity*=intensity;
        if(!lighting)continue;
        if(light.isHemisphereLight){
            light.color.setHex(lighting.sky);
            light.groundColor.setHex(lighting.ground);
        }else if(light.isDirectionalLight){
            light.color.setHex(light.castShadow?lighting.key:lighting.rim);
        }else if(light.isPointLight)light.color.setHex(lighting.lamp);
    }
}

const orange=new T.Color(0xff831e),grey=new T.Color(0x868686);
export function paintSeatBatch(mesh,seatState,chairs,frameTone,upholstery){
    const {ids,frame,tints}=mesh.userData;
    ids.forEach((id,i)=>{
        const status=seatState.status(id);
        mesh.setColorAt(i,status==='selected'?orange:status==='unavailable'?grey:
            tints?.[i]??(frame?frameTone:upholstery??chairs.get(id).color));
    });
    if(mesh.instanceColor)mesh.instanceColor.needsUpdate=true;
}

// Allow a seated eye and a standing visitor above the highest bank of chairs.
function roomHeight(groups,minimum){
    for(const group of groups)if(group.tiers?.length||group.floorHeight){
        if(group.balcony||!group.chairs.length)minimum=Math.max(minimum,tierTop(group)+88);
        for(const c of group.chairs)minimum=Math.max(minimum,(c.elevation||0)+Math.max(70,c.w*2.25)+8);
    }
    return minimum;
}
function floorHeight(groups,x,z){
    let level=0;
    for(const g of groups)if(g.o.surfaceType==='FLAT'&&g.floorHeight>level&&insideZone(g.points,{x,y:z}))
        level=g.floorHeight;
    for(const {tiers=[]} of groups)for(const t of tiers){
        if(t.height<=level)continue;
        if(t.outline){
            if(insideZone(t.outline,{x,y:z}))level=t.height;
            continue;
        }
        const a=(t.angle||0)*Math.PI/180,c=Math.cos(a),s=Math.sin(a);
        const dx=x-t.x,dz=z-t.z;
        if(Math.abs(dx*c+dz*s)<=t.width/2&&Math.abs(dz*c-dx*s)<=t.depth/2)level=t.height;
    }
    return level;
}
const tierTop=g=>Math.max(g.floorHeight??0,...(g.tiers?.map(t=>t.height)??g.chairs.map(c=>c.elevation||0)));

// A single editor unit has the same length on both axes, even for a long hall.
// Procedural ballroom finishes. All maps are generated locally and owned by this scene.
function ballroomArt(keep,random,palette,stage){
    function map(w,h,paint){
        const canvas=document.createElement('canvas');
        canvas.width=w;canvas.height=h;
        paint(canvas.getContext('2d'),w,h);
        const texture=keep(new T.CanvasTexture(canvas));
        texture.colorSpace=T.SRGBColorSpace;texture.anisotropy=4;
        return texture;
    }
    const carpet=map(768,768,(ctx,w,h)=>{
        ctx.fillStyle=palette.carpet;ctx.fillRect(0,0,w,h);
        for(let i=0;i<42000;i++){
            ctx.fillStyle=random()<.5?'#24141d29':'#f0ca9e24';
            ctx.fillRect(random()*w,random()*h,2,3);
        }
        for(let i=0;i<=4;i++)for(let j=0;j<=4;j++){
            ctx.save();ctx.translate(i*192,j*192);
            ctx.scale((i+j)%2?.57:1,(i+j)%2?.57:1);
            for(let n=0;n<8;n++){
                ctx.rotate(Math.PI/4);
                ctx.beginPath();ctx.moveTo(0,13);ctx.bezierCurveTo(68,83,-33,53,0,109);
                ctx.bezierCurveTo(33,53,-68,83,0,13);
                ctx.strokeStyle='#d4aa7799';ctx.lineWidth=2.4;ctx.stroke();
                ctx.fillStyle='#c99b6433';ctx.fill();
                ctx.beginPath();ctx.ellipse(0,38,5,15,0,0,Math.PI*2);ctx.fill();
                ctx.beginPath();ctx.arc(0,117,3,0,Math.PI*2);ctx.fill();
            }
            ctx.restore();
        }
    });
    const drape=map(512,512,(ctx,w,h)=>{
        for(let x=0;x<w;x++){
            const u=x/w;
            const light=30+10*Math.cos(u*32*Math.PI)+4*Math.cos(u*64*Math.PI)+9*Math.sin(u*Math.PI);
            ctx.fillStyle='hsl('+palette.hue+', 28%, '+light+'%)';ctx.fillRect(x,0,1,h);
        }
        for(let i=0;i<3;i++){
            const g=ctx.createLinearGradient(0,0,0,160-i*35);
            g.addColorStop(0,'#4b3228');g.addColorStop(.6,'#b68e61');g.addColorStop(1,'#56372a');
            ctx.fillStyle=g;ctx.strokeStyle='#e5bf84';ctx.lineWidth=4;
            ctx.beginPath();ctx.moveTo(0,0);ctx.quadraticCurveTo(w/2,315-i*77,w,0);ctx.fill();ctx.stroke();
        }
        const shade=ctx.createLinearGradient(0,0,0,h);
        shade.addColorStop(0,'#180c0940');shade.addColorStop(.4,'#00000000');shade.addColorStop(1,'#20121788');
        ctx.fillStyle=shade;ctx.fillRect(0,0,w,h);
    });
    const glow=map(128,128,ctx=>{
        const g=ctx.createRadialGradient(64,64,0,64,64,64);
        g.addColorStop(0,'#fffef0');g.addColorStop(.12,'#ffe6a77f');g.addColorStop(.5,'#ffa13925');g.addColorStop(1,'#ffc76100');
        ctx.fillStyle=g;ctx.fillRect(0,0,128,128);
    });
    function backdrop(name){
        return map(1536,384,(ctx,w,h)=>{
            const g=ctx.createLinearGradient(0,0,0,h);
            const [top,mid,bottom]=stage?.gradient??['#0d0c1c','#382138','#8a4629'];
            g.addColorStop(0,top);g.addColorStop(.65,mid);g.addColorStop(1,bottom);
            ctx.fillStyle=g;ctx.fillRect(0,0,w,h);
            for(let n=0;n<2200;n++){
                const x=random()*w,y=random()*h;
                const f=Math.abs(x/w-.5)*2;
                ctx.globalAlpha=(.16+random()*.84)*f*f;
                ctx.fillStyle=n%3?(stage?.foil??'#ffcd82'):'#fff8d5';
                ctx.beginPath();ctx.arc(x,y,random()**5*8+.9,0,Math.PI*2);ctx.fill();
            }
            ctx.globalAlpha=1;ctx.lineWidth=2;ctx.strokeStyle=stage?stage.foil+'b0':'#eab169b0';
            for(let i=0;i<16;i++){
                ctx.beginPath();ctx.moveTo(0,72+i*9);ctx.bezierCurveTo(w*.25,420-i*5,w*.75,420-i*5,w,72+i*9);ctx.stroke();
            }
            ctx.textAlign='center';ctx.textBaseline='middle';ctx.fillStyle=stage?.ink??'#ffebc9';
            ctx.font='italic 134px Georgia, serif';ctx.fillText(name,w/2,160,w*.63);
        });
    }
    return {carpet,drape,glow,backdrop};
}

// Use the same projected room bounds for Fit, native zoom buttons and pinch.
// OrbitControls can move the target after clamping an off-centre pinch, so
// constrain the final camera vector too, without calling update recursively.
export function constrainHallZoom(orbit,width,depth,height,fitDirection,frame){
    const camera=orbit.object;
    const offset=camera.position.clone().sub(orbit.target);
    const distance=offset.length();
    const direction=(fitDirection||offset).clone().normalize();
    const right=new T.Vector3().crossVectors(up,direction).normalize();
    const vertical=new T.Vector3().crossVectors(direction,right);
    const tan=Math.tan(camera.fov*Math.PI/360);
    // Keep the pivot on the seat plane, even at shallow viewing angles.
    const center=frame?.center.clone()??new T.Vector3(width/2,height/2,depth/2);
    if(!frame){
        const shift=Math.min((center.y-9)/Math.max(direction.y,.001),
            width/(2*Math.abs(direction.x)),depth/(2*Math.abs(direction.z)));
        center.addScaledVector(direction,-shift);
        center.y=9;
    }
    let limit=orbit.minDistance;
    const corner=new T.Vector3();
    function include(x,y,z){
        corner.set(x,y,z).sub(center);
        const extent=Math.max(Math.abs(corner.dot(right))/camera.aspect,Math.abs(corner.dot(vertical)));
        limit=Math.max(limit,corner.dot(direction)+(frame?1.06:1.12)*extent/tan);
    }
    if(frame)for(const p of frame.outline)include(p.x,p.y,p.z);
    else for(const x of [0,width])for(const y of [0,height])for(const z of [0,depth])include(x,y,z);
    const atLimit=fitDirection || distance>=orbit.maxDistance-1e-6 || distance>=limit-1e-6;
    orbit.maxDistance=limit;
    // Ease a panned or searched seat back to the room centre as we zoom out.
    const radius=atLimit?limit:distance;
    const slack=limit-radius;
    if(!atLimit && orbit.target.distanceToSquared(center)<=slack*slack)return;
    orbit.target.sub(center).clampLength(0,slack).add(center);
    camera.position.copy(orbit.target).addScaledVector(direction,radius);
}

// At room scale, a fixed close-up near plane can quantize the floor and the
// section above it to the same depth on mobile GPUs. Keep headroom for
// elevated objects (400 + 300 units) and restore close clipping inside.
export function fitDepthRange(camera,width,depth,least=.4){
    const {x,y,z}=camera.position;
    const outside=Math.max(y-700,-x-width/2,x-width*1.5,-z-depth/2,z-depth*1.5);
    const near=Math.max(least,outside*.45);
    if(near!==camera.near){
        camera.near=near;
        camera.updateProjectionMatrix();
    }
}

export function lockMapRotation(orbit){
    orbit.enableRotate=false;
    orbit.touches.ONE=T.TOUCH.PAN;
    orbit.touches.TWO=T.TOUCH.DOLLY_PAN;
    orbit.mouseButtons.LEFT=T.MOUSE.PAN;
}

function nearestMember(groups,p){
    let best,distance=Infinity;
    for(const group of groups)for(const seat of group.chairs){
        const {x,y}=rotate(group.o,seat.x+seat.w/2,seat.y+seat.h/2);
        const d=Math.hypot(x-p.x,y-p.y);
        if(d<distance){distance=d;best={group,x,y};}
    }
    return best;
}

export function sectionAt(groups,p){
    const bounded=groups.find(g=>g.o.kind==='section' && g.o.points && insideZone(g.points,p));
    if(bounded)return bounded;
    // Price zones may be interleaved or span stands. Their fallback bounding
    // rectangles can overlap, so a gap belongs to the nearest visible seat.
    const hits=groups.filter(g=>g.o.kind==='section' && !g.o.points &&
        (g.chairs.length||g.tables?.length) && insideZone(g.points,p));
    if(hits.length<2||!hits.some(g=>g.o.zoneStand))return hits[0];
    return nearestMember(hits,p)?.group??hits[0];
}

// Reuse the rendered tabletop geometry without adding a draw call. The upper face
// just clears the linen and the rim; a closer chair or stage still blocks the hit.
export function tableTarget(geometry,material,tableId,x,z,width,depth,angle,base=0){
    const mesh=new T.Mesh(geometry,material);
    mesh.userData.tableId=tableId;
    mesh.position.set(x,base+10,z);
    mesh.scale.set(width+1,18.5,depth+1);
    mesh.rotation.y=angle;
    mesh.updateMatrixWorld();
    return mesh;
}

export function pickFurniture(ray,targets,blockers,labels){
    // Legible signs are painted on top of the furniture.
    const sign=ray.intersectObjects(labels.filter(l=>l.visible&&
        (l.userData.section||l.userData.tableId!=null)),false)[0]?.object;
    if(sign)return {tableId:sign.userData.tableId,section:sign.userData.section,point:sign.position};
    const nearest=ray.intersectObjects([...targets,...blockers],false)[0];
    const data=nearest?.object.userData;
    if(data?.section)return {section:data.section,point:nearest.point};
    return {seatId:data?.ids?.[nearest.instanceId],tableId:data?.tableId,point:nearest?.point};
}

// Fit small sections in full. For a long stand or bank of tables, frame the
// tapped part at a useful seat size instead of shrinking the entire row to fit.
export function focusSection(orbit,group,point,viewportHeight){
    const {object:camera}=orbit;
    const {o,chairs}=group;
    const tan=Math.tan(camera.fov*Math.PI/360);
    const full=.56*Math.max(o.w/camera.aspect,o.h)/tan;
    const height=Math.max(group.tables?.length?20:9,group.admissionTop??0,...chairs.map(c=>(c.elevation||0)+(c.renderWidth??c.w)*1.6));
    const seatWidth=chairs.length?chairs.reduce((n,c)=>n+(c.renderWidth??c.w),0)/chairs.length:
        Math.min(Infinity,...(group.tables??[]).map(t=>Math.min(t.w,t.d)/2));
    const distance=Math.max(orbit.minDistance,Math.min(full,viewportHeight*seatWidth/(2*tan*26)));
    // Centre short axes and keep the outer seats just inside the frame.
    function axis(start,size,halfSpan,touch){
        const inset=Math.min(size/2,halfSpan*.89);
        return T.MathUtils.clamp(touch??start+size/2,start+inset,start+size-inset);
    }
    const x=axis(o.x,o.w,distance*tan*camera.aspect,point?.x);
    const z=axis(o.y,o.h,distance*tan,point?.y);
    orbit.target.set(x,height,z);
    camera.position.set(x,height+distance,z+distance*.001);
    orbit.update();
}

export function romanThemePlan(studio){
    const roman=studio.architectureTemplate==null ? studio.venueStyle?.startsWith('ROMAN-')
        : studio.architectureTemplate==='ROMAN_THEATRE';
    return roman ? ammanPlan(studio) : null;
}

const builtins=Object.freeze({standard:'STANDARD',custom:'CUSTOM',roman:'ROMAN_THEATRE',
    auditorium:'CULTURE_PALACE',ballroom:'LUXURY_BALLROOM'});

// Only trusted scripts deployed alongside the viewer; never import a URL from a layout.
export function loadPlugin(key){
    if(typeof key!=='string'||!/^[a-z][a-z0-9-]{0,47}$/.test(key))throw Error('Invalid renderer key');
    const path='./plugins/'+key+'-v1.js';
    return import(path).then(module=>{
        if(module.version!==1||typeof module.build!=='function')throw Error('Unsupported renderer');
        return {buildPlugin:module.build,finishLayout:module.finishLayout};
    });
}

export function planVenue(layout){
    const studio=studioFromHall(layout);
    const {groups,venueStyle,arena,rendererKey:key,rendererVersion:version}=studio;
    let plugin;
    if(key!=null){
        if(version!==1||typeof key!=='string'||!/^[a-z][a-z0-9-]{0,47}$/.test(key))
            throw Error('Invalid renderer descriptor');
        if(Object.hasOwn(builtins,key))studio.architectureTemplate=builtins[key];
        else {plugin=key;studio.architectureTemplate='CUSTOM';}
    }
    const theatre=romanThemePlan(studio);
    const template=studio.architectureTemplate;
    const auditorium=!theatre&&(template==null?venueStyle?.startsWith('AUDITORIUM-'):template==='CULTURE_PALACE');
    const ballroom=(template==null||template==='LUXURY_BALLROOM')&&!theatre&&!auditorium&&!arena&&usesBallroom(groups)&&!layout.sections.some(s=>s.bookingMode==='GENERAL_ADMISSION');
    const kind=theatre?'roman':ballroom?'ballroom':auditorium?'auditorium':'standard';
    return {studio,theatre,auditorium,ballroom,kind,plugin};
}

export function initialHallView(studio,customRoom,depth=studio.H){
    const {groups,W,H,arena}=studio;
    const platform=groups.find(g=>g.o.kind==='stage'),stage=platform?.o;
    const aim=stage?(stage.deckSign?.centre??rotate(stage,stage.w/2,stage.h*.22)):{x:W/2,y:H*.16};
    const angle=(stage?.angle||0)*Math.PI/180;
    if(customRoom){
        const entry=hallEntry(customRoom.outline,stage?aim:null,-angle,32,{
            preferredDistance:stage?.deckSign ? Math.max(stage.w,stage.h) : 0,
            sightPoints:stage?.deckSign ? platform.points : [],
            clear:(x,y)=>!platform||!insideZone(platform.points,{x,y})
        });
        if(entry)return entry;
    }
    const dx=-Math.sin(angle),dz=Math.cos(angle);
    const travel=Math.min(Math.abs(dx)<1e-6?Infinity:((dx>0?W-32:32)-aim.x)/dx,
        Math.abs(dz)<1e-6?Infinity:((dz>0?depth-32:32)-aim.y)/dz);
    const distance=arena?travel*.76:travel;
    return {x:aim.x+distance*dx,y:aim.y+distance*dz,aim};
}

export function openVenue(host,layout,events,plan,modules){
    const {studio,theatre,auditorium,ballroom}=plan;
    const {W,H,groups,layoutGroups,venueStyle,arena}=studio;
    const customRoom=plan.plugin==='custom-hall'&&studio.hallScene?.outline?.length>=3?studio.hallScene:null;
    const {buildBallroom,ballroomHeight,openTheatre,restoreWingSurfaces,
        auditoriumShell,buildAuditoriumAccess,velvet}=modules;
    const appearance=venueAppearance(venueStyle,studio.appearance);
    const {palette,finish,lighting,stage,trim:gold}=appearance;
    const cream=palette.trim;
    if(auditorium)restoreWingSurfaces(groups);
    let room=null,hall=null,finishDetail;
    const canvas=document.createElement('canvas');
    const gl=canvas.getContext('webgl2',{antialias:true,alpha:true});
    if(!gl)throw Error('WebGL unavailable');
    const renderer=new T.WebGLRenderer({canvas,context:gl,antialias:true,alpha:true});
    host.replaceChildren(canvas);
    const scene=new T.Scene(),camera=new T.PerspectiveCamera(ballroom?50:42,1,.4,100000);
    let ceiling=roomHeight(groups,theatre?theatre.rows.at(-1).height+94:auditorium?Math.max(185,W*.22):ballroom?ballroomHeight(W,H):168);
    let pendants,firstFrame=true;
    renderer.shadowMap.enabled=true;
    renderer.shadowMap.type=T.PCFShadowMap;
    renderer.shadowMap.autoUpdate=false;
    renderer.shadowMap.needsUpdate=true;
    const orbit=new OrbitControls(camera,host);
    lockMapRotation(orbit);
    orbit.maxPolarAngle=half-.001;
    orbit.minPolarAngle=.001;
    orbit.minDistance=32;
    orbit.zoomToCursor=true;
    orbit.screenSpacePanning=false;
    const occupied=groups.filter(g=>g.chairs.length||g.tables.length||g.o.standKey||g.tiers?.length).flatMap(g=>g.points);
    const pointsFor=()=>[{x:0,y:0},{x:W,y:H}];
    const seatState=selectionModel(layout.seats,events.toggle,events.announce);
    const chairs=new Map(),targets=[],blockers=[],badges=new Map();
    const sections=layoutGroups.filter(g=>g.o.kind==='section');
    const splitSections=new Set(groups.flatMap(g=>g.admissionZones??[])),admissionMasks=new Map();
    const stageButton=byId('stage3'),faceButton=byId('face3');
    let stageAim,previewId,seatView=null,city,seatLabels,seatPads,accessFloor;
    // The pin is a temporary camera target. It has no seat ID or ticket quantity.
    let spot=null;
    const pin=document.createElement('span');
    pin.className='spot-pin';
    pin.hidden=true;
    pin.setAttribute('aria-hidden','true');
    host.append(pin);
    const chairSections=new Map(),tableSections=new Map(),tableSurfaces=[];
    for(const section of sections){
        for(const chair of section.chairs)chairSections.set(chair.seatId,section);
        for(const table of section.tables)if(table.tableId!=null)tableSections.set(table.tableId,section);
    }
    const navEvents=new AbortController();
    canvas.addEventListener('webglcontextlost',events.failed,{signal:navEvents.signal});
    let disposed=false,frame=0,top=false;
    const assets=new Set(),walls=[],labels=[];
    function keep(obj){assets.add(obj);return obj;}
    let lightTheatre,open;
    function request(){
        if(!frame&&!disposed)frame=requestAnimationFrame(()=>{
            frame=0;
            if(disposed||!host.clientWidth||!host.clientHeight)return;
            try {
                const eyeLevel=!!seatView||inside||(camera.position.y<ceiling&&orbit.getPolarAngle()>1.25);
                for(const mesh of admissionMasks.values())mesh.visible=!eyeLevel;
                if(city){
                    host.classList.toggle('eye-level',eyeLevel);
                    lightTheatre(true,renderer.domElement.height,eyeLevel,top,camera);
                    // The coloured markers are the map's selection layer.
                    // In the seated sightline the visitor sees the stone steps.
                    if(seatPads.visible===!!seatView){
                        seatPads.visible=!seatView;
                        // The cushions leave the stone, so their fixed shadows have to go too.
                        renderer.shadowMap.needsUpdate=true;
                    }
                    // Keep the selectable bowl crisp, recede the distant city
                    // into haze as the visitor moves from overview to a seat.
                    const span=city.scale.x;
                    scene.fog.near=eyeLevel?550*span:camera.position.distanceTo(orbit.target)+160*span;
                    scene.fog.far=scene.fog.near+2850*span;
                }
                if(pendants)pendants.visible=eyeLevel;
                for(const {mesh,x,z} of walls){
                    const eye=camera.position;
                    mesh.visible=(eye.x-mesh.position.x)*x+(eye.z-mesh.position.z)*z<=0;
                }
                const viewWidth=host.clientWidth,viewHeight=host.clientHeight;
                const pixel=2*Math.tan(camera.fov*Math.PI/360)/viewHeight;
                (room??hall)?.updateDetail?.(camera.position,pixel,{camera,eyeLevel,top});
                finishDetail?.(camera,pixel);
                if(ballroom||auditorium||room){
                    // Keep depth precision for the whole room, not only when far outside it.
                    const near=eyeLevel?room?.near??1:Math.max(4,(camera.position.y-ceiling-20)*.6);
                    if(near!==camera.near){camera.near=near;camera.updateProjectionMatrix();}
                }else fitDepthRange(camera,W,H,open?(eyeLevel?1:Math.max(2,(camera.position.y-ceiling)*.02)):.4);
                camera.updateMatrixWorld();
                positionPin(viewWidth,viewHeight);
                const occupiedLabels=[];
                for(const l of labels){
                    l.visible=false;
                    if(eyeLevel||(l.userData.section===focusedSection&&!isAdmission(focusedSection)))continue;
                    const ndc=l.position.clone().project(camera);
                    if(Math.abs(ndc.z)>1||Math.abs(ndc.x)>1||Math.abs(ndc.y)>1)continue;
                    const distance=-l.position.clone().applyMatrix4(camera.matrixWorldInverse).z;
                    const {limit,width,compact,hideNear}=l.userData;
                    if(distance<hideNear)continue;
                    const unitsPerPixel=distance*pixel;
                    if(distance>=limit||width/unitsPerPixel<(compact?13:arena?9:14))continue;
                    const {card}=l.userData;
                    const w=T.MathUtils.clamp(width/unitsPerPixel,card?.least??(compact?24:64),card?.most??(compact?56:138));
                    const h=w*(card?card.height/card.width:compact?.55:.22);
                    const x=ndc.x*viewWidth/2+(.5-l.center.x)*w,y=ndc.y*viewHeight/2+(.5-l.center.y)*h;
                    if(2*Math.abs(x)+w>viewWidth||2*Math.abs(y)+h>viewHeight)continue;
                    if(occupiedLabels.some(b=>2*Math.abs(b.x-x)<w+b.w+6 && 2*Math.abs(b.y-y)<h+b.h+6))continue;
                    occupiedLabels.push({x,y,w,h});
                    l.visible=true;
                    l.scale.set(w*unitsPerPixel,h*unitsPerPixel,1);
                }
                for(const badge of badges.values()){
                    badge.visible=!seatView;
                    if(seatView)continue;
                    const size=pixel*camera.position.distanceTo(badge.position)*(inside?12:17);
                    badge.scale.set(size,size,1);
                }
                // Start every shader at once, so the driver builds them side by side.
                if(firstFrame&&(open||auditorium||plan.plugin))renderer.compile(scene,camera);
                renderer.render(scene,camera);
                if(seatLabels)seatLabels.paint(camera,eyeLevel||orbit.getPolarAngle()>.5,badges);
                if(firstFrame){firstFrame=false;events.rendered();}
            }catch{events.failed();}
        });
    }
    const toWorld=(p,h=0)=>new T.Vector3(p.x,h,p.y);
    const limitZoom=direction=>constrainHallZoom(orbit,W,room&&top?room.depth:H,ceiling+8,direction,theatre?.frame??(top?room?.topFrame??null:room?.frame));
    let autoFit=true;
    function fit(){
        autoFit=true;
        limitZoom(top?new T.Vector3(0,1,.001):room?.direction?.(camera.aspect)??new T.Vector3(0,theatre ? .89 : 1.25,1));
        orbit.update();request();
    }
    function resize(){
        const w=host.clientWidth,h=host.clientHeight;
        if(!w||!h)return;
        renderer.setPixelRatio(Math.min(1.65,window.devicePixelRatio||1));
        renderer.setSize(w,h,false);
        camera.aspect=w/h;camera.updateProjectionMatrix();
        if(seatView)request();
        else if(autoFit)fit();
        else{
            if(!inside)limitZoom();
            request();
        }
    }
    function zoom(f){
        if(seatView){
            camera.fov=T.MathUtils.clamp(camera.fov*f,18,85);
            camera.updateProjectionMatrix();
            request();
            return;
        }
        autoFit=false;
        if(inside)return walk(f<1?48:-48);
        const v=camera.position.clone().sub(orbit.target);
        camera.position.copy(orbit.target).addScaledVector(v,f);orbit.update();
    }
    let inside=false,yaw=0,pitch=0,look=null,focusedSection=null;
    function positionPin(width,height){
        if(!spot||inside||seatView){pin.hidden=true;return;}
        const p=spot.anchor.clone().project(camera);
        pin.hidden=p.z<-1||p.z>1||Math.abs(p.x)>1||Math.abs(p.y)>1;
        if(pin.hidden)return;
        const y=(1-p.y)*height/2;
        pin.classList.toggle('below',y<45);
        pin.style.left=(1+p.x)*width/2+'px';
        pin.style.top=y+'px';
    }
    function clearPin(){
        spot=null;
        pin.hidden=true;
    }
    function pinAdmission(section,point){
        if(inside||seatView||!stageAim||!isAdmission(section))return;
        const floor=point.treadHeight??groundAt(point.x,point.y);
        spot={label:section.o.name,anchor:toWorld(point,floor),
            pose:standingPose(point,floor,stageAim,ceiling,theatre,room?.eyes?.standing)};
        events.announce('');
        updateSeatButton();
        request();
    }
    function updateSeatButton(){
        if(!stageButton||!faceButton)return;
        const seat=chairs.get(previewId);
        stageButton.hidden=!stageAim||(!seat&&!spot)||inside;
        stageButton.parentElement.classList.toggle('seated',!!seatView);
        stageButton.classList.toggle('standing',!!spot);
        faceButton.hidden=!seatView;
        stageButton.querySelector('span').textContent=seatView?'Back to map':spot?'Spot view':'Seat view';
        stageButton.setAttribute('aria-label',seatView?'Back to map':spot?'View from pin in '+spot.label:'View from seat '+(seat?.label||''));
        byId('help3').textContent=seatView?seatView.label+' · Drag to look around':
            inside?'Drag to look · Use + or − to walk':
            spot?'Tap the pin to see the stage · Hold to move it':
            seat&&stageAim?'Seat view · '+seat.label+' · Tap a chair to select':
            stageAim&&sections.some(isAdmission)?'Tap GA for tickets · Hold to drop a view pin':
            'Double-tap a section · Drag to pan · Pinch to zoom';
    }
    function cameraMode(mode){
        taps.reset();
        if(seatView)leaveSeat();
        clearPin();
        focusedSection=null;
        previewId=[...badges.keys()].at(-1);
        if(inside&&(theatre||room?.fov)){camera.fov=room?.fov??42;camera.updateProjectionMatrix();}
        inside=mode==='inside3';
        top=mode==='top3';
        orbit.enabled=!inside;
        look=null;
        for(const key of ['fit3','top3','inside3'])byId(key).setAttribute('aria-pressed',String(key===mode));
        updateSeatButton();
    }

    function turn(){
        camera.rotation.set(pitch,-yaw,0,'YXZ');
        camera.updateMatrixWorld();
        request();
    }
    function groundAt(x,z){
        return theatre?theatre.floor(x,z):room?.floor?room.floor(x,z):Math.max(floorHeight(groups,x,z),accessFloor?.(x,z)??0);
    }
    function walk(forward=0,sideways=0){
        const eye=camera.position;
        const x=eye.x+forward*Math.sin(yaw)+sideways*Math.cos(yaw);
        const z=eye.z-forward*Math.cos(yaw)+sideways*Math.sin(yaw);
        if(customRoom){
            // Clamping to the canvas can move a valid entry out of a narrow room.
            if(insideZone(customRoom.outline,{x,y:z})){eye.x=x;eye.z=z;}
        }else{
            eye.x=T.MathUtils.clamp(x,22,W-22);
            eye.z=T.MathUtils.clamp(z,22,(room?.depth??H)-22);
        }
        eye.y=groundAt(eye.x,eye.z)+(room?.eyes?.standing??(theatre?65:70));
        if(customRoom?.height)eye.y=Math.min(eye.y,customRoom.height*24-8);
        turn();
    }
    function face(x,z){
        const dx=x-camera.position.x,dz=z-camera.position.z;
        yaw=Math.atan2(dx,-dz);
        pitch=-Math.min(.14,Math.atan2(24,Math.hypot(dx,dz)));
        walk();
    }
    function enter(){
        autoFit=false;
        cameraMode('inside3');
        if(theatre){
            const view=theatreView(theatre,camera.aspect<.9);
            camera.position.set(view.x,view.y,view.z);
            camera.fov=view.fov;camera.updateProjectionMatrix();
            yaw=view.yaw;pitch=view.pitch;turn();return;
        }
        if(room?.entry){
            const {x,z,yaw:turned,pitch:tilt,fov}=room.entry(camera.aspect);
            camera.position.set(x,0,z);
            camera.fov=fov??camera.fov;camera.updateProjectionMatrix();
            yaw=turned;pitch=tilt;walk();return;
        }
        if(auditorium&&stageAim){
            const rear=groups.find(g=>g.balcony?.edges[0].length===2)?.tiers?.at(-1);
            if(rear){
                camera.position.set(rear.x,rear.height+70,rear.z);
                yaw=Math.atan2(stageAim.x-rear.x,rear.z-stageAim.z);
                pitch=Math.atan2(stageAim.y-camera.position.y,Math.hypot(stageAim.x-rear.x,stageAim.z-rear.z));
                walk();return;
            }
        }
        const entry=initialHallView(studio,customRoom,room?.depth??H);
        camera.position.set(entry.x,70,entry.y);
        face(entry.aim.x,entry.aim.y);
    }
    function listen(name,fn){
        host.addEventListener(name,fn,{signal:navEvents.signal,passive:false});
    }
    listen('contextmenu',e=>{if(inside||seatView)e.preventDefault();});
    listen('pointerdown',e=>{
        if(!(inside||seatView)||!e.isPrimary)return;
        host.setPointerCapture(e.pointerId);
        look={id:e.pointerId,x:e.clientX,y:e.clientY,pan:e.button===2||e.shiftKey};
    });
    listen('pointermove',e=>{
        if(look?.id!==e.pointerId)return;
        const x=e.clientX-look.x,y=e.clientY-look.y;
        look.x=e.clientX;look.y=e.clientY;
        if(look.pan&&!seatView)walk(-y*.8,x*.8);
        else{
            yaw+=x*.004;
            pitch=T.MathUtils.clamp(pitch-y*.003,-1.16,.92);
            turn();
        }
    });
    listen('lostpointercapture',e=>{if(look?.id===e.pointerId)look=null;});
    listen('wheel',e=>{
        if(seatView){e.preventDefault();zoom(e.deltaY<0?.9:1/.9);return;}
        if(!inside)return;
        e.preventDefault();
        walk(-T.MathUtils.clamp(e.deltaY*(e.deltaMode?12:.45),-90,90));
    });


    byId('fit3').onclick=()=>{cameraMode('fit3');fit();};
    byId('top3').onclick=()=>{cameraMode('top3');fit();};
    byId('inside3').onclick=enter;
    function faceStage(){
        if(!seatView)return;
        const pose=seatView.pose;
        camera.position.set(pose.x,pose.y,pose.z);
        camera.fov=room?.eyes?.fov??(theatre?65:50);
        camera.updateProjectionMatrix();
        yaw=pose.yaw;
        pitch=pose.pitch;
        look=null;
        turn();
    }
    function leaveSeat(){
        const saved=seatView;
        seatView=null;
        look=null;
        camera.position.copy(saved.position);
        camera.fov=saved.fov;
        camera.updateProjectionMatrix();
        orbit.target.copy(saved.target);
        orbit.enabled=true;
        orbit.update();
        updateSeatButton();
        request();
    }
    function toggleSeatView(){
        taps.reset();
        if(seatView)return leaveSeat();
        const chair=chairs.get(previewId);
        if((!chair&&!spot)||!stageAim||inside)return;
        const pose=spot?.pose??seatedPose(chair,stageAim,ceiling,room?2.75:2.25,room?.eyes?.seated);
        seatView={pose,label:spot?.label??chair.label,target:orbit.target.clone(),position:camera.position.clone(),fov:camera.fov};
        orbit.enabled=false;
        events.announce('');
        faceStage();
        updateSeatButton();
    }
    orbit.addEventListener('start',()=>{autoFit=false;});
    orbit.addEventListener('change',()=>{
        if(!inside)limitZoom();
        if(orbit.getDistance()>=orbit.maxDistance-1e-5)focusedSection=null;
        request();
    });
    const hallChairShapes=studio.hallScene?.chairShapes;
    const furniture=[];
    function populate(){
    furniture.length=0;
    for(const g of layoutGroups){
        const {o}=g;
        const centers=new Map(g.tables.map(t=>[t.label,rotate(o,t.x+t.w/2,t.y+t.d/2)]));
        for(const t of [...g.chairs,...g.tables]){
            const depth=t.d||t.h,p=rotate(o,t.renderCenterX??(t.x+t.w/2),t.y+depth/2);
            const center=centers.get(t.rowLabel);
            const angle=center?Math.atan2(p.x-center.x,p.y-center.y):-(o.angle+(t.renderRotation??t.rotation??0))*Math.PI/180;
            furniture.push({p,t,depth,angle,color:o.color,chairShape:hallChairShapes?.[o.name],owner:o});
        }
    }
    }
    if(!theatre)populate();
    function label(text,x,y,z,width,limit=Infinity,hideNear=0,card=null){
        const compact=Number.isFinite(limit);
        const c=document.createElement('canvas');c.width=card?.width??(compact?204:512);c.height=card?.height??112;
        const pen=c.getContext('2d');
        function paint(quantity,status){
            if(card)return card.paint(pen,text,quantity,status);
            const selected=quantity||status==='selected',disabled=status==='unavailable';
            pen.clearRect(0,0,c.width,c.height);
            pen.fillStyle=selected?'#ff992e':disabled?'#53565c':arena||theatre||ballroom?'#160f20ed':'#fffdf8f5';
            pen.beginPath();
            if(pen.roundRect)pen.roundRect(4,4,c.width-8,104,30);else pen.rect(4,4,c.width-8,104);
            pen.fill();
            pen.strokeStyle=selected?'#fff3ce':disabled?'#b7b9bd':auditorium?'#cfc4b2':'#c79553';pen.lineWidth=auditorium&&!selected&&!disabled?3:6;pen.stroke();
            pen.font='600 70px Segoe UI';pen.textAlign='center';
            pen.fillStyle=selected?'#2a1303':disabled||arena||theatre||ballroom?'#fff6e5':'#4c342a';
            const prefix=disabled?'× ':status==='selected'?'✓ ':'';
            pen.fillText(quantity?text+' × '+quantity:prefix+text,c.width/2,80,c.width-29);
        }
        paint(0);
        const tex=keep(new T.CanvasTexture(c));tex.colorSpace=T.SRGBColorSpace;
        const sprite=new T.Sprite(keep(new T.SpriteMaterial({map:tex,depthTest:false,depthWrite:false,toneMapped:false})));
        sprite.renderOrder=30;
        sprite.position.set(x,y,z);sprite.scale.set(width,width*112/512,1);
        sprite.userData={limit,width,compact,hideNear,card};scene.add(sprite);labels.push(sprite);
        sprite.userData.refresh=(quantity,status)=>{
            if(sprite.userData.quantity===quantity&&sprite.userData.status===status)return;
            sprite.userData.quantity=quantity;
            sprite.userData.status=status;
            paint(quantity,status);
            tex.needsUpdate=true;
        };
        return sprite;
    }
    const isAdmission=group=>group&&events.isAdmission?.(group.o.source?.clientKey);
    function drawSplitAdmission(){
        if(room?.admission)return;
        for(const group of groups){
            if(!group.admissionZones?.length)continue;
            const zones=group.admissionZones.map(section=>({section,points:section.points,color:section.o.color}));
            for(const {zone,mesh,anchor,top,width} of admissionPanels(T,group,zones,keep,!!theatre)){
                const {section}=zone;
                section.admissionTop=top;
                mesh.userData.section=section;
                open?.dressZone(group,zone,mesh);
                scene.add(mesh);
                blockers.push(mesh);
                admissionMasks.set(section,mesh);
                label(section.o.name,anchor.x,anchor.height+12,anchor.y,width).userData.section=section;
            }
        }
    }
    function createTheatre(){
        host.classList.add('theatre');
        open=openTheatre({scene,renderer,layout,plan:theatre,appearance,keep,request});
        const model=open.model;
        city=open.city;lightTheatre=open.update;seatPads=model.pads;
        scene.traverse(m=>{
            if(m.isInstancedMesh)keep(m);
            if(m.geometry)keep(m.geometry);
            if(m.material)keep(m.material);
            if(m.material)for(const value of Object.values(m.material))if(value?.isTexture)keep(value);
        });
        stageAim=model.aim;
        if(model.pads.count)targets.push(model.pads);
        for(const section of sections){
            if(splitSections.has(section)||!isAdmission(section))continue;
            const {cx,cy,inner,outer}=section.radial;
            const level=section.levels[Math.floor(section.levels.length/2)];
            label(section.o.name,cx,level.height+7,cy-(inner+outer)/2,Math.min(300,section.o.w*.55))
                .userData.section=section;
        }
        blockers.push(...model.obstructions);
        for(const seat of model.seats)chairs.set(seat.id,{...seat,color:new T.Color(seat.color)});
        seatLabels=theatre.labels(host);
    }
    // Plugins supply architecture only. Selection, camera and booking remain host-owned.
    // One that returns a description (aim, frame, floor…) replaces the default room,
    // like the built-in ballroom. One that returns nothing only adds to the CUSTOM scene.
    function buildPlugin(){
        const root=new T.Group();
        scene.add(root);
        const surfaces=groups.map(g=>g.o);
        room=modules.buildPlugin({THREE:T,root,keep,width:W,height:H,ceiling,appearance,
            stagePoints:layout.stagePoints??[],surfaces,hallScene:customRoom,
            scene,renderer,request,sections,furniture,label,targets,blockers,chairs,isAdmission})??null;
        if(!room)return false;
        stageAim=room.aim;pendants=room.pendants;
        ceiling=room.ceiling??ceiling;
        if(room.fov){camera.fov=room.fov;camera.updateProjectionMatrix();}
        return true;
    }
    function createScene(){
        if(ballroom){
            room=buildBallroom({scene,keep,renderer,request,W,H,height:ceiling,layoutGroups,groups,label,walls,targets,blockers,chairs,tableSurfaces,adaptiveDetail:true,
                gates:layout.layoutObjects.filter(o=>/^(GATE|ENTRANCE)/.test(o.objectType)),appearance});
            stageAim=room.aim;pendants=room.pendants;
            return;
        }
        if(plan.plugin&&buildPlugin())return;
        scene.add(auditorium?new T.HemisphereLight(0xfffcf6,0xd4c9b8,2.07):new T.HemisphereLight(palette.sky,0xe0d4cb,1.04));
        const sun=keep(new T.DirectionalLight(0xfff3df,auditorium?1.05:1.42));
        const bounds=new T.Box3().setFromPoints((!arena&&occupied.length?occupied:pointsFor()).map(p=>toWorld(p)));
        bounds.max.y=Math.max(0,...groups.map(tierTop));
        const focus=bounds.getCenter(new T.Vector3());
        const radius=Math.max(160,bounds.getSize(new T.Vector3()).length()*.53+60);
        sun.target.position.copy(focus);
        sun.position.copy(focus).addScaledVector(new T.Vector3(-.46,1,.36),radius*2);
        sun.castShadow=true;
        const pixels=Math.min(1024,renderer.capabilities.maxTextureSize);
        sun.shadow.mapSize.set(pixels,pixels);
        Object.assign(sun.shadow.camera,{left:-radius,right:radius,top:radius,bottom:-radius,near:1,far:radius*4});
        sun.shadow.camera.updateProjectionMatrix();
        sun.shadow.bias=-.00018;sun.shadow.normalBias=auditorium?2.6:.25;
        if(auditorium){sun.shadow.radius=2;sun.shadow.bias=-.0006;}
        scene.add(sun,sun.target);
        const rim=new T.DirectionalLight(0xffdeb0,auditorium?.12:.56);
        rim.position.set(3,4,-5);scene.add(rim);

        const mats=new Map();
        function material(color){
            if(typeof color==='object')return color;
            if(!mats.has(color))mats.set(color,keep(new T.MeshStandardMaterial({color,roughness:color===gold?.35:.71,metalness:color===gold?.28:.015})));
            return mats.get(color);
        }
        const box=keep(new T.BoxGeometry()),soft=keep(new RoundedBoxGeometry(1,1,1,1,.14));
        const cylinder=keep(new T.CylinderGeometry(.5,.5,1,32));
        const oval=keep(new T.SphereGeometry(.5,14,9));
        const batches=new Map(),dummy=new T.Object3D();
        function add(geo,mat,x,y,z,w,h,d,angle=0){
            const m=material(mat);
            if(!batches.has(geo))batches.set(geo,new Map());
            const list=batches.get(geo);
            if(!list.has(m))list.set(m,[]);
            dummy.position.set(x,y,z);dummy.scale.set(w,h,d);dummy.rotation.set(0,angle,0);
            dummy.updateMatrix();
            const matrix=dummy.matrix.clone();
            list.get(m).push(matrix);
            return matrix;
        }
        let seed=109;
        function random(){seed=(seed*16807)%2147483647;return seed/2147483647;}
        const art=ballroomArt(keep,random,palette,stage);
        const floor=art.carpet;floor.colorSpace=T.SRGBColorSpace;
        floor.anisotropy=Math.min(8,renderer.capabilities.getMaxAnisotropy());
        floor.wrapS=floor.wrapT=T.RepeatWrapping;const pitch=212;floor.repeat.set(W/pitch,H/pitch);
        const floorMat=keep(new T.MeshStandardMaterial(auditorium?{color:finish?.trim??0xffebcb,roughness:.84}:
            arena?{color:finish?.arena??0x34313c,roughness:.48}:{map:floor,roughness:.67}));
        const useDefaultFloor=!auditorium&&!customRoom;
        if(useDefaultFloor)add(box,floorMat,W/2,-6,H/2,W,12,H);
        // Feathered ambient shadows under the room and under each furniture group.
        const shade=document.createElement('canvas');shade.width=shade.height=128;
        const sc=shade.getContext('2d'),fade=sc.createRadialGradient(64,64,4,64,64,64);
        fade.addColorStop(0,'#452615a0');fade.addColorStop(.56,'#58311260');fade.addColorStop(1,'#4a260c00');
        sc.fillStyle=fade;sc.fillRect(0,0,128,128);
        const contact=keep(new T.MeshBasicMaterial({map:keep(new T.CanvasTexture(shade)),transparent:true,depthWrite:false}));
        const plane=keep(new T.PlaneGeometry().rotateX(-half));
        const ambient=document.createElement('canvas');ambient.width=ambient.height=512;
        const ac=ambient.getContext('2d');ac.shadowColor='#6d50384f';ac.shadowBlur=18;ac.shadowOffsetY=6;
        ac.fillStyle='#977756';ac.fillRect(38,38,436,436);
        const base=keep(new T.MeshBasicMaterial({map:keep(new T.CanvasTexture(ambient)),transparent:true,depthWrite:false}));
        if(useDefaultFloor)add(plane,base,W/2,-12.8,H/2,W*512/436,1,H*512/436);
        if(useDefaultFloor)for(const offset of [13,18]){
            for(const z of [offset,H-offset])add(box,gold,W/2,.16,z,W-2*offset,.28,1.4);
            for(const x of [offset,W-offset])add(box,gold,x,.16,H/2,1.4,.28,H-2*offset);
        }
        const crystal=keep(new T.MeshStandardMaterial({color:0xffebc9,roughness:.2,metalness:.16,transparent:true,opacity:.54,depthWrite:false}));
        const bud=keep(new T.IcosahedronGeometry(.5,0));
        const foliage=keep(new T.IcosahedronGeometry(.5,1));
        function bouquet(x,z,base,r){
            add(cylinder,gold,x,base+r*.5,z,r*.65,r,r*.65);
            for(let i=0;i<10;i++){
                const phi=i*2.4;
                const x1=x+Math.cos(phi)*r*.58,z1=z+Math.sin(phi)*r*.58;
                add(bud,i%2?0x30452c:0x526137,x1,base+r*1.15,z1,r*.78,r*.6,r*.32,-phi);
                const u=x+Math.cos(phi)*r*(i<7?.58:.23),v=z+Math.sin(phi)*r*(i<7?.58:.23);
                const y=base+r*(i<7?1.43:1.83);
                add(foliage,[0xffecdc,0xd38875,0xf8c09a,0xfff7e0][i%4],u,y,v,r*.57,r*.56,r*.58);
                add(bud,0xffdb91,u,y+r*.24,v,r*.28,r*.14,r*.28);
            }
        }
        function tableDecor(x,z,w,d,a,round,base){
            const r=Math.min(6,Math.min(w,d)*.105);
            const long=Math.max(w,d),short=Math.min(w,d);
            const angle=a+(d>w?half:0),c=Math.cos(angle),s=Math.sin(angle);
            const n=round?1:Math.max(1,Math.min(18,Math.floor(long/short)));
            for(let i=0;i<n;i++){
                const u=((i+.5)/n-.5)*long;
                bouquet(x+c*u,z-s*u,base+19.2,r);
            }
            const places=round?Math.max(4,Math.min(12,Math.floor(w/10))):Math.max(2,Math.min(48,Math.round(2*long/short)));
            for(let i=0;i<places;i++)for(const side of round?[1]:[-1,1]){
                const theta=(i+.4)*2*Math.PI/places;
                const u=round?Math.cos(theta)*w*.29:((i+.78)/places-.5)*long;
                const v=round?Math.sin(theta)*d*.29:side*short*.165;
                const px=x+c*u+s*v,pz=z-s*u+c*v;
                add(cylinder,gold,px,base+19.4,pz,r*.48,.28,r*.48);
                add(cylinder,crystal,px,base+19.5+r*.27,pz,r*.12,r*.55,r*.12);
                add(oval,crystal,px,base+19.5+r*.72,pz,r*.6,r*.75,r*.6);
            }
        }
        let cloth;
        const surfaces=new Map();
        function dressTable(x,z,w,d,a,round,base){
            if(round){
                // A radial setting keeps dishes inside the circular edge.
                const count=Math.max(4,Math.min(12,Math.floor(w/10)));
                for(let i=0;i<count;i++){
                    const theta=i*2*Math.PI/count+a,px=x+w*.35*Math.cos(theta),pz=z+w*.35*Math.sin(theta);
                    const diameter=Math.min(w*.2,w*1.8/count);
                    add(cylinder,gold,px,base+19.25,pz,diameter,.45,diameter);
                    add(cylinder,0xfffaf0,px,base+19.65,pz,diameter*.9,.45,diameter*.9);
                }
                return;
            }
            if(!cloth){
                const linen=keep(new T.TextureLoader().load(new URL('./venue/linen.webp',import.meta.url).href,request));
                linen.colorSpace=T.SRGBColorSpace;
                linen.wrapS=T.MirroredRepeatWrapping;
                linen.anisotropy=Math.min(8,renderer.capabilities.getMaxAnisotropy());
                cloth=keep(new T.MeshStandardMaterial({map:linen,color:0xfffaf5,roughness:.82}));
            }
            // Linen contains two place settings per side. Repeat square tiles along
            // the long axis, keeping the same world scale for both UV coordinates.
            const long=Math.max(w,d),short=Math.min(w,d);
            const repeats=Math.max(1,Math.round(2*long/short)/2);
            const tile=Math.min(short,long/repeats);
            if(!surfaces.has(repeats)){
                const surface=keep(new T.PlaneGeometry().rotateX(-half));
                const uv=surface.attributes.uv;
                for(let i=0;i<uv.count;i++)uv.setX(i,uv.getX(i)*repeats);
                surfaces.set(repeats,surface);
            }
            return add(surfaces.get(repeats),cloth,x,base+19.08,z,tile*repeats,1,tile,a+(d>w?half:0));
        }
        hall=auditorium?auditoriumShell({scene,keep,walls,box,plane,cylinder,add,material,W,H,ceiling,groups,appearance,renderer}):null;
        if(hall){
            pendants=hall.soffit;
            accessFloor=buildAuditoriumAccess({scene,keep,box,groups,W,H,ceiling,appearance,blockers,shell:hall});
        }else if(studio.architectureTemplate!=='CUSTOM')ballroomShell();
        function ballroomShell(){
        // Modular wall panels scale in number, not in height, with the room.
        const glow=keep(new T.SpriteMaterial({map:art.glow,color:lighting?.lamp??0xffda93,transparent:true,blending:T.AdditiveBlending,depthWrite:false}));
        const folds=keep(new T.PlaneGeometry(1,1,96,10));
        const position=folds.attributes.position;
        for(let i=0;i<position.count;i++){
            const u=position.getX(i),v=position.getY(i);
            position.setZ(i,1.6*Math.cos(u*32*Math.PI)*(1.1-v*.25));
        }
        folds.computeVertexNormals();
        const velvet=keep(new T.MeshStandardMaterial({map:art.drape,roughness:.98,side:T.DoubleSide}));
        function wall(x,z,length,angle,nx,nz){
            const root=new T.Group();root.position.set(x,0,z);root.rotation.y=angle;
            function block(color,cx,cy,cz,w,h,d){
                const mesh=new T.Mesh(box,material(color));
                mesh.position.set(cx,cy,cz);mesh.scale.set(w,h,d);root.add(mesh);
            }
            block(arena?0x1c1926:0xe4cda9,0,51,0,length,102,8);
            for(const y of [4,88,99])block(cream,0,y,0,length,6,17);
            for(const y of [9,83,95])block(gold,0,y,0,length,1.5,20);
            const count=Math.ceil(length/155);
            for(let i=0;i<count;i++){
                const u=(i+.5)*length/count-length/2,span=length/count;
                block(0xb28047,u,46,0,span-23,65,10);
                block(arena?0x373443:0xf8ead7,u,46,0,span-26,62,12);
                block(0xd3b07d,u,46,0,span-32,56,13);
                block(palette.wall,u,46,0,span-34,54,14);
                if(arena){
                    block(0x252230,u,46,0,span-29,61,15);
                    block(gold,u,20,0,span-42,1,17);
                }else if(i%3!==0){
                    const curtain=new T.Mesh(folds,velvet);
                    curtain.position.set(u,46,angle?-nx*10:-nz*10);
                    curtain.scale.set(span-38,56,1);
                    root.add(curtain);
                    block(gold,u,76,0,span-26,2,24);
                }
                const x=u-span/2;
                block(cream,x,47,0,12,80,20);
                for(const y of [13,78])block(gold,x,y,0,16,3,25);
                block(gold,x,49,0,6,28,23);
                block(0xfff3c6,x,50,0,7,18,28);
                for(const sign of [-1,1]){
                    const lamp=new T.Sprite(glow);
                    lamp.position.set(x,50,sign*16);
                    lamp.scale.set(53,82,1);root.add(lamp);
                }
            }
            root.scale.y=ceiling/102;
            scene.add(root);walls.push({mesh:root,x:nx,z:nz});
        }
        wall(W/2,0,W,0,0,-1);wall(W/2,H,W,0,0,1);
        wall(0,H/2,H,half,-1,0);wall(W,H/2,H,half,1,0);
        // Opaque from inside, with a translucent cutaway and cornice from above.
        const ceilingTile=document.createElement('canvas');
        ceilingTile.width=ceilingTile.height=512;
        const ceilingPen=ceilingTile.getContext('2d');
        ceilingPen.fillStyle='#e8d5be';ceilingPen.fillRect(0,0,512,512);
        for(const inset of [4,14,22,42]){
            ceilingPen.strokeStyle=inset===14?'#947040':'#fff2dc';
            ceilingPen.lineWidth=inset===14?4:7;
            ceilingPen.strokeRect(inset,inset,512-inset*2,512-inset*2);
        }
        const pool=ceilingPen.createRadialGradient(256,256,0,256,256,210);
        pool.addColorStop(0,'#ffffff');pool.addColorStop(.12,'#fffde6');pool.addColorStop(.16,'#cfa460');pool.addColorStop(.19,'#fff8cc');pool.addColorStop(1,'#fff2d500');
        ceilingPen.fillStyle=pool;ceilingPen.fillRect(0,0,512,512);
        const ceilingMap=keep(new T.CanvasTexture(ceilingTile));
        ceilingMap.anisotropy=Math.min(8,renderer.capabilities.getMaxAnisotropy());
        ceilingMap.colorSpace=T.SRGBColorSpace;
        ceilingMap.wrapS=ceilingMap.wrapT=T.RepeatWrapping;
        ceilingMap.repeat.set(Math.max(1,Math.round(W/190)),Math.max(1,Math.round(H/190)));
        const roof=new T.Mesh(plane,keep(new T.MeshBasicMaterial({map:ceilingMap,color:0xcebaa9,side:T.BackSide})));
        roof.position.set(W/2,ceiling,H/2);roof.scale.set(W,1,H);
        scene.add(roof);
        const cutaway=new T.Mesh(plane,keep(new T.MeshBasicMaterial({
            map:ceilingMap,transparent:true,opacity:.105,depthWrite:false
        })));
        cutaway.position.copy(roof.position);cutaway.scale.copy(roof.scale);
        scene.add(cutaway);
        const lip=Math.min(15,W*.023,H*.023);
        // A solid roof edge would run across the arena's stands and entrance signs.
        const cornice=arena?[]:[[0,lip,finish?.wall??0xe0c697],[lip,2,appearance.metal??0xa77939],[lip+3,1.5,finish?.trim??0xffebc7]];
        for(const [offset,width,color] of cornice){
            const inset=offset+width/2;
            const edge=keep(new T.MeshBasicMaterial({color,side:T.FrontSide}));
            for(const side of [-1,1]){
                const along=new T.Mesh(plane,edge),across=new T.Mesh(plane,edge);
                along.scale.set(W-2*offset,1,width);
                along.position.set(W/2,ceiling+.3,H/2+side*(H/2-inset));
                across.scale.set(width,1,H-2*(offset+width));
                across.position.set(W/2+side*(W/2-inset),ceiling+.3,H/2);
                scene.add(along,across);
            }
        }
        const mount=new T.Group();
        scene.add(mount);pendants=mount;
        const glass=keep(new T.OctahedronGeometry(.5));
        const gem=keep(new T.MeshStandardMaterial({color:0xfff7e1,roughness:.16,metalness:.23,emissive:lighting?.lamp??0xe4a14a,emissiveIntensity:.56*appearance.intensity}));
        const pieces=[],frames=[],lights=[];
        function piece(list,x,y,z,w,h,d){
            dummy.position.set(x,y,z);dummy.rotation.set(0,0,0);dummy.scale.set(w,h,d);
            dummy.updateMatrix();list.push(dummy.matrix.clone());
        }
        const gleam=keep(new T.SpriteMaterial({map:art.glow,blending:T.AdditiveBlending,transparent:true,depthWrite:false}));
        const rows=Math.min(4,Math.max(1,Math.floor(H/400)));
        for(let row=0;row<rows;row++)for(const side of [.24,.76]){
            const x=W*side,z=H*(row+.55)/rows;
            const r=Math.min(37,W*.072,H*.09);
            piece(frames,x,ceiling-10,z,2,20,2);
            for(let j=0;j<3;j++){
                const y=ceiling-21-j*10,rad=r*(1-j*.27);
                piece(frames,x,y,z,rad*2,2,rad*2);
                for(let i=0;i<32;i++){
                    const t=i*Math.PI/16;
                    const px=x+rad*Math.cos(t),pz=z+rad*Math.sin(t);
                    piece(pieces,px,y-6,pz,4,13+(i%2)*4,4);
                    if(j===0&&i%4===0)piece(lights,px,y+4,pz,5,11,5);
                    if(!j&&i%2===0)for(let k=1;k<6;k++){
                        const f=k/6;
                        piece(pieces,x+(px-x)*f,ceiling-6-14*Math.sqrt(f),z+(pz-z)*f,3,5,3);
                    }
                }
            }
            const spark=new T.Sprite(gleam);spark.position.set(x,ceiling-33,z);
            spark.scale.set(r*4,r*3,1);mount.add(spark);
        }
        for(const [list,geometry,mat] of [[pieces,glass,gem],[frames,cylinder,material(gold)],[lights,oval,keep(new T.MeshBasicMaterial({color:lighting?.lamp??0xfff5cf}))]]){
            const mesh=keep(new T.InstancedMesh(geometry,mat,list.length));
            list.forEach((matrix,i)=>mesh.setMatrixAt(i,matrix));mount.add(mesh);
        }
        }
        const halo=keep(new T.MeshBasicMaterial({map:contact.map,color:lighting?.lamp??0xffcf7a,transparent:true,depthWrite:false,blending:T.AdditiveBlending}));
        function lightStage(o,points,path){
            const bulb=keep(new T.MeshBasicMaterial({color:lighting?.lamp??0xffefc6}));
            for(let i=0;i<points.length;i++){
                const from=points[i],to=points[(i+1)%points.length];
                const length=Math.hypot(to.x-from.x,to.y-from.y);
                const n=Math.max(1,Math.floor(length/27));
                for(let j=0;j<n;j++){
                    const k=(j+.5)/n;
                    const x=from.x+(to.x-from.x)*k,z=from.y+(to.y-from.y)*k;
                    add(cylinder,bulb,x,25.5,z,3.4,2,3.4);
                    add(plane,halo,x,26.6,z,18,1,18);
                }
            }
            if(o.deckSign){
                // Open stages are viewed from every side. Keep the sign on the
                // deck, without adding a vertical screen, posts or rear truss.
                const {centre,width,height}=o.deckSign;
                const face=keep(new T.MeshBasicMaterial({map:art.backdrop(o.name)}));
                const sign=new T.Mesh(keep(new T.PlaneGeometry(width,height).rotateX(-half)),face);
                sign.position.set(centre.x,25,centre.y);
                sign.rotation.y=-o.angle*Math.PI/180;
                scene.add(sign);
                stageAim=toWorld(centre,25);
                return;
            }
            // Find a continuous span on the actual polygon, even for concave stages.
            let span=0,left=0,row=0;
            for(let i=1;i<=18;i++){
                const y=i*o.h/20,xs=[];
                path.forEach((p,k)=>{
                    const q=path[(k+1)%path.length];
                    if((p.y>y)!==(q.y>y))xs.push(p.x+(q.x-p.x)*(y-p.y)/(q.y-p.y));
                });
                xs.sort((a,b)=>a-b);
                for(let k=1;k<xs.length;k+=2){
                    const width=xs[k]-xs[k-1];
                    if(width>span){span=width;left=xs[k-1];row=y;}
                }
            }
            const mid=rotate(o,left+span/2,row);
            const width=span*.87,height=Math.min(105,width*.37);
            // Aim at the centre of the real stage backdrop, including concave
            // outlines and side stages, rather than the tip of a runway.
            stageAim=toWorld(mid,25+height/2);
            if(span<28)return;
            const angle=-o.angle*Math.PI/180;
            const screen=keep(new T.MeshBasicMaterial({map:art.backdrop(o.name),side:T.DoubleSide}));
            const screenGeo=keep(new T.PlaneGeometry(width,height));
            const panel=new T.Mesh(screenGeo,screen);
            const back=rotate(o,left+span/2,row-4);
            panel.position.set(back.x,25+height/2,back.y);
            panel.rotation.y=angle;scene.add(panel);blockers.push(panel);
            for(const side of [-1,1]){
                const edge=rotate(o,left+span/2+side*width*.5,row);
                add(box,gold,edge.x,25+height/2,edge.y,3,height,5,angle);
                for(const offset of [.35,.39,.43]){
                    const vase=rotate(o,left+span/2+side*width*offset,row+Math.min(30,o.h*.22));
                    bouquet(vase.x,vase.y,24,Math.min(13,width*.027));
                }
                for(let j=0;j<3;j++){
                    const speaker=rotate(o,left+span/2+side*width*.45,row+7);
                    add(box,0x1f1921,speaker.x,38+j*18,speaker.y,14,17,14,angle);
                }
            }
            // In a customised room the builder owns every directed light.
            if(customRoom?.finishes?.base)return;
            const rig=143;
            add(box,0x332b36,mid.x,rig,mid.y,span*.94,3,4,angle);
            const count=Math.max(3,Math.min(9,Math.floor(span/75)));
            const spots=lighting?.spots??(arena?[0x996aff,0xe562ff,0x7556ff]:[0x8ccaff,0xffce91,0xffacd6,0xffe8b3]);
            const radius=Math.min(42,span/count*.46,o.h*.28);
            for(let i=0;i<count;i++){
                const u=left+span*(.08+.84*i/(count-1));
                const head=rotate(o,u,row);
                let v=row;
                for(let j=1;j<=10;j++){
                    const next=row+j*Math.min(4,o.h*.04);
                    if(!insideZone(path,{x:u,y:next}))break;
                    v=next;
                }
                const aim=rotate(o,u,(v+row)/2);
                const tint=spots[i%spots.length];
                const start=toWorld(head,rig-7),end=toWorld(aim,24.4);
                add(cylinder,0x302c38,head.x,rig-4,head.y,10,7,10);
                add(cylinder,bulb,head.x,rig-7.5,head.y,8,1,8);
                const flash=new T.Sprite(keep(new T.SpriteMaterial({map:art.glow,color:tint,transparent:true,depthWrite:false,blending:T.AdditiveBlending})));
                flash.position.copy(start);flash.scale.setScalar(35);scene.add(flash);
                const beam=new T.Mesh(keep(new T.CylinderGeometry(3,radius,start.distanceTo(end),24,1,true)),
                    keep(new T.MeshBasicMaterial({color:tint,transparent:true,opacity:.105*appearance.intensity,depthWrite:false,blending:T.AdditiveBlending})));
                beam.position.lerpVectors(start,end,.5);
                beam.quaternion.setFromUnitVectors(up,start.clone().sub(end).normalize());
                scene.add(beam);
                // Bound the lighting cost independently of the stage width.
                if(i===0||i===Math.floor(count/2)||i===count-1){
                    const light=new T.SpotLight(tint,66000,240,Math.atan2(radius,rig-33),.72,2);
                    light.position.copy(start);light.target.position.copy(end);
                    scene.add(light,light.target);
                }
            }
        }
        // Use the editor footprints for both placement and rotation. Stand
        // seats are decorative instances, never members of the raycast targets.
        const strip=keep(new T.MeshBasicMaterial({color:0xffdf93}));
        function fixture(o){
            const {w,h}=o,angle=-o.angle*Math.PI/180;
            const base=o.source.layoutZ||0,height=o.source.objectHeight;
            function part(geometry,mat,u,y,v,sx,sy,sz){
                const p=rotate(o,u,v);
                add(geometry,mat,p.x,base+y,p.y,sx,sy,sz,angle);
            }
            if(o.name==='BOOTH'){
                part(box,0x251823,w/2,height*.17,h/2,w,height*.34,h);
                part(box,gold,w/2,height*.35,h/2,w,3,h);
                for(const x of [4,w-4])for(const z of [4,h-4])
                    part(box,gold,x,height*.65,z,5,height*.68,5);
                part(box,0x2a1e29,w/2,height*.96,h/2,w,height*.13,h);
                for(const z of [4,h-4])part(box,strip,w/2,height*.86,z,w,4,3);
                const p=rotate(o,w/2,h/2);
                label(o.name,p.x,base+height+6,p.y,Math.min(120,w));
                return;
            }
            const rows=Math.max(1,Math.min(12,Math.round(h/35)));
            const columns=Math.max(1,Math.min(32,Math.round((w-40)/23)));
            const pitch=(w-30)/columns,step=h/rows,size=Math.min(pitch*.88,step*.72);
            for(let i=0;i<rows;i++){
                const z=(i+.5)*step,level=height*(rows-i)/rows;
                part(box,0x443642,w/2,level/2,z,w,level,step);
                for(const x of [8,w-8])part(box,strip,x,level+1,z+step*.42,14,1.6,3);
                for(let j=0;j<columns;j++){
                    const x=15+(j+.5)*pitch;
                    part(soft,appearance.upholstery??0x84112b,x,level+size*.32,z,size,size*.48,size*.84);
                    part(soft,appearance.upholstery??0xca1736,x,level+size*.72,z-size*.38,size,size*.84,size*.19);
                }
            }
            for(let i=0;i<=8;i++)part(box,gold,3+(w-6)*i/8,16,h-2,2,32,2);
            part(box,gold,w/2,32,h-2,w,2,2);
        }
        const riser=material(0x43343f),concrete=material(0x808995);
        const safety=keep(new T.MeshBasicMaterial({color:0xffc326}));
        blockers.push(...hall?.stands()??[]);
        const balconies=buildBalconies(hall?groups.filter(g=>!g.balcony):groups,appearance);
        if(balconies){
            keep(balconies.geometry);
            keep(balconies.material);
            scene.add(balconies);
            blockers.push(balconies);
        }
        function drawTiers({tiers=[],tierSetting,balcony,curvedTreads,underside=0}){
            if(balcony||curvedTreads)return;
            const outdoor=tierSetting==='OUTDOOR';
            for(const {x,z,width,depth,height,front,angle=0} of tiers){
                if(height<=0)continue;
                // The centre is already in world space. Rotate the trim around it.
                const a=-angle*Math.PI/180,c=Math.cos(a),s=Math.sin(a);
                const band=Math.min(depth*.3,outdoor?3.2:1.8);
                const edge=front*(depth-band)/2;
                add(box,outdoor?concrete:riser,x,(height+underside)/2,z,width,height-underside,depth,a);
                add(box,outdoor?safety:gold,x+edge*s,height,z+edge*c,width,1.2,band,a);
                const marker=Math.min(4,width*.14);
                for(const side of [-1,1]){
                    const u=side*(width/2-marker);
                    add(box,strip,x+u*c,height+.6,z-u*s,marker,1,depth*.6,a);
                }
            }
        }
        function zone(section){
            const {o,points,tables,tiers=[]}=section;
            const isLounge=tables.length>0;
            const outline=new T.Shape(points.map(v=>new T.Vector2(v.x,-v.y)));
            const tile=keep(new T.ShapeGeometry(outline).rotateX(-half));
            const surface=keep(new T.MeshStandardMaterial({
                color:isLounge?0xe9dcd2:o.color,roughness:.58,metalness:.07
            }));
            const mesh=new T.Mesh(tile,surface);
            const level=section.floorHeight??0;
            mesh.position.y=level+.5;mesh.receiveShadow=true;scene.add(mesh);
            const edge=keep(new T.BufferGeometry().setFromPoints(points.map(v=>toWorld(v,level+1))));
            scene.add(new T.LineLoop(edge,strip));
            if(o.surfaceUse==='EMPTY')return;
            // Choose a point inside the polygon, even for a notched floor.
            const p=[.5,.72,.28,.12,.88].map(y=>rotate(o,o.w/2,o.h*y))
                .find(p=>insideZone(points,p))||points[0];
            const terrace=section.balcony?.admission;
            const height=terrace?tiers[Math.floor(tiers.length/2)].height+12:tierTop(section)+(isLounge?36:65);
            const sign=label(o.name,p.x,height,p.y,Math.min(o.w*.44,210),
                Infinity,!terrace&&(tiers.length||isLounge)?750:0);
            sign.userData.section=section;
        }
        for(const group of groups){
            if(group.o.surfaceType==='FLAT'&&group.floorHeight){
                const shape=new T.Shape(group.points.map(p=>new T.Vector2(p.x,-p.y)));
                const bottom=group.underside??0;
                const geo=keep(new T.ExtrudeGeometry(shape,{depth:group.floorHeight-bottom,bevelEnabled:false}));
                geo.rotateX(-half);
                const mesh=new T.Mesh(geo,riser);
                mesh.position.y=bottom;
                mesh.receiveShadow=true;
                scene.add(mesh);
                blockers.push(mesh);
            }
            if(group.tiers?.length)drawTiers(group);
            else if(group.o.surfaceUse==='EMPTY'&&group.o.surfaceType==='FLAT')zone(group);
        }
        for(const group of layoutGroups){
            const {o,points,path}=group;
            if(splitSections.has(group))continue;
            const p=rotate(o,o.w/2,o.h/2),a=-o.angle*Math.PI/180;
            if(o.kind==='stage'){
                if(hall)stageAim=hall.stage(points);
                else lightStage(o,points,path);
                if(hall){
                    blockers.push(...hall.deck(points));
                    continue;
                }
                const shape=new T.Shape(points.map(v=>new T.Vector2(v.x,-v.y)));
                const geo=keep(new T.ExtrudeGeometry(shape,{depth:24,bevelEnabled:false}));
                geo.rotateX(-half);
                const mesh=new T.Mesh(geo,[material(stage?.deck??(hall?0x464149:0x635169)),
                    material(appearance.metal??(hall?0xc6864e:0x493749))]);
                mesh.castShadow=mesh.receiveShadow=true;scene.add(mesh);blockers.push(mesh);
                const rim=keep(new T.BufferGeometry().setFromPoints(points.map(v=>toWorld(v,25))));
                scene.add(new T.LineLoop(rim,keep(new T.LineBasicMaterial({color:appearance.metal??0xffdb86}))));
                if(arena){
                    const title=rotate(o,o.w/2,o.h*.24);
                    label(o.name,title.x,48,title.y,148);
                }
            }else if(arena&&o.source?.objectType==='SCREEN'&&['STAND','BOOTH'].includes(o.name)){
                fixture(o);
            }else if(o.kind==='gate'&&['GATE_LINE','GATE_RECESS','SCREEN'].includes(o.source?.objectType)){
                const height=o.source.objectHeight;
                add(box,o.source.objectType==='GATE_LINE'?gold:0x48332a,p.x,o.source.layoutZ+height/2,p.y,o.w,height,o.h,a);
            }else if(o.kind==='gate'){
                for(const sign of [-1,1])add(box,gold,p.x+sign*.46*o.w*Math.cos(a),24,p.y-sign*.46*o.w*Math.sin(a),7,48,10,a);
                add(box,0x48332a,p.x,48,p.y,o.w,6,11,a);
                if(!o.source||o.source.label||o.name!==o.source.objectType)label(o.name,p.x,61,p.y,Math.min(172,o.w));
            }else if(o.kind==='section'&&o.points&&(arena||isAdmission(group))){
                zone(group);
            }else{
                // An unbounded price zone can surround another one or run
                // along an arc. Anchor its sign over a real member.
                const front=rotate(o,o.w/2,12);
                const center=o.zoneStand?nearestMember([group],front)??front:front;
                label(o.name,center.x,tierTop(group)+34,center.y,Math.min(o.w*.38,114),
                    Infinity,group.tiers?.length||o.zoneStand?750:0).userData.section=group;
            }
        }
        // Separate chair batches keep frames and fabric individually tintable.
        // Only these batches carry seat IDs, never decorations or section labels.
        const fabric=keep(new T.MeshStandardMaterial({roughness:.85}));
        const trim=keep(new T.MeshStandardMaterial({metalness:.32,roughness:.34}));
        const bead=keep(new T.TorusGeometry(.435,.018,5,24)),row=[];
        if(customRoom?.finishes?.base&&modules.finishLayout){
            finishDetail=modules.finishLayout({THREE:T,root:scene,keep,request,finishes:customRoom.finishes,
                furniture,targets,chairs,tableSurfaces,label,blockers,tableTarget,box,cylinder,
                contact:(x,y,z,w,d,a)=>add(plane,contact,x,y,z,w,1,d,a)});
        }else for(const {p,t,angle:a,color,depth,chairShape} of furniture){
            const {x,y:z}=p,w=t.renderWidth??t.w;
            if(t.shape){
                const base=t.elevation||0;
                const geo=t.shape==='CIRCLE'?cylinder:box;
                add(plane,contact,x,base+.4,z,w*1.82,1,depth*1.82,a);
                add(geo,gold,x,base+2,z,w+1,1.5,depth+1,a);
                const skirt=add(geo,0xf8e6cb,x,base+10,z,w,15,depth,a);
                const rim=add(geo,0xe8c797,x,base+18,z,w+1,2,depth+1,a);
                const linenTop=dressTable(x,z,w,depth,a,t.shape==='CIRCLE',base);
                tableDecor(x,z,w,depth,a,t.shape==='CIRCLE',base);
                const sign=label(t.display,x,base+36,z,Math.min(31,w*.56),w*45);
                if(t.tableId!=null){
                    sign.userData.tableId=skirt.tableId=rim.tableId=t.tableId;
                    if(linenTop)linenTop.tableId=t.tableId;
                    blockers.push(tableTarget(geo,material(0xe8c797),t.tableId,x,z,w,depth,a,base));
                }
            }else{
                const base=t.elevation||0;
                chairs.set(t.seatId,{x,z,w,base,angle:a,
                    color:hall?velvet(color):new T.Color(color).multiplyScalar(.86),label:t.label});
                if(hall){
                    row.push({id:t.seatId,x,z,w,base,angle:a});
                    continue;
                }
                function part(geo,mat,u,y,v,sx,sy,sz){
                    const instance=add(geo,mat===gold?trim:mat,x+(u*Math.cos(a)+v*Math.sin(a))*w,base+w*y,
                        z+(v*Math.cos(a)-u*Math.sin(a))*w,w*sx,w*sy,w*sz,a);
                    instance.seatId=t.seatId;
                }
                add(plane,contact,x,base+.38,z,w*1.7,1,w*1.65,a);
                for(const u of [-.33,.33])for(const v of [-.3,.3])part(box,gold,u,.26,v,.072,.52,.072);
                part(soft,gold,0,.52,0,.91,.12,.88);
                part(soft,fabric,0,.63,0,.89,.18,.85);
                if(chairShape==='square'||chairShape==='armchair'){
                    part(soft,trim,0,1.08,.365,.94,1,.16);
                    part(soft,fabric,0,1.08,.365,.86,.92,.20);
                    if(chairShape==='armchair')for(const side of [-1,1]){
                        part(soft,fabric,side*.42,.81,0,.14,.49,.83);
                        part(soft,trim,side*.42,1.06,0,.15,.055,.84);
                    }
                }else{
                    part(oval,trim,0,1.02,.365,.98,1.1,.17);
                    part(oval,fabric,0,1.02,.365,.86,.99,.21);
                    for(const side of [-1,1])part(bead,trim,0,1.02,.365+side*.047,.98,1.12,1);
                }
                part(soft,trim,0,.55,0,.93,.035,.89);
                part(soft,fabric,0,.71,0,.82,.085,.76);
                for(const side of [-1,1])part(box,gold,side*.27,.83,.37,.05,.56,.05);
            }
        }
        hall?.chairs(row,targets);
        hall?.finish();
        for(const [geo,byMat] of batches)for(const [mat,matrices] of byMat){
            const mesh=keep(new T.InstancedMesh(geo,mat,matrices.length));
            matrices.forEach((m,i)=>mesh.setMatrixAt(i,m));
            if(mat===trim||mat===fabric){
                mesh.userData.ids=matrices.map(m=>m.seatId);
                mesh.userData.frame=mat===trim;
                targets.push(mesh);
            }else if(mat===riser||mat===concrete||mat===mats.get(0xf8e6cb)||mat===mats.get(0xe8c797)){
                blockers.push(mesh);
            }
            if(matrices.some(m=>m.tableId!=null))tableSurfaces.push({mesh,ids:matrices.map(m=>m.tableId)});
            mesh.castShadow=mat!==floorMat&&geo!==plane&&mat!==crystal&&geo!==bead;
            mesh.receiveShadow=geo!==plane;
            scene.add(mesh);
        }
    }

    const white=new T.Color(0xffffff);
    const frameTone=new T.Color(auditorium&&gold===metals.GOLD&&!appearance.metal?0x7a6a5e:gold);
    const upholstery=appearance.upholstery==null?null:new T.Color(appearance.upholstery);
    const check=document.createElement('canvas');
    check.width=check.height=80;
    const pen=check.getContext('2d');
    pen.beginPath();pen.arc(40,40,36,0,Math.PI*2);
    pen.fillStyle='#ff922f';pen.fill();
    pen.lineWidth=5;pen.strokeStyle='#331805';pen.stroke();
    pen.beginPath();pen.moveTo(20,40);pen.lineTo(34,54);pen.lineTo(60,25);
    pen.lineWidth=9;pen.lineJoin=pen.lineCap='round';pen.stroke();
    const marker=keep(new T.CanvasTexture(check));marker.colorSpace=T.SRGBColorSpace;
    const checkMat=keep(new T.SpriteMaterial({map:marker,depthTest:false,depthWrite:false,toneMapped:false}));

    function state(update){
        seatState.state(update);
        for(const {userData} of labels){
            if(userData.tableId!=null)userData.refresh(0,events.tableStatus(userData.tableId));
            const section=userData.section;
            if(!section||!isAdmission(section))continue;
            const quantity=update.admissions?.[section.o.source.clientKey];
            userData.refresh(Number.isSafeInteger(quantity)&&quantity>0?quantity:0);
            room?.admission?.(section,userData.quantity);
            const mask=admissionMasks.get(section);
            if(mask)mask.material.color.set(userData.quantity?0xff992e:section.o.color);
        }
        for(const {mesh,ids,tints} of tableSurfaces){
            ids.forEach((id,i)=>{
                const status=id!=null?events.tableStatus(id):null;
                mesh.setColorAt(i,status==='selected'?orange:status==='unavailable'?grey:tints?.[i]??white);
            });
            mesh.instanceColor.needsUpdate=true;
        }
        for(const mesh of targets)paintSeatBatch(mesh,seatState,chairs,frameTone,upholstery);
        for(const [id,badge] of badges)if(seatState.status(id)!=='selected'){
            scene.remove(badge);badges.delete(id);
        }
        for(const id of update.selected??[]){
            const chair=chairs.get(id);
            if(!chair||badges.has(id))continue;
            if(!seatView)previewId=id;
            const badge=new T.Sprite(checkMat);
            badge.userData.seatId=id;
            badge.renderOrder=50;
            badge.position.set(chair.x,chair.base+(theatre?4:chair.top??chair.w*1.12),chair.z);
            badges.set(id,badge);
            scene.add(badge);
        }
        updateSeatButton();
        request();
    }

    const ray=new T.Raycaster();
    const floorPlane=new T.Plane(up,0);
    function hit(e,surfaceOnly=false){
        if(firstFrame||disposed||seatView)return;
        if(!surfaceOnly&&spot&&!pin.hidden){
            const r=pin.getBoundingClientRect();
            if(e.clientX>=r.left&&e.clientX<=r.right&&e.clientY>=r.top&&e.clientY<=r.bottom)return {pin:true};
        }
        const b=canvas.getBoundingClientRect();
        const x=2*(e.clientX-b.left)/b.width-1,y=1-2*(e.clientY-b.top)/b.height;
        if(Math.abs(x)>1||Math.abs(y)>1)return;
        ray.setFromCamera(new T.Vector2(x,y),camera);
        // Badges are drawn on top. Their visible hit surface wins over geometry.
        const badge=pickedSeat(ray,[...badges.values()]);
        const picked=badge==null?pickFurniture(ray,targets,blockers,inside||surfaceOnly?[]:labels):{seatId:badge};
        const {seatId,tableId}=picked;
        if(inside)return {seatId,tableId};
        const chair=chairs.get(seatId);
        const p=chair??picked.point??ray.ray.intersectPlane(floorPlane,new T.Vector3());
        const point=p&&{x:p.x,y:p.z};
        // A projected GA panel sits on the actual tread, including tapered
        // edges where the rectangular walking approximation can miss a step.
        if(surfaceOnly&&point&&splitSections.has(picked.section))point.treadHeight=p.y;
        return {seatId,tableId,point,section:picked.section??chairSections.get(seatId)??
            tableSections.get(tableId)??(point&&sectionAt(sections,point))};
    }
    const taps=sectionTaps(hit,id=>{
        if(seatView)return;
        clearPin();
        previewId=id;
        updateSeatButton();
        seatState.tap(id);
    },(section,point)=>{
        cameraMode('top3');
        autoFit=false;
        focusedSection=section;
        limitZoom(new T.Vector3(0,1,.001));
        focusSection(orbit,section,point,host.clientHeight);
        previewId=nearestSeatId(section,point,chairs);
        updateSeatButton();
        request();
        events.announce(section.o.name);
    },section=>{
        if(spot){clearPin();updateSeatButton();}
        if(!inside&&!seatView&&isAdmission(section))events.chooseAdmission(section.o.source.clientKey);
    },id=>{
        if(spot){clearPin();updateSeatButton();}
        if(!seatView)events.toggleTable(id);
    },{onHold:sections.some(isAdmission)?pinAdmission:null,onPin:toggleSeatView});
    listen('pointerdown',taps.start);
    listen('pointermove',taps.move);
    listen('pointerup',taps.end);
    listen('pointercancel',taps.cancel);
    listen('lostpointercapture',taps.lostCapture);
    window.addEventListener('blur',taps.reset,{signal:navEvents.signal});
    if(stageButton&&faceButton){
        stageButton.addEventListener('pointerdown',taps.reset,{signal:navEvents.signal});
        stageButton.addEventListener('click',toggleSeatView,{signal:navEvents.signal});
        faceButton.addEventListener('click',faceStage,{signal:navEvents.signal});
    }

    function cameraAction(action,id){
        taps.reset();
        switch(action){
            case 'zoomIn':return zoom(.75);
            case 'zoomOut':return zoom(4/3);
            case 'fit':return byId('fit3').click();
            case 'focusSeat':{
                const chair=chairs.get(id);
                if(!chair)return;
                autoFit=false;
                const {x,z,w,base,angle,label}=chair;
                const oblique=base&&!theatre;
                cameraMode(oblique?'fit3':'top3');
                previewId=id;
                updateSeatButton();
                const distance=10*w/Math.min(1,camera.aspect)*(room?.fov?.38386/Math.tan(room.fov*Math.PI/360):1);
                orbit.target.set(x,base+w*.67,z);
                // Look up the rake even when the stand runs along a side wall.
                const reach=oblique?distance*1.15:0;
                camera.position.set(x-reach*Math.sin(angle),orbit.target.y+distance,
                    z+(oblique?-reach*Math.cos(angle):distance*.001));
                orbit.update();request();
                events.announce(label);
                break;
            }
        }
    }

    const observer=new ResizeObserver(resize);
    function dispose(){
        if(disposed)return;
        disposed=true;
        taps.reset();
        cancelAnimationFrame(frame);
        navEvents.abort();
        if(stageButton){
            stageButton.hidden=true;
            stageButton.classList.remove('standing');
            stageButton.parentElement.classList.remove('seated');
        }
        if(faceButton)faceButton.hidden=true;
        observer.disconnect();
        if(theatre){
            host.classList.remove('theatre','eye-level');
            seatLabels?.remove();
        }
        for(const id of ['fit3','top3','inside3'])byId(id).onclick=null;
        orbit.dispose();
        scene.clear();
        for(const a of assets)a.dispose();
        renderer.dispose();
        renderer.forceContextLoss();
        pin.remove();
        canvas.remove();
    }
    try{
        if(theatre)createTheatre();
        else createScene();
        drawSplitAdmission();
        // At night the new theatre reads the light strength itself.
        if(!open||!appearance.night)applyVenueLighting(scene,appearance);
        // A section sign must not cover a selectable table or steal its tap.
        if(tableSections.size)labels.sort((a,b)=>Number(b.userData.tableId!=null)-Number(a.userData.tableId!=null));
        cameraMode('fit3');
        observer.observe(host);
        resize();
        return {state,camera:cameraAction,dispose};
    }catch(e){
        dispose();
        throw e;
    }
}
