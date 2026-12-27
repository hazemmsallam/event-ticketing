import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {studioFromHall,rotate,insideZone} from '../../../viewer/v1/studio-link.js';

const file=readFileSync(new URL('./fixtures/arena-5403.json',import.meta.url));
const layout=JSON.parse(file);
const {layoutWidth:W,layoutHeight:H,sections,seats,layoutObjects,stagePoints}=layout;
const lounges=sections.find(s=>s.name==='Lounges');
const stage={name:'Stage',points:stagePoints};
const tables=layoutObjects.filter(o=>o.objectType==='TABLE');

function integer(n,min,max,field){
    assert.ok(Number.isInteger(n)&&n>=min&&n<=max,field+' out of range: '+n);
}

// As in V2, outlines must have clearance even at a shared vertex. Checking
// edges as well as containment matters for the concave Golden Circle cutout.
function meet(a,b,c,d){
    const cross=(p,q,r)=>(q.x-p.x)*(r.y-p.y)-(q.y-p.y)*(r.x-p.x);
    return Math.max(a.x,b.x)>=Math.min(c.x,d.x)&&Math.min(a.x,b.x)<=Math.max(c.x,d.x)&&
        Math.max(a.y,b.y)>=Math.min(c.y,d.y)&&Math.min(a.y,b.y)<=Math.max(c.y,d.y)&&
        cross(a,b,c)*cross(a,b,d)<=0&&cross(c,d,a)*cross(c,d,b)<=0;
}

function touching(a,b){
    return a.some((p,i)=>b.some((q,j)=>meet(p,a[(i+1)%a.length],q,b[(j+1)%b.length])));
}

function disjoint(a,b){
    assert.ok(!touching(a.points,b.points)&&!insideZone(a.points,b.points[0])&&!insideZone(b.points,a.points[0]),
        a.name+' overlaps or touches '+b.name);
}

function inRoom({name,points}){
    for(const {x,y} of points){
        assert.ok(x>=0&&x<=W&&y>=0&&y<=H,name+' is clipped at '+x+', '+y);
    }
}

function footprint(item){
    const {layoutX:x,layoutY:y,layoutWidth:w,rotationDegrees:angle}=item;
    const h=item.layoutDepth??item.layoutHeight;
    const vertices=item.shape==='CIRCLE'?
        Array.from({length:32},(_,i)=>[w*(1+Math.cos(i*Math.PI/16))/2,h*(1+Math.sin(i*Math.PI/16))/2]):
        [[0,0],[w,0],[w,h],[0,h]];
    return {name:item.label,points:vertices.map(([u,v])=>rotate({x,y,w,h,angle},u,v))};
}

