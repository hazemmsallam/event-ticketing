// The builder and the booking viewer use the same prop geometry, in metres.
// Layout positions are already transformed into pixels by hall-builder-layout.js.
export const version=1;
export {finishLayout} from './finishes-v1.js';
export const looks={
  classic:{wall:0xeadfc9,base:0x9a6b3f,trim:0x8a5c34,post:0xdccdb0,deck:0x54443a,roof:0xf3ecdf,cloth:0x8f3a44,sky:.8},
  luxe:{wall:0xf6efe2,base:0xe2d0ab,trim:0xc39a45,post:0xd8bd83,deck:0x6a4a52,roof:0xfaf6ee,cloth:0xb98d5a,sky:.84},
  theatre:{wall:0x63404a,base:0x3a242b,trim:0xa4773f,post:0x7c4c58,deck:0x3a3033,roof:0x33272b,cloth:0x9d2435,sky:.78},
  expo:{wall:0xdde1e4,base:0x8d969d,trim:0x5f6870,post:0xaeb6bc,deck:0x3a4046,roof:0xc9ced2,cloth:0x4a5560,sky:.82}
};

export function hallProps({part,boxIn,rod,tube,ball,M,height}) {
    const Q=Math.PI/2, min=Math.min;
    return {
  door:{name:'باب',wall:1,one:1,wide:1.5,foot:()=>[-1.7,1.7,-1,2.6],make(g,s,k){boxIn(g,2.6,2.7,.34,0,1.35,0,0x5f4128);for(const q of [-1,1]){boxIn(g,1.04,2.3,.42,q*.55,1.17,0,0xb58556);boxIn(g,.07,.5,.5,q*.14,1.15,0,0xe0c27a);}boxIn(g,3,.24,.5,0,2.82,0,k.trim);}},
  exit:{name:'مخرج طوارئ',wall:1,one:1,wide:.9,foot:()=>[-1.3,1.3,-1,2.4],make(g){boxIn(g,1.5,2.6,.34,0,1.3,0,0x6b7278);boxIn(g,1.2,2.3,.42,0,1.16,0,0xc9ced2);boxIn(g,.9,.1,.52,0,1.1,0,0xb5433b);boxIn(g,1.1,.4,.46,0,2.9,0,0x2f9e5b,1);}},
  window:{name:'شباك',wall:1,one:1,wide:1.5,make(g){boxIn(g,2.8,2.1,.34,0,2.4,0,0xf4efe4);boxIn(g,2.5,1.8,.4,0,2.4,0,0x9fd0ef,1);boxIn(g,.09,1.8,.46,0,2.4,0,0xf4efe4);boxIn(g,2.5,.09,.46,0,2.4,0,0xf4efe4);}},
  column:{name:'عمود',room:.9,foot:s=>.35*s+.5,make(g,s,k){rod(g,.35*s,height()-.1,0,height()/2,0,k.post);boxIn(g,.95*s,.35,.95*s,0,.18,0,k.base);boxIn(g,.95*s,.3,.95*s,0,height()-.2,0,k.trim);}},
  inner:{name:'حيط داخلي',room:.4,wide:3,trim:1,foot:(s,p)=>[-p.half-.5,p.half+.5,-.75,.75],make(g,s,k,on,p){const l=2*p.half;boxIn(g,l,3,.22,0,1.5,0,k.wall);boxIn(g,l+.06,.5,.3,0,.25,0,k.base);boxIn(g,l+.08,.16,.36,0,3,0,k.trim);}},
  cabin:{name:'غرفة / حمّامات',room:1.9,wide:2.35,back:1,foot:s=>[-2.3*s-.5,2.3*s+.5,-2*s-.2,1.8*s+1.4],make(g,s,k){boxIn(g,4.6*s,2.8,3.6*s,0,1.4,0,k.wall);boxIn(g,4.8*s,.16,3.8*s,0,2.86,0,k.trim);boxIn(g,4.7*s,.4,3.7*s,0,.2,0,k.base);for(const q of [-1,1]){boxIn(g,1,2.1,.12,q*1.1*s,1.05,1.82*s,0x5f4128);boxIn(g,.5,.34,.14,q*1.1*s,2.4,1.82*s,0x2a78d6,1);}}},
  stairs:{name:'درج',room:1.9,wide:1.35,back:1,one:1,foot:()=>[-1.7,1.7,-2,2.7],make(g,s,k){for(let i=0;i<9;i++)boxIn(g,2.4,(i+1)*.3,.37,0,(i+1)*.15,1.55-i*.37,i%2?k.base:k.trim);for(const q of [-1,1])for(let i=0;i<9;i+=2)boxIn(g,.07,.9,.07,q*1.16,(i+1)*.3+.45,1.55-i*.37,0x8b9198);}},
  speaker:{name:'سمّاعات',room:.8,back:1,foot:s=>.7*s+.4,make(g,s){for(const q of [0,1]){const y=(.62+q*1.22)*s;boxIn(g,1.05*s,1.15*s,.85*s,0,y,0,0x24262b);part(g,tube,M(0x6b7278),.36*s,.1,.36*s,0,y,.42*s).rotation.x=Q;}}},
  screen:{name:'شاشة',near:3.4,room:1,wide:2.6,back:1,foot:s=>[-2.7*s,2.7*s,-.8,1.2],make(g,q0,k,on){const s=min(q0,(height()-.9)/3),y=min(2,height()-.3-2.95*s)+1.475*s;boxIn(g,5.1*s,2.95*s,.16,0,y,on?.1:0,0x23232b);boxIn(g,4.8*s,2.65*s,.2,0,y,on?.12:.02,0x6d63d6,1);if(!on)for(const q of [-1,1])boxIn(g,.14,2.1,.9,q*1.7*s,1.05,0,0x3a3f45);}},
  bar:{name:'بار / بوفيه',room:1.9,wide:2.7,back:1,foot:s=>[-2.9*s,2.9*s,-2,1.7],make(g,s,k){boxIn(g,5*s,1.05,.75,0,.53,.2,k.base);boxIn(g,5.3*s,.09,1,0,1.1,.2,k.trim);boxIn(g,5*s,2.2,.35,0,1.1,-1.35,k.post);for(let i=0;i<9;i++)boxIn(g,.16,.42,.16,(-2.1+i*.53)*s,1.45,-1.12,[0x3f8f5f,0xb5523b,0xe0b04a][i%3]);}},
  dance:{name:'ساحة رقص',room:3.4,ring:4,foot:s=>[-3.4*s,3.4*s,-3.4*s,3.4*s],make(g,s){for(let i=0;i<6;i++)for(let j=0;j<6;j++)boxIn(g,.98*s,.09,.98*s,(i-2.5)*s,.05,(j-2.5)*s,(i+j)%2?0x3a3357:0xe9e4f5);}},
  desk:{name:'غرفة الصوت',room:1.9,foot:s=>[-2.1*s,2.1*s,-1.9*s,1.9*s],make(g,s){boxIn(g,3.4*s,.3,2.6*s,0,.15,0,0x4a4f55);boxIn(g,2.6*s,.75,.8,0,.68,-.5*s,0x2c2f36);boxIn(g,2.5*s,.1,.7,0,1.1,-.5*s,0x7f77dd,1);for(const q of [-1,1])boxIn(g,.06,.9,2.6*s,q*1.7*s,.75,0,0x8b9198);boxIn(g,3.4*s,.06,.06,0,1.2,-1.3*s,0x8b9198);}},
  desk2:{name:'استقبال / تذاكر',room:1.7,wide:2.1,back:1,foot:s=>[-2.4*s,2.4*s,-1.9,1.7],make(g,s,k){boxIn(g,4*s,1.05,.7,0,.53,.3,k.base);boxIn(g,4.2*s,.09,.95,0,1.1,.3,0xf4efe4);for(const q of [-1,1])boxIn(g,.12,2.9,.12,q*1.8*s,1.45,-1,k.trim);boxIn(g,3.7*s,.75,.14,0,2.6,-1,0x534ab7,1);for(const q of [-1,1])boxIn(g,.5,.36,.08,q*1.05*s,1.34,.2,0x2c2f36);}},
  plant:{name:'زرع',room:.7,foot:s=>.7*s+.2,make(g,s){rod(g,.36*s,.6*s,0,.3*s,0,0xb8794f);for(const [x,y,z,r] of [[0,1.3,0,.56],[.3,.95,.16,.4],[-.28,1,-.13,.42]])part(g,ball,M(0x3f8f5f),r*s,r*1.2*s,r*s,x*s,y*s,z*s);}},
  sofa:{name:'كنب',room:1,wide:1.45,back:1,foot:s=>[-1.7*s,1.7*s,-.9,1.5],make(g,s,k){boxIn(g,2.6*s,.45,1,0,.25,0,k.cloth);boxIn(g,2.6*s,.55,.28,0,.7,-.42,k.cloth);for(const q of [-1,1])boxIn(g,.26,.68,1,q*1.3*s,.35,0,k.cloth);boxIn(g,1.1,.36,.6,0,.18,1.05,k.base);}}
};

}

