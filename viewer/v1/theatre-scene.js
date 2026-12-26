// Open-air theatre renderer: cut limestone, a columned stage building and the
// town around it. Rows, aisles, gates, the stage polygon and all picking data
// still come from the hall plan. Only the drawing lives here.
import * as T from './vendor/three/three.module.min.js';
import {kit} from './theatre-kit.js';
import {daylightSky,skyMode} from './amman-theatre.js';
import {insideZone} from './studio-link.js';

const PI=Math.PI,half=PI/2,TAU=PI*2;
const {clamp,lerp}=T.MathUtils;
const randomizer=seed=>()=>((seed=seed*16807%2147483647)/2147483647);
const FAR=99;                                        // "nothing nearby" for the contact shading

// ---------------------------------------------------------------- shaders
const HEAD=`
varying vec3 vPos;
uniform sampler2D stoneMap,stoneRelief,contactMap;
uniform vec4 contactArea;
vec2 hash2(vec2 p){vec3 q=fract(p.xyx*vec3(.1031,.1030,.0973));q+=dot(q,q.yzx+33.33);return fract((q.xx+q.yz)*q.zy);}
// Width-preserving line: a joint thinner than a pixel fades instead of flickering.
float seam(float d,float w,float px){return clamp((w-d)/px+.5,0.,1.)*min(1.,2.*w/px);}
float span(float v){return max(length(vec2(dFdx(v),dFdy(v))),1e-4);}
mat3 frame(vec3 n,vec3 p,vec2 q){
  vec3 a=cross(dFdy(p),n),b=cross(n,dFdx(p));vec2 s=dFdx(q),t=dFdy(q);
  vec3 u=a*s.x+b*t.x,v=a*s.y+b*t.y;float m=max(dot(u,u),dot(v,v)),k=m==0.?0.:inversesqrt(m);
  return mat3(u*k,v*k,n);
}
vec3 stoneTone(vec2 q){vec3 t=max(texture2D(stoneMap,q/118.).rgb*vec3(1.41,1.48,1.66),vec3(.58));return mix(vec3(dot(t,vec3(.333))),t,.5);}
vec3 stoneRough(vec2 q){return texture2D(stoneRelief,q/118.).rgb;}
// One block: e = position inside the block and its size, px = pixel footprint.
// free: 1 = lower edge is a corner of the stone, 2 = upper edge, 3 = both.
void block(inout vec3 albedo,inout vec3 tilt,inout float ao,vec4 e,vec2 px,float cavity,float width,float free){
  vec2 gap=min(e.xy,e.zw-e.xy)+(cavity-.6)*.55;
  vec2 open=vec2(mod(free,2.),step(1.5,free)),ends=vec2(e.y,e.w-e.y);
  float side=min(ends.x+open.x*50.,ends.y+open.y*50.)+(cavity-.6)*.55,corner=min(ends.x+50.-open.x*50.,ends.y+50.-open.y*50.);
  float joint=max(seam(gap.x,width,px.x),seam(side,width,px.y));
  float worn=1.-smoothstep(.3,2.6,min(gap.x,side));
  albedo*=1.+.17*(1.-smoothstep(.15,.75,corner+(cavity-.6)*.8))*clamp(1.2/px.y,0.,1.);
  vec2 bevel=(1.-smoothstep(vec2(.2),vec2(1.7),gap))*sign(e.xy*2.-e.zw)*clamp(1.7/px,0.,1.);
  albedo*=(1.+.08*worn)*mix(vec3(1.),vec3(.50,.42,.35),joint);
  tilt.xy+=bevel*.42;ao*=1.-.5*joint;
}
// Ashlar drawn from surface coordinates, for walls that are single polygons.
vec4 ashlar(vec2 q,float course,float size,float seed,out vec2 id){
  float row=floor(q.y/course),len=size*(.8+.5*hash2(vec2(row,seed)).x),u=q.x/len+hash2(vec2(row,seed+7.)).y;
  id=vec2(floor(u),row+seed*31.);return vec4(fract(u)*len,fract(q.y/course)*course,len,course);
}
`;
// After dark. Lamps on the steps are baked into a map of the ground plan
// (g: light on paving, b: light on the riser behind). Walls use their own rows of lamps.
const DARK=`
uniform vec4 poles[2];uniform vec4 footlights;uniform vec2 hub;uniform float glowGain,lampTop;
const vec3 AMBER=vec3(1.,.55,.215),WARM=vec3(1.,.69,.38),FILL=vec3(1.,.62,.30);
vec3 floods(vec3 n){
  vec3 e=vec3(0.);
  for(int i=0;i<2;i++){vec3 l=poles[i].xyz-vPos;float d=dot(l,l);e+=vec3(1.,.87,.67)*max(dot(n,l),0.)/sqrt(d)/(d+3.4e4)*poles[i].w;}
  return e;
}
vec2 lampMap(vec2 offset){vec2 v=texture2D(contactMap,(vPos.xz+offset-contactArea.xy)*contactArea.zw).gb;return v*v*3.*step(vPos.y,lampTop);}
// Uplights along the foot of the two end walls.
float wallWash(vec3 n){
  if(n.z<.6||abs(vPos.z-hub.y-2.)>5.)return 0.;
  float u=abs(vPos.x-hub.x)-footlights.x,k=clamp(floor(u/footlights.y+.5),0.,footlights.z),e=0.;
  for(int i=-1;i<=1;i++){
    float at=k+float(i);if(at<0.||at>footlights.z)continue;
    vec3 l=vec3(at*footlights.y-u,1.-vPos.y,15.);float d=length(l),aim=max(dot(-l/d,vec3(0.,.86,-.51)),0.);
    e+=15./(d*d*d+400.)*(.10+2.6*aim*aim*aim*aim)*footlights.w;
  }
  return e;
}
`;
// The two directional lights are one sun. The first shadow map is tight around
// the theatre, the second covers the town, and each pixel reads just one.
const SUN=`
#if ( NUM_DIR_LIGHTS > 0 ) && defined( RE_Direct )
{
  DirectionalLight sun=directionalLights[0];
  getDirectionalLightInfo(sun,directLight);
  #if defined( USE_SHADOWMAP ) && NUM_DIR_LIGHT_SHADOWS > 1
    vec3 sc=vDirectionalShadowCoord[0].xyz;float open=1.;
    if(receiveShadow){
      if(all(greaterThan(sc,vec3(.004)))&&all(lessThan(sc,vec3(.996))))open=getShadow(directionalShadowMap[0],directionalLightShadows[0].shadowMapSize,1.,directionalLightShadows[0].shadowBias,directionalLightShadows[0].shadowRadius,vDirectionalShadowCoord[0]);
      else open=getShadow(directionalShadowMap[1],directionalLightShadows[1].shadowMapSize,1.,directionalLightShadows[1].shadowBias,directionalLightShadows[1].shadowRadius,vDirectionalShadowCoord[1]);
    }
    directLight.color*=open;
  #endif
  RE_Direct(directLight,geometryPosition,geometryNormal,geometryViewDir,geometryClearcoatNormal,material,reflectedLight);
}
#endif`;
const LIGHTS=T.ShaderChunk.lights_fragment_begin.replace(/#if \( NUM_DIR_LIGHTS > 0 \)[\s\S]*?#pragma unroll_loop_end\s*#endif/,()=>SUN);

export function openTheatre({scene,renderer,layout,plan,appearance,keep,request}){
    const {rows,seats,polar,limit,inner,cx,cy,apron,aim}=plan;
    const night=!!appearance.night,gain=appearance.intensity??1;
    const last=rows.at(-1),edge=last.r+last.pitch/2,crown=last.height;
    const cityScale=Math.max(220,edge,cx-apron.left,apron.right-cx)/650;
    const GROUND=-16,PLAZA=GROUND+2;                 // street level and square, layout units

    // ------------------------------------------------------------ pictures
    const file=name=>new URL('./venue/'+name,import.meta.url).href;
    function picture(name,colour,srgb=true){
        const dot=document.createElement('canvas');dot.width=dot.height=1;
        const pen=dot.getContext('2d');pen.fillStyle=colour;pen.fillRect(0,0,1,1);
        const map=keep(new T.Texture(dot));
        map.wrapS=map.wrapT=T.RepeatWrapping;map.anisotropy=Math.min(8,renderer.capabilities.getMaxAnisotropy());
        if(srgb)map.colorSpace=T.SRGBColorSpace;
        map.needsUpdate=true;
        const image=new Image();
        image.onload=()=>{map.dispose();map.image=image;map.needsUpdate=true;request();};
        image.src=file(name);
        return map;
    }
    const contact=keep(new T.DataTexture(new Uint8Array([255]),1,1,T.RedFormat));contact.needsUpdate=true;
    const unit=Math.min(1,edge/180,edge*limit/120);
    const U={
        stoneMap:{value:picture('stone.webp','rgb(219,214,204)')},
        stoneRelief:{value:picture('stone-n.webp','rgb(128,128,170)',false)},
        contactMap:{value:contact},contactArea:{value:new T.Vector4(0,0,1,1)}
    };
    // ------------------------------------------------------------ materials
    const NIGHT=night?`#define NIGHT
`:'';
    Object.assign(U,{poles:{value:[new T.Vector4(),new T.Vector4()]},footlights:{value:new T.Vector4()},hub:{value:new T.Vector2(cx,cy)},
        glowGain:{value:gain},lampTop:{value:crown+17*unit}});
    // surface: GLSL that edits albedo/tilt/ao and sets q, the surface position in layout units.
    function material(key,{vary='',vertex='',head='',surface='',after='',dark='',uniforms={},...options}={}){
        const m=keep(new T.MeshLambertMaterial(options));
        m.customProgramCacheKey=()=>(night?'night-':'open-')+key;
        m.onBeforeCompile=s=>{
            Object.assign(s.uniforms,U,uniforms);
            s.vertexShader=(NIGHT+'varying vec3 vPos;\n'+vary.replaceAll('@','attribute')+s.vertexShader)
                .replace('#include <begin_vertex>','#include <begin_vertex>\n'+vertex)
                .replace('#include <worldpos_vertex>','#include <worldpos_vertex>\nvPos=worldPosition.xyz;');
            s.fragmentShader=s.fragmentShader
                .replace('#include <common>','#include <common>\n'+HEAD+(night?DARK:'')+vary.replace(/^@.*$/gm,'')+head)
                .replace('#include <map_fragment>',`vec3 albedo=diffuseColor.rgb,tilt=vec3(0.,0.,1.);float ao=1.;vec2 q=vPos.xz;${surface}\ndiffuseColor.rgb=albedo;`)
                .replace('#include <color_fragment>','')
                .replace('#include <normal_fragment_maps>','normal=normalize(frame(normal,-vViewPosition,q)*tilt);')
                .replace('#include <lights_fragment_begin>',LIGHTS)
                .replace('#include <aomap_fragment>',`vec3 wn=inverseTransformDirection(normal,viewMatrix);
                    if(wn.y>.4&&vPos.y<4.){ao*=texture2D(contactMap,(vPos.xz-contactArea.xy)*contactArea.zw).r;}
                    reflectedLight.indirectDiffuse*=ao;reflectedLight.directDiffuse*=mix(1.,ao,.4);${after}
                    ${night&&dark?`vec3 glow=vec3(0.);${dark}\nreflectedLight.directDiffuse+=diffuseColor.rgb*glow*glowGain;`:''}`);
        };
        return m;
    }
    // Loose stones: every block carries its own size, so joints are exact at any zoom.
    const BOUNCE='reflectedLight.indirectDiffuse+=diffuseColor.rgb*vec3(.066,.040,.024)*(1.-abs(wn.y))*ao;';
    const masonryMaterial=material('masonry',{after:night?'':BOUNCE,
        dark:`bool flatTop=wn.y>.5;vec2 rel=hub-vPos.xz;float inward=flatTop?0.:clamp(dot(wn.xz,normalize(rel)),0.,1.);
            vec2 pool=lampMap(flatTop?vec2(0.):wn.xz*2.4);
            glow=floods(wn)+AMBER*(flatTop?pool.x:pool.y*inward*1.25/(1.+pow(vNear.x/7.,2.)))*mix(1.,ao,.5);
            glow+=WARM*(.62*exp(-vNear.y/3.)+(flatTop?.30*exp(-vNear.x/6.5):0.));
            glow+=FILL*(flatTop?.24:.06+.11*inward)*mix(.4,1.,smoothstep(-15.,0.,vPos.y))*ao;
            glow+=AMBER*wallWash(wn)*mix(1.,ao,.6);`,
        vary:`varying vec4 vEdge;varying vec2 vShift;varying vec3 vTint;varying vec2 vNear;
@ vec4 edge;
@ vec2 shift;
@ vec3 tint;
@ vec2 near;
`,
        vertex:'vEdge=edge;vShift=shift;vTint=tint;vNear=near;',
        surface:`q=vEdge.xy+vShift*118.;
            vec2 px=vec2(span(vEdge.x),span(vEdge.y));vec3 rough=stoneRough(q);
            albedo*=vTint*mix(vec3(1.),stoneTone(q),.62);tilt.xy+=(rough.xy*2.-1.)*${night?'.5':'.8'};ao*=mix(1.,rough.z*1.45,.55);
            block(albedo,tilt,ao,vEdge,px,rough.z,.27,floor(vShift.x));
            ao*=(1.-.60*exp(-vNear.x/4.6)-.14*exp(-vNear.x/17.))*(1.-.52*exp(-vNear.y/2.2)-.10*exp(-vNear.y/12.));`
    });
    const KIT=`varying float vLamp;varying vec3 vObj;varying vec3 vFace;varying vec3 vShade;varying vec3 vTone;varying float vSeed;
@ vec3 color;
@ float lamp;
`;
    const KITV=`vShade=color;vLamp=lamp;vFace=normal;vec3 size=vec3(1.);vTone=vec3(1.);vSeed=0.;
        #ifdef USE_INSTANCING
          size=vec3(length(instanceMatrix[0].xyz),length(instanceMatrix[1].xyz),length(instanceMatrix[2].xyz));
          vSeed=fract(dot(instanceMatrix[3].xz,vec2(.0137,.0211)))*17.;
        #endif
        #ifdef USE_INSTANCING_COLOR
          vTone=instanceColor;
        #endif
        vObj=position*size;`;
    const FACE='vec3 af=abs(vFace);q=af.y>.72?vObj.xz:af.x>af.z?vObj.zy:vObj.xy;q.x+=vSeed*23.;';
    const carved=(ashlar,tint)=>material(ashlar?'ashlar':'carved',{after:night?'':BOUNCE,dark:'glow=floods(wn)*mix(1.,ao,.6)+mix(AMBER,WARM,.35)*vLamp*vLamp*6.6+FILL*(.07+.10*max(wn.y,0.))*ao;',color:tint,vary:KIT,vertex:KITV,
        surface:FACE+`vec3 rough=stoneRough(q);ao*=vShade.r*mix(1.,rough.z*1.45,.5);albedo*=vTone*mix(vec3(1.),stoneTone(q),.7);tilt.xy+=(rough.xy*2.-1.)*${night?'.38':'.62'};`+(ashlar?`
            vec2 id;vec2 px=vec2(span(q.x),span(q.y));vec4 e=ashlar(q,8.4,17.,floor(vSeed),id);vec2 v=hash2(id);
            albedo*=mix(vec3(.84,.82,.79),vec3(1.09,1.07,1.03),v.x)*mix(vec3(1.),vec3(1.05,.98,.88),v.y);
            block(albedo,tilt,ao,e,px,rough.z,.24,0.);`:'')});
    const paint=material('paint',{dark:'glow=floods(wn)*.5;',vary:KIT,vertex:KITV,surface:'albedo*=vTone*pow(vShade,vec3(2.2));'});

    // ------------------------------------------------------------ parts
    const decode=(text,Kind)=>{const raw=atob(text),out=new Uint8Array(raw.length);for(let i=0;i<raw.length;i++)out[i]=raw.charCodeAt(i);return new Kind(out.buffer);};
    const parts=new Map();
    function part(name,group){
        const key=name+'/'+group;
        if(!parts.has(key)){
            const {s,p,n,c,i,l}=kit[name][group],g=keep(new T.BufferGeometry());
            g.setAttribute('position',new T.BufferAttribute(Float32Array.from(decode(p,Int16Array),v=>v/32767*s),3));
            g.setAttribute('normal',new T.BufferAttribute(decode(n,Int8Array),3,true));
            g.setAttribute('color',new T.BufferAttribute(decode(c,Uint8Array),3,true));
            if(night)g.setAttribute('lamp',new T.BufferAttribute(l?decode(l,Uint8Array):new Uint8Array(g.getAttribute('position').count),1,true));
            g.setIndex(new T.BufferAttribute(decode(i,Uint16Array),1));
            g.name=key;parts.set(key,g);
        }
        return parts.get(key);
    }
    const pose=new T.Object3D(),dye=new T.Color();
    const switches=[];
    // Switch on projected size in CSS pixels, with hysteresis to avoid flicker.
    function adaptive(mesh,parent,key){
        const leaf=key.endsWith('/leaf'),rim=key==='rim/wall',hut=key==='hut/wall',tank=key==='tank/paint';
        if(!leaf&&!rim&&!hut&&!tank&&!['dish/paint','heater/paint','hut/paint'].includes(key))return;
        const src=mesh.geometry;
        src.computeBoundingBox();
        const size=src.boundingBox.getSize(new T.Vector3()),center=src.boundingBox.getCenter(new T.Vector3());
        let proxy;
        if(leaf)proxy=new T.IcosahedronGeometry(.5,1);
        else if(hut)proxy=new T.BoxGeometry();
        else if(tank)proxy=new T.CylinderGeometry(.44,.50,1,6,1,false);
        else if(rim)proxy=new T.BoxGeometry();
        let low;
        if(proxy){
            keep(proxy);
            if(rim){
                // The flat roof is a separate textured plane. Keep only the four parapet faces.
                proxy.setIndex([...proxy.index.array.slice(0,12),...proxy.index.array.slice(24)]);
            }
            const k=leaf?1.03:1;
            proxy.scale(size.x*k,size.y*k,size.z*k).translate(center.x,center.y,center.z);
            const n=proxy.attributes.position.count,colors=new Float32Array(3*n);
            const avg=[0,0,0];
            for(let j=0;j<src.attributes.color.count;j++)for(let a=0;a<3;a++)avg[a]+=src.attributes.color.getComponent(j,a)/src.attributes.color.count;
            for(let j=0;j<n;j++)colors.set(avg,j*3);
            proxy.setAttribute('color',new T.BufferAttribute(colors,3));
            proxy.setAttribute('lamp',new T.BufferAttribute(new Float32Array(n),1));
            low=keep(new T.InstancedMesh(proxy,mesh.material,mesh.count));
            low.name='Distant '+key;low.castShadow=mesh.castShadow;low.receiveShadow=mesh.receiveShadow;
            if(mesh.instanceColor)low.instanceColor=mesh.instanceColor.clone();
            parent.add(low);
        }
        const transforms=mesh.instanceMatrix.array.slice(),colors=mesh.instanceColor?.array.slice();
        const slots=Array.from({length:mesh.count},(_,i)=>{
            const m=new T.Matrix4().fromArray(transforms,i*16);
            const p=center.clone().applyMatrix4(m);
            const scale=new T.Vector3().setFromMatrixScale(m);
            return {p,extent:Math.max(size.x*scale.x,size.y*scale.y,size.z*scale.z),near:true};
        });
        let first=true;
        const eye=new T.Vector3();
        switches.push((camera,height)=>{
            eye.copy(camera.position).sub(parent.position).divideScalar(parent.scale.x);
            const f=height/(2*Math.tan(camera.fov*Math.PI/360));
            let changed=first;first=false;
            for(const item of slots){
                const px=f*item.extent/Math.max(1,eye.distanceTo(item.p));
                const threshold=leaf?56:rim?100:hut?38:14;
                const near=px>threshold*(item.near ? .90 : 1.10);
                if(item.near!==near){changed=true;item.near=near;}
            }
            if(!changed)return;
            mesh.count=0;if(low)low.count=0;
            slots.forEach(({near},i)=>{
                const b=near?mesh:low;if(!b)return;
                const j=b.count++;
                b.instanceMatrix.array.set(transforms.subarray(i*16,i*16+16),j*16);
                if(colors)b.instanceColor.array.set(colors.subarray(i*3,i*3+3),j*3);
            });
            for(const b of [mesh,low])if(b){
                b.visible=b.count>0;b.instanceMatrix.needsUpdate=true;
                if(colors)b.instanceColor.needsUpdate=true;
                b.boundingSphere=null;
            }
        });
    }

    function place(parent,geometry,mat,list,{cast=true,receive=true}={}){
        if(!list.length)return null;
        const mesh=keep(new T.InstancedMesh(geometry,mat,list.length));
        list.forEach(({x,y,z,w=1,h=w,d=w,yaw=0,tint},i)=>{
            pose.position.set(x,y,z);pose.rotation.set(0,yaw,0);pose.scale.set(w,h,d);pose.updateMatrix();
            mesh.setMatrixAt(i,pose.matrix);
            if(tint!=null)mesh.setColorAt(i,dye.set(tint));
        });
        mesh.castShadow=cast;mesh.receiveShadow=receive;parent.add(mesh);if(geometry.name)adaptive(mesh,parent,geometry.name);
        return mesh;
    }

    // ------------------------------------------------------------ cut stone
    const rand=randomizer(72);
    const LIME=[0xd4c0a1,0xcdb695,0xdac8ab,0xc8b08e,0xd1bb9b,0xc4ab89,0xdccdb2,0xcfb898].map(c=>new T.Color(c));
    const CREAM=[0xe4d6bc,0xe2d1b4,0xe8dcc5,0xdfceaf].map(c=>new T.Color(c));
    const PAVE=[0xd7c8ac,0xd1c0a2,0xdccfb6,0xccba9b,0xd5c5a8,0xd2c2a6].map(c=>new T.Color(c));
    const BED=[0x9c8767].map(c=>new T.Color(c));
    const pick=set=>set[Math.floor(rand()*set.length)];
    const P=[],N=[],E=[],S=[],C=[],A=[],I=[];
    const ab=new T.Vector3(),ad=new T.Vector3(),normal=new T.Vector3();
    let spin=null;                                    // optional {x,z,yaw} frame for the next blocks
    const turn=([x,y,z])=>[spin.x+x*Math.cos(spin.yaw)+z*Math.sin(spin.yaw),y,spin.z-x*Math.sin(spin.yaw)+z*Math.cos(spin.yaw)];
    // Corners run anticlockwise. edges: block coordinates per corner. near: distance to an occluding wall.
    function face(a,b,c,d,{tone=LIME,w=Math.hypot(b[0]-a[0],b[1]-a[1],b[2]-a[2]),v=w,h=Math.hypot(d[0]-a[0],d[1]-a[1],d[2]-a[2]),wall,lip,tilt=.022,dark=1,tip=0,free=0,bed=0}={}){
        if(spin)[a,b,c,d]=[a,b,c,d].map(turn);
        const k=P.length/3,tint=Array.isArray(tone)?pick(tone):tone,shade=dark*(.92+rand()*.15);
        ab.set(b[0]-a[0],b[1]-a[1],b[2]-a[2]);ad.set(d[0]-a[0],d[1]-a[1],d[2]-a[2]);
        if(ab.lengthSq()<1e-6)ab.set(c[0]-d[0],c[1]-d[1],c[2]-d[2]);
        normal.crossVectors(ab,ad).normalize();
        ab.normalize();ad.normalize();
        normal.addScaledVector(ab,(rand()-.5)*2*tilt).addScaledVector(ad,(rand()-.5)*2*tilt).normalize();
        const u=free+.05+rand()*.9,s=rand();
        [[a,0,0,w],[b,w,0,w],[c,v,h,v],[d,0,h,v]].forEach(([p,x,y,width],i)=>{
            P.push(...p);N.push(normal.x,normal.y,normal.z);E.push(x+bed,y+tip+bed,width+2*bed,h+tip+2*bed);S.push(u,s);
            C.push(tint.r*shade,tint.g*shade,tint.b*shade);A.push(wall?wall[i]:FAR,lip?lip[i]:FAR);
        });
        I.push(k,k+1,k+2,k,k+2,k+3);
    }
    const at=(r,a,y)=>{const [x,z]=polar(r,a);return [x,y,z];};
    function cuts(n,k=.3){const c=[0];for(let i=1;i<n;i++)c.push((i+(rand()-.5)*2*k)/n);c.push(1);return c;}
    const fixed=a=>()=>a;
    // Paving that follows the bowl. from/to: angle at a given radius. back/front: a wall stands on that side.
    function paving(ri,ro,y,from,to,{size=28,back,front,even=.3,tip=0,joints,...look}={}){
        const d=ro-ri,mid=(ri+ro)/2,c=joints??cuts(Math.max(1,Math.round((to(mid)-from(mid))*mid/size)),even),n=c.length-1;
        for(let i=0;i<n;i++){
            const a=r=>lerp(from(r),to(r),c[i]),b=r=>lerp(from(r),to(r),c[i+1]);
            face(at(ri,a(ri),y),at(ri,b(ri),y),at(ro,b(ro),y),at(ro,a(ro),y),{tone:PAVE,...look,w:(b(ri)-a(ri))*(tip?ro:ri),v:(b(ro)-a(ro))*ro,h:d,tip,
                wall:back?[d,d,0,0]:front?[0,0,d,d]:null,lip:back&&front?[0,0,d,d]:null});
        }
    }
    // Vertical courses. outward: seen from outside the bowl.
    function course(r,low,high,from,to,{size=28,outward=false,foot=true,lip=false,r1=r,base=0,joints,...look}={}){
        const h=high-low,c=joints??cuts(Math.max(1,Math.round((to(r)-from(r))*r/size))),n=c.length-1;
        for(let i=0;i<n;i++){
            const a=lerp(from(r),to(r),c[i]),b=lerp(from(r),to(r),c[i+1]),w=(b-a)*r;
            const q=outward?[at(r,b,low),at(r,a,low),at(r1,a,high),at(r1,b,high)]:[at(r,a,low),at(r,b,low),at(r1,b,high),at(r1,a,high)];
            face(...q,{...look,w,v:w,h:Math.hypot(h,r1-r),wall:foot?[base,base,base+h,base+h]:null,lip:lip?[h,h,0,0]:null});
        }
    }
    // Upright slab along a radius, facing the aisle on its +angle (or -angle) side.
    function cheek(r0,r1,low,high,a,plus,look={}){
        const q=plus?[at(r0,a(r0),low),at(r1,a(r1),low),at(r1,a(r1),high),at(r0,a(r0),high)]:[at(r1,a(r1),low),at(r0,a(r0),low),at(r0,a(r0),high),at(r1,a(r1),high)];
        face(...q,{wall:[0,0,high-low,high-low],...look});
    }
    // Straight block. skip: sides that cannot be seen.
    function slab(x0,x1,y0,y1,z0,z1,{skip='',top={},...look}={}){
        const h=y1-y0,f=[0,0,h,h];
        if(!skip.includes('t'))face([x0,y1,z1],[x1,y1,z1],[x1,y1,z0],[x0,y1,z0],{...look,...top});
        if(!skip.includes('f'))face([x0,y0,z1],[x1,y0,z1],[x1,y1,z1],[x0,y1,z1],{wall:f,...look});
        if(!skip.includes('b'))face([x1,y0,z0],[x0,y0,z0],[x0,y1,z0],[x1,y1,z0],{wall:f,...look});
        if(!skip.includes('r'))face([x1,y0,z1],[x1,y0,z0],[x1,y1,z0],[x1,y1,z1],{wall:f,...look});
        if(!skip.includes('l'))face([x0,y0,z0],[x0,y0,z1],[x0,y1,z1],[x0,y1,z0],{wall:f,...look});
    }
    // Running bond of flagstones over a rectangle. hole(x,z): leave out a slab.
    function flags(x0,x1,z0,z1,y,length,depth,{hole,...look}={}){
        const lines=Math.max(1,Math.round((z1-z0)/depth)),d=(z1-z0)/lines;
        for(let j=0;j<lines;j++){
            const z=z0+j*d;let x=x0-rand()*length*.8;
            while(x<x1-.01){
                const w=length*(.72+rand()*.6),a=Math.max(x,x0);let b=Math.min(x+w,x1);if(x1-b<length*.3)b=x1;
                if(b>a+.01&&!(hole&&hole((a+b)/2,z+d/2)))face([a,y,z+d],[b,y,z+d],[b,y,z],[a,y,z],{tone:PAVE,...look,w:b-a,h:d});
                x=b;if(b===x1)break;
            }
        }
    }

    // ---- seating bowl
    const zoned=plan.groups.filter(g=>g.admissionZones?.length&&g.radial).map(g=>g.radial);
    const colour={P:[],C:[],R:[],K:[],I:[]};        // whole sections sold by quantity, without zones
    const levels=[];                                  // stepped outline for the two end walls
    let floor=0,front=inner;
    rows.forEach((row,index)=>{
        const {r,height:h,pitch,aisleCount,aisleWidth,terraceColor}=row,ri=r-pitch/2,ro=r+pitch/2,next=rows[index+1];
        if(ri-front>1){                               // walkway between two banks
            floor+=1;const w=ri-front+2.6,n=w>20?2:1;
            course(front,floor-1,floor,fixed(-limit),fixed(limit),{size:34,tone:CREAM,free:2});
            paving(front+.4,front+w,floor-.2,fixed(-limit),fixed(limit),{size:14,tilt:0,tone:BED,bed:40});
            for(let k=0;k<n;k++)paving(front+w*k/n,front+w*(k+1)/n,floor,fixed(-limit),fixed(limit),{size:31,back:k===n-1});
            levels.push({ri:front,ro:ri,h:floor});
        }
        const nose=Math.min(2.4,(h-floor)*.28),under=nose*.4,behind=next&&next.r-next.pitch/2<ro+1;
        const step=2*limit/(aisleCount+1),cut=q=>Math.asin(Math.min(.9,aisleWidth/(2*q)));
        const mid=(floor+h)/2;
        for(let i=0;i<=aisleCount;i++){
            const start=i*step-limit,from=q=>start+(i?cut(q):0),to=q=>start+step-(i<aisleCount?cut(q):0);
            const joints=cuts(Math.max(1,Math.round((to(r)-from(r))*r/28)));
            // Projecting seat edge over a recessed riser. Its shadow draws every row.
            course(ri+1.5,floor,h-nose-under,from,to,{size:27,lip:true,dark:.94,free:2});
            course(ri+1.5,h-nose-under,h-nose,from,to,{joints,r1:ri-.7,foot:false,dark:.55,free:3});
            course(ri-.7,h-nose,h,from,to,{joints,tone:CREAM,foot:false,tilt:.012,free:3});
            paving(ri-.7,ri+2,h,from,to,{joints,tone:CREAM,tilt:.012,free:1});
            paving(ri+2,ro+(behind?2.6:0),h,from,to,{joints,back:behind,tone:LIME});
            for(const [side,a] of [[-1,from],[1,to]]){
                if(side<0&&!i||side>0&&i===aisleCount)continue;
                cheek(ri+1.5,ro,floor,h,a,side>0);cheek(ri-.7,ri+1.5,h-nose,h,a,side>0,{wall:null,tone:CREAM});
            }
            if(terraceColor&&!zoned.some(b=>r>b.inner&&r<b.outer))terrace(ri+2.2,ro-.3,h+.5,from,to,terraceColor);
            if(i){                                    // two easy steps for each row
                const a=q=>start-cut(q),b=q=>start+cut(q),look={size:aisleWidth*1.1,tilt:.012};
                course(ri+1.5,floor,mid,a,b,{...look,tone:PAVE,free:2});paving(ri+1.5,r,mid,a,b,{...look,back:true,tone:PAVE,free:1});
                course(r,mid,h,a,b,{...look,tone:PAVE,free:2});paving(r,ro+(behind?2.6:0),h,a,b,{...look,back:behind,tone:PAVE,free:1});
            }
        }
        levels.push({ri,ro,h});front=ro;floor=h;
    });
    function terrace(ri,ro,y,from,to,hex){
        const n=Math.max(1,Math.round((to(ri)-from(ri))*ro/14)),c=new T.Color(hex),{P,C,R,I}=colour;
        for(let i=0;i<n;i++){
            const a=q=>lerp(from(q),to(q),i/n),b=q=>lerp(from(q),to(q),(i+1)/n),k=P.length/3;
            for(const [q,g] of [[ri,a],[ri,b],[ro,b],[ro,a]]){P.push(...at(q,g(q),y));C.push(c.r,c.g,c.b);R.push(q-ri+3,ro-q+.3);}
            I.push(k,k+1,k+2,k,k+2,k+3);
        }
    }

    // ---- promenade and parapet
    const thick=11.5*unit,wallIn=edge+31*unit-thick,wallOut=edge+31*unit;
    const recess=unit>.25?31*unit/wallIn:0;
    {
        const n=Math.max(1,Math.round((wallIn-edge)/13)),w=(wallIn-edge)/n;
        for(let k=0;k<n;k++)paving(edge+w*k,edge+w*(k+1),crown,fixed(-limit),fixed(limit),{size:27,back:k===n-1});
        const tall=16*unit,cap=2.8*unit,cope=1.3*unit;
        for(const side of [-1,1]){
            const a=fixed(side<0?-limit:recess),b=fixed(side<0?-recess:limit);
            for(let k=0;k<2;k++)course(wallIn,crown+tall*k/2,crown+tall*(k+1)/2,a,b,{size:29*unit,base:tall*k/2,lip:k===1});
            course(wallIn-cope,crown+tall,crown+tall+cap,a,b,{size:34*unit,tone:CREAM,foot:false,free:3});
            course(wallOut+cope,crown+tall,crown+tall+cap,a,b,{size:34*unit,tone:CREAM,foot:false,outward:true,free:3});
            paving(wallIn-cope,wallOut+cope,crown+tall+cap,a,b,{size:34*unit,tone:CREAM,free:3});
            const reach=(limit-recess)*wallIn,count=Math.max(1,Math.round(reach/(150*unit)));
            for(let i=0;i<=count;i++){                // piers, one at each end and one beside the arch
                const g=side*(recess+(reach-7*unit)/wallIn*i/count),[x,z]=polar((wallIn+wallOut)/2,g),w=9*unit;
                spin={x,z,yaw:-g};const d=thick/2+2.4*unit;
                slab(-w/2,w/2,crown,crown+20*unit,-d,d,{skip:'t'});
                slab(-w/2-1.1*unit,w/2+1.1*unit,crown+20*unit,crown+23*unit,-d-1.1*unit,d+1.1*unit,{tone:CREAM,wall:null});
                spin=null;
            }
        }
        const courses=Math.max(2,Math.round((crown+tall-GROUND)/17)),ch=(crown+tall-GROUND)/courses;
        for(let k=0;k<courses;k++)course(wallOut,GROUND+k*ch,GROUND+(k+1)*ch,fixed(-limit),fixed(limit),{size:44,outward:true,foot:!k});
        levels.push({ri:edge,ro:wallOut,h:crown});
    }

    // ---- end walls: one bonded face on each side, stepping up with the rows
    {
        const heights=[];
        for(const h of [GROUND,0,...levels.map(l=>l.h)].sort((a,b)=>a-b))if(!heights.length||h-heights.at(-1)>1.7)heights.push(h);
        const beds=[];
        for(let i=1;i<heights.length;i++){
            const y=heights[i-1],gap=heights[i]-y,n=Math.max(1,Math.round(gap/11));
            for(let k=0;k<n;k++)beds.push([y+gap*k/n,y+gap*(k+1)/n]);
        }
        for(const side of [-1,1]){
            const g=side*limit,tx=side*Math.cos(g),tz=side*Math.sin(g);
            const tip=(r,t,y)=>{const [x,z]=polar(r,g);return [x+tx*t,y,z+tz*t];};
            const upright=(r0,r1,t,y0,y1,out,look)=>{const q=(side>0)===out?[r0,r1]:[r1,r0];face(tip(q[0],t,y0),tip(q[1],t,y0),tip(q[1],t,y1),tip(q[0],t,y1),look);};
            for(const [y0,y1] of beds){
                const r0=levels.find(l=>l.h>=y1-1.7).ri;let r=wallOut;
                while(r>r0+.01){
                    const w=20+rand()*26;let b=Math.max(r0,r-w);if(b-r0<13)b=r0;
                    upright(b,r,1.8,y0,y1,true,{wall:y0<0?null:[y0,y0,y1,y1],tilt:.03});r=b;
                }
            }
            levels.forEach(({ri,ro,h},j)=>{           // cream coping
                const t0=-3.4,t1=2.7,y=h+1.5,low=j?levels[j-1].h:0,r0=ri-.7,look={tone:CREAM,tilt:.012,free:3};
                const [p,q]=side>0?[t0,t1]:[t1,t0];
                face(tip(r0,p,y),tip(r0,q,y),tip(ro,q,y),tip(ro,p,y),look);
                upright(r0,ro,t1,h-1.3,y,true,look);upright(r0,ro,t0,h,y,false,look);
                face(tip(r0,p,low),tip(r0,q,low),tip(r0,q,y),tip(r0,p,y),{...look,wall:[0,0,y-low,y-low]});
            });
        }
    }

    // ---- orchestra floor: wedge-shaped flags around the centre
    {
        const rim=inner-11,rings=Math.max(2,Math.round((rim-15)/21)),w=(rim-15)/rings,a=fixed(-half),b=fixed(half);
        paving(.02,rim+3,.16,a,b,{size:7,tilt:0,tone:BED,bed:40});
        paving(.02,15,.3,a,b,{size:9,tilt:.01,tip:4});
        for(let k=0;k<rings;k++)paving(15+w*k,15+w*(k+1),.3,a,b,{size:12+Math.min(12,k*3.2),tilt:.012,even:.06});
        course(rim,.3,1.2,a,b,{size:26,tone:CREAM});
        paving(rim,inner,1.2,a,b,{size:26,back:true,tone:CREAM});
    }
    // ---- gates, stage and forecourt
    const stage=layout.stagePoints.map(p=>({x:p.x,y:p.y}));
    if(stage.reduce((n,p,i)=>{const q=stage[(i+1)%stage.length];return n+p.x*q.y-q.x*p.y;},0)>0)stage.reverse();
    const left=Math.min(...stage.map(p=>p.x)),right=Math.max(...stage.map(p=>p.x));
    const rear=Math.max(...stage.map(p=>p.y)),lip=Math.min(...stage.map(p=>p.y));
    const gates=layout.layoutObjects.filter(t=>['ENTRANCE','GATE'].includes(t.objectType))
        .map(g=>({x:g.layoutX+g.layoutWidth/2,z:g.layoutY+g.layoutDepth/2,w:Math.min(g.layoutWidth,g.objectHeight*1.8),h:g.objectHeight,d:g.layoutDepth,
            y:g.layoutZ||0,yaw:-g.rotationDegrees*PI/180}));
    const skirt=apron.back+8;
    const covered=(x0,x1,z0,z1)=>[[x0,z0],[x1,z0],[x1,z1],[x0,z1]].every(([x,y])=>insideZone(stage,{x,y}));
    flags(apron.left,apron.right,cy,skirt,0,46,22.5,{hole:covered});
    const reach=edge*Math.sin(limit),run=edge*Math.cos(limit);
    if(run>1)for(const side of [-1,1]){               // floor beside a fan narrower than a half circle
        const strips=Math.ceil(reach/38);
        for(let i=0;i<strips;i++){
            const x=cx+side*reach*i/strips,u=cx+side*reach*(i+1)/strips;
            flags(Math.min(x,u),Math.max(x,u),cy-run*(i+1)/strips,cy,-.25,38,28);
        }
        const x=cx+side*reach;
        if(side<0)face([x,GROUND,cy-run],[x,GROUND,cy],[x,-.25,cy],[x,-.25,cy-run]);else face([x,GROUND,cy],[x,GROUND,cy-run],[x,-.25,cy-run],[x,-.25,cy]);
    }
    for(let k=0;k<3;k++){                             // platform edge and two broad steps down to the square
        const x0=apron.left+k*15,x1=apron.right-k*15,z=skirt+k*10,y=-k*4.8;
        const n=Math.max(1,Math.round((x1-x0)/62)),c=cuts(n,.2);
        for(let i=0;i<n;i++){
            const a=lerp(x0,x1,c[i]),b=lerp(x0,x1,c[i+1]);
            face([a,GROUND,z],[b,GROUND,z],[b,y-2.2,z],[a,y-2.2,z],{wall:[4.6,4.6,14,14],lip:[9,9,0,0]});
            face([a,y-2.2,z+.8],[b,y-2.2,z+.8],[b,y,z+.8],[a,y,z+.8],{tone:CREAM,tilt:.01,free:3});
            face([a,y,z+.8],[b,y,z+.8],[b,y,z-(k?10:3)],[a,y,z-(k?10:3)],{tone:CREAM,tilt:.012,wall:k?[10.8,10.8,0,0]:null,free:1});
        }
        const back=k?z-10:cy;
        face([x1,GROUND,z],[x1,GROUND,back],[x1,y,back],[x1,y,z]);face([x0,GROUND,back],[x0,GROUND,z],[x0,y,z],[x0,y,back]);
    }
    const DECK=21,kitList={};
    const add=(name,item)=>(kitList[name]??=[]).push(item);
    stage.forEach((p,i)=>{                            // stage sides with a projecting stone edge
        const q=stage[(i+1)%stage.length],length=Math.hypot(q.x-p.x,q.y-p.y);
        if(length<.5)return;
        const along=p.x>q.x&&Math.abs(q.y-p.y)<1&&p.y<rear-1;     // straight edge facing the orchestra
        const bays=along&&length>70?Math.round(length/24):0;
        spin={x:p.x,z:p.y,yaw:Math.atan2(-(q.y-p.y),q.x-p.x)};
        if(bays)for(let k=0;k<bays;k++)add('arcade',{x:p.x-(k+.5)*length/bays,y:0,z:p.y,w:length/bays/24,h:DECK/20.5,d:1,yaw:PI});
        else for(let k=0;k<2;k++){
            const n=Math.max(1,Math.round(length/30)),c=cuts(n);
            for(let j=0;j<n;j++)face([c[j]*length,k*9,0],[c[j+1]*length,k*9,0],[c[j+1]*length,k*9+9,0],[c[j]*length,k*9+9,0],{wall:k?null:[0,0,9,9],lip:k?[9,9,0,0]:null});
        }
        const n=Math.max(1,Math.round(length/34)),c=cuts(n);
        for(let j=0;j<n;j++)slab(c[j]*length,c[j+1]*length,18,DECK+.6,-6,1.4,{tone:CREAM,skip:'lr',wall:null,free:3});
        spin=null;
    });
    // Columned stage building on the back edge: column bays and pedimented doors.
    const facade=rear+2,clear=(x,w)=>!gates.some(g=>Math.abs(g.x-x)<Math.hypot(g.w,g.d)/2+w);
    const wall={z:facade,left,right,pitch:56,lamps:[]};
    if(rear>cy&&right-left>=118){
        const bays=Math.max(3,Math.round((right-left)/56)|1),pitch=(right-left)/bays,w=pitch/56;
        wall.pitch=pitch;
        for(let i=0;i<bays;i++){
            const x=left+(i+.5)*pitch;
            if(!clear(x,pitch/2))continue;
            wall.lamps.push(x);
            const door=i%3===1;
            add(door?'bayD0':'bayC0',{x,y:0,z:facade,w,h:1,d:1,yaw:door&&i%2?0:i%2&&!door?0:0});
        }
        for(const [x,s] of [[left,-1],[right,1]])if(clear(x+s*8,8))add('pier',{x:x+s*7,y:0,z:facade,w:1,h:1.04,d:1});
    }
    for(const g of gates)add('gate',{x:g.x,y:g.y,z:g.z,w:g.w/128,h:g.h/72,d:Math.max(.6,g.d/24),yaw:g.yaw});
    if(recess)add('gate',{x:cx,y:crown,z:cy-(wallIn+wallOut)/2,w:66*unit/128,h:44*unit/72,d:19*unit/24});
    for(const sign of [-1,1]){                        // lone columns and stone bowls on both sides of the stage
        const side=sign<0?left:right,free=sign*(sign<0?apron.left-left:apron.right-right);
        const open=x=>!gates.some(g=>Math.abs(x-g.x)<g.w/2+13);
        for(let d=40;d<free-20;d+=52)if(open(side+sign*d))add('stump',{x:side+sign*d,y:0,z:apron.back-38,w:1,h:.95+rand()*.12});
        for(let d=32;d<free-18;d+=30)if(open(side+sign*d))add('bush',{x:side+sign*d,y:0,z:apron.back-9,w:d<40?9:12.5,h:d<40?8:10});
    }
    const poles=[-1,1].map(sign=>({x:cx+sign*Math.min(edge*.91,(sign<0?cx-apron.left:apron.right-cx)*.86),y:0,z:cy+(apron.back-cy)*.63,yaw:PI-sign*.5}));
    for(const p of poles)add('flood',p);
    // Square in front of the steps.
    const square={x0:cx-535*cityScale,x1:cx+535*cityScale,z0:skirt+20.8,z1:apron.back+360*cityScale};
    flags(square.x0,square.x1,square.z0,square.z1,PLAZA,42,25,{tilt:.012});

    // ------------------------------------------------------------ stone mesh
    const buffer=(list,size)=>new T.Float32BufferAttribute(list,size);
    const stoneGeometry=keep(new T.BufferGeometry());
    stoneGeometry.setAttribute('position',buffer(P,3));stoneGeometry.setAttribute('normal',buffer(N,3));
    stoneGeometry.setAttribute('edge',buffer(E,4));stoneGeometry.setAttribute('shift',buffer(S,2));
    stoneGeometry.setAttribute('tint',buffer(C,3));stoneGeometry.setAttribute('near',buffer(A,2));
    stoneGeometry.setIndex(I);
    const main=new T.Mesh(stoneGeometry,masonryMaterial);
    masonryMaterial.shadowSide=T.DoubleSide;
    main.name='Cut stone';main.castShadow=main.receiveShadow=true;scene.add(main);
    const obstructions=[main];

    // ---- timber deck
    const deckMap=picture('deck.webp','rgb(160,130,96)');
    const boards=material('deck',{dark:'glow=floods(wn)+WARM*lampMap(vec2(0.)).x;',color:appearance.stage?.deck??0xd6c3a8,uniforms:{deckMap:{value:deckMap}},head:'uniform sampler2D deckMap;',
        surface:`vec2 w=vPos.zx/66.;vec3 t=texture2D(deckMap,w).rgb*2.2;albedo*=mix(vec3(dot(t,vec3(.34,.44,.22))),t,.42)*.92;vec3 rough=stoneRough(vPos.xz);albedo*=.82+.4*stoneTone(vPos.xz*.6).g*.5;tilt.xy+=(rough.xy*2.-1.)*.25;ao*=.75+.25*rough.z*1.4;`});
    const plate=keep(new T.ShapeGeometry(new T.Shape(stage.map(p=>new T.Vector2(p.x,-p.y)))).rotateX(-half));
    const deck=new T.Mesh(plate,boards);deck.position.y=DECK;deck.receiveShadow=true;scene.add(deck);obstructions.push(deck);

    const carvedStone=carved(false,0xd8c5a6),carvedWall=carved(true,0xd2bc9a);
    const leafMap=picture('leaves.webp','rgb(74,92,40)');
    const foliage=material('leaf',{dark:'glow=floods(wn)*.6;',vary:KIT,vertex:KITV,uniforms:{leafMap:{value:leafMap}},head:'uniform sampler2D leafMap;',
        surface:`vec3 gn=abs(normalize(cross(dFdx(vObj),dFdy(vObj)))),lw=gn*gn*gn;lw/=lw.x+lw.y+lw.z;vec3 o=vObj+vSeed*23.;q=o.xy;
            vec3 near=texture2D(leafMap,o.zy/26.).rgb*lw.x+texture2D(leafMap,o.xz/26.).rgb*lw.y+texture2D(leafMap,o.xy/26.).rgb*lw.z;
            vec3 wide=texture2D(leafMap,o.zy/71.).rgb*lw.x+texture2D(leafMap,o.xz/71.).rgb*lw.y+texture2D(leafMap,o.xy/71.).rgb*lw.z;
            float lum=near.g*.55+wide.g*.75;albedo*=vTone*(near*.70+wide*.80)*vec3(.86,1.,.88);${night?'albedo=mix(albedo,vec3(dot(albedo,vec3(.33))),.45)*.62;':''}
            float rimmed=abs(dot(normalize(vViewPosition),normalize(vNormal)));
            if(lum<.17*(1.-smoothstep(.05,.5,rimmed)))discard;
            ao*=vShade.r*clamp(.45+lum*3.6,.4,1.25);tilt.xy+=(near.rg-.12)*1.6;`});
    foliage.side=T.DoubleSide;
    const glass=keep(new T.MeshBasicMaterial({color:night?0xffe3b4:0xf6f1e4}));
    const finish={ashlar:carvedWall,stone:carvedStone,paint,bark:paint,leaf:foliage,glow:glass};
    for(const [name,list] of Object.entries(kitList))for(const group of Object.keys(kit[name])){
        const mesh=place(scene,part(name,group),finish[group],list,{cast:group!=='glow'});
        mesh.name=name+' '+group;
        if(['gate','bayC0','bayD0','pier'].includes(name))obstructions.push(mesh);
    }
    const lamps=[];
    if(night){
        const setting=(r,a,y,ri,ro,power)=>{const [x,z]=polar(r,a);lamps.push({x,y,z,r,ri,ro,power,row:ro<wallIn});};
        rows.forEach((row,j)=>{
            const {r,height:h,pitch,aisleCount:n,aisleWidth:w}=row,sector=2*limit/(n+1),next=rows[j+1];
            const open=!!row.terraceColor||zoned.some(b=>r>b.inner&&r<b.outer),q=r+pitch*.27,ri=r-pitch/2-1.5,ro=next?next.r-next.pitch/2:wallIn;
            if(j%2===0&&w>4)for(let i=1;i<=n;i++)for(const s of [-1,1])setting(q,sector*i-limit+s*(open?w/2+2.6:w/2-1.8)/q,h,ri,ro,.8);
            if(open&&(!next||next.r-next.pitch/2>r+pitch/2+1)){
                const count=Math.ceil(q*2*limit/52);
                for(let k=0;k<count;k++){
                    const a=limit*(2*(k+.5)/count-1),near=Math.round((a+limit)/sector)*sector-limit;
                    if(Math.abs(a-near)*q>w/2+9)setting(q,a,h,ri,ro,.95);
                }
            }
        });
        const count=Math.max(2,Math.round((limit-recess)*wallIn/62));
        for(const s of [-1,1])for(let k=0;k<count;k++)setting(wallIn-3.4,s*(recess+(limit-recess)*(k+.5)/count),crown,last.r-last.pitch/2-1.5,wallIn,1.25);
        rows.forEach((row,j)=>{
            const next=rows[j+1],ro=next&&next.r-next.pitch/2,ri=row.r+row.pitch/2;
            if(!next||ro-ri<9)return;
            const count=Math.ceil(ro*2*limit/74);
            for(let k=0;k<count;k++)setting(ro-2.6,limit*(2*(k+.5)/count-1),row.height+1,ri-row.pitch,ro,.85);
        });
        const first=inner+24;
        U.footlights.value.set(first,45,Math.max(0,Math.floor((wallOut-14-first)/45)),run<=1?900:0);
        poles.forEach((p,i)=>U.poles.value[i].set(p.x,138,p.z,27000));
    }
    shadeGround();

    // One picture of the ground plan. r: contact shade where walls, columns and
    // benches stand. After dark also g: lamp light on paving, b: on the riser behind.
    function shadeGround(){
        const x0=Math.min(apron.left,square.x0,cx-wallOut)-24,x1=Math.max(apron.right,square.x1,cx+wallOut)+24;
        const z0=night?cy-wallOut-24:cy-40,z1=square.z1+10;
        const w=1024,h=night?1024:512,sx=(x1-x0)/w,sz=(z1-z0)/h,field=new Float32Array(w*h).fill(1);
        const each=(x,z,rx,rz,fn)=>{
            const a=Math.max(0,Math.floor((x-rx-x0)/sx)),b=Math.min(w-1,Math.ceil((x+rx-x0)/sx));
            const c=Math.max(0,Math.floor((z-rz-z0)/sz)),d=Math.min(h-1,Math.ceil((z+rz-z0)/sz));
            for(let j=c;j<=d;j++)for(let i=a;i<=b;i++)fn(j*w+i,x0+(i+.5)*sx-x,z0+(j+.5)*sz-z);
        };
        const press=(x,z,hx,hz,depth,soft)=>each(x,z,hx+soft*4.5,hz+soft*4.5,(k,dx,dz)=>{
            const u=Math.max(0,Math.abs(dx)-hx),v=Math.max(0,Math.abs(dz)-hz),d=u*u+v*v;
            field[k]*=1-(d?depth*Math.exp(-Math.sqrt(d)/soft):depth);
        });
        if(run<=1)for(const s of [-1,1])press(cx+s*(inner+wallOut)/2,cy-4,(wallOut-inner)/2,5,.5,8);
        press((left+right)/2,(lip+rear)/2,(right-left)/2,(rear-lip)/2,.42,5);
        if(wall.lamps.length){press((left+right)/2,facade+6,(right-left)/2+8,10,.45,9);press((left+right)/2,facade,(right-left)/2+10,5,.2,30);}
        const legs=(kitList.gate??[]).filter(g=>g.y<1).flatMap(g=>[-1,1].map(s=>({x:g.x+s*46*g.w*Math.cos(g.yaw||0),z:g.z-s*46*g.w*Math.sin(g.yaw||0),g})));
        for(const {x,z,g} of legs)press(x,z,14*g.w,12*g.d,.5,6);
        for(const c of kitList.stump??[])press(c.x,c.z,8,8,.5,5);
        for(const c of kitList.bush??[])press(c.x,c.z,c.w*.7,c.w*.7,.45,4);
        for(const c of poles)press(c.x,c.z,4,4,.4,4);
        for(const c of benches())press(c.x,c.z,13,2.6,.5,3.4);
        const pixels=new Uint8Array(w*h*(night?4:1)),step=night?4:1;
        for(let k=0;k<field.length;k++)pixels[k*step]=Math.round(255*clamp(field[k],.12,1));
        if(night){
            const flat=new Float32Array(w*h),upright=new Float32Array(w*h);
            // A small lantern lights its own tread and the riser behind it.
            for(const {x,z,r,ri,ro,power} of lamps){
                const ex=(x-cx)/r,ez=(z-cy)/r,H=3.6,low2=ri*ri,high2=(ro+5)**2,flat2=(ro+3)**2;
                each(x,z,46,46,(k,dx,dz)=>{
                    const d2=dx*dx+dz*dz;
                    if(d2>2116)return;
                    const u=x+dx-cx,v=z+dz-cy,q2=u*u+v*v;
                    if(q2<low2||q2>high2)return;
                    const f=1-d2/2116,fade=power*f*f,D=d2+H*H+2;
                    if(q2<=flat2)flat[k]+=fade*(150*H/(D*Math.sqrt(D))+9/(d2+60));
                    const ahead=dx*ex+dz*ez;if(ahead>-1)upright[k]+=fade*170*(ahead+1.2)/((d2+14)*Math.sqrt(d2+14));
                });
            }
            const wash=(x,z,rx,rz,e)=>each(x,z,rx,rz,(k,dx,dz)=>{const t=1-(dx/rx)**2-(dz/rz)**2;if(t>0)flat[k]+=e*t*t;});
            const pool=(x,z,s,e)=>each(x,z,s*4.2,s*4.2,(k,dx,dz)=>{const t=(dx*dx+dz*dz)/(s*s);if(t<17.6){const f=1-t/17.6;flat[k]+=e*f*f/((1+t)*Math.sqrt(1+t));}});
            // stage light on the boards and the orchestra, small spots around its rim
            wash((left+right)/2,(lip+rear)/2-6,(right-left)*.62,(rear-lip)*1.15,.46);wash(cx,cy-inner*.36,inner*1.05,inner*.92,.42);
            for(let k=0;k<13;k++){const [x,z]=polar(inner-14,(k/12-.5)*(PI-.3));pool(x,z,9,.62);}
            for(const x of wall.lamps){
                for(const s of [-1,1]){pool(x+s*wall.pitch/4,facade+20,11,.62);pool(x+s*wall.pitch/4,facade-19,13,.55);}
                pool(x,facade-44,26,.16);pool(x,facade-2,9,.7);
            }
            for(const {x,z,g} of legs){pool(x-Math.sign(x-g.x)*17*g.w,z,11,.95);pool(x,z+17*g.d,10,.55);pool(x,z-17*g.d,10,.55);}
            for(const c of kitList.stump??[])pool(c.x,c.z+6,11,.75);
            for(const c of benches())if(c.lamp)pool(c.x,c.z+5,25,.85);
            const {x:first,y:gap,z:count}=U.footlights.value;
            for(const s of [-1,1])for(let i=0;i<=count;i++)pool(cx+s*(first+i*gap),cy+14,9,.8);
            for(let k=0;k<flat.length;k++){
                pixels[k*4+1]=Math.min(255,255*Math.sqrt(flat[k]/3));pixels[k*4+2]=Math.min(255,255*Math.sqrt(upright[k]/3));pixels[k*4+3]=255;
            }
        }
        const map=keep(new T.DataTexture(pixels,w,h,night?T.RGBAFormat:T.RedFormat));
        map.magFilter=T.LinearFilter;map.minFilter=T.LinearMipmapLinearFilter;map.generateMipmaps=true;map.needsUpdate=true;
        U.contactMap.value=map;U.contactArea.value.set(x0,z0,1/(x1-x0),1/(z1-z0));
    }
    function benches(){
        const list=[];
        for(const s of [-1,1])for(let i=0;i<8;i++)list.push({x:cx+s*(56+i*62)*cityScale,z:apron.back+47*cityScale,lamp:i%2===1});
        return list;
    }

    // ------------------------------------------------------------ seats and colours
    const pads=place(scene,part('cushion','fabric'),material('cushion',{dark:'glow=(floods(wn)*1.1+WARM*lampMap(vec2(0.)).x*.8+vec3(1.,.90,.80)*(.22+.72*max(wn.y,0.)))*mix(.45,1.,vShade.r);',vary:KIT,vertex:KITV,
        surface:FACE+`albedo*=vTone*vShade*(.93+.14*stoneTone(q*5.).g*.5);ao*=vShade.r;tilt.xy+=(stoneRough(q*9.).xy*2.-1.)*.35;`}),
        seats.map(s=>({x:s.x,y:s.base+1.75,z:s.z,w:s.w*.94,h:3.3,d:s.h*.92,yaw:s.angle,tint:s.color})))
        ??keep(new T.InstancedMesh(new T.BoxGeometry(),paint,0));
    pads.name='Seats';pads.userData.ids=seats.map(s=>s.id);
    if(!seats.length)scene.add(pads);
    else{                                             // taps test a plain box, a little larger than the cushion
        const target=new T.InstancedMesh(new T.BoxGeometry(),paint,seats.length);
        seats.forEach((s,i)=>{pose.position.set(s.x,s.base+1.8,s.z);pose.rotation.set(0,s.angle,0);pose.scale.set(s.w+2,3.6,s.h+1.5);pose.updateMatrix();target.setMatrixAt(i,pose.matrix);});
        keep(target.geometry);keep(target);target.updateMatrixWorld();
        pads.raycast=(ray,hits)=>{const own=[];target.raycast(ray,own);for(const h of own)hits.push({...h,object:pads});};
    }
    const ids=new Map(seats.map((s,i)=>[s.id,i]));
    const panelLook=key=>material(key,{dark:'glow=floods(wn)*1.1+WARM*(lampMap(vec2(0.)).x*.8+.42*exp(-vRow.y/7.5))+vec3(1.,.86,.70)*.27;',transparent:true,depthWrite:false,polygonOffset:true,polygonOffsetFactor:-1,polygonOffsetUnits:-1,
        vary:`varying vec2 vRow;varying vec3 vAisle;varying vec3 vDye;
@ vec2 row;
${key==='terrace'?'@ vec3 dye;':'@ vec3 aisle;'}
`,
        vertex:`vRow=row;${key==='terrace'?'vDye=dye;vAisle=vec3(0.);':'vAisle=aisle;vDye=vec3(1.);'}`,
        uniforms:{bowl:{value:new T.Vector3(cx,cy,limit)}},head:'uniform vec3 bowl;',
        surface:`vec3 rough=stoneRough(vPos.xz);albedo*=vDye;albedo=mix(albedo,vec3(dot(albedo,vec3(.3,.5,.2))),.12)*1.20+.050;albedo*=mix(vec3(1.),stoneTone(vPos.xz),.32);tilt.xy+=(rough.xy*2.-1.)*.35;
            ao*=(1.-.50*exp(-vRow.y/4.4)-.12*exp(-vRow.y/15.))*mix(1.,rough.z*1.4,.25);
            float cover=clamp((vRow.x-2.1)/span(vRow.x)+.5,0.,1.);
            if(vAisle.y>0.){
              vec2 rel=vPos.xz-bowl.xy;float g=atan(rel.x,-rel.y),k=clamp(floor((g+bowl.z)/vAisle.x+.5),1.,vAisle.y);
              float side=abs(length(rel)*sin(g-(k*vAisle.x-bowl.z)))-vAisle.z;
              cover*=clamp(side/min(span(side),3.)+.5,0.,1.);
            }
            diffuseColor.a*=cover;if(cover<.01)discard;`});
    let terraces=null;
    if(colour.P.length){
        const g=keep(new T.BufferGeometry());
        g.setAttribute('position',buffer(colour.P,3));g.setAttribute('dye',buffer(colour.C,3));g.setAttribute('row',buffer(colour.R,2));
        g.setAttribute('normal',buffer(colour.P.map((_,i)=>i%3===1?1:0),3));g.setIndex(colour.I);
        terraces=new T.Mesh(g,panelLook('terrace'));terraces.name='Admission colours';terraces.receiveShadow=true;terraces.renderOrder=2;
        scene.add(terraces);obstructions.push(terraces);
    }
    const line=material('line',{dark:'glow=floods(wn)+WARM*(lampMap(vec2(0.)).x+.3);',color:0xe6d8bf,surface:'vec3 rough=stoneRough(vPos.xz);albedo*=mix(vec3(1.),stoneTone(vPos.xz),.6);',polygonOffset:true,polygonOffsetFactor:-2,polygonOffsetUnits:-2});
    // Give a zone from the shared layout code its lit surface, cut around the stairs.
    function dressZone(group,zone,mesh){
        const g=mesh.geometry,p=g.getAttribute('position'),row=[],aisle=[],up=[],v=p.array;
        for(let i=0;i<v.length;i+=9)if((v[i+5]-v[i+2])*(v[i+6]-v[i])-(v[i+3]-v[i])*(v[i+8]-v[i+2])<0)for(let k=3;k<6;k++)[v[i+k],v[i+k+3]]=[v[i+k+3],v[i+k]];
        const band=rows.filter(r=>r.r>group.radial.inner&&r.r<group.radial.outer);
        for(let i=0;i<p.count;i++){
            const tri=i-i%3,mx=(p.getX(tri)+p.getX(tri+1)+p.getX(tri+2))/3,mz=(p.getZ(tri)+p.getZ(tri+1)+p.getZ(tri+2))/3,m=Math.hypot(mx-cx,mz-cy);
            const near=band.reduce((a,b)=>Math.abs(b.r-m)<Math.abs(a.r-m)?b:a),r=Math.hypot(p.getX(i)-cx,p.getZ(i)-cy);
            row.push(r-near.r+near.pitch/2+.7,near.r+near.pitch/2-r+1.5);
            aisle.push(2*limit/(near.aisleCount+1),near.aisleCount,near.aisleWidth/2+.5);up.push(0,1,0);
            p.setY(i,near.height+.5);
        }
        g.setAttribute('row',buffer(row,2));g.setAttribute('aisle',buffer(aisle,3));g.setAttribute('normal',buffer(up,3));
        g.computeBoundingSphere();g.boundingBox=null;
        mesh.material=panelLook('zone');mesh.material.color.set(zone.color);mesh.receiveShadow=true;
        mesh.clear();
        // Thin pale strip where two zones meet, one piece on every row.
        const strip=[],face3=[];
        zone.points.forEach((a,i)=>{
            const b=zone.points[(i+1)%zone.points.length],len=Math.hypot(b.x-a.x,b.y-a.y);
            if(len<4)return;
            const nx=-(b.y-a.y)/len*.75,nz=(b.x-a.x)/len*.75,steps=Math.ceil(len/1.25);
            for(const r of band){
                let s=null,e=null;
                for(let k=0;k<=steps;k++){
                    const x=a.x+(b.x-a.x)*k/steps,z=a.y+(b.y-a.y)*k/steps,d=Math.hypot(x-cx,z-cy)-r.r+r.pitch/2;
                    if(d>1.4&&d<r.pitch-.4){s??=[x,z];e=[x,z];}
                }
                if(!s||Math.abs(Math.hypot(s[0]-cx,s[1]-cy)-Math.hypot(e[0]-cx,e[1]-cy))<r.pitch*.45)continue;
                const y=r.height+.75,k=strip.length/3;
                strip.push(s[0]-nx,y,s[1]-nz,e[0]-nx,y,e[1]-nz,e[0]+nx,y,e[1]+nz,s[0]+nx,y,s[1]+nz);
                const up=(e[0]-s[0])*nz-(e[1]-s[1])*nx;     // keep the top face up whichever way the outline runs
                face3.push(...(up<0?[k,k+1,k+2,k,k+2,k+3]:[k,k+2,k+1,k,k+3,k+2]));
            }
        });
        if(strip.length){
            const s=keep(new T.BufferGeometry());s.setAttribute('position',buffer(strip,3));s.setAttribute('normal',buffer(strip.map((_,i)=>i%3===1?1:0),3));s.setIndex(face3);
            const edge=new T.Mesh(s,line);edge.receiveShadow=true;edge.raycast=()=>{};mesh.add(edge);
        }
    }

    // ------------------------------------------------------------ the town
    // Same streets, slopes and house positions as before (same random sequence),
    // in town units: the group is scaled to the size of the theatre.
    const lit=[];                                     // fixtures that glow after dark
    const city=(()=>{
        const span=cityScale,back=edge/span,front=(apron.back-cy)/span,ground=GROUND/span,street=front+425;
        const rand=randomizer(183),extra=randomizer(5021),choose=arr=>arr[Math.floor(rand()*arr.length)];
        const paving=material('paving',{color:0xb3a999,
            surface:`vec2 p=vPos.xz,id;vec2 px=vec2(span(p.x),span(p.y));vec3 rough=stoneRough(p*.8);vec4 e=ashlar(p,10.5,19.,3.,id);vec2 v=hash2(id);
                albedo*=mix(vec3(1.),stoneTone(p*.7),.9)*mix(.86,1.08,v.x);tilt.xy+=(rough.xy*2.-1.)*.6;ao*=mix(1.,rough.z*1.4,.4);block(albedo,tilt,ao,e,px,rough.z,.3,0.);`});
        const city=new T.Mesh(keep(new T.PlaneGeometry(6800,6800).rotateX(-half).translate(0,ground,0)),paving);
        city.name='Amman';city.position.set(cx,0,cy);city.scale.setScalar(span);city.receiveShadow=true;
        const sky=daylightSky();city.add(sky);

        const homes=[],roofs=[],huts=[],tanks=[],heaters=[],dishes=[],hills=[],asphalt=[],kerbs=[],lawns=[],trees=[[],[],[]],cypress=[],cars=[],posts=[],seats=[],awnings=[];
        const WALLS=[0xd6cbbc,0xb39c86,0xc9b699,0xdcd5cc,0xd3c9ba,0xc6bcaf,0xbaab9b,0xd2ccc2,0xc4bcb6,0xc6b9a7,0xb2aaa4,0xdfd8ca];
        const GREEN=[0xffffff,0xdce6c8,0xf5edc2,0xc9dcbc,0xe9f2d2];
        function tree(x,y,z,h){
            const narrow=rand()<.34,hue=choose(GREEN),yaw=extra()*TAU;
            if(narrow)cypress.push({x,y,z,w:h*1.25,h:h*1.12,d:h*1.25,yaw,tint:hue});
            else{const w=h*(1.02+extra()*.22);trees[Math.floor(extra()*3)].push({x,y,z,w,h:h*(.98+extra()*.16),d:w,yaw,tint:hue});}
        }
        function house(x,y,z,yaw,w,h,d,close){
            const tint=choose(WALLS),roof=y+h;
            homes.push({x,y,z,w,h,d,yaw,tint,tile:Math.floor(extra()*16),seed:extra()});
            roofs.push({x,y:roof,z,w,h:1,d,yaw});
            if(!close)return;
            street0(x,y+1,z,yaw,d);
            const dx=Math.cos(yaw)*w*.23,dz=-Math.sin(yaw)*w*.23;
            if(rand()<.72){const e=9+rand()*13;huts.push({x:x+dx,y:roof,z:z+dz,w:w*.35,h:Math.min(e,14),d:d*.46,yaw,tint});}
            if(rand()<.64){rand();tanks.push({x:x-dx,y:roof,z:z-dz,w:6.2,yaw:yaw+extra()});}
            if(rand()<.38)heaters.push({x:x-dz*.6,y:roof,z:z+dx*.6,w:6.4,yaw:.2});
            if(extra()<.3)dishes.push({x:x-dx*1.5+dz,y:roof,z:z-dz*1.5-dx,w:8,yaw:extra()*6});
        }
        const street0=(x,y,z,yaw,d)=>{                 // a lamp in the alley on the side that faces the theatre
            if(!night||extra()>.62)return;
            const s=Math.sign(-z*Math.cos(yaw)-x*Math.sin(yaw))||1,o=s*(d/2+7),k=(extra()-.5)*46;
            lit.push({x:x+Math.sin(yaw)*o+Math.cos(yaw)*k,y,z:z+Math.cos(yaw)*o-Math.sin(yaw)*k,size:58+extra()*44});
        };
        const hill=(x,y,z,w,d,yaw=0)=>hills.push({x,y:ground-10,z,w,h:y-ground+10,d,yaw});
        const near=Math.max(650,back)+146;
        for(let row=0;row<11;row++){
            const r=near+row*116,units=Math.ceil(PI*r/(91+row*6)),wide=PI*r/units;
            for(let i=0;i<units;i++){
                const a=PI*((i+.5)/units-.5),sin=Math.sin(a),cos=Math.cos(a),sweep=r+Math.sin(7*a)*row*5;
                const x=sweep*sin,z=-sweep*cos,rise=12+18*cos+7*Math.sin(4*a+.6)+5*Math.cos(10*a);
                const y=ground+Math.min(74,crown*.35/span)*cos+row*rise+rand()*14,depth=62+rand()*26;
                hill(x,y+1,z,wide+14,135,-a);
                if(row===0){
                    asphalt.push({x:(r-54)*sin,y:y+1,z:(54-r)*cos,w:wide,h:.5,d:20,yaw:-a});
                    tree((r-39)*sin,y,(39-r)*cos,23+rand()*29);
                }
                if(row<6&&rand()<.58)tree(x-42*cos,y,z-42*sin,36+rand()*43);
                if(rand()<.22){
                    if(row<6)for(let k=0;k<4;k++)tree(x+rand()*50-25,y,z+rand()*50-25,27+rand()*42);
                    continue;
                }
                const h=31+rand()*67+row,shift=(rand()-.5)*34;
                house(x+shift*sin,y,z-shift*cos,-a+(rand()-.5)*.53,wide*(.64+rand()*.31),h,depth,row<5);
            }
        }
        for(let row=0;row<12;row++){
            const depth=street+105+row*103;
            for(let i=-16;i<=16;i++){
                const x=i*108+Math.sin(row*1.74)*29+rand()*12,slope=27+11*Math.sin(x/290-1)+8*Math.cos(x/184+row*.19);
                const y=ground+row*slope+rand()*9,z=depth+Math.sin(i*.55)*25+rand()*12,yaw=(rand()-.5)*.35;
                hill(x,y,z,111,138);
                if(row===0||rand()<.3)tree(x-42,y,z-33,29+rand()*40);
                if((row===0&&i===-2)||rand()<.085)continue;
                const h=30+rand()*56+(row>1?rand()*65:0);
                house(x,y,z,yaw,62+rand()*38,h,62+rand()*19,row<5);
                if(row===0)awnings.push({x,y:ground+16,z:z-42,w:65,h:3,d:12,yaw,tint:choose([0xa63b27,0x457e78,0x3b5f8e,0xa67136])});
            }
        }
        for(const side of [-1,1])for(let i=0;i<Math.ceil(street/105);i++)for(let j=0;j<8;j++){
            const x=side*(740+j*105+rand()*16),z=50+105*i+Math.sin(j*1.7)*23,y=ground+j*(13+6*Math.sin(i*.7+side));
            hill(x,y,z,111,109);
            if(rand()<.28)tree(x-side*38,y,z+25,52+rand()*24);
            if(rand()<.15)continue;
            house(x,y,z,(rand()-.5)*.35,60+rand()*30,38+rand()*80,74,j<5);
        }
        // Planted beds, benches and lamps along the square.
        const plaza=front+39;
        for(const s of [-1,1]){
            for(let i=0;i<4;i++){
                const z=plaza+41+i*75;
                kerbs.push({x:s*581,y:ground,z,w:76,h:6,d:64});lawns.push({x:s*581,y:ground+5.4,z,w:69,h:2,d:57});
                for(let j=0;j<3;j++)tree(s*(565+rand()*30),ground+6,z-20+j*20,28+rand()*32);
            }
        }
        for(const b of benches()){
            const x=(b.x-cx)/span,z=(b.z-cy)/span,y=(PLAZA)/span;
            seats.push({x,y,z,w:1});
            if(b.lamp)posts.push({x,y,z:z+7,w:1.05,yaw:0});
        }
        asphalt.push({x:0,y:ground,z:street,w:3700,h:2,d:56});
        for(const dz of [-30,0,30])kerbs.push({x:0,y:ground,z:street+dz,w:3700,h:3.4,d:6});
        for(let i=-34;i<=34;i++){
            for(const side of [-1,1]){
                const x=i*34,z=street+side*15;
                if(rand()<.27)cars.push({x,y:ground+2,z:z+side*3,w:8.6,h:9,d:8.4,yaw:side<0?PI:0,tint:choose([0xf4ede0,0xd9a93a,0x7d8583,0x33475a,0xe6e6e6])});
            }
            if(i%2===0)tree(i*34,ground+1,street,18+rand()*12);
        }
        for(let i=-12;i<=12;i++){
            const x=i*54;if(i%4===0)continue;
            kerbs.push({x,y:ground,z:street-50,w:49,h:4,d:16});lawns.push({x,y:ground+3.6,z:street-50,w:45,h:1.4,d:12});
            tree(x,ground+4,street-50,23+rand()*18);
        }
        for(const side of [-1,1])for(let i=0;i<=Math.ceil(street/36);i++){
            const z=street-78-i*36;tree(side*(666-Math.max(0,-z)*.15),ground,z,26+rand()*27);
        }
        for(let k=-6;k<=6;k++)if(k)posts.push({x:k*92,y:ground,z:street-38,w:1.3});
        // Greenery outside the upper wall.
        for(const side of [-1,1])for(let i=0;i<20;i++){
            const a=side*(.08+extra()*.92)*limit,r=back+(46+extra()*18)/span,h=34+extra()*26;
            trees[i%3].push({x:r*Math.sin(a),y:Math.max(ground,(crown-52)/span),z:-r*Math.cos(a),w:h,h,d:h,yaw:extra()*6,tint:GREEN[i%5]});
        }

        // House walls: one picture of window bays, repeated by storey.
        const wallsGeometry=keep(new T.BufferGeometry());
        {
            const p=[],n=[],uv=[],side=[],index=[];
            [[0,1],[1,0],[0,-1],[-1,0]].forEach(([nx,nz],k)=>{
                const ux=nz,uz=-nx,b=p.length/3;
                for(const [u,v] of [[0,0],[1,0],[1,1],[0,1]]){p.push(nx*.5+ux*(u-.5),v,nz*.5+uz*(u-.5));n.push(nx,0,nz);uv.push(u,v);side.push(k);}
                index.push(b,b+1,b+2,b,b+2,b+3);
            });
            wallsGeometry.setAttribute('position',buffer(p,3));wallsGeometry.setAttribute('normal',buffer(n,3));
            wallsGeometry.setAttribute('uv',buffer(uv,2));wallsGeometry.setAttribute('side',buffer(side,1));wallsGeometry.setIndex(index);
            const plan=new Float32Array(homes.length*4);
            homes.forEach((h,i)=>plan.set([Math.max(2,Math.round(h.w/15.5)),Math.max(2,Math.round(h.d/15.5)),Math.max(2,Math.round(h.h/14.6)),h.tile+h.seed*.99],i*4));
            wallsGeometry.setAttribute('plan',new T.InstancedBufferAttribute(plan,4));
        }
        const homesMap=picture('homes.webp','rgb(170,162,150)'),homesLight=night?picture('homes-light.webp','rgb(40,40,40)',false):null;
        const homeWalls=material('homes',{dark:`glow=AMBER*(.20+.55*hash2(vec2(vPlot.y,3.)).x)*exp(-vRise/15.)*(1.-abs(wn.y));`,after:night?'':'reflectedLight.indirectDiffuse*=vec3(1.0,1.22,1.42);',uniforms:{homesMap:{value:homesMap},homesLight:{value:homesLight}},
            vary:`varying vec2 vCell;varying float vRise;flat varying vec2 vPlot;varying vec3 vTone;
@ float side;
@ vec4 plan;
`,
            vertex:`vCell=uv*vec2(mod(side,2.)<.5?plan.x:plan.y,plan.z);vPlot=vec2(mod(floor(plan.w)+side*5.,16.),floor(fract(plan.w)*997.)+side*13.);vRise=uv.y*length(instanceMatrix[1].xyz);vTone=vec3(1.);
                #ifdef USE_INSTANCING_COLOR
                  vTone=instanceColor;
                #endif`,
            head:'uniform sampler2D homesMap,homesLight;',
            surface:`vec2 c=vCell/vec2(5.,4.),dx=dFdx(c)*.25,dy=dFdy(c)*.25;float tile=floor(vPlot.x+.5);
                vec2 spot=(vec2(mod(tile,4.),floor(tile*.25))+clamp(fract(c),.004,.996))*.25;
                vec3 front=textureGrad(homesMap,spot,dx,dy).rgb;albedo*=vTone*front*1.55;
                ao*=1.-.42*exp(-vRise/9.);q=vCell*13.;
                ${night?`vec2 pane=floor(vCell),chance=hash2(pane+vPlot.y*3.1),mood=hash2(vec2(vPlot.y,9.));
                float shine=textureGrad(homesLight,spot,dx,dy).r;
                totalEmissiveRadiance+=shine*step(chance.x,.10+.36*mood.x)*mix(vec3(1.,.50,.16),mix(vec3(1.,.74,.42),vec3(.86,.90,1.),step(.93,chance.y)),chance.y)*(.45+1.1*fract(chance.x*37.));`:''}`});
        const homesMesh=place(city,wallsGeometry,homeWalls,homes);homesMesh.name='Hillside homes';
        // Flat roofs with a parapet, darker where dirt collects along the edges.
        const roofPlane=keep(new T.PlaneGeometry(1,1).rotateX(-half));
        const roofing=material('roof',{color:0xd3ccc0,vary:`varying vec4 vEdge;varying vec3 vTone;
`,
            vertex:`vec2 size=vec2(length(instanceMatrix[0].xyz),length(instanceMatrix[2].xyz));vEdge=vec4(uv*size,size);vTone=vec3(fract(instanceMatrix[3].x*.137));`,
            surface:`vec2 gap=min(vEdge.xy,vEdge.zw-vEdge.xy);float d=min(gap.x,gap.y);vec3 rough=stoneRough(vPos.xz*1.3);
                albedo*=mix(vec3(.80,.79,.78),vec3(1.06,1.04,1.),vTone.x)*mix(vec3(1.),stoneTone(vPos.xz*.8),1.1);ao*=1.-.42*exp(-d/2.6);tilt.xy+=(rough.xy*2.-1.)*.4;`});
        place(city,roofPlane,roofing,roofs.map(r=>({...r,y:r.y+.5})),{cast:false});
        const plaster=carved(false,0xffffff);
        place(city,part('rim','wall'),plaster,roofs.map((r,i)=>({...r,h:3.4,tint:homes[i].tint})));
        place(city,part('hut','wall'),plaster,huts);place(city,part('hut','paint'),paint,huts.map(h=>({...h,tint:null})),{cast:false});
        place(city,part('tank','paint'),paint,tanks);place(city,part('heater','paint'),paint,heaters);place(city,part('dish','paint'),paint,dishes);
        // Terraces held by rubble walls.
        const block3=keep(new T.BoxGeometry().translate(0,.5,0));
        block3.setAttribute('color',buffer(new Array(72).fill(1),3));
        const rubbleMap=picture('rubble.webp','rgb(150,140,120)');
        const hillside=material('hill',{color:0xb0a48f,vary:KIT,vertex:KITV,uniforms:{rubbleMap:{value:rubbleMap}},head:'uniform sampler2D rubbleMap;',
            surface:FACE+`if(vFace.y>.5){vec2 id;vec2 px=vec2(span(q.x),span(q.y));vec3 rough=stoneRough(q);vec4 e=ashlar(q,14.,26.,3.,id);
                albedo*=mix(vec3(1.),stoneTone(q*.7),.9)*mix(.84,1.06,hash2(id).x);tilt.xy+=(rough.xy*2.-1.)*.6;ao*=mix(1.,rough.z*1.4,.4);block(albedo,tilt,ao,e,px,rough.z,.35,0.);
              }else albedo*=texture2D(rubbleMap,q/66.).rgb*1.75;`});
        place(city,block3,hillside,hills);
        place(city,block3,paint,asphalt.map(a=>({...a,tint:0x6d6a64})),{cast:false});
        place(city,block3,carvedStone,kerbs);
        const grass=material('grass',{color:0xb9d67a,vary:KIT,vertex:KITV,uniforms:{leafMap:{value:leafMap}},head:'uniform sampler2D leafMap;',
            surface:FACE+'albedo*=texture2D(leafMap,q/19.).rgb*.7+texture2D(leafMap,q/83.).rgb*1.1;'});
        place(city,block3,grass,lawns,{cast:false});
        place(city,block3,paint,awnings);
        trees.forEach((list,i)=>{place(city,part('tree'+i,'leaf'),foliage,list);place(city,part('tree'+i,'bark'),paint,list.map(t=>({...t,tint:null})));});
        place(city,part('cypress','leaf'),foliage,cypress);
        place(city,part('car','paint'),paint,cars);
        place(city,part('bench','stone'),carvedStone,seats);
        place(city,part('lamp','paint'),paint,posts);place(city,part('lamp','glow'),glass,posts,{cast:false});
        const mosque=[{x:-216,y:ground,z:street+92,w:1}];
        place(city,part('mosque','stone'),plaster,mosque.map(m=>({...m,tint:0xe6dac2})));place(city,part('mosque','dark'),paint,mosque,{cast:false});
        place(city,part('mosque','dome'),paint,mosque.map(m=>({...m,tint:0x6fb3aa})));place(city,part('mosque','gold'),paint,mosque.map(m=>({...m,tint:0xd2a548})));
        if(night){
            for(const p of posts)lit.push({x:p.x,y:p.y+.6,z:p.z,size:p.w>1.2?92:0,lamp:p.y+40*p.w});
            for(const c of cars)for(const [o,t] of [[1,0xffe9c0],[-1,0xff2a12]])lit.push({x:c.x+o*9.4*(c.yaw?-1:1),y:c.y,z:c.z,size:o>0?34:12,tint:t,low:3.6});
            for(const a of awnings)lit.push({x:a.x,y:ground+1,z:a.z-6,size:54,tint:extra()<.7?0xffc27a:0xd5e6ff,low:12});
            lit.push({x:-216,y:ground+.4,z:street+46,size:80,tint:0xffd79a});
        }
        scene.add(city);
        return city;
    })();

    // ------------------------------------------------------------ sun or moon, sky and shadows
    const toSun=new T.Vector3(...(night?[-.55,.74,-.38]:[-.62,.75,-.27])).normalize();
    const sky=night?new T.HemisphereLight(0x8792b8,0x6e5848,.56*gain):new T.HemisphereLight(0xe2e6ee,0xeab58a,1.06);
    const suns=[0,1].map(()=>keep(night?new T.DirectionalLight(0xb3c4ee,.56*gain):new T.DirectionalLight(0xfff6e8,3.45)));
    scene.add(sky);
    function aimSun(light,points,size,radius){
        const middle=new T.Box3().setFromPoints(points).getCenter(new T.Vector3());
        light.target.position.copy(middle);light.position.copy(middle).addScaledVector(toSun,3000);
        const view=new T.Matrix4().lookAt(light.position,middle,new T.Vector3(0,1,0)).setPosition(light.position).invert();
        const box=new T.Box3().setFromPoints(points.map(p=>p.clone().applyMatrix4(view))),c=light.shadow.camera;
        Object.assign(c,{left:box.min.x-6,right:box.max.x+6,bottom:box.min.y-6,top:box.max.y+6,near:Math.max(1,-box.max.z-900),far:-box.min.z+400});
        c.updateProjectionMatrix();
        const limitSize=Math.min(size,renderer.capabilities.maxTextureSize),texel=Math.max(c.right-c.left,c.top-c.bottom)/limitSize;
        light.shadow.mapSize.set(limitSize,limitSize);light.shadow.radius=radius;light.shadow.normalBias=texel*1.15;light.shadow.bias=-.00025;
        light.castShadow=true;scene.add(light,light.target);
    }
    {
        const close=[...plan.frame.outline.map(p=>p.clone())],wide=[];
        for(const x of [square.x0-20,square.x1+20])close.push(new T.Vector3(x,GROUND,apron.back+110));
        for(const p of poles)close.push(new T.Vector3(p.x,150,p.z));
        const R=1750*cityScale/.7246;
        for(const [x,z] of [[-1,-1],[1,-1],[1,1],[-1,1]])wide.push(new T.Vector3(cx+x*R,-20,cy+z*R*.92),new T.Vector3(cx+x*R*.8,190,cy+z*R*.8));
        aimSun(suns[0],close,2048,1.5);aimSun(suns[1],wide,2048,1.1);
        suns[1].color.set(0);                         // only its shadow map is used
    }
    renderer.toneMapping=T.NeutralToneMapping;renderer.toneMappingExposure=1;
    scene.fog=new T.Fog(night?0x1a2030:0xd5dade,900,2700);
    const glows=night?afterDark():null;

    // Lantern bodies, soft halos and pools of street light.
    function afterDark(){
        skyMode(city,keep)(true);
        for(const group of ['paint','glow'])place(scene,part('lantern',group),group==='glow'?keep(new T.MeshBasicMaterial({color:0xffd48a})):paint,
            lamps.map(l=>({x:l.x,y:l.y,z:l.z,w:3.1,h:4.4})),{cast:false,receive:false});
        const spread=keep(new T.ShaderMaterial({transparent:true,depthWrite:false,blending:T.AdditiveBlending,polygonOffset:true,polygonOffsetFactor:-2,polygonOffsetUnits:-2,
            uniforms:{glowGain:U.glowGain},
            vertexShader:`varying vec2 v;varying vec3 c;varying float far;void main(){v=uv*2.-1.;c=instanceColor;vec4 p=viewMatrix*modelMatrix*instanceMatrix*vec4(position,1.);far=-p.z;gl_Position=projectionMatrix*p;}`,
            fragmentShader:`varying vec2 v;varying vec3 c;varying float far;uniform float glowGain;void main(){float r=dot(v,v);if(r>1.)discard;gl_FragColor=vec4(c*(1.-r)*(1.-r)/(1.+7.*r)*.34*glowGain*clamp(1.4-far/3600.,0.,1.),1.);}`}));
        const discs=lit.filter(l=>l.size);
        const pools=place(city,keep(new T.PlaneGeometry(1,1).rotateX(-half)),spread,discs.map(l=>({x:l.x,y:l.y+.8,z:l.z,w:l.size*1.25,h:1,d:l.size*1.25,tint:l.tint??0xffa850})),{cast:false,receive:false});
        pools.renderOrder=1;
        const P=[],C=[],S=[];
        const halo=(x,y,z,size,power,hex)=>{P.push(x,y,z);S.push(size,power);C.push(...dye.set(hex).toArray());};
        for(const l of lamps)halo(l.x,l.y+2.4,l.z,l.row?17:21,.62,0xffa64a);
        for(const p of poles)for(const [dx,dy] of [[-16,137],[-6,137],[6,137],[16,137],[-9.5,144],[9.5,144]])
            halo(p.x+dx*Math.cos(p.yaw),dy,p.z-dx*Math.sin(p.yaw),64,.80,0xdbe8ff);
        for(const l of lit)halo(cx+l.x*cityScale,(l.lamp??l.y+(l.low??13))*cityScale,cy+l.z*cityScale,(l.low?16:l.lamp?44:34)*cityScale,l.low?.5:.8,l.tint??0xffb260);
        const g=keep(new T.BufferGeometry());
        g.setAttribute('position',buffer(P,3));g.setAttribute('tone',buffer(C,3));g.setAttribute('halo',buffer(S,2));
        const height={value:900};
        const points=new T.Points(g,keep(new T.ShaderMaterial({transparent:true,depthWrite:false,blending:T.AdditiveBlending,uniforms:{height,glowGain:U.glowGain},
            vertexShader:`attribute vec3 tone;attribute vec2 halo;varying vec3 c;varying float k;uniform float height;
                void main(){vec4 p=modelViewMatrix*vec4(position,1.);gl_Position=projectionMatrix*p;
                  // In front of its own lantern, but still behind any stone that hides the lantern.
                  vec4 q=projectionMatrix*vec4(p.xyz*(1.-min(.5,halo.x*.3/length(p.xyz))),1.);gl_Position.z=q.z/q.w*gl_Position.w;
                  float size=halo.x*projectionMatrix[1][1]*height/(-2.*p.z);gl_PointSize=clamp(size,5.,260.);c=tone;k=halo.y*clamp(size/5.,.25,1.);}`,
            fragmentShader:`varying vec3 c;varying float k;uniform float glowGain;
                void main(){float r=length(gl_PointCoord*2.-1.);if(r>1.)discard;
                  float core=exp(-r*r*90.),veil=exp(-r*5.2)*.42*(1.-r);gl_FragColor=vec4((mix(c,vec3(1.,.95,.84),.7)*core*1.3+c*veil)*k*sqrt(glowGain),1.);}`})));
        points.frustumCulled=false;points.renderOrder=5;points.name='Lamp halos';scene.add(points);
        return height;
    }

    const model={seats,rows,pads,ids,obstructions,aim,terraces,wall};
    return {model,city,dressZone,update(_night,height,eyeLevel,top,camera){
        const pixels=renderer.domElement.clientHeight;
        for(const update of switches)update(camera,pixels);
        if(terraces)terraces.visible=!eyeLevel;
        if(glows)glows.value=height;
    }};
}

