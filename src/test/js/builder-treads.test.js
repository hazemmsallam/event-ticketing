import test from 'node:test';
import assert from 'node:assert/strict';
import {studioFromHall} from '../../../viewer/v1/studio-link.js';
import {builderEdges,layoutSeatingTiers} from '../../../viewer/v1/seating-tiers.js';

test('flat suspended decks lift chairs and tables by section, not by surface name',()=>{
    const points=[{x:0,y:0},{x:200,y:0},{x:200,y:120},{x:0,y:120}];
    const stand={key:'hall-s8',type:'FLAT',steps:0,points,seatIds:[],flatSectionIds:[6],
        hasSeating:true,tiering:{mode:'FLAT',base:96,structure:'SUSPENDED'}};
    const sectionKey='section:6';
    const data={layoutWidth:400,layoutHeight:400,sections:[{clientKey:sectionKey,name:'Dining',points}],
        seats:[{seatId:1,sectionKey,layoutX:80,layoutY:60,layoutWidth:10,layoutHeight:10,rotationDegrees:0}],
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData:{stands:[stand]}},
            {objectType:'TABLE',id:4,label:'T',shape:'CIRCLE',layoutX:35,layoutY:35,layoutWidth:32,layoutDepth:32}]};
    const {groups,layoutGroups}=studioFromHall(data);
    assert.equal(groups.find(g=>g.o.standKey).underside,96-24*.45);
    assert.equal(layoutGroups[0].chairs[0].elevation,96);
    assert.equal(layoutGroups[0].tables[0].elevation,96);
    stand.key='hall-balc-1';
    stand.tiering.structure='SOLID';
    assert.equal(studioFromHall(data).groups.find(g=>g.o.standKey).underside??0,0);
    delete stand.tiering.structure;
    assert.equal(studioFromHall(data).groups.find(g=>g.o.standKey).underside,96-24*.45);
});

// Same 4 cm margin on each side and 65 cm sampling as the builder's boundary().
function ring(unit,turn){
    const inner=7.5*unit,pitch=.95*unit,rows=6;
    const frame={x:12*unit,y:13*unit,inner,pitch,angle:0};
    const arc=(r,reverse)=>{
        const half=Math.PI-.04*unit/r,n=Math.ceil(2*half*r/(.65*unit));
        return Array.from({length:n+1},(_,i)=>{
            const a=turn+half*(2*((reverse?n-i:i)/n)-1);
            return {x:frame.x+r*Math.sin(a),y:frame.y+r*Math.cos(a)};
        });
    };
    const points=[...arc(inner-.04*unit,false),...arc(inner+rows*pitch+.04*unit,true)];
    return {points,frame,rows};
}

test('full ring starts and ends at the real seam, even when it is narrower than sample spacing',()=>{
    for(const unit of [1,24])for(const turn of [0,.51,Math.PI/2,Math.PI,-1.6]){
        const {points,frame,rows}=ring(unit,turn);
        for(const outline of [points,[...points.slice(28),...points.slice(0,28)].reverse()]){
            const edges=builderEdges(outline,frame,rows,[],unit);
            assert.equal(edges?.length,7);
            for(const edge of edges){
                const side=p=>((p.x-frame.x)*Math.cos(turn)-(p.y-frame.y)*Math.sin(turn))/unit;
                assert.ok(side(edge[0])*side(edge.at(-1))<0);
                assert.ok(Math.max(Math.abs(side(edge[0])),Math.abs(side(edge.at(-1))))<.05);
                assert.ok(edge.every(p=>Math.hypot(p.x-frame.x,p.y-frame.y)>=frame.inner-.05*unit));
            }
        }
    }
});

