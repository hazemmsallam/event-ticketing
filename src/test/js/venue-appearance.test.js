import test from 'node:test';
import assert from 'node:assert/strict';
import * as T from '../../../viewer/v1/vendor/three/three.module.min.js';
import {studioFromHall} from '../../../viewer/v1/studio-link.js';
import {applyVenueLighting,paintSeatBatch,venueAppearance} from '../../../viewer/v1/studio-camera.js';
import {auditoriumShell} from '../../../viewer/v1/auditorium.js';
import {selectionModel} from '../../../viewer/v1/seat-input.js';

test('original and unrecognized settings preserve the saved finishes',()=>{
    const base=venueAppearance('ROSE-SILVER');
    assert.equal(base.palette.carpet,'#743847');
    assert.equal(base.trim,0xc4cad3);
    assert.equal(base.intensity,1);
    assert.deepEqual(venueAppearance('ROSE-SILVER',{finish:'ORIGINAL',trim:'ORIGINAL',
        lighting:'ORIGINAL',upholstery:'SECTION',stage:'ORIGINAL',intensity:100}),base);
    for(const intensity of [49,151,50.5,'70',null]){
        assert.deepEqual(venueAppearance('ROSE-SILVER',{finish:'constructor',trim:'__proto__',
            lighting:[],stage:'toString',upholstery:'#abcdef',intensity}),base);
    }
    assert.deepEqual(venueAppearance(undefined,null),venueAppearance('GOLD-GOLD'));
});

test('changing the fabric and finish leaves auditorium sections, tiers and seat identity intact',()=>{
    const hall={layoutWidth:420,layoutHeight:260,venueStyle:'AUDITORIUM-GOLD',
        sections:[{clientKey:'section:7',name:'Circle',color:'#12aadd'}],
        seats:[{seatId:83,sectionKey:'section:7',layoutWidth:12,layoutHeight:12,layoutX:61,layoutY:130,
            rotationDegrees:14,label:'A1',rowLabel:'A'}],
        layoutObjects:[{objectType:'SEATING_TIERS',viewerData:{sections:{
            'section:7':{mode:'TIERED',base:8,rise:10,angle:0,setting:'INDOOR'}
        }}}]};
    const original=studioFromHall(hall);
    hall.layoutObjects[0].viewerData.appearance={finish:'NIGHT',trim:'SILVER',upholstery:'NAVY'};
    const styled=studioFromHall(hall);
    assert.deepEqual(styled.groups,original.groups);
    assert.equal(styled.venueStyle,'AUDITORIUM-GOLD');
    const look=venueAppearance(styled.venueStyle,styled.appearance);
    assert.equal(look.palette.hue,226);
    assert.equal(look.trim,0xc4cad3);
    assert.equal(look.upholstery,0x254777);
});

test('lighting changes the existing rig once, with a separate key, rim, and matching stage spots',()=>{
    for(const mode of ['ORIGINAL','WARM','COOL','CONCERT']){
        const {lighting}=venueAppearance('GOLD-GOLD',{lighting:mode});
        const scene=new T.Scene();
        const sky=new T.HemisphereLight(0x112233,0x334455,1),key=new T.DirectionalLight(0xcccccc,2);
        const rim=new T.DirectionalLight(0xffaa33,.5),lamp=new T.PointLight(0x776655,18);
        const spot=new T.SpotLight(lighting?.spots[0]??0x4433aa,40);
        key.castShadow=true;
        scene.add(sky,key,rim,lamp,spot);
        const before=scene.children.map(light=>light.color.getHex());
        applyVenueLighting(scene,venueAppearance('GOLD-GOLD'));
        assert.deepEqual(scene.children.map(light=>light.color.getHex()),before);
        applyVenueLighting(scene,venueAppearance('GOLD-GOLD',{lighting:mode,intensity:150}));
        assert.deepEqual(scene.children.map(light=>light.intensity),[1.5,3,.75,27,60]);
        if(mode!=='ORIGINAL'){
            assert.deepEqual(scene.children.map(light=>light.color.getHex()),
                [lighting.sky,lighting.key,lighting.rim,lighting.lamp,lighting.spots[0]]);
            assert.equal(sky.groundColor.getHex(),lighting.ground);
        }else assert.deepEqual(scene.children.map(light=>light.color.getHex()),before);
    }
});

