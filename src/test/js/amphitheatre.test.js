import test from 'node:test';
import assert from 'node:assert/strict';
import {ammanPlan,buildTheatre,hillside,theatreLighting,theatreView} from '../../../viewer/v1/amman-theatre.js';
import {venueAppearance} from '../../../viewer/v1/studio-camera.js';
import {studioFromHall} from '../../../viewer/v1/studio-link.js';
import {Scene,Fog,HemisphereLight,DirectionalLight} from '../../../viewer/v1/vendor/three/three.module.min.js';

// A small, asymmetric V1 venue. The only tier metadata arrives via the
// transport object, as it does from the Android platform view.
function curvedHall(withExit=true){
    const cx=410,cy=395,inner=230,outer=302,limit=Math.PI/3;
    const point=(r,a)=>({x:cx+r*Math.sin(a),y:cy-r*Math.cos(a)});
    const steps=16;
    const arc=(r,reverse)=>Array.from({length:steps+1},(_,i)=>point(r,limit*(2*i/steps-1)*(reverse?-1:1)));
    const points=arc(outer);
    if(withExit){
        const a=Math.asin(12/outer);
        points.splice(8,1,point(outer,-a),point(outer-4,-a),point(outer-4,a),point(outer,a));
    }
    points.push(...arc(inner,true));
    const seats=[];
    for(const [i,r] of [242,266,290].entries()){
        for(const a of i===1?[-.2,.2]:[-.83,-.48,.48,.83]){
            const {x,y}=point(r,a);
            const id=100+seats.length;
            seats.push({sectionKey:'a',rowLabel:'R'+i,seatId:id,label:'Seat '+id,
                layoutX:Math.round(x)-6,layoutY:Math.round(y)-5,layoutWidth:12,layoutHeight:10,
                rotationDegrees:Math.round(a*180/Math.PI)+(a>0?-180:180)});
        }
    }
    return {layoutWidth:820,layoutHeight:620,sections:[{clientKey:'a',name:'Boxes',color:'#51928e',points}],
        seats,stagePoints:[{x:190,y:415},{x:530,y:415},{x:530,y:510},{x:190,y:510}],
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData:{sections:{
            a:{mode:'TIERED',setting:'OUTDOOR',angle:-180,base:9,rise:8,heights:{3:33}}
        }}}]};
}

test('variable angle, aisle cuts, unequal row lengths and shifted stage produce one pickable theatre',()=>{
    for(const exit of [true,false]){
        const hall=curvedHall(exit);
        const plan=ammanPlan(studioFromHall(hall));
        assert.ok(plan);
        assert.ok(Math.abs(plan.limit-Math.PI/3)<1e-8);
        assert.deepEqual(plan.rows.map(r=>r.height),[9,17,33]);
        assert.ok(plan.rows.every(r=>r.aisleCount===Number(exit)&&Math.abs(r.aisleWidth-(exit?24:0))<.01));
        assert.equal(plan.floor(410,129),17);
        assert.equal(plan.floor(110,389),0);
        assert.equal(plan.floor(240,490),21);
        assert.deepEqual(plan.aim,{x:360,y:45,z:462.5});
        const scene=new Scene();
        const model=buildTheatre(scene,hall,plan);
        assert.deepEqual(model.pads.userData.ids,hall.seats.map(s=>s.seatId));
        assert.equal(model.seats[4].base,17);
        assert.ok(plan.frame.outline.every(p=>Number.isFinite(p.length())));
        const {position,normal}=scene.children.find(m=>m.material.name==='Limestone').geometry.attributes;
        // Both mirrored paths should receive sunlight on their upper surface.
        const sides=new Set();
        for(let i=0;i<position.count;i++){
            if(position.getY(i)!==-.25 || normal.getY(i)===0)continue;
            assert.ok(normal.getY(i)>0);
            sides.add(Math.sign(position.getX(i)-plan.cx));
        }
        assert.ok(sides.has(-1)&&sides.has(1));
        scene.add(hillside(plan));
        for(const mesh of scene.children){
            assert.ok(mesh.geometry.attributes.position.array.every(Number.isFinite));
            if(mesh.isInstancedMesh)assert.ok(mesh.instanceMatrix.array.every(Number.isFinite));
        }
    }
});

test('edited boundaries and mixed rooms use the ordinary renderer',()=>{
    const hall=curvedHall();
    hall.sections[0].points[4].x+=17;
    assert.equal(ammanPlan(studioFromHall(hall)),null);
    const mixed=curvedHall();
    mixed.sections.push({clientKey:'b',name:'Standing',points:[{x:10,y:10},{x:80,y:10},{x:80,y:80}]});
    assert.equal(ammanPlan(studioFromHall(mixed)),null);
});

test('a general admission terrace has raised steps and no selectable seats',()=>{
    const hall=curvedHall();
    hall.seats=[];
    const config=hall.layoutObjects[0].viewerData.sections.a;
    Object.assign(config,{mode:'TERRACE',heights:{1:9,2:17,3:33}});
    const plan=ammanPlan(studioFromHall(hall));
    assert.deepEqual(plan.rows.map(r=>r.height),[9,17,33]);
    assert.ok(plan.rows.every(r=>r.terraceColor==='#51928e'));
    const scene=new Scene();
    const model=buildTheatre(scene,hall,plan);
    assert.equal(model.pads.count,0);
    assert.deepEqual(model.seats,[]);
    assert.ok(scene.children.every(mesh=>mesh.geometry.attributes.position.array.every(Number.isFinite)));
});

