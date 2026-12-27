import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {studioFromHall} from '../../../viewer/v1/studio-link.js';
import {sectionAt,focusSection} from '../../../viewer/v1/studio-camera.js';
import {ammanPlan,buildTheatre} from '../../../viewer/v1/amman-theatre.js';
import {buildAuditoriumAccess} from '../../../viewer/v1/auditorium.js';
import {BoxGeometry,PerspectiveCamera,Scene} from '../../../viewer/v1/vendor/three/three.module.min.js';
import {OrbitControls} from '../../../viewer/v1/vendor/three/OrbitControls.js';
import {ammanLayout} from './fixtures/amman-layout.mjs';

function splitLayout(){
    const sections=['#de5522','#338855'].map((color,i)=>({
        clientKey:'section:'+(4+i),name:'VIP',points:[],color
    }));
    const stands=[],seats=[];
    for(const x of [50,500]){
        const seatIds=[];
        for(let row=0;row<3;row++)for(let col=0;col<4;col++){
            const {clientKey,name}=sections[row===2||col===0||col===3?1:0];
            const id=201+seats.length;
            seatIds.push(id);
            seats.push({seatId:id,sectionKey:clientKey,sectionName:name,label:'Seat '+id,
                rowLabel:'Row '+row,seatNumber:col+1,layoutWidth:16,layoutHeight:16,
                layoutX:x+col*20,layoutY:40+row*22,rotationDegrees:0});
        }
        stands.push({key:'bank-'+x,name:'Bank',seatIds:seatIds.reverse(),
            points:[{x,y:39},{x:x+90,y:39},{x:x+90,y:104},{x,y:104}],
            tiering:{mode:'TIERED',angle:0,setting:'INDOOR',base:x===50?8:61,rise:9}});
    }
    return {layoutWidth:630,layoutHeight:200,seats,sections,layoutObjects:[
        {objectType:'SEATING_TIERS',layoutWidth:0,layoutDepth:0,viewerData:{stands}}
    ]};
}

test('vacant surfaces render without creating a priced section, chair or hit target',()=>{
    const points=[{x:20,y:10},{x:170,y:10},{x:170,y:100},{x:20,y:100}];
    const stands=[
        {key:'rear',name:'Gallery',type:'TIERED',steps:3,points,seatIds:[],
            tiering:{mode:'TIERED',setting:'INDOOR',angle:90,base:8,rise:10,heights:{2:23}}},
        {key:'floor',name:'Unused',type:'FLAT',steps:0,seatIds:[],tiering:{mode:'FLAT'},
            points:points.map(({x,y})=>({x:x+200,y}))}
    ];
    const layout={layoutWidth:460,layoutHeight:230,sections:[],seats:[],
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData:{stands}}]};
    const original=structuredClone(layout);
    const {groups,layoutGroups}=studioFromHall(layout);
    assert.equal(groups.length,2);
    assert.deepEqual(groups[0].tiers.map(t=>[t.x,t.z,t.height]),[[145,55,8],[95,55,23],[45,55,28]]);
    assert.equal(groups[0].balcony.admission,false);
    assert.equal(groups[1].tiers,undefined);
    assert.deepEqual(groups.flatMap(g=>g.chairs),[]);
    assert.deepEqual(layoutGroups,[]);
    assert.equal(sectionAt(layoutGroups,{x:42,y:25}),undefined);
    assert.deepEqual(layout,original);
});

test('rotated vacant steps remain identical when projected as a selectable admission section',()=>{
    const angle=29,c=Math.cos(angle*Math.PI/180),s=Math.sin(angle*Math.PI/180);
    const points=[[-80,-60],[80,-60],[80,60],[-80,60]].map(([x,y])=>({x:200+c*x-s*y,y:200+s*x+c*y}));
    const tiering={mode:'TIERED',setting:'OUTDOOR',angle,base:10,rise:10};
    const data={stands:[{key:'west',type:'TIERED',steps:3,points,seatIds:[],tiering}]};
    const layout={layoutWidth:400,layoutHeight:400,seats:[],sections:[],
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData:data}]};
    const [empty]=studioFromHall(layout).groups;
    assert.equal(empty.tiers.length,3);
    assert.ok(Math.abs(empty.tiers[0].x-(200+40*s))<.001);
    assert.ok(Math.abs(empty.tiers[0].z-(200-40*c))<.001);
    assert.ok(empty.tiers.every(t=>Math.abs(t.angle-angle)<.001));
    data.stands=[];
    const clientKey='section:57';
    data.sections={[clientKey]:{...tiering,mode:'TERRACE',heights:{1:10,2:20,3:30}}};
    layout.sections.push({clientKey,name:'West',points});
    const {groups,layoutGroups}=studioFromHall(layout);
    assert.equal(groups.length,1);
    assert.deepEqual(groups[0].tiers,empty.tiers);
    assert.equal(sectionAt(layoutGroups,{x:200,y:200}).o.source.clientKey,clientKey);
});

