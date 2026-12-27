import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';
import * as THREE from '../../../viewer/v1/vendor/three/three.module.min.js';
import {OrbitControls} from '../../../viewer/v1/vendor/three/OrbitControls.js';
import {studioFromHall} from '../../../viewer/v1/studio-link.js';
import {usesBallroom} from '../../../viewer/v1/ballroom.js';

test('a flat floor keeps the banquet renderer, while raised tiers and admission zones need the general renderer',()=>{
    const floor={o:{standKey:'floor',surfaceType:'FLAT'}};
    const section={o:{},tables:[{label:'9'}]};
    assert.equal(usesBallroom([floor,section]),true);
    assert.equal(usesBallroom([floor]),false);
    assert.equal(usesBallroom([section,{o:{standKey:'upper',surfaceType:'TIERED'}}]),false);
    assert.equal(usesBallroom([section,{o:{},admissionZones:[{}]}]),false);
});
import {nearestSeatId,seatedPose,standingPose} from '../../../viewer/v1/stage-guide.js';
import {selectionModel,tapTracker,pickedSeat} from '../../../viewer/v1/seat-input.js';
import {attachViewer} from '../../../viewer/v1/viewer-session.js';
import {constrainHallZoom,fitDepthRange,focusSection,lockMapRotation,openVenue,sectionAt,
    tableTarget,pickFurniture} from '../../../viewer/v1/studio-camera.js';

test('portrait hall separates the arena floor and zones and keeps close-ups visible',()=>{
    const camera=new THREE.PerspectiveCamera(42,466/623,.4,100000);
    const orbit=new OrbitControls(camera);
    constrainHallZoom(orbit,2460,1480,176,new THREE.Vector3(0,1.25,1));
    orbit.update();
    fitDepthRange(camera,2460,1480);
    camera.updateMatrixWorld();
    for(const x of [0,2460])for(const z of [0,1480]){
        const project=y=>new THREE.Vector3(x,y,z).project(camera).z;
        assert.ok(project(700)>-1 && project(0)<1);
        assert.ok((project(0)-project(.5))*.5*65535>1);
    }
    camera.position.set(200,70,300);
    fitDepthRange(camera,2460,1480);
    assert.equal(camera.near,.4);
});

function hallCamera(direction,aspect=390/520){
    const camera=new THREE.PerspectiveCamera(42,aspect,.4,100000);
    const orbit=new OrbitControls(camera);
    orbit.minDistance=32;
    orbit.zoomToCursor=true;
    orbit.screenSpacePanning=false;
    const bound=()=>constrainHallZoom(orbit,3344,1840,176);
    orbit.addEventListener('change',bound);
    constrainHallZoom(orbit,3344,1840,176,direction);
    orbit.update();
    return {camera,orbit,bound};
}

function assertFullRoom(camera,orbit){
    camera.updateMatrixWorld();
    assert.ok(Math.abs(orbit.getDistance()-orbit.maxDistance)<1e-5);
    let extent=0;
    for(const x of [0,3344])for(const y of [0,176])for(const z of [0,1840]){
        const p=new THREE.Vector3(x,y,z).project(camera);
        assert.ok(p.z<1 && p.z>-1);
        extent=Math.max(extent,Math.abs(p.x),Math.abs(p.y));
    }
    // All eight corners fit, and the room fills the viewport up to the design margin.
    assert.ok(Math.abs(extent-1/1.12)<1e-5,'unexpected framing '+extent);
}

test('zoom out stops at full room in Hall and Top and keeps the old close-up limit',()=>{
    for(const direction of [new THREE.Vector3(0,1.25,1),new THREE.Vector3(0,1,.001)]){
        const {camera,orbit}=hallCamera(direction);
        const fitted=camera.position.clone();
        assertFullRoom(camera,orbit);
        for(let i=0;i<20;i++)orbit.dollyOut(.75);
        assert.ok(fitted.distanceTo(camera.position)<1e-5);
        orbit.dollyIn(.00001);
        assert.ok(Math.abs(orbit.getDistance()-32)<1e-6);
        // Move to a seat near one edge and zoom back using the native button factor.
        const delta=new THREE.Vector3(1420,0,-700);
        orbit.target.add(delta);
        camera.position.add(delta);
        for(let i=0;i<32;i++){
            camera.position.lerp(orbit.target,-1/3);
            orbit.update();
            assert.ok(orbit.getDistance()<=orbit.maxDistance+1e-5);
        }
        assert.ok(fitted.distanceTo(camera.position)<1e-5);
        assertFullRoom(camera,orbit);
    }
});

