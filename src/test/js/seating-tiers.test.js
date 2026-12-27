import test from 'node:test';
import assert from 'node:assert/strict';
import {buildBalconies} from '../../../viewer/v1/amman-theatre.js';
import {stageSpan} from '../../../viewer/v1/auditorium.js';
import {insideZone,studioFromHall} from '../../../viewer/v1/studio-link.js';
import {Raycaster,Vector3} from '../../../viewer/v1/vendor/three/three.module.min.js';

function layout(angle=0){
    const sections=['section:4','section:8'].map((clientKey,i)=>({
        name:'VIP',clientKey,points:[{x:0,y:0},{x:200,y:0},{x:200,y:200},{x:0,y:200}]
            .map(p=>({...p,x:p.x+i*250}))
    }));
    const seats=[];
    for(const [i,section] of sections.entries())for(let row=0;row<3;row++)for(let col=0;col<4;col++){
        const x=col*27+30,y=row*40+30;
        seats.push({sectionKey:section.clientKey,rowLabel:'R'+row,seatNumber:col+1,
            seatId:11+seats.length*3,rotationDegrees:0,layoutWidth:16,layoutHeight:16,
            layoutX:i*250+(angle===90?160-y:x),layoutY:angle===90?x:y});
    }
    const plan={mode:'TIERED',setting:'OUTDOOR',angle,base:4,rise:10,heights:{2:17}};
    const metadata={objectType:'SEATING_TIERS',layoutWidth:0,layoutDepth:0,
        viewerData:{sections:{'section:4':plan,'section:8':{mode:'FLAT'}}}};
    return {layoutWidth:600,layoutHeight:450,sections,seats,layoutObjects:[metadata]};
}

test('v1 metadata builds a stand in a regular hall, preserving every seat and same-name neighbours',()=>{
    const input=layout(),before=structuredClone(input);
    const {groups,arena}=studioFromHall(input);
    assert.equal(arena,false);
    assert.equal(groups.length,2);
    const [stand,flat]=groups;
    assert.equal(stand.tierSetting,'OUTDOOR');
    assert.deepEqual(stand.tiers.map(t=>t.height),[4,17,24]);
    assert.equal(flat.tiers,undefined);
    assert.ok(flat.chairs.every(c=>c.elevation==null));
    assert.deepEqual(groups.flatMap(g=>g.chairs.map(c=>c.seatId)),input.seats.map(c=>c.seatId));
    assert.deepEqual(input,before);
});

test('sideways and reversed stands lift each chair to the correct platform',()=>{
    for(const angle of [90,180]){
        const input=layout(angle);
        const [g]=studioFromHall(input).groups;
        for(const chair of g.chairs){
            const row=Number(chair.rowLabel.slice(1));
            assert.equal(chair.elevation,[4,17,24][angle===180?2-row:row]);
            assert.equal(chair.rotation,angle);
            const plane=g.tiers.find(t=>t.height===chair.elevation);
            assert.ok(Math.abs(angle===90?plane.x-chair.x-8:plane.z-chair.y-8)<1e-6);
        }
    }
});

test('explicit flat always overrides pre-editor arena styling',()=>{
    const input=layout();
    input.layoutObjects.push({objectType:'SCREEN',label:'BOOTH',layoutX:510,layoutY:0,
        layoutWidth:30,layoutDepth:30,rotationDegrees:0});
    const sections=studioFromHall(input).groups.filter(g=>g.o.kind==='section');
    assert.equal(sections[0].tiers[1].height,17);
    assert.ok(!sections[1].tiers);
});

test('a single step is valid and a hand-adjusted row follows its real seats',()=>{
    const input=layout();
    input.seats=input.seats.slice(0,4);
    input.seats[1].layoutY+=9;
    const [stand]=studioFromHall(input).groups;
    assert.equal(stand.levels.length,1);
    assert.equal(stand.tiers.length,4);
    assert.equal(stand.tiers[1].z,47);
    assert.ok(stand.chairs.every(s=>s.elevation===4));
});