test('independent flat surfaces keep seat ownership without adding elevation',()=>{
    const layout=splitLayout(),data=layout.layoutObjects[0].viewerData;
    Object.assign(data.stands[0],{type:'FLAT',steps:0,tiering:{mode:'FLAT'}});
    const {groups,layoutGroups}=studioFromHall(layout);
    assert.equal(groups[0].tiers,undefined);
    assert.ok(groups[0].chairs.every(c=>c.elevation==null));
    assert.equal(groups[1].tiers.length,3);
    assert.equal(sectionAt(layoutGroups,{x:80,y:47}).o.source.clientKey,'section:4');
    assert.equal(layoutGroups.flatMap(g=>g.chairs).length,layout.seats.length);
});

test('a bounded seat zone keeps its physical camera target without duplicating the stand',()=>{
    const layout=splitLayout();
    const [stand]=layout.layoutObjects[0].viewerData.stands;
    layout.layoutObjects[0].viewerData.stands=[stand];
    layout.seats=layout.seats.filter(seat=>stand.seatIds.includes(seat.seatId));
    const [zone]=layout.sections;
    zone.points=[{x:69,y:39},{x:108,y:39},{x:108,y:80},{x:69,y:80}];
    const {groups,layoutGroups}=studioFromHall(layout);
    assert.equal(groups.length,1);
    const target=sectionAt(layoutGroups,{x:80,y:47});
    assert.equal(target.o.zoneStand,stand.key);
    assert.deepEqual(target.points,zone.points);
    assert.equal(target.o.source.clientKey,zone.clientKey);
    assert.equal(target.chairs.length,4);
    assert.ok(target.chairs.every(c=>c.elevation>=8));
    assert.equal(sectionAt(layoutGroups,{x:57,y:47}).o.source.clientKey,'section:5');
});

test('vertical and mixed prices share one continuous set of steps on each stand',()=>{
    const layout=splitLayout(),before=structuredClone(layout);
    const {groups,layoutGroups}=studioFromHall(layout);
    assert.deepEqual(layout,before);
    assert.equal(groups.length,2);
    assert.deepEqual(groups.map(g=>g.tiers.map(t=>t.height)),[[8,17,26],[61,70,79]]);
    assert.deepEqual(groups[0].levels.map(l=>l.seats),[4,4,4]);
    assert.equal(layoutGroups.length,4);
    for(const list of [groups,layoutGroups]){
        const ids=list.flatMap(g=>g.chairs.map(c=>c.seatId)).sort((a,b)=>a-b);
        assert.deepEqual(ids,layout.seats.map(s=>s.seatId));
        for(const g of list)for(const chair of g.chairs){
            const seat=layout.seats.find(s=>s.seatId===chair.seatId);
            assert.equal(chair.elevation,(seat.layoutX<200?8:61)+(seat.layoutY-40)/22*9);
            assert.equal(g.o.x+chair.x,seat.layoutX);
            assert.equal(g.o.y+chair.y,seat.layoutY);
            assert.equal((chair.section??g.o.source).clientKey,seat.sectionKey);
        }
    }
    // Same prices on distant stands use separate camera bounds. A price
    // surrounding the central block should not swallow the central zone.
    const p={x:539,y:47},zone=sectionAt(layoutGroups,p);
    assert.equal(zone.o.source.clientKey,'section:4');
    assert.equal(sectionAt(layoutGroups,{x:509,y:47}).o.source.clientKey,'section:5');
    assert.equal(sectionAt(layoutGroups,{x:320,y:47}),undefined);
    const orbit=new OrbitControls(new PerspectiveCamera(42,.7,.4,1e5));
    focusSection(orbit,zone,p,500);
    assert.ok(orbit.target.x>500&&orbit.target.x<580&&orbit.target.y>70);
});