test('rotation, resize and off-centre pinch correction respect the current projected bounds',()=>{
    const {camera,orbit,bound}=hallCamera(new THREE.Vector3(0,1.25,1));
    const portrait=orbit.maxDistance;
    camera.aspect=2;
    camera.updateProjectionMatrix();
    bound();
    assert.ok(orbit.maxDistance<portrait);
    assertFullRoom(camera,orbit);
    orbit.rotateLeft(Math.PI/3);
    assertFullRoom(camera,orbit);
    const atLimit=camera.position.clone();
    // A zoom-to-cursor gesture can move both eye and target after OrbitControls
    // clamps the nominal radius. Reproduce the final displacement.
    camera.position.lerp(orbit.target,-.2);
    const pan=new THREE.Vector3(280,0,810);
    orbit.target.add(pan);
    camera.position.add(pan);
    bound();
    assert.ok(camera.position.distanceTo(atLimit)<1e-5);
    assertFullRoom(camera,orbit);
    orbit.dollyIn(.08);
    const closeup=camera.position.clone();
    camera.aspect=.6;
    camera.updateProjectionMatrix();
    bound();
    assert.ok(closeup.distanceTo(camera.position)<1e-5);
});

test('bridge delivers readiness once, whether Android transfers the port before or after module load',()=>{
    const source=readFileSync(new URL('../../../viewer/v1/bridge.js',import.meta.url),'utf8');
    for(const early of [true,false]){
        const outgoing=[],incoming=[];
        let connect;
        const window={
            addEventListener:(_,fn)=>{connect=fn;},
            removeEventListener:()=>{connect=null;},
            venueView:{receive:m=>incoming.push(m.type)}
        };
        runInNewContext(source,{window});
        const port={start(){},postMessage:raw=>outgoing.push(JSON.parse(raw))};
        const ready={type:'ready',version:1};
        if(early)window.venueSend(ready);
        connect({data:'not-a-viewer',ports:[port]});
        assert.equal(port.onmessage,undefined);
        connect({data:'venue-port-v1',ports:[port]});
        if(!early)window.venueSend(ready);
        assert.equal(connect,null);
        assert.deepEqual(outgoing,[ready]);
        port.onmessage({data:'{"type":"layout"}'});
        port.onmessage({data:'{"type":"state"}'});
        port.onmessage({data:'broken'});
        assert.deepEqual(incoming,['layout','state']);
        assert.deepEqual(outgoing,[ready,{type:'error'}]);
    }
});

test('bridge gives the adverts of a stadium to its first stand, or to its first section when it has none',()=>{
    const source=readFileSync(new URL('../../../viewer/v1/bridge.js',import.meta.url),'utf8');
    const through=layout=>{
        let connect,got;
        const window={addEventListener:(_,fn)=>{connect=fn;},removeEventListener(){},venueView:{receive:m=>{got=m;}}};
        runInNewContext(source,{window});
        const port={start(){},postMessage(raw){throw Error(raw);}};
        connect({data:'venue-port-v1',ports:[port]});
        port.onmessage({data:JSON.stringify({type:'layout',layout})});
        return JSON.parse(JSON.stringify(got.layout));
    };
    const stadiumMedia={images:['a'],youtubeId:'abcdefghijk'},stadiumDesign={version:1},playable={...stadiumMedia,playable:true};
    const hall=viewerData=>({supportsStadiumVideo:true,sections:[{clientKey:'a'},{clientKey:'b'}],
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData}]});
    const seated=through(hall({stadiumMedia,stands:[{key:'n'},{key:'s'}]}));
    assert.deepEqual(seated.layoutObjects[0].viewerData.stands,[{key:'n',stadiumMedia:playable},{key:'s'}]);
    assert.deepEqual(seated.sections,[{clientKey:'a'},{clientKey:'b'}]);
    // the server leaves an empty list out
    assert.deepEqual(through(hall({stadiumMedia})).sections,[{clientKey:'a',stadiumMedia:playable},{clientKey:'b'}]);
    assert.deepEqual(through(hall({stadiumMedia,stadiumDesign})).sections[0],{clientKey:'a',stadiumDesign,stadiumMedia:playable});
    assert.deepEqual(through(hall({stadiumDesign})).sections[0],{clientKey:'a',stadiumDesign});
    assert.deepEqual(through(hall({architectureTemplate:'STADIUM'})).sections,[{clientKey:'a'},{clientKey:'b'}]);
    assert.deepEqual(through({...hall({stadiumMedia}),sections:[]}).sections,[]);
    const old=through({...hall({stadiumMedia}),supportsStadiumVideo:undefined});
    assert.equal(old.sections[0].stadiumMedia.playable,false);
});