test('seat state takes priority over both customized fabric and frame and restores on release',()=>{
    const mesh=new T.InstancedMesh(new T.BoxGeometry(),new T.MeshStandardMaterial(),3);
    const ids=mesh.userData.ids=[12,77,23];
    const chairs=new Map(ids.map(id=>[id,{color:new T.Color(0x123456)}]));
    const state=selectionModel(ids.map(seatId=>({seatId})));
    const colors=()=>ids.map((_,i)=>{const color=new T.Color();mesh.getColorAt(i,color);return color.getHex();});
    for(const upholstery of ['SECTION','BURGUNDY','NAVY','EMERALD']){
        const look=venueAppearance('NIGHT-SILVER',{upholstery});
        const fabric=upholstery==='SECTION'?null:new T.Color(look.upholstery);
        for(const frame of [true,false]){
            mesh.userData.frame=frame;
            const normal=frame?look.trim:look.upholstery??0x123456;
            state.state({available:[12],selected:[77]});
            paintSeatBatch(mesh,state,chairs,new T.Color(look.trim),fabric);
            assert.deepEqual(colors(),[normal,0xff831e,0x868686]);
            state.state({available:ids,selected:[]});
            paintSeatBatch(mesh,state,chairs,new T.Color(look.trim),fabric);
            assert.deepEqual(colors(),[normal,normal,normal]);
        }
    }
});

test('auditorium curtains and wood change finish without moving the stage or walls',t=>{
    // Only the procedural veneer needs a canvas. All meshes are real Three.js objects.
    const context={fillRect(){},beginPath(){},moveTo(){},bezierCurveTo(){},stroke(){}};
    globalThis.document={createElement:()=>({getContext:()=>context})};
    t.after(()=>{delete globalThis.document;});
    function render(appearance){
        const scene=new T.Scene(),walls=[];
        const shell=auditoriumShell({scene,walls,appearance,groups:[],W:500,H:540,ceiling:200,
            keep:obj=>obj,box:new T.BoxGeometry(),plane:new T.PlaneGeometry(),cylinder:new T.CylinderGeometry(),
            add(){},material:color=>color.isMaterial?color:new T.MeshStandardMaterial({color})});
        const aim=shell.stage([{x:80,y:0},{x:420,y:0},{x:420,y:100},{x:80,y:100}]);
        const curtains=scene.children.filter(o=>o.geometry?.type==='PlaneGeometry'&&o.material.isMeshStandardMaterial);
        return {aim,colors:curtains.map(o=>o.material.color.getHex()),drapes:curtains.map(o=>o.geometry.attributes.position.array),
            walls:walls.map(w=>w.mesh.position.toArray()),wood:walls[0].mesh.children[1].material.color.getHex()};
    }
    const base=render();
    assert.deepEqual(base.colors,[0x252329,0x6a1633,0x6a1633,0x761c3a]);
    assert.deepEqual(render(venueAppearance('AUDITORIUM-GOLD')),base);
    for(const name of ['VELVET','MIDNIGHT','IVORY']){
        const look=venueAppearance('AUDITORIUM-GOLD',{finish:'ROSE',stage:name});
        const styled=render(look);
        const {curtain,legs,header}=look.stage;
        assert.deepEqual(styled.colors,[curtain,legs,legs,header]);
        assert.equal(styled.wood,look.finish.wood);
        assert.deepEqual(styled.walls,base.walls);
        assert.deepEqual(styled.aim,base.aim);
        assert.deepEqual(styled.drapes,base.drapes);
    }
});