test('5403 is a portable V1 hall with 752 numbered seats and two standing zones',()=>{
    assert.equal(layout.schema,'event-ticketing.hall-layout');
    assert.equal(layout.schemaVersion,1);
    assert.ok(file.length<=5*1024*1024);
    integer(W,320,12000,'width');
    integer(H,240,12000,'height');
    assert.match(layout.venueStyle,/^(GOLD|ROSE|NIGHT)-(GOLD|SILVER)$/);
    assert.equal(sections.length,5);
    assert.equal(new Set(sections.map(s=>s.clientKey)).size,5);
    assert.equal(seats.length,752);
    assert.equal(new Set(seats.map(s=>s.label.toUpperCase())).size,seats.length);
    const seated=sections.filter(s=>s.bookingMode==='SEATED');
    assert.deepEqual(seated.map(s=>s.name).sort(),['Lounges','VIP North','VIP South']);
    for(const section of seated)assert.equal(section.capacity,null);
    const standing=sections.filter(s=>s.bookingMode==='GENERAL_ADMISSION');
    assert.deepEqual(Object.fromEntries(standing.map(s=>[s.name,s.capacity])),
        {'General Admission':1000,'Golden Circle':350});
    for(const section of sections){
        assert.ok(section.clientKey.trim());
        assert.match(section.color,/^#[a-f0-9]{6}$/i);
    }
    assert.equal(layoutObjects.length,54);
    assert.equal(tables.length,46);
    assert.equal(layoutObjects.filter(o=>o.objectType==='SCREEN'&&o.label==='BOOTH').length,6);
    assert.ok(!layoutObjects.some(o=>o.label==='STAND'));
    assert.equal(layoutObjects.filter(o=>o.objectType==='ENTRANCE').length,2);
});

test('5403 stage extends into the Golden Circle notch without touching any section',()=>{
    const zones=[stage,...sections];
    for(const [i,zone] of zones.entries()){
        const {name,points}=zone,n=points.length;
        integer(n,3,zone===stage?512:2000,name+' vertices');
        assert.equal(new Set(points.map(p=>p.x+','+p.y)).size,n,name+' has repeated vertices');
        inRoom(zone);
        for(let a=0;a<n;a++)for(let b=a+2;b<n;b++){
            if(a===0&&b===n-1)continue;
            assert.ok(!meet(points[a],points[a+1],points[b],points[(b+1)%n]),name+' crosses itself');
        }
        for(const other of zones.slice(0,i))disjoint(zone,other);
    }
    const golden=sections.find(s=>s.name==='Golden Circle').points;
    const tip=stagePoints.reduce((a,b)=>a.x>b.x?a:b);
    assert.ok(tip.x>Math.min(...golden.map(p=>p.x))&&tip.x<Math.max(...golden.map(p=>p.x)));
    assert.ok(tip.y>Math.min(...golden.map(p=>p.y))&&tip.y<Math.max(...golden.map(p=>p.y)));
});

test('5403 lighting faces the audience without moving the stage outline',()=>{
    const {arena,groups}=studioFromHall({...layout,seats:seats.map((s,i)=>({...s,seatId:i+1}))});
    assert.equal(arena,true);
    const rig=groups.find(g=>g.o.kind==='stage');
    assert.equal(rig.o.angle,-90);
    assert.equal(rig.path.length,stagePoints.length);
    rig.path.forEach(({x,y},i)=>{
        const p=rotate(rig.o,x,y);
        assert.ok(Math.hypot(p.x-stagePoints[i].x,p.y-stagePoints[i].y)<1e-6);
    });
});

test('5403 rotated assets fit the hall and furniture fits its assigned section',()=>{
    for(const item of [...seats,...layoutObjects]){
        const {label,objectType:type}=item;
        integer(item.rotationDegrees,-180,180,label+' rotation');
        integer(item.layoutX,0,W,label+' x');
        integer(item.layoutY,0,H,label+' y');
        if(type){
            integer(item.layoutWidth,20,600,label+' width');
            integer(item.layoutDepth,20,600,label+' depth');
            integer(item.objectHeight,6,300,label+' height');
            integer(item.layoutZ,0,400,label+' elevation');
            assert.ok(type==='TABLE'?['CIRCLE','SQUARE','RECTANGLE'].includes(item.shape):item.shape==='RECTANGLE');
            if(item.shape!=='RECTANGLE')assert.equal(item.layoutDepth,item.layoutWidth);
        }else{
            integer(item.layoutWidth,4,120,label+' width');
            integer(item.layoutHeight,4,120,label+' height');
            integer(item.rowIndex,1,100_000,label+' row');
            const section=sections.find(s=>s.clientKey===item.sectionKey);
            assert.equal(section?.bookingMode,'SEATED');
            assert.equal(item.sectionName,section.name);
            integer(item.rowLabel.length,1,8,label+' row label length');
            integer(label.length,1,16,label+' label length');
        }
        inRoom(footprint(item));
    }
    for(const section of sections){
        const furniture=seats.filter(s=>s.sectionKey===section.clientKey).map(footprint);
        if(section===lounges)furniture.push(...tables.map(footprint));
        for(const [i,item] of furniture.entries()){
            assert.ok(insideZone(section.points,item.points[0])&&!touching(section.points,item.points),
                item.name+' extends outside '+section.name);
            for(let j=0;j<i;j++)disjoint(item,furniture[j]);
        }
    }
});

test('5403 booths and entrances leave the stage and all five zones clear',()=>{
    const decorations=layoutObjects.filter(o=>o.objectType!=='TABLE').map(footprint);
    for(const [i,item] of decorations.entries()){
        disjoint(item,stage);
        for(let j=0;j<i;j++)disjoint(item,decorations[j]);
        for(const section of sections)disjoint(item,section);
    }
});

test('5403 VIP seats form three separated 5 × 18 blocks facing inward on each side',()=>{
    const rowIndices=new Set(seats.filter(s=>s.sectionKey===lounges.clientKey).map(s=>s.rowIndex));
    for(const [key,prefix,rotation] of [['vip-n','N',180],['vip-s','S',0]]){
        const side=seats.filter(s=>s.sectionKey===key);
        assert.equal(side.length,270);
        const columns=new Map();
        let lastY;
        for(const letter of 'ABCDE'){
            let rowY,lastX;
            for(let block=1;block<=3;block++){
                const label=prefix+block+'-'+letter;
                const row=side.filter(s=>s.rowLabel===label).sort((a,b)=>a.layoutX-b.layoutX);
                assert.equal(row.length,18,label);
                const {rowIndex,layoutY}=row[0];
                assert.ok(!rowIndices.has(rowIndex),'reused row index for '+label);
                rowIndices.add(rowIndex);
                rowY??=layoutY;
                for(const [i,seat] of row.entries()){
                    assert.equal(seat.label,label+'-'+(i+1));
                    assert.equal(seat.seatNumber,i+1);
                    assert.equal(seat.rowIndex,rowIndex);
                    assert.equal(seat.rotationDegrees,rotation);
                    assert.equal(seat.layoutY,rowY);
                    assert.equal(seat.layoutWidth,20);
                    assert.equal(seat.layoutHeight,20);
                    const column=block+'-'+seat.seatNumber;
                    if(letter==='A')columns.set(column,seat.layoutX);
                    else assert.equal(seat.layoutX,columns.get(column),'offset column at '+seat.label);
                    if(i>0)assert.equal(seat.layoutX-lastX,24);
                    else if(block>1)assert.ok(seat.layoutX-lastX>48,'missing aisle before '+label);
                    lastX=seat.layoutX;
                }
            }
            if(lastY!==undefined)assert.equal(rowY-lastY,prefix==='N'?-36:36);
            lastY=rowY;
        }
    }
});

test('5403 viewer raises each VIP row away from the audience floor and preserves both aisles',()=>{
    const {groups}=studioFromHall({...layout,seats:seats.map((s,i)=>({...s,seatId:i+1}))});
    const raised=groups.filter(g=>g.tiers?.length);
    assert.equal(raised.length,2);
    for(const {o,chairs,tiers,points} of raised){
        const front=o.source.clientKey==='vip-n'?1:-1;
        const heights=[...new Set(tiers.map(t=>t.height))].sort((a,b)=>a-b);
        assert.equal(heights.length,5);
        assert.ok(heights[0]>0);
        for(const [level,height] of heights.entries()){
            const blocks=tiers.filter(t=>t.height===height).sort((a,b)=>a.x-b.x);
            assert.equal(blocks.length,3);
            for(const [i,tier] of blocks.entries()){
                const {x,z,width,depth}=tier;
                assert.equal(tier.front,front);
                const left=x-width/2,right=x+width/2;
                if(i)assert.ok(left>blocks[i-1].x+blocks[i-1].width/2,'tier covers an aisle');
                for(const u of [left,right])for(const v of [z-depth/2,z+depth/2]){
                    assert.ok(insideZone(points,{x:u,y:v}),'tier extends outside VIP');
                }
                const row=chairs.filter(s=>o.y+s.y+s.h/2===z&&o.x+s.x>=left&&o.x+s.x+s.w<=right);
                assert.equal(row.length,18);
                for(const seat of row){
                    assert.equal(seat.elevation,height);
                    assert.ok(seat.rowLabel.endsWith('-'+'ABCDE'[level]));
                }
            }
        }
    }
});

test('5403 viewer retains 540 VIP seat IDs and 212 lounge IDs at 14 six-seat and 32 four-seat tables',()=>{
    // The server assigns IDs on import. Use sparse IDs and a different order
    // to catch accidental dependence on list position or table number.
    const withIds=seats.map((s,i)=>({...s,seatId:1000+i*13}));
    const byId=new Map(withIds.map(s=>[s.seatId,s]));
    const {groups}=studioFromHall({...layout,seats:withIds.slice().reverse()});
    const lounge=groups.find(g=>g.o.source?.clientKey===lounges.clientKey);
    assert.equal(lounge.chairs.length,212);
    assert.equal(lounge.tables.length,46);
    assert.equal(lounge.o.loose.length,0);
    for(const group of groups.filter(g=>g!==lounge)){
        assert.equal(group.tables.length,0);
        const key=group.o.source?.clientKey;
        const vip=key==='vip-n'||key==='vip-s';
        assert.equal(group.chairs.length,vip?270:0);
        for(const chair of group.chairs){
            const source=byId.get(chair.seatId);
            assert.ok(source,'unknown or repeated VIP seat ID');
            byId.delete(chair.seatId);
            assert.equal(source.sectionKey,key);
            assert.equal(chair.label,source.label);
            assert.equal(chair.rowLabel,source.rowLabel);
            assert.equal(chair.x+group.o.x,source.layoutX);
            assert.equal(chair.y+group.o.y,source.layoutY);
            assert.equal(chair.rotation,source.rotationDegrees);
        }
    }
    const expected=new Map();
    for(const [prefix,count,chairs] of [['A',14,6],['B',32,4]]){
        for(let n=1;n<=count;n++)expected.set(prefix+n,chairs);
    }
    for(const table of lounge.tables){
        const count=expected.get(table.display);
        assert.ok(count,'unexpected or duplicate table '+table.display);
        expected.delete(table.display);
        const members=lounge.chairs.filter(c=>c.rowLabel===table.label);
        assert.equal(members.length,count,table.display);
        const numbers=new Set();
        for(const chair of members){
            const source=byId.get(chair.seatId);
            assert.ok(source,'unknown or repeated seat ID');
            byId.delete(chair.seatId);
            integer(source.seatNumber,1,count,source.label);
            numbers.add(source.seatNumber);
            assert.equal(source.rowLabel,table.display);
            assert.equal(chair.label,source.label);
            assert.equal(chair.label,table.display+'-'+source.seatNumber);
            assert.equal(chair.x+lounge.o.x,source.layoutX);
            assert.equal(chair.y+lounge.o.y,source.layoutY);
        }
        assert.equal(numbers.size,count);
    }
    assert.equal(expected.size,0);
    assert.equal(byId.size,0);
});