const rect=(x,y,w,h)=>[{x,y},{x:x+w,y},{x:x+w,y:y+h},{x,y:y+h}];
const seat=(seatId,key,x)=>({seatId,sectionKey:key,sectionName:'VIP',label:'T1-1',rowLabel:'T1',
    layoutX:x,layoutY:120,layoutWidth:12,layoutHeight:12,rotationDegrees:0});
const table=x=>({objectType:'TABLE',shape:'RECTANGLE',label:'1',layoutX:x,layoutY:80,
    layoutDepth:36,layoutWidth:90,rotationDegrees:0});
function layout(){
    return {
        layoutWidth:420,layoutHeight:250,venueStyle:'ROSE-SILVER',
        stagePoints:rect(90,0,240,35),
        sections:[{clientKey:'left',name:'VIP',points:rect(0,50,200,120),color:'#cc2244'},
            {clientKey:'right',name:'VIP',points:rect(220,50,200,120),color:'#3567ab'}],
        seats:[seat(88,'right',235),seat(20,'left',50)],
        layoutObjects:[table(230),table(40),
            {objectType:'GATE_LINE',layoutX:210,layoutY:195,layoutDepth:35,layoutWidth:6,
                layoutZ:0,objectHeight:20,rotationDegrees:20}]
    };
}

test('identical names and table numbers retain distinct IDs, geometry and section colors',()=>{
    const {groups,venueStyle}=studioFromHall(layout());
    assert.equal(venueStyle,'ROSE-SILVER');
    assert.deepEqual(groups[0].points,layout().stagePoints);
    assert.equal(groups[1].o.source.objectType,'GATE_LINE');
    const [left,right]=groups.filter(g=>g.o.kind==='section');
    assert.equal(left.chairs[0].seatId,20);
    assert.equal(right.chairs[0].seatId,88);
    assert.equal(right.chairs[0].x+right.o.x,235);
    assert.equal(right.o.color,'#3567ab');
    for(const group of [left,right]){
        assert.equal(group.tables[0].display,'1');
        assert.equal(group.chairs[0].rowLabel,group.tables[0].label);
    }
    for(const invalidId of [88,undefined,'2',NaN,0,Number.MAX_SAFE_INTEGER+1]){
        const bad=layout();
        bad.seats[1].seatId=invalidId;
        assert.throws(()=>studioFromHall(bad),/seat ID/);
    }
});

test('map controls pan with one finger and retain pinch zoom without rotation',()=>{
    const {orbit}=hallCamera(new THREE.Vector3(0,1.25,1));
    lockMapRotation(orbit);
    assert.equal(orbit.enableRotate,false);
    assert.equal(orbit.touches.ONE,THREE.TOUCH.PAN);
    assert.equal(orbit.touches.TWO,THREE.TOUCH.DOLLY_PAN);
    assert.equal(orbit.mouseButtons.LEFT,THREE.MOUSE.PAN);
    assert.ok(orbit.enablePan&&orbit.enableZoom);
});

test('section navigation uses polygons rather than names and fits the whole small section',()=>{
    const {groups}=studioFromHall(layout());
    const left=sectionAt(groups,{x:110,y:75}),right=sectionAt(groups,{x:320,y:86});
    assert.equal(left.o.name,right.o.name);
    assert.notEqual(left,right);
    assert.equal(sectionAt(groups,{x:210,y:110}),undefined);
    assert.equal(sectionAt(groups,{x:170,y:12}),undefined);
    const {camera,orbit}=hallCamera(new THREE.Vector3(0,1,.001));
    focusSection(orbit,right,{x:224,y:80},900);
    camera.updateMatrixWorld();
    assert.ok(camera.getWorldDirection(new THREE.Vector3()).y<-.9999);
    for(const p of right.points){
        const projected=new THREE.Vector3(p.x,0,p.y).project(camera);
        assert.ok(Math.abs(projected.x)<1 && Math.abs(projected.y)<1);
    }
});

