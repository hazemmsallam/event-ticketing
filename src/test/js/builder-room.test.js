import test from 'node:test';
import assert from 'node:assert/strict';
import {studioFromHall,rotate} from '../../../viewer/v1/studio-link.js';
import {buildBalconies} from '../../../viewer/v1/amman-theatre.js';

function room(stand,seats=[],stagePoints=[]){
    const outline=[{x:0,y:0},{x:600,y:0},{x:600,y:500},{x:0,y:500}];
    const viewerData={rendererKey:'custom-hall',rendererVersion:1,hallScene:{outline},stands:[stand]};
    return studioFromHall({layoutWidth:600,layoutHeight:500,seats,stagePoints,
        sections:[{name:'A',clientKey:'s',points:stand.points,bookingMode:'SEATED'}],
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData}]});
}
const points=[{x:10,y:100},{x:510,y:100},{x:510,y:172},{x:10,y:172}];
const tiering={setting:'INDOOR',mode:'TIERED',base:90,rise:8,angle:0};

test('flat seating stays assigned to the section without an empty platform overlay',()=>{
    const stand={key:'hall-floor',type:'FLAT',points,hasSeating:true,seatIds:[],tiering:{mode:'FLAT'}};
    const result=room(stand);
    assert.equal(result.groups.find(g=>g.o.standKey).o.surfaceUse,'SEATED');
    assert.equal(result.hallScene.outline.length,4);
});
test('the stage follows the back edge without moving the deck',()=>{
    const stand={key:'hall-floor',type:'FLAT',points,seatIds:[],tiering:{mode:'FLAT'}};
    for(const degrees of [-90,45,90,180]){
        const angle=degrees*Math.PI/180,c=Math.cos(angle),s=Math.sin(angle);
        const stage=points.map(({x,y})=>({x:300+(x-260)*c-(y-136)*s,y:250+(x-260)*s+(y-136)*c}));
        const g=room(stand,[],stage).groups.find(g=>g.o.kind==='stage');
        assert.ok(Math.abs(g.o.angle-degrees)<1e-6);
        g.path.forEach(({x,y},i)=>{
            const p=rotate(g.o,x,y);
            assert.ok(Math.hypot(p.x-stage[i].x,p.y-stage[i].y)<1e-6);
        });
    }
});
test('an open builder stage carries the sign flat on the main deck after saving',()=>{
    const stand={key:'hall-floor',type:'FLAT',points,seatIds:[],tiering:{mode:'FLAT'}};
    const deck=[[-120,-60],[120,-60],[120,60],[-120,60]];
    const runway=[...deck.slice(0,3),[30,60],[30,160],[-30,160],[-30,60],deck[3]];
    const disc=Array.from({length:64},(_,i)=>[100*Math.sin(i*Math.PI/32),100*Math.cos(i*Math.PI/32)]);
    for(const shape of [deck,runway,disc]){
        const stage=shape.map(([u,v])=>({x:300-v,y:250+u}));
        const {o}=room(stand,[],stage).groups.find(g=>g.o.kind==='stage');
        assert.ok(o.deckSign);
        assert.ok(Math.hypot(o.deckSign.centre.x-300,o.deckSign.centre.y-250)<1e-6);
        assert.ok(o.deckSign.width<=240&&o.deckSign.height<=120);
    }
    // Older generic stages have no builder outline or docking semantics.
    const ordinary=studioFromHall({layoutWidth:600,layoutHeight:500,seats:[],sections:[],layoutObjects:[],
        stagePoints:deck.map(([x,y])=>({x:x+300,y:y+250}))});
    assert.equal(ordinary.groups[0].o.deckSign,undefined);
});
test('side walls, recessed walls and corners retain their upright stage screen',()=>{
    const stand={key:'hall-floor',type:'FLAT',points,seatIds:[],tiering:{mode:'FLAT'}};
    const corner=.3*24/Math.SQRT2;
    for(const shape of [
        [[8.4,370],[8.4,130],[130,130],[130,370]],
        [[100,104.4],[500,104.4],[500,224.4],[100,224.4]],
        [[corner,210+corner],[210+corner,corner],[290+corner,80+corner],[80+corner,290+corner]]
    ]){
        const {o}=room(stand,[],shape.map(([x,y])=>({x,y}))).groups.find(g=>g.o.kind==='stage');
        assert.equal(o.deckSign,undefined);
    }
});
test('the builder balcony leaves clear space below the slab',()=>{
    for(const key of ['hall-balc','hall-balc-2']){
        const stand={key,type:'TIERED',steps:3,points,seatIds:[],tiering};
        const {groups}=room(stand);
        const mesh=buildBalconies(groups);
        mesh.geometry.computeBoundingBox();
        assert.ok(Math.abs(mesh.geometry.boundingBox.min.y-79.2)<.001);
        mesh.geometry.dispose();mesh.material.dispose();
    }
});
test('unevenly sampled curved surfaces use continuous rows at every orientation',()=>{
    for(const angle of [0,Math.PI/2,Math.PI,-Math.PI/2]){
        const at=(r,a)=>({x:300+r*Math.sin(a+angle),y:250+r*Math.cos(a+angle)});
        const arc=(r,n)=>Array.from({length:n+1},(_,i)=>at(r,i/n-0.5));
        const seats=[112,136,160].flatMap((r,row)=>[-.3,0,.3].map((a,col)=>{
            const p=at(r,a);
            return {seatId:row*3+col+1,sectionKey:'s',rowLabel:'R'+row,layoutWidth:8,layoutHeight:8,
                layoutX:p.x-4,layoutY:p.y-4,rotationDegrees:Math.round((a+angle)*180/Math.PI)};
        }));
        const stand={key:'hall-rear',type:'CURVED_TIERED',steps:3,points:[...arc(100,10),...arc(172,17).reverse()],
            seatIds:seats.map(s=>s.seatId),tiering};
        const g=room(stand,seats).groups.find(g=>g.o.standKey);
        assert.equal(g.tiers.length,3);
        assert.equal(g.balcony.edges.length,4);
        assert.deepEqual(g.levels.map(l=>l.seats),[3,3,3]);
        assert.deepEqual(g.chairs.map(c=>c.rotation),seats.map(s=>s.rotationDegrees));
    }
});
