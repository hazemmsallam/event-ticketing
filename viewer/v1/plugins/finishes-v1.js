// Shared by the editor (metres) and the custom-hall viewer (24 layout pixels/metre).
// Lighting target coordinates follow the floor; z and tz are always in metres.
import {banquetKit} from './banquet-kit-v1.js';
import {banquetShapes} from './banquet-shapes-v1.js';

const metal={gold:0xe6b158,chrome:0xd6dfed,walnut:0x794629,black:0x27252b};
const half=Math.PI/2;
const clamp=(v,min,max)=>Math.min(max,Math.max(min,v));

export function addSpots(T,root,spots,scale,keep){
    const active=(spots??[]).slice(0,6).filter(s=>s.power>0);
    const strongest=active.reduce((best,s)=>!best||s.power>best.power?s:best,null);
    for(const s of active){
        const d=Math.hypot(s.x-s.tx,s.y-s.ty,(s.z-s.tz)*scale);
        if(d<.01*scale)continue;
        const t=clamp((s.temp-5000)/2700,-1,1);
        const color=new T.Color().setRGB(1-.33*Math.max(0,t),1-.38*Math.abs(t),
            1+.78*Math.min(0,t));
        // Compensate for the layout unit and distance to the chosen point. Only
        // the strongest beam gets a shadow pass, even on large mobile layouts.
        const light=keep(new T.SpotLight(color,s.power*.065*d*d,d*2.6,s.angle*Math.PI/360,.48,2));
        light.position.set(s.x,s.z*scale,s.y);
        light.target.position.set(s.tx,s.tz*scale,s.ty);
        if(s===strongest){
            light.castShadow=true;
            light.shadow.mapSize.set(512,512);
            light.shadow.camera.near=.08*scale;
            light.shadow.normalBias=.008*scale;
            light.shadow.bias=-.00012;
        }
        root.add(light,light.target);
    }
}

// UVs run along the cloth hem on the sides and across the tabletop on top.
function fabricUV(T,g,unit){
    const {position:p,normal:n}=g.attributes,uv=[];
    for(let i=0;i<p.count;i++){
        const x=p.getX(i),y=p.getY(i),z=p.getZ(i);
        const top=Math.abs(n.getY(i))>.75;
        uv.push((top||Math.abs(n.getZ(i))>Math.abs(n.getX(i))?x:z)/unit,(top?z:y)/unit);
    }
    g.setAttribute('uv',new T.Float32BufferAttribute(uv,2));
    return g;
}

// Small repeatable greyscale maps retain independent colour and finish choices.
function textile(T,kind){
    const n=96,data=new Uint8Array(n*n*4);
    for(let i=0;i<n*n;i++){
        const x=i%n,y=Math.floor(i/n),u=x*2*Math.PI/n,v=y*2*Math.PI/n;
        const weave=(((x>>1)+(y>>1))%2?x:y)%4;
        const motif=Math.cos(2*u+Math.sin(4*v))*Math.sin(2*v+Math.sin(4*u));
        const shade=kind==='damask'?199+45*motif:kind==='leather'?
            235+18*Math.sin(x*37+y*19)*Math.cos(x*9-y*7):209+weave*14;
        data.fill(Math.round(shade),4*i,4*i+3);data[i*4+3]=255;
    }
    const texture=new T.DataTexture(data,n,n);
    texture.wrapT=texture.wrapS=T.RepeatWrapping;
    texture.magFilter=T.LinearFilter;
    texture.minFilter=T.LinearMipmapLinearFilter;
    texture.generateMipmaps=true;texture.needsUpdate=true;
    return texture;
}