test('a wide section zooms to the tapped rows and keeps the hall zoom limit',()=>{
    const {camera,orbit}=hallCamera(new THREE.Vector3(0,1,.001),.72);
    const group={o:{x:220,y:150,w:2600,h:210},chairs:[{w:20,elevation:70}]};
    focusSection(orbit,group,{x:680,y:181},600);
    assert.ok(Math.abs(orbit.target.x-680)<1e-5);
    assert.ok(Math.abs(orbit.target.z-255)<1e-5);
    assert.ok(orbit.target.y>70);
    const p=camera.position.clone();
    focusSection(orbit,group,{x:2390,y:185},600);
    assert.ok(camera.position.x-p.x>1600);
    for(let i=0;i<24;i++)orbit.dollyOut(.75);
    assertFullRoom(camera,orbit);
});

test('a GA preview stays at the touched location, faces the stage and follows the floor height',()=>{
    const point={x:50,y:120},stage={x:50,z:20,y:25};
    const pose=standingPose(point,32,stage,180,false);
    assert.equal(pose.x,50);
    assert.equal(pose.z,120);
    assert.equal(pose.y,102);
    assert.equal(pose.yaw,0);
    assert.equal(pose.pitch,Math.atan2(25-102,100));
    assert.equal(standingPose(point,40,stage,180,true).y,105);
    assert.equal(standingPose(point,150,stage,180,false).y,172);
});

test('seat view uses the nearest real chair in the same section even with identical names',()=>{
    const {groups}=studioFromHall(layout());
    const [left,right]=groups.filter(g=>g.o.kind==='section');
    const chairs=new Map([[20,{x:56,z:126}],[88,{x:241,z:126}]]);
    assert.equal(nearestSeatId(left,{x:240,y:120},chairs),20);
    assert.equal(nearestSeatId(right,{x:50,y:120},chairs),88);
    assert.equal(nearestSeatId({chairs:[]},{x:10,y:10},chairs),undefined);
});

test('seated eye stays centred above the actual chair, including the height of its row',()=>{
    const map=JSON.parse(readFileSync(new URL('./fixtures/arena-5403.json',import.meta.url)));
    map.seats.forEach((s,i)=>s.seatId=i+1);
    const {groups}=studioFromHall(map);
    const aim={x:155,y:77.5,z:872};
    for(const g of groups.filter(g=>g.chairs.length)){
        const chairs=new Map(g.chairs.map(c=>[c.seatId,{x:g.o.x+c.x+c.w/2,
            z:g.o.y+c.y+c.h/2,base:c.elevation||0,w:c.w}]));
        for(const c of g.chairs){
            const seat=chairs.get(c.seatId);
            assert.equal(nearestSeatId(g,{x:seat.x,y:seat.z},chairs),c.seatId);
            const eye=seatedPose(seat,aim,168);
            assert.equal(eye.x,seat.x);
            assert.equal(eye.z,seat.z);
            assert.ok(eye.y>seat.base+seat.w*1.6 && eye.y<168);
            if(c.label==='N1-C-9')assert.ok(Math.abs(eye.y-79.56)<.01);
            if(c.label==='S3-E-18')assert.ok(Math.abs(eye.y-102.6)<.01);
            if(c.label==='A1-1')assert.ok(Math.abs(eye.y-51.75)<.01);
        }
    }
});

test('seated sightline looks at the backdrop from any side, above or below the stage',()=>{
    const camera=new THREE.PerspectiveCamera(50,.65,.4,100000);
    for(const x of [-200,200])for(const z of [-160,160])for(const base of [0,63]){
        const stage=new THREE.Vector3(28,70,50);
        const pose=seatedPose({x,z,w:20,base},stage,168);
        camera.position.set(pose.x,pose.y,pose.z);
        camera.rotation.set(pose.pitch,-pose.yaw,0,'YXZ');
        camera.updateMatrixWorld();
        const centre=stage.clone().project(camera);
        assert.ok(Math.hypot(centre.x,centre.y)<1e-6);
        assert.ok(centre.z>-1 && centre.z<1);
    }
});

test('selection can change only via host state, including removals from held seats',()=>{
    const changes=[],messages=[];
    const s=selectionModel(layout().seats,id=>changes.push(id),msg=>messages.push(msg));
    s.state({selected:[],available:[88]});
    s.tap(99);
    s.tap(20);
    assert.match(messages[0],/Unavailable/);
    assert.deepEqual(changes,[]);
    s.tap(88);
    assert.equal(s.status(88),'available');
    s.state({selected:[88],available:[]});
    s.tap(88);
    assert.equal(s.status(88),'selected');
    s.state({selected:[],available:[]});
    assert.equal(s.status(88),'unavailable');
    assert.deepEqual(changes,[88,88]);
});