export function build({THREE:T,root,sections=[],surfaces=[],keep,request,hallScene}) {
    // A room can have no inventory. Older previews still attach it to the first section.
    const scene=hallScene??sections.find(g=>g.o.source?.hallScene)?.o.source.hallScene
        ??surfaces.find(o=>o.source?.hallScene)?.source.hallScene;
    if (!scene?.outline?.length) return;
    const scale=24, look=looks[scene.look]||looks.classic;
    function tile(data) {
        if(!data || data.length>65536 || !/^\/9j\/[A-Za-z0-9+/=]+$/.test(data))return null;
        const texture=keep(new T.TextureLoader().load('data:image/jpeg;base64,'+data,()=>request?.()));
        texture.colorSpace=T.SRGBColorSpace;
        texture.wrapS=texture.wrapT=T.RepeatWrapping;
        texture.repeat.set(1/(4*scale),1/(4*scale));
        return texture;
    }
    const floorTile=tile(scene.textures?.floor),wallTile=tile(scene.textures?.wall);
    const path=scene.outline.map(p=>new T.Vector2(p.x,-p.y));
    const shape=new T.Shape(path);
    const floor=new T.Mesh(keep(new T.ShapeGeometry(shape)),keep(new T.MeshStandardMaterial({
        color:floorTile?0xffffff:look.roof,map:floorTile,roughness:.85
    })));
    floor.rotation.x=-Math.PI/2;
    floor.receiveShadow=true;
    root.add(floor);

    // Backface culling opens the near wall when looking in from above.
    const points=T.ShapeUtils.isClockWise(path)?path:[...path].reverse();
    const top=scene.height*scale;
    const walls=[], colors=[], uv=[];
    function panel(a,b,bottom,upper,color) {
        const c=new T.Color(color);
        const w=a.distanceTo(b);
        uv.push(0,bottom,w,bottom,w,upper,0,bottom,w,upper,0,upper);
        walls.push(a.x,bottom,-a.y,b.x,bottom,-b.y,b.x,upper,-b.y,
                   a.x,bottom,-a.y,b.x,upper,-b.y,a.x,upper,-a.y);
        for(let n=0;n<6;n++) colors.push(c.r,c.g,c.b);
    }
    for(let i=0;i<points.length;i++){
        const a=points[i],b=points[(i+1)%points.length];
        panel(a,b,0,25,look.base);
        panel(a,b,25,28,look.trim);
        panel(a,b,28,top-7,wallTile?0xffffff:look.wall);
        panel(a,b,top-7,top,look.trim);
    }
    const geo=keep(new T.BufferGeometry());
    geo.setAttribute('position',new T.Float32BufferAttribute(walls,3));
    geo.setAttribute('color',new T.Float32BufferAttribute(colors,3));
    geo.setAttribute('uv',new T.Float32BufferAttribute(uv,2));
    geo.computeVertexNormals();
    const trim=keep(new T.MeshLambertMaterial({vertexColors:true}));
    if(wallTile){
        // Group textured panels together so trims retain the chosen metal finish.
        const painted=[],plain=[];
        for(let i=0;i<walls.length/3;i++)(Math.floor(i/6)%4===2?painted:plain).push(i);
        geo.setIndex([...plain,...painted]);
        geo.addGroup(0,plain.length,0);
        geo.addGroup(plain.length,painted.length,1);
        root.add(new T.Mesh(geo,[trim,keep(new T.MeshLambertMaterial({map:wallTile}))]));
    }else root.add(new T.Mesh(geo,trim));
    const roof=new T.Mesh(floor.geometry,keep(new T.MeshBasicMaterial({color:look.roof,side:T.BackSide})));
    roof.position.y=top;
    roof.rotation.x=floor.rotation.x;
    root.add(roof);

    // Batch all copies of a prop's parts, even for a room with many columns.
    const cube=keep(new T.BoxGeometry()),tube=keep(new T.CylinderGeometry(1,1,1,24));
    const ball=keep(new T.SphereGeometry(1,10,8));
    const M=color=>({color}), batches=new Map();
    function part(g,geometry,style,w,h,d,x,y,z,ry=0) {
        const key=geometry.id+'-'+style.color+'-'+!!style.lit;
        if(!batches.has(key)) batches.set(key,{geometry,style,parts:[]});
        const obj=new T.Object3D();
        obj.position.set(x,y,z);
        obj.rotation.y=ry;
        obj.scale.set(w,h,d);
        g.add(obj);
        batches.get(key).parts.push(obj);
        return obj;
    }
    const boxIn=(g,w,h,d,x,y,z,color,lit)=>part(g,cube,{color,lit},w,h,d,x,y,z);
    const rod=(g,r,h,x,y,z,c)=>part(g,tube,M(c),r,h,r,x,y,z);
    const props=hallProps({part,boxIn,rod,tube,ball,M,height:()=>scene.height});
    for(const p of scene.props){
        const group=new T.Group();
        group.scale.setScalar(scale);
        group.position.set(p.x,0,p.y);
        group.rotation.y=p.r;
        props[p.type]?.make(group,p.s,look,p.on,p);
        group.updateMatrixWorld(true);
    }
    for(const {geometry,style,parts} of batches.values()){
        const Mat=style.lit?T.MeshBasicMaterial:T.MeshLambertMaterial;
        const mesh=keep(new T.InstancedMesh(geometry,keep(new Mat({color:style.color})),parts.length));
        parts.forEach((o,i)=>mesh.setMatrixAt(i,o.matrixWorld));
        mesh.castShadow=mesh.receiveShadow=true;
        root.add(mesh);
    }
}