function straightChair(T,shape,frame){
    const solids=frame?[
        ...[-.41,.41].flatMap(x=>[-.37,.37].map(z=>[.095,z>0?2:1,.095,x,z>0?1:.5,z])),
        [.98,.12,.94,0,.94,0],[.91,.12,.16,0,2,.37]
    ]:[[.95,.21,.93,0,1,0],[.84,.89,.18,0,1.53,.37]];
    if(shape==='armchair')for(const side of [-1,1])solids.push(frame?
        [.1,.4,.09,side*.44,1.2,-.29]:[.12,.14,.8,side*.44,1.41,0]);
    const pos=[],norm=[];
    for(const [w,h,d,x,y,z] of solids){
        const g=new T.BoxGeometry(w,h,d).translate(x,y,z).toNonIndexed();
        pos.push(...g.attributes.position.array);norm.push(...g.attributes.normal.array);
    }
    const g=new T.BufferGeometry();
    g.setAttribute('position',new T.Float32BufferAttribute(pos,3));
    g.setAttribute('normal',new T.Float32BufferAttribute(norm,3));
    g.setAttribute('color',new T.Float32BufferAttribute(new Float32Array(pos.length).fill(1),3));
    return g;
}

// A table's place settings follow its actual guests, including gaps at empty chairs.
function chinaPosition(t,seat,scale){
    const dx=seat.x-t.x,dz=seat.z-t.z,cs=Math.cos(t.angle),sn=Math.sin(t.angle);
    let x=cs*dx-sn*dz,z=sn*dx+cs*dz,a;
    const size=Math.min(scale,Math.min(t.w,t.d)*1.1);
    if(t.round){
        a=Math.atan2(x,z);
        x=Math.sin(a)*(t.w/2-.21*size);z=Math.cos(a)*(t.d/2-.21*size);
    }else if(Math.abs(x)-t.w/2>Math.abs(z)-t.d/2){
        a=x>0?half:-half;x=Math.sign(x)*(t.w/2-.21*size);
        z=clamp(z,-t.d/2+.24*size,t.d/2-.24*size);
    }else{
        a=z>0?0:Math.PI;z=Math.sign(z)*(t.d/2-.21*size);
        x=clamp(x,-t.w/2+.24*size,t.w/2-.24*size);
    }
    return {x:t.x+cs*x+sn*z,z:t.z+cs*z-sn*x,angle:a+t.angle,size};
}

// Layout objects already carry the rotation, elevation and booking identity.
// Don't infer membership from distance, especially in an aisle between tables.
export function finishLayout(options){
    const {THREE:T,finishes,furniture,chairs,contact,label,blockers,tableTarget,cylinder,box,keep}=options;
    const tables=[],seats=[],bySection=new Map(),scale=24;
    const hitMaterial=keep(new T.MeshBasicMaterial());
    const resolve=(o,items,key)=>key!=null&&Object.hasOwn(items??{},key)?items[key]:
        Object.hasOwn(finishes.sections??{},o.name)?finishes.sections[o.name]:finishes.base;
    for(const {owner,p,t,angle,depth} of furniture){
        if(!t.shape)continue;
        if(!bySection.has(owner))bySection.set(owner,new Map());
        const index=bySection.get(owner),source=owner.manual?.[index.size]?.source;
        const y=(t.elevation||0)+(source?.layoutZ||0),h=source?.objectHeight||18;
        const table={x:p.x,y,z:p.y,angle,w:t.w,d:depth,h,round:t.shape==='CIRCLE',guests:[],
            id:t.tableId,finish:resolve(owner,finishes.tables,source?.id!=null&&
                Object.hasOwn(finishes.tables??{},'table:'+source.id)?'table:'+source.id:source?.tableKey)};
        index.set(t.label,table);tables.push(table);
        contact(p.x,y+.4,p.y,t.w*1.82,depth*1.82,angle);
        const sign=label(t.display,p.x,y+h+18,p.y,Math.min(31,t.w*.56),t.w*45);
        if(t.tableId!=null)sign.userData.tableId=t.tableId;
        const target=tableTarget(table.round?cylinder:box,hitMaterial,t.tableId,p.x,p.y,t.w,depth,angle,y);
        target.scale.y=h+.5;target.position.y=y+h/2;target.updateMatrixWorld();
        blockers.push(target);
    }
    for(const {owner,p,t,angle,chairShape} of furniture){
        if(t.shape)continue;
        const base=t.elevation||0,w=t.renderWidth??t.w,x=p.x,z=p.y;
        const width=clamp((t.w*3+20)/100,.38,.6)*scale;
        const seat={id:t.seatId,x,y:base,z,width,angle,shape:chairShape,finish:resolve(owner,finishes.seats,t.label)};
        bySection.get(owner)?.get(t.rowLabel)?.guests.push(seat);
        seats.push(seat);
        chairs.set(t.seatId,{x,z,w,base,angle,top:width*2.4,color:new T.Color(seat.finish.upholstery),label:t.label});
        contact(x,base+.38,z,width*1.65,width*1.65,angle);
    }
    addSpots(T,options.root,finishes.lights,scale,keep);
    return finishRoom({...options,scale,seats,tables});
}