test('ring with a door keeps six seat elevations and does not fall back to per-chair rows',()=>{
    const {points,frame,rows}=ring(24,0);
    const chairs=Array.from({length:rows*4},(_,i)=>{
        const a=.8+i*.18,r=frame.inner+frame.pitch*(Math.floor(i/4)+.5);
        return {x:frame.x+Math.sin(a)*r-4,y:frame.y+Math.cos(a)*r-4,w:8,h:8,rotation:0,rowLabel:'s'+i};
    });
    const g={o:{standKey:'hall-rear',surfaceType:'CURVED_TIERED',source:{steps:rows},x:0,y:0},
        chairs,tables:[],points,entrances:[{type:'door',x:frame.x,y:frame.y+316,r:Math.PI}],
        treadFrame:{...frame,dx:frame.x-points[0].x,dy:frame.y-points[0].y,turn:0}};
    const heights=[0,10,19,28,37,46,55];
    layoutSeatingTiers(g,{mode:'TIERED',setting:'INDOOR',angle:0,heights,base:10,rise:9});
    assert.equal(g.tiers?.length,6);
    assert.deepEqual(g.levels.map(l=>l.seats),[4,4,4,4,4,4]);
    assert.deepEqual(chairs.map(s=>s.elevation),heights.slice(1).flatMap(h=>[h,h,h,h]));
});

test('a ray crossing two separate bands cannot be treated as one solid tread',()=>{
    const points=[[0,0],[10,0],[10,2],[3,2],[3,4],[10,4],[10,6],[0,6]].map(([x,y])=>({x,y}));
    assert.equal(builderEdges(points,{x:0,y:0,angle:0,inner:0,pitch:1},6,[],1),null);
});

test('clipping the front rows does not renumber the remaining curved steps',()=>{
    const at=(r,a)=>({x:300+Math.sin(a)*r,y:120+Math.cos(a)*r});
    const points=[at(148,-.4),at(148,.4),at(196,.4),at(196,-.4)];
    const tiering={mode:'TIERED',setting:'INDOOR',base:10,rise:9,angle:0};
    const stand={key:'hall-rear-2',type:'CURVED_TIERED',steps:4,points,seatIds:[1,2],tiering};
    const ref={dx:300-points[0].x,dy:120-points[0].y,inner:100,pitch:24,turn:0};
    const hallScene={treadFrames:{[stand.key]:ref}};
    const seats=[160,184].map((r,i)=>({seatId:i+1,sectionKey:'s',layoutWidth:8,layoutHeight:8,
        layoutX:296,layoutY:120+r-4,rotationDegrees:0,rowLabel:'R'+i}));
    const {groups}=studioFromHall({layoutWidth:600,layoutHeight:500,seats,sections:[{name:'A',clientKey:'s',points}],
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData:{stands:[stand],hallScene}}]});
    const g=groups.find(g=>g.o.standKey===stand.key);
    assert.deepEqual(g.levels.map(l=>l.seats),[0,0,1,1]);
    assert.deepEqual(g.chairs.map(s=>s.elevation),[28,37]);
});
test('rounded directions do not create towers or merge conventional non-builder blocks',()=>{
    function heights(key){
        const chairs=[10,16,33,39].map((y,i)=>({x:i*20,y,w:8,h:8,rowLabel:'zone'+i,rotation:0}));
        const g={o:{standKey:key,surfaceType:'TIERED',x:0,y:0,w:100,h:60},chairs,tables:[],points:[]};
        layoutSeatingTiers(g,{mode:'TIERED',setting:'INDOOR',angle:0,base:10,rise:9});
        return chairs.map(s=>s.elevation);
    }
    assert.deepEqual(heights('hall-rear'),[10,10,19,19]);
    assert.deepEqual(heights('unrelated'),[10,19,28,37]);
});
test('a rear door leaves an opening while neighbouring steps retain their full depth',()=>{
    const points=[{x:-5,y:0},{x:5,y:0},{x:5,y:6},{x:-5,y:6}];
    const frame={x:0,y:0,angle:0,inner:0,pitch:1};
    const edges=builderEdges(points,frame,6,[{type:'door',x:0,y:5.88,r:Math.PI}],1);
    const rear=edges.at(-1);
    assert.ok(rear.some(p=>Math.abs(p.x)<.1&&p.y<3.6));
    assert.ok(rear.some(p=>p.x>3&&p.y===6));
});