// The V2 Section tool bends the rows, but its saved boundary is a rectangle.
function arcSection(angle=-90,bend=65,aisle=0){
    const seats=[],a=angle*Math.PI/180,c=Math.cos(a),s=Math.sin(a);
    const world=(u,v)=>({x:Math.round(300+c*u-s*v),y:Math.round(300+s*u+c*v)});
    const rise=Math.abs(bend)*171/380,depth=(171-44-rise)/8;
    for(let row=0;row<8;row++)for(let col=0;col<21;col++){
        const u=(2*col+1)/21-1;
        const {x,y}=world(126*u+(col>9?aisle:0),
            34+depth*(row+.5)+rise*(bend<0?u*u:1-u*u));
        seats.push({seatId:seats.length+1,sectionKey:'O',rowLabel:'O'+(row+1),seatNumber:col+1,
            rotationDegrees:angle,layoutX:x-4,layoutY:y-4,layoutWidth:8,layoutHeight:8});
    }
    const points=[world(-140,0),world(140+aisle,0),world(140+aisle,171),world(-140,171)];
    const tiering={mode:'TIERED',setting:'INDOOR',angle,base:8,rise:8};
    return {layoutWidth:650,layoutHeight:650,layoutObjects:[],seats,
        sections:[{name:'Section O',clientKey:'O',points,tiering}]};
}

test('V2 bent section makes eight closed treads for 168 chairs, including rotated, rounded layouts',()=>{
    for(const angle of [-90,0,37,180])for(const bend of [-65,65]){
        const hall=arcSection(angle,bend),before=structuredClone(hall);
        const [g]=studioFromHall(hall).groups;
        assert.deepEqual(hall,before);
        assert.deepEqual(g.tiers.map(t=>t.height),[8,16,24,32,40,48,56,64]);
        assert.equal(g.curvedTreads.length,1);
        const {edges}=g.curvedTreads[0],mesh=buildBalconies([g]);
        assert.ok(mesh.geometry.attributes.position.array.every(Number.isFinite));
        assert.equal(mesh.userData.ids,undefined);
        assert.deepEqual(g.chairs.map(t=>t.seatId),hall.seats.map(s=>s.seatId));
        for(const [i,chair] of g.chairs.entries()){
            const p=hall.seats[i],t=g.tiers[Math.floor(i/21)];
            assert.equal(chair.elevation,t.height);
            assert.ok(insideZone(t.outline,{x:p.layoutX+4,y:p.layoutY+4}));
        }
        // Probe midway between chairs, where the individual boxes left holes.
        for(let i=0;i<8;i++)for(let j=1;j<21;j++){
            const corners=[edges[i][j],edges[i][j+1],edges[i+1][j],edges[i+1][j+1]];
            const mean=k=>corners.reduce((sum,p)=>sum+p[k],0)/4;
            const ray=new Raycaster(new Vector3(mean('x'),100,mean('y')),new Vector3(0,-1,0));
            const hit=ray.intersectObject(mesh)[0];
            assert.ok(hit&&Math.abs(hit.point.y-g.tiers[i].height)<1e-4);
        }
        mesh.geometry.dispose();mesh.material.dispose();
    }
});

test('chair-driven curved treads leave an aisle open, respect level overrides and skip irregular edits',()=>{
    const hall=arcSection(0,65,16);
    hall.sections[0].tiering.heights={2:19};
    const [g]=studioFromHall(hall).groups;
    assert.equal(g.curvedTreads.length,2);
    assert.equal(g.tiers.filter(t=>t.height===19).length,2);
    const mesh=buildBalconies([g]);
    const ray=new Raycaster(new Vector3(302,100,390),new Vector3(0,-1,0));
    assert.equal(ray.intersectObject(mesh).length,0);
    mesh.geometry.dispose();mesh.material.dispose();
    hall.seats[13].layoutY+=7;
    assert.equal(studioFromHall(hall).groups[0].curvedTreads,undefined);
    hall.sections[0].tiering={mode:'FLAT'};
    assert.equal(studioFromHall(hall).groups[0].tiers,undefined);
});