test('an unassigned curved surface keeps physical rows in a theatre or a mixed layout',()=>{
    const hall=curvedHall(),data=hall.layoutObjects[0].viewerData;
    data.stands=[{key:'bowl',name:'Bowl',type:'CURVED_TIERED',steps:3,seatIds:[],
        tiering:data.sections.a,points:hall.sections[0].points}];
    hall.sections=[];hall.seats=[];data.sections={};
    const studio=studioFromHall(hall),plan=ammanPlan(studio);
    assert.deepEqual(plan.rows.map(r=>r.height),[9,17,33]);
    assert.deepEqual(plan.seats,[]);
    assert.equal(studio.layoutGroups.some(g=>g.o.kind==='section'),false);
    hall.sections.push({clientKey:'b',name:'Floor',points:[{x:5,y:5},{x:60,y:5},{x:40,y:40}]});
    const mixed=studioFromHall(hall);
    assert.equal(ammanPlan(mixed),null);
    assert.deepEqual(mixed.groups.find(g=>g.o.standKey==='bowl').balcony.heights,[9,17,33]);
});

test('only the admin night finish requests after-dark lighting for an outdoor bowl',()=>{
    const hall=curvedHall();
    const data=hall.layoutObjects[0].viewerData;
    for(const [finish,night] of [['ORIGINAL',false],['GOLD',false],['ROSE',false],['NIGHT',true]]){
        data.appearance={finish,stage:'MIDNIGHT',lighting:'COOL',intensity:125};
        const studio=studioFromHall(hall);
        assert.equal(venueAppearance('GOLD-GOLD',studio.appearance).night,night);
        const plan=ammanPlan(studio);
        for(const portrait of [false,true]){
            const view=theatreView(plan,portrait);
            assert.ok(Object.values(view).every(Number.isFinite));
            assert.equal(view.y,plan.floor(view.x,view.z)+65);
        }
    }
    assert.equal(venueAppearance('NIGHT-GOLD',undefined).night,false);
});

test('nighttime PBR and lanterns leave seat IDs, admission geometry and daylight intact',async t=>{
    const images=[];
    globalThis.document={createElement:()=>({getContext:()=>({fillRect(){}})})};
    globalThis.Image=class { constructor(){images.push(this);} };
    t.after(()=>{delete globalThis.document;delete globalThis.Image;});
    for(const ga of [true,false]){
        const hall=curvedHall();
        if(ga){
            hall.seats=[];
            Object.assign(hall.layoutObjects[0].viewerData.sections.a,{mode:'TERRACE',heights:{1:9,2:17,3:33}});
        }
        const plan=ammanPlan(studioFromHall(hall));
        const city=hillside(plan),scene=new Scene();
        const hemi=new HemisphereLight(0xffddaa,0x717171,1.15);
        const sun=new DirectionalLight(0xffcc81,2.14);
        scene.fog=new Fog(0xe4efff,500,2900);
        scene.add(city,hemi,sun);
        const model=buildTheatre(scene,hall,plan);
        const blockers=[...model.obstructions],day=blockers.map(m=>m.material);
        const sky=city.getObjectByName('Sky'),blue=sky.material;
        const assets=new Set();
        let frames=0;
        const light=theatreLighting({scene,city,plan,model,gain:1.25,
            keep:item=>{assets.add(item);return item;},request:()=>frames++});
        light(true,900,false,false);
        const lamps=scene.getObjectByName('Theatre lanterns');
        assert.ok(lamps.visible&&sky.material!==blue);
        assert.equal(images.length,3);
        assert.ok(images.every(img=>img.src.startsWith('data:image/webp;base64,')));
        if(ga)for(const img of images)img.onload();
        await new Promise(resolve=>setImmediate(resolve));
        assert.equal(frames,1);
        assert.equal(blockers[0].material.map.image,images[0]);
        assert.equal(blockers[0].material.normalMap.image,images[1]);
        assert.equal(blockers[0].material.aoMap.image,images[2]);
        assert.equal(hemi.intensity,1.25*.42);
        if(ga){
            assert.ok(blockers.includes(model.terraces));
            assert.ok(model.terraces.material.isMeshBasicMaterial);
            assert.equal(model.terraces.visible,true);
            light(true,900,true,false);
            assert.equal(model.terraces.visible,false);
        }
        assert.deepEqual(model.pads.userData.ids,hall.seats.map(s=>s.seatId));
        assert.equal(model.obstructions.length,blockers.length);
        assert.ok(model.obstructions.every((m,i)=>m===blockers[i]));
        light(false,900,false,true);
        assert.equal(sky.material,blue);
        assert.equal(lamps.visible,false);
        assert.ok(blockers.every((m,i)=>m.material===day[i]));
        assert.equal(sun.intensity,2.14);
        assert.equal(hemi.intensity,1.15);
        assert.equal(scene.fog.color.getHex(),0xe4efff);
        for(const asset of assets)asset.dispose();
    }
});
