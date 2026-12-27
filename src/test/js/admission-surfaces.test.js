import test from 'node:test';
import assert from 'node:assert/strict';
import * as T from '../../../viewer/v1/vendor/three/three.module.min.js';
import {studioFromHall,insideZone} from '../../../viewer/v1/studio-link.js';
import {admissionPanels} from '../../../viewer/v1/seating-tiers.js';
import {sectionAt,pickFurniture} from '../../../viewer/v1/studio-camera.js';

const box=(x,y,w,h)=>[{x,y},{x:x+w,y},{x:x+w,y:y+h},{x,y:y+h}];
function hall(zones,outline=box(0,0,300,160),flat=false){
    const sections=zones.map((points,i)=>({name:'GA',clientKey:'section:'+(31+i),points,
        color:['#339900','#4488dd','#bb2244'][i]}));
    const stand={key:'terrace',name:'Upper',points:outline,steps:flat?0:4,seatIds:[],
        type:flat?'FLAT':'TIERED',admissionSectionIds:zones.map((_,i)=>31+i),
        tiering:flat?{mode:'FLAT'}:{mode:'TIERED',setting:'INDOOR',angle:0,base:10,rise:10,heights:{3:36}}};
    return {layoutWidth:500,layoutHeight:320,seats:[],sections,
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData:{stands:[stand]}}]};
}

function preview(layout){
    const before=structuredClone(layout);
    const {groups,layoutGroups}=studioFromHall(layout);
    assert.equal(groups.length,1);
    const [platform]=groups;
    assert.deepEqual(platform.admissionZones,layoutGroups);
    assert.equal(platform.chairs.length,0);
    assert.ok(layoutGroups.every(g=>!g.tiers));
    const zones=platform.admissionZones.map(section=>({section,points:section.points,color:section.o.color}));
    const panels=admissionPanels(T,platform,zones,x=>x);
    assert.equal(panels.length,zones.length);
    for(const {zone,anchor,mesh} of panels){
        assert.ok(insideZone(zone.points,anchor));
        assert.equal(sectionAt(layoutGroups,anchor),zone.section);
        assert.equal(mesh.material.color.getHexString(),zone.color.slice(1));
        mesh.userData.section=zone.section;
    }
    assert.deepEqual(layout,before);
    const hit=(x,z)=>pickFurniture(new T.Raycaster(new T.Vector3(x,120,z),new T.Vector3(0,-1,0)),
        [],panels.map(p=>p.mesh),[]);
    return {hit,panels,platform};
}

test('front and rear GA areas inherit a continuous staircase, including custom heights',()=>{
    const {hit,panels,platform}=preview(hall([box(0,0,300,80),box(0,80,300,80)]));
    assert.deepEqual(platform.tiers.map(t=>t.height),[10,20,36,40]);
    assert.deepEqual(panels.map(p=>p.top),[20,40]);
    assert.equal(hit(50,75).section.o.source.clientKey,'section:31');
    const upper=hit(50,85);
    assert.equal(upper.section.o.source.clientKey,'section:32');
    assert.equal(Math.floor(upper.point.y),36);
});

test('a vertical split keeps independent hit targets and an unassigned aisle',()=>{
    const zones=[box(0,0,95,160),box(105,0,95,160),box(200,0,100,160)];
    for(const flat of [false,true]){
        const {panels,hit}=preview(hall(zones,undefined,flat));
        assert.deepEqual(panels.map(p=>p.top),Array(3).fill(flat?0:40));
        assert.equal(hit(100,20).section,undefined);
        for(const [i,x] of [50,150,250].entries()){
            const target=hit(x,141);
            assert.equal(target.section.o.source.clientKey,'section:'+(31+i));
            assert.equal(Math.floor(target.point.y),flat?0:40);
        }
    }
});

test('a concave split preserves the notch and follows the sampled curved platform',()=>{
    const edge=y=>Array.from({length:7},(_,i)=>({x:50*i,y:y+(i-3)**2}));
    const outline=[...edge(0),...edge(160).reverse()];
    const left=[{x:0,y:10},{x:190,y:10},{x:190,y:40},{x:50,y:40},
        {x:50,y:110},{x:190,y:110},{x:190,y:150},{x:0,y:150}];
    const {hit}=preview(hall([left,box(50,40,140,70)],outline));
    assert.equal(hit(100,65).section.o.source.clientKey,'section:32');
    assert.equal(hit(27,65).section.o.source.clientKey,'section:31');
    assert.equal(hit(220,50).section,undefined);
    assert.equal(Math.floor(hit(10,44).point.y),10);
    assert.equal(Math.floor(hit(150,44).point.y),20);
});

test('a single partial GA shares the four physical levels with numbered chairs',()=>{
    const layout=hall([box(0,0,120,160)]);
    layout.sections.push({clientKey:'section:32',name:'Seats',points:box(135,0,165,160),color:'#336699'});
    layout.seats=[10,145].map((y,i)=>({seatId:70+i,sectionKey:'section:32',layoutX:170,layoutY:y,
        label:'A'+i,rowLabel:'A'+i,layoutWidth:10,layoutHeight:10,rotationDegrees:0}));
    layout.layoutObjects[0].viewerData.stands[0].seatIds=[70,71];
    const {groups,layoutGroups}=studioFromHall(layout);
    assert.equal(groups.length,1);
    assert.equal(groups[0].admissionZones.length,1);
    assert.equal(groups[0].admissionTreads.heights.length,4);
    assert.deepEqual(layoutGroups.find(g=>g.chairs.length).chairs.map(c=>c.elevation),[10,40]);
});