test('a curved indoor stand follows the saved rows and preserves the angle of each chair',()=>{
    const point=(r,a)=>({x:250+r*Math.sin(a),y:25+r*Math.cos(a)});
    const edge=r=>Array.from({length:13},(_,i)=>point(r,(i-6)/18));
    const points=[...edge(150),...edge(210).reverse()];
    const tiering={mode:'TIERED',setting:'INDOOR',angle:0,base:30,rise:10};
    const hall={layoutWidth:500,layoutHeight:300,layoutObjects:[],
        sections:[{name:'Wing',clientKey:'a',points,tiering}],seats:[]};
    for(const r of [165,195])for(const i of [-4,-2,0,2,4]){
        const {x,y}=point(r,i/18);
        hall.seats.push({sectionKey:'a',rowLabel:'R'+r,seatId:hall.seats.length+1,
            rotationDegrees:i?-3*i:0,layoutX:x-6,layoutY:y-6,layoutWidth:12,layoutHeight:12});
    }
    const {groups}=studioFromHall(hall);
    assert.deepEqual(groups[0].balcony.heights,[30,40]);
    assert.deepEqual(groups[0].chairs.map(c=>c.rotation),hall.seats.map(s=>s.rotationDegrees));
    const mesh=buildBalconies(groups);
    assert.ok(mesh.geometry.attributes.position.array.every(Number.isFinite));
    assert.equal(mesh.userData.ids,undefined);
    hall.seats[2].layoutY+=9;
    assert.equal(buildBalconies(studioFromHall(hall).groups),null);
});

test('an auditorium cross aisle stays level with the preceding row without adding tickets',()=>{
    const edge=y=>[0,20,40,60,80].map(x=>({x,y}));
    const points=[...edge(0),...edge(80).reverse()];
    const tiering={mode:'TIERED',setting:'INDOOR',angle:0,base:12,rise:6};
    const hall={layoutWidth:500,layoutHeight:400,layoutObjects:[],
        sections:[{clientKey:'a',name:'Parterre',points,tiering}],seats:[]};
    for(const y of [10,30,70])for(const x of [20,60]){
        hall.seats.push({sectionKey:'a',rowLabel:'R'+y,seatId:hall.seats.length+1,
            rotationDegrees:0,layoutX:x-6,layoutY:y-6,layoutWidth:12,layoutHeight:12});
    }
    const [group]=studioFromHall(hall).groups;
    assert.deepEqual(group.balcony.heights,[12,18,18,24]);
    assert.equal(group.levels.length,3);
    assert.equal(group.chairs.length,6);
});

test('auditorium curtains fit the widest continuous span of a concave stage',()=>{
    const points=[[0,0],[40,0],[40,60],[80,60],[80,0],[160,0],[160,100],[0,100]]
        .map(([x,y])=>({x,y}));
    const span=stageSpan(points);
    assert.equal(span.x,120);
    assert.equal(span.width,80);
    assert.deepEqual(stageSpan(points.reverse()),span);
});

test('indoor admission steps originate from the hall outline without generating seats or changing neighbouring IDs',()=>{
    const input=layout();
    const key='section:8';
    input.seats=input.seats.filter(s=>s.sectionKey!==key);
    const heights=Object.fromEntries(Array.from({length:12},(_,i)=>[i+1,116+i*8]));
    input.layoutObjects[0].viewerData.sections[key]={
        mode:'TERRACE',setting:'INDOOR',angle:0,base:116,rise:8,heights
    };
    const {groups}=studioFromHall(input);
    const terrace=groups[1];
    assert.equal(terrace.chairs.length,0);
    assert.equal(terrace.balcony.admission,true);
    assert.deepEqual(terrace.balcony.heights,Object.values(heights));
    assert.deepEqual(terrace.balcony.edges[0],input.sections[1].points.slice(0,2));
    assert.deepEqual(terrace.balcony.edges.at(-1),input.sections[1].points.slice(2).reverse());
    assert.equal(groups[0].chairs.length,input.seats.length);
    const mesh=buildBalconies(groups);
    assert.ok(mesh.geometry.attributes.position.array.every(Number.isFinite));
    assert.equal(mesh.userData.ids,undefined);
    mesh.geometry.computeBoundingBox();
    assert.equal(mesh.geometry.boundingBox.min.x,250);
    assert.equal(mesh.geometry.boundingBox.max.x,450);
    assert.ok(Math.abs(mesh.geometry.boundingBox.max.y-204)<1);
});