test('Three raycast resolves the nearest real seat instance and respects blockers',()=>{
    const box=new THREE.BoxGeometry(),mat=new THREE.MeshBasicMaterial();
    const mesh=new THREE.InstancedMesh(box,mat,2);
    mesh.setMatrixAt(0,new THREE.Matrix4().makeTranslation(10,0,0));
    mesh.setMatrixAt(1,new THREE.Matrix4().makeTranslation(20,0,0));
    mesh.userData.ids=[88,20];
    const ray=new THREE.Raycaster(new THREE.Vector3(20,20,0),new THREE.Vector3(0,-1,0));
    assert.equal(pickedSeat(ray,[mesh]),20);
    const table=new THREE.Mesh(box,mat);
    table.position.set(20,10,0);
    table.updateMatrixWorld();
    assert.equal(pickedSeat(ray,[mesh,table]),undefined);
    ray.ray.origin.x=10;
    assert.equal(pickedSeat(ray,[mesh,table]),88);
    ray.ray.origin.x=5;
    assert.equal(pickedSeat(ray,[mesh,table]),undefined);
});

test('pinching, panning, cancellation and long presses cannot toggle a seat',()=>{
    const e=(pointerId,x=0,time=0)=>({pointerId,isPrimary:pointerId===1,clientX:x,clientY:33,timeStamp:time});
    let taps=0;
    const t=tapTracker(()=>taps++);
    t.start(e(1));t.start(e(2));t.end(e(2));t.end(e(1));
    t.start(e(1));t.move(e(1,22));t.end(e(1));
    t.start(e(1));t.cancel(e(1));t.end(e(1));
    t.start(e(1));t.end(e(1,0,600));
    assert.equal(taps,0);
    t.start(e(1));t.end(e(1,3,85));
    assert.equal(taps,1);
});

test('state preserves camera and selection waits for first frame, geometry replaces the scene',()=>{
    const events=[],camera=[],updates=[];
    let opens=0,disposed=0,callbacks;
    const v=attachViewer({},e=>events.push(e),(_host,_layout,c)=>{
        opens++;callbacks=c;
        return {state:s=>updates.push(s.selected),camera:(...args)=>camera.push(args),dispose:()=>disposed++};
    },()=>{});
    const first={type:'layout',version:1,layout:layout(),selected:[],available:[88]};
    v.receive(first);
    callbacks.toggle(88);
    assert.deepEqual(events,[]);
    callbacks.rendered();callbacks.rendered();
    callbacks.toggle(88);
    v.receive({type:'camera',action:'focusSeat',seatId:88});
    v.receive({type:'state',selected:[88],available:[]});
    assert.deepEqual(updates,[[],[88]]);
    assert.deepEqual(camera,[['focusSeat',88]]);
    assert.equal(opens,1);
    assert.deepEqual(events,[{type:'rendered'},{type:'toggleSeat',seatId:88}]);
    v.receive(first);
    assert.equal(opens,2);
    assert.equal(disposed,1);
    callbacks.failed();callbacks.failed();callbacks.toggle(20);
    assert.equal(disposed,2);
    assert.deepEqual(events.slice(2),[{type:'error'}]);
});

test('WebGL2 failure sends one error and no selection or diagnostic data',()=>{
    const events=[];
    const v=attachViewer({},m=>events.push(m),openVenue,()=>{});
    globalThis.document={createElement:()=>({getContext:()=>null})};
    try{
        v.receive({type:'layout',version:1,layout:layout(),selected:[],available:[]});
        v.receive({type:'state',selected:[20],available:[]});
    }finally{delete globalThis.document;}
    assert.deepEqual(events,[{type:'error'}]);
});

test('admission gestures require an opted-in host, a rendered scene and a known section',()=>{
    const sent=[];
    let actions;
    const viewer=attachViewer({},m=>sent.push(m),(_,layout,e)=>{
        actions=e;
        return {state(){},dispose(){}};
    },()=>{});
    const layout={sections:[{clientKey:'section:7'},{clientKey:'section:8'}]};
    const packet={type:'layout',version:1,layout};
    viewer.receive(packet);
    actions.rendered();
    actions.chooseAdmission('section:7');
    viewer.receive({...packet,admissions:{'section:7':0,'section:9':1}});
    actions.chooseAdmission('section:7');
    actions.rendered();
    for(const key of ['section:8','section:9','section:7'])actions.chooseAdmission(key);
    viewer.dispose();
    actions.chooseAdmission('section:7');
    assert.deepEqual(sent,[{type:'rendered'},{type:'rendered'},{type:'chooseAdmission',sectionId:7}]);
});