test('floor chairs and unrelated section tiers stay independent from a converted stand',()=>{
    const layout=splitLayout();
    const data=layout.layoutObjects[0].viewerData;
    data.stands.pop();
    data.stands.push({key:'empty',seatIds:[]});
    data.sections={'section:4':{mode:'TIERED',setting:'INDOOR',base:2,rise:4,angle:0}};
    const {groups}=studioFromHall(layout);
    assert.equal(groups.filter(g=>g.o.standKey).length,1);
    assert.equal(groups.find(g=>g.o.source.clientKey==='section:4').chairs[0].elevation,2);
    assert.equal(groups.find(g=>g.o.source.clientKey==='section:5').chairs[0].elevation,undefined);
    assert.deepEqual(groups.find(g=>g.o.standKey).tiers.map(t=>t.height),[8,17,26]);
});

test('invalid stand links cannot create, duplicate or silently reassign pickable seats',()=>{
    for(const bad of [
        ([a,b])=>{b.key=a.key;},
        ([a,b])=>{b.seatIds.push(a.seatIds[0]);},
        ([a])=>{a.seatIds.push(9999);}
    ]){
        const layout=splitLayout();
        bad(layout.layoutObjects[0].viewerData.stands);
        assert.throws(()=>studioFromHall(layout),/stand/);
    }
});

test('numbered stands and whole tables can coexist without sharing membership',()=>{
    const layout=splitLayout();
    layout.tables=[{tableId:44,sectionId:4,label:'Row 0',seatIds:[]}];
    layout.layoutObjects.push({id:44,objectType:'TABLE',label:'Row 0',shape:'CIRCLE',
        layoutX:300,layoutY:135,layoutWidth:40,layoutDepth:40,rotationDegrees:0});
    const {groups}=studioFromHall(layout);
    assert.equal(groups.flatMap(g=>g.tables)[0].tableId,44);
    assert.equal(groups.filter(g=>g.o.standKey).flatMap(g=>g.chairs).length,layout.seats.length);
    layout.tables[0].seatIds.push(layout.seats[0].seatId);
    assert.throws(()=>studioFromHall(layout),/stand and table/);
});

function repartition(hall){
    const stands=[],classes=splitLayout().sections;
    hall.seats.forEach((s,i)=>s.seatId=5001+i);
    for(const section of hall.sections.filter(s=>s.tiering?.mode==='TIERED')){
        const members=hall.seats.filter(s=>s.sectionKey===section.clientKey);
        stands.push({key:section.clientKey,name:section.name,points:section.points,
            tiering:section.tiering,seatIds:members.map(s=>s.seatId)});
        for(const s of members)s.sectionKey=classes[s.seatId%2].clientKey;
    }
    hall.sections=classes.concat(hall.sections.filter(s=>s.tiering?.mode!=='TIERED'));
    hall.layoutObjects.push({objectType:'SEATING_TIERS',viewerData:{stands}});
    return studioFromHall(hall);
}

test('Roman radial rows keep their geometry, seat IDs and per-seat sales colours',()=>{
    const hall=ammanLayout();
    const studio=repartition(hall),plan=ammanPlan(studio);
    assert.equal(plan.rows.length,21);
    const model=buildTheatre(new Scene(),hall,plan);
    assert.equal(model.pads.count,hall.seats.length);
    for(const seat of model.seats){
        const owner=hall.sections[seat.id%2];
        assert.equal(seat.color,owner.color);
        assert.equal(seat.section.clientKey,owner.clientKey);
    }
});

test('pricing an auditorium across curved wings retains stairs and general admission',()=>{
    const hall=JSON.parse(readFileSync(new URL('./fixtures/culture-palace.json',import.meta.url)));
    const {W,H,groups,layoutGroups}=repartition(hall);
    const scene=new Scene(),box=new BoxGeometry();
    const floor=buildAuditoriumAccess({scene,keep:obj=>obj,box,groups,W,H,ceiling:W*.22});
    assert.equal(floor(100,945),116);
    assert.equal(groups.filter(g=>g.balcony?.admission).length,1);
    assert.equal(layoutGroups.filter(g=>g.balcony?.admission).length,1);
    assert.equal(layoutGroups.flatMap(g=>g.chairs).length,hall.seats.length);
});