export function finishRoom({THREE:T,root,scale,seats,tables,keep,request,targets,tableSurfaces}){
    const {kitGeometry,clothGeometry,bouquetGeometry,miniatureChair}=banquetShapes(T,banquetKit);
    const cache=new Map(),batches=new Map(),lod=[],details=[];
    function resource(key,make){
        if(!cache.has(key))cache.set(key,keep(make()));
        return cache.get(key);
    }
    const tex=kind=>resource('texture:'+kind,()=>textile(T,kind));
    function photo(name){
        return resource('photo:'+name,()=>{
            const map=new T.TextureLoader().load(new URL('../venue/'+name+'.webp',import.meta.url).href,request);
            map.colorSpace=T.SRGBColorSpace;
            return map;
        });
    }
    const geometry=(name,group)=>resource(name+group,()=>kitGeometry(name,group));
    const material=(key,props)=>resource('material:'+key,()=>new T.MeshStandardMaterial(props()));
    function surface(kind){
        return material(kind,()=>{
            const woven=['weave','linen','damask','leather'].includes(kind);
            const roughness={velvet:.85,weave:.95,leather:.34,satin:.275,damask:.59,linen:.9,
                gold:.23,chrome:.18,walnut:.55,black:.92}[kind];
            const m={roughness,metalness:['gold','chrome'].includes(kind)?.44:.01,vertexColors:true};
            if(woven){m.map=tex(kind);m.bumpMap=m.map;m.bumpScale=.005*scale}
            return m;
        });
    }
    function place(key,geo,mat,pos,sx,sy,sz,color,role,id){
        if(!batches.has(key))batches.set(key,{geo,mat,role,items:[]});
        batches.get(key).items.push({pos,sx,sy,sz,color,id});
    }
    for(const p of seats){
        const {finish:f,width,shape='round'}=p;
        for(const frame of [false,true]){
            const role=frame?'frame':'fabric',kind=frame?f.frame:f.chair;
            const g=resource(shape+role,()=>fabricUV(T,shape==='round'?kitGeometry('chair',role):straightChair(T,shape,frame),.62));
            place([shape,role,kind].join(':'),g,surface(kind),p,width,width,width,frame?metal[kind]:f.upholstery,role,p.id);
        }
    }
    function ornament(key,geo,mat,x,y,z,s,angle=0,depth=s){
        place(key,geo,mat,{x,y,z,angle},s,s,depth,0xffffff,'detail');
    }
    for(const t of tables){
        const f=t.finish,key=[t.w,t.d,t.h,t.round].join(':'),y=t.y+t.h;
        // Cloth folds are modelled at 54 units/m in the original ballroom.
        const r=54/scale,g=resource('cloth:'+key,()=>fabricUV(T,
            clothGeometry(t.w*r,t.d*r,t.h*r,t.round).scale(1/r,1/r,1/r),.38*scale));
        place(key+f.table,g,surface(f.table),t,1,1,1,f.cloth,'table',t.id);
        const unit=Math.min(scale,Math.min(t.w,t.d)*.86);
        if(f.flowers){
            const metal=material('brass',()=>({color:0xe6ad55,roughness:.27,metalness:.44,vertexColors:true}));
            const roses=material('roses',()=>({map:photo('flowers'),alphaTest:.43,side:T.DoubleSide,vertexColors:true}));
            ornament('vase',geometry('vase','metal'),metal,t.x,y,t.z,unit);
            ornament('roses',resource('roses',()=>bouquetGeometry(.17)),roses,t.x,y+.24*unit,t.z,unit);
        }
        if(f.candles){
            const a=t.angle+(t.d>t.w?half:0);
            for(const side of [-1,1]){
                const offset=side*.25*unit,x=t.x+offset*Math.cos(a),z=t.z-offset*Math.sin(a);
                const cup=material('crystal',()=>({color:0xffcd94,roughness:.25,transparent:true,opacity:.56,depthWrite:false}));
                const glow=resource('glow',()=>new T.MeshBasicMaterial({color:0xffefbc,toneMapped:false}));
                ornament('cup',geometry('votive','crystal'),cup,x,y,z,unit*1.3);
                ornament('flame',geometry('votive','glow'),glow,x,y,z,unit*1.35);
            }
        }
        if(f.settings&&t.guests.length){
            const plate=material('china',()=>({map:photo('setting'),alphaTest:.42,roughness:.27}));
            const card=resource('card',()=>new T.PlaneGeometry().rotateX(-half));
            const glass=material('glass',()=>({roughness:.1,transparent:true,opacity:.38,depthWrite:false,metalness:.23}));
            const fit=t.round?clamp((Math.PI*(t.w-.4*scale))/(t.guests.length*.53*scale),.48,1):1;
            for(const seat of t.guests){
                const p=chinaPosition(t,seat,scale),s=p.size*fit,a=p.angle;
                ornament('plate',card,plate,p.x,y+.003*scale,p.z,.51*s,a,.37*s);
                ornament('glass',geometry('glass','crystal'),glass,p.x+(.19*Math.cos(a)-.16*Math.sin(a))*s,
                    y,p.z-(.16*Math.cos(a)+.19*Math.sin(a))*s,s);
            }
        }
    }
    const obj=new T.Object3D();
    for(const {geo,mat,items,role} of batches.values()){
        const mesh=keep(new T.InstancedMesh(geo,mat,items.length)),tints=[];
        items.forEach(({pos,sx,sy,sz,color},i)=>{
            obj.position.set(pos.x,pos.y,pos.z);obj.rotation.y=pos.angle;
            obj.scale.set(sx,sy,sz);obj.updateMatrix();mesh.setMatrixAt(i,obj.matrix);
            if(role!=='detail'){const tint=new T.Color(color);tints.push(tint);mesh.setColorAt(i,tint)}
        });
        mesh.castShadow=role!=='detail';mesh.receiveShadow=true;
        if(role==='frame'||role==='fabric'){
            mesh.userData={frame:role==='frame',ids:items.map(p=>p.id),tints};
            targets?.push(mesh);
            const small=resource('far:'+role,()=>fabricUV(T,miniatureChair(role==='frame'),.62));
            mesh.computeBoundingSphere();mesh.boundingSphere.radius+=scale*.3;
            lod.push({mesh,geo,small});
        }else if(role==='table'){
            tableSurfaces?.push({mesh,ids:items.map(p=>p.id),tints});
        }else details.push(mesh);
        root.add(mesh);
    }
    // Preserve instance order and picking IDs across detail changes.
    let compact=false;
    const top=Math.max(0,...seats.map(p=>p.y));
    return function detail(camera,pixel){
        const size=camera.isOrthographicCamera?pixel:pixel*Math.max(0,camera.position.y-top);
        if(compact?size>scale*.022:size<scale*.028)return;
        compact=!compact;
        for(const {mesh,geo,small} of lod)mesh.geometry=compact?small:geo;
        for(const mesh of details)mesh.visible=!compact;
    };
}