test('whole tables use object and seat IDs even with matching labels and chairless sections',()=>{
    const input=layout();
    input.sections[0].clientKey='section:1';
    input.sections[1].clientKey='section:2';
    input.seats=[{...seat(73,'section:2',245),rowLabel:'printed-X'},seat(18,'section:2',361)];
    input.layoutObjects[0].id=400;
    input.layoutObjects[1].id=73;
    input.tables=[{tableId:73,sectionId:1,seatIds:[]},{tableId:400,sectionId:2,seatIds:[73]}];
    const sections=studioFromHall(input).groups.filter(g=>g.o.kind==='section');
    const [left,right]=sections;
    assert.equal(left.tables[0].tableId,73);
    assert.equal(left.chairs.length,0);
    assert.equal(sectionAt(sections,{x:82,y:94}),left);
    assert.equal(right.tables[0].tableId,400);
    assert.equal(right.chairs.find(c=>c.seatId===73).rowLabel,right.tables[0].label);
    assert.equal(right.chairs.find(c=>c.seatId===18).rowLabel,'T1');
    input.layoutObjects[0].id=73;
    assert.throws(()=>studioFromHall(input),/Ambiguous table ID/);
    input.layoutObjects[0].id=999;
    assert.throws(()=>studioFromHall(input),/Missing table geometry/);
});

test('a chairless table respects its rotated footprint, visible label and nearer blockers',()=>{
    const box=new THREE.BoxGeometry(),mat=new THREE.MeshBasicMaterial();
    const target=tableTarget(box,mat,721,30,90,100,20,Math.PI/2);
    const ray=new THREE.Raycaster(new THREE.Vector3(30,100,130),new THREE.Vector3(0,-1,0));
    const blocker=new THREE.Mesh(box,mat);
    blocker.position.set(30,50,130);
    blocker.updateMatrixWorld();
    assert.equal(pickFurniture(ray,[],[target],[]).tableId,721);
    assert.equal(pickFurniture(ray,[],[target,blocker],[]).tableId,undefined);
    ray.ray.origin.x=63;
    assert.equal(pickFurniture(ray,[],[target],[]).tableId,undefined);
    const disc=tableTarget(new THREE.CylinderGeometry(.5,.5,1,32),mat,565,30,90,96,96,0);
    assert.equal(pickFurniture(ray,[],[disc],[]).tableId,undefined);
    ray.ray.origin.x=30;
    assert.equal(pickFurniture(ray,[],[disc],[]).tableId,565);
    const sign=new THREE.Mesh(box,mat);
    sign.userData.tableId=721;
    sign.position.set(30,40,130);
    sign.updateMatrixWorld();
    assert.equal(pickFurniture(ray,[],[disc],[sign]).tableId,721);
    sign.visible=false;
    assert.equal(pickFurniture(ray,[],[disc],[sign]).tableId,565);
});

test('only a known selectable or selected table can send a toggle and state stays host-owned',()=>{
    const sent=[],messages=[];
    let actions;
    const viewer=attachViewer({},m=>sent.push(m),(_,layout,c)=>{
        actions=c;
        return {state(){},dispose(){}};
    },text=>messages.push(text));
    const packet={type:'layout',version:1,availableTableIds:[23,50],selectedTableIds:[],
        layout:{sections:[{name:'Dining',clientKey:'section:6'}],
            tables:[{tableId:23,sectionId:6,guestCapacity:4,label:'A'}]}};
    viewer.receive(packet);
    actions.toggleTable(23);
    actions.rendered();
    for(const id of [50,0,'23',23])actions.toggleTable(id);
    assert.equal(actions.tableStatus(23),'available');
    viewer.receive({type:'state',selectedTableIds:[23],availableTableIds:[]});
    assert.equal(actions.tableStatus(23),'selected');
    actions.toggleTable(23);
    viewer.receive({type:'state',availableTableIds:[],selectedTableIds:[]});
    actions.toggleTable(23);
    assert.equal(messages.at(-1),'Dining · Table A · 4 guests · Unavailable');
    const previous=actions;
    viewer.receive({...packet,layout:{}});
    actions.rendered();
    previous.toggleTable(23);
    actions.toggleTable(23);
    assert.deepEqual(sent,[{type:'rendered'},{type:'toggleTable',tableId:23},
        {type:'toggleTable',tableId:23},{type:'rendered'}]);
});
