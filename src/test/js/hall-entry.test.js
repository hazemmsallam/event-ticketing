import test from 'node:test';
import assert from 'node:assert/strict';
import {initialHallView,planVenue} from '../../../viewer/v1/venue-core.js';
import {insideZone} from '../../../viewer/v1/studio-link.js';
import {hallEntry} from '../../../viewer/v1/stage-guide.js';
import {build} from '../../../viewer/v1/plugins/custom-hall-v1.js';
import * as THREE from '../../../viewer/v1/vendor/three/three.module.min.js';

const poly=points=>points.map(([x,y])=>({x,y}));
const walls=poly([[48,48],[768,48],[768,768],[48,768]]);
const deck=poly([[288,56],[528,56],[528,128],[288,128]]);
function view(outline,stagePoints=[]){
    const viewerData={rendererKey:'custom-hall',rendererVersion:1,hallScene:{outline,height:7}};
    const {plugin,studio}=planVenue({layoutWidth:816,layoutHeight:816,stagePoints,
        sections:[],seats:[],layoutObjects:[{objectType:'SEATING_TIERS',viewerData}]});
    assert.equal(plugin,'custom-hall');
    const entry=initialHallView(studio,studio.hallScene);
    assert.ok(insideZone(outline,entry));
    assert.ok(!insideZone(stagePoints,entry));
    return entry;
}

test('Inside starts behind the audience within the physical walls on all four orientations',()=>{
    // The builder leaves 48px margins. A 32px canvas inset starts 16px outside.
    const turn=({x,y})=>({x:816-y,y:x});
    let stage=deck,expected={x:408,y:736};
    for(let i=0;i<4;i++){
        const entry=view(walls,stage);
        assert.ok(Math.hypot(entry.x-expected.x,entry.y-expected.y)<1e-6);
        assert.ok(insideZone(stage,entry.aim));
        stage=stage.map(turn);expected=turn(expected);
    }
});

test('Inside never jumps across the open side of a concave room',()=>{
    const U=poly([[48,48],[768,48],[768,768],[528,768],[528,360],[288,360],[288,768],[48,768]]);
    assert.equal(view(U,deck).y,328);
    assert.equal(view(U).y,328);
    const C=poly([[48,48],[768,48],[768,320],[288,320],[288,500],[768,500],[768,768],[48,768]]);
    assert.equal(view(C,deck).y,288);
});

test('Inside handles curved walls and an uncentered saved outline without a stage',()=>{
    const round=Array.from({length:64},(_,i)=>({x:408+300*Math.cos(i*Math.PI/32),y:408+300*Math.sin(i*Math.PI/32)}));
    assert.equal(view(round).y,676);
    const small=poly([[100,300],[300,300],[300,410],[100,410]]);
    assert.equal(view(small).x,200);
});

test('the custom room still has walls around Inside with no sections, surfaces or stage',()=>{
    const root=new THREE.Group(),resources=[];
    build({THREE,root,keep:r=>{resources.push(r);return r;},
        hallScene:{outline:walls,height:7,props:[]}});
    const bounds=new THREE.Box3().setFromObject(root);
    const p=view(walls);
    assert.ok(bounds.containsPoint(new THREE.Vector3(p.x,70,p.y)));
    assert.equal(bounds.max.y,7*24);
    resources.forEach(r=>r.dispose());
});

test('Inside aims at the deck sign of a freestanding stage',()=>{
    const stage=poly([[300,350],[516,350],[516,466],[300,466]]);
    const entry=view(walls,stage);
    assert.deepEqual(entry.aim,{x:408,y:408});
});

test('Inside finds a longer sightline when the recess ends immediately behind an open stage',()=>{
    const room=poly([[48,48],[768,48],[768,714],[497,714],[497,438],[319,438],[319,714],[48,714]]);
    const stage=poly([[288,278],[528,278],[528,398],[288,398]]);
    const entry=view(room,stage);
    assert.ok(Math.hypot(entry.x-entry.aim.x,entry.y-entry.aim.y)>=240);
    for(const point of [...stage,entry.aim])for(let i=1;i<20;i++){
        const t=i/20;
        assert.ok(insideZone(room,{x:entry.x*(1-t)+point.x*t,y:entry.y*(1-t)+point.y*t}));
    }
});

test('the builder camera uses metres, respects obstacles and shortens the 8m fallback in small rooms',()=>{
    const outline=poly([[-4,-4],[4,-4],[4,4],[-4,4]]);
    const target={x:0,y:-2};
    const clear=(x,y)=>!(Math.abs(x)<1&&y>2);
    const entry=hallEntry(outline,target,0,.6,{distance:8,clear});
    assert.ok(insideZone(outline,entry));
    assert.ok(clear(entry.x,entry.y));
    assert.ok(entry.y>target.y);
    assert.deepEqual(entry.aim,target);
});

test('ordinary and arena cameras retain their existing travel distances',()=>{
    const studio={groups:[],W:800,H:500};
    assert.equal(initialHallView(studio).y,468);
    assert.equal(initialHallView({...studio,arena:true}).y,80+(468-80)*.76);
});
