import test from 'node:test';
import assert from 'node:assert/strict';
import * as T from '../../../viewer/v1/vendor/three/three.module.min.js';
import {addSpots,finishLayout,finishRoom} from '../../../viewer/v1/plugins/finishes-v1.js';
import {paintSeatBatch,pickFurniture,tableTarget,loadPlugin} from '../../../viewer/v1/venue-core.js';

const base={chair:'velvet',frame:'gold',table:'satin',cloth:'#eeddaa',upholstery:'#880044',
    flowers:false,candles:false,settings:false};
const spot={x:0,y:1,z:6,tx:2,ty:4,tz:.75,power:83,angle:32,temp:3200};
const keep=x=>x;

test('spotlights match between metres and layout pixels, with just one dynamic shadow',()=>{
    function rig(scale){
        const root=new T.Group();
        const pos={...spot,y:spot.y*scale,tx:spot.tx*scale,ty:spot.ty*scale};
        addSpots(T,root,[pos,{...pos,power:0},{...pos,power:22,temp:6500}],scale,keep);
        const lights=root.children.filter(c=>c.isSpotLight);
        assert.equal(lights.length,2);
        assert.equal(lights.filter(l=>l.castShadow).length,1);
        assert.ok(lights[0].color.b<lights[1].color.b);
        return lights[0];
    }
    const studio=rig(1),mobile=rig(24);
    assert.deepEqual(mobile.position.toArray(),[0,144,24]);
    assert.deepEqual(mobile.target.position.toArray(),[48,18,96]);
    assert.ok(Math.abs(mobile.intensity/24**2-studio.intensity)<1e-8);
    assert.equal(mobile.angle,Math.PI*32/360);
});

test('mobile uses section, individual chair and table IDs and retains picking through LOD and selection',async()=>{
    assert.equal((await loadPlugin('custom-hall')).finishLayout,finishLayout);
    const finishes={base,sections:{Gallery:{...base,upholstery:'#226633'}},
        tables:{'table:71':{...base,cloth:'#771166'}},
        seats:{A2:{...base,chair:'weave',upholstery:'#111177'}},lights:[spot]};
    const root=new T.Scene(),targets=[],blockers=[],chairs=new Map(),tableSurfaces=[];
    const owner={name:'Gallery',manual:[{source:{id:71,objectHeight:18}}]};
    const furniture=[1,2,3].map(i=>({
        owner:i===3?{name:'Other'}:owner,p:{x:i*20,y:10},angle:0,
        t:{seatId:i,label:'A'+i,w:8,h:8,rowLabel:'table:1'}
    }));
    furniture.push({owner,p:{x:30,y:40},angle:0,depth:28,t:{label:'table:1',w:28,shape:'CIRCLE',tableId:71}});
    const detail=finishLayout({THREE:T,root,keep,finishes,furniture,chairs,targets,blockers,tableSurfaces,
        cylinder:new T.CylinderGeometry(.5,.5,1),tableTarget,label:()=>({userData:{}}),contact(){}});
    assert.deepEqual(tableSurfaces[0].ids,[71]);
    assert.equal(tableSurfaces[0].tints[0].getHexString(),'771166');
    const tint=id=>{
        const mesh=targets.find(m=>!m.userData.frame&&m.userData.ids.includes(id));
        const c=new T.Color();mesh.getColorAt(mesh.userData.ids.indexOf(id),c);
        return c.getHexString();
    };
    const paint=status=>targets.forEach(m=>paintSeatBatch(m,{status},chairs,new T.Color(),null));
    const pick=(x,z)=>pickFurniture(new T.Raycaster(new T.Vector3(x,88,z),new T.Vector3(0,-1,0)),targets,blockers,[]);
    const count=targets[0].geometry.attributes.position.count;
    for(const y of [1200,15]){
        detail({position:{y}},.001);
        assert.equal(targets[0].geometry.attributes.position.count===count,y===15);
        assert.equal(pick(40,10).seatId,2);
        assert.equal(pick(30,40).tableId,71);
        paint(id=>id===1?'selected':'unavailable');
        assert.deepEqual([tint(1),tint(2)],['ff831e','868686']);
        paint(()=>'available');
        assert.deepEqual([tint(1),tint(2),tint(3)],['226633','111177','880044']);
    }
});

test('frame and cloth batches share resources across independently coloured objects',()=>{
    const root=new T.Group(),targets=[],tableSurfaces=[];
    const p={x:0,y:0,z:0,angle:0,width:.44,shape:'armchair',finish:base};
    const tables=[{...p,w:2.2,d:1,h:.75,round:false,guests:[],id:11}];
    const seats=[p,{...p,x:.6,finish:{...base,upholstery:'#abcdef'}}];
    finishRoom({THREE:T,root,scale:1,seats,tables,targets,tableSurfaces,keep});
    assert.equal(targets.length,2);
    assert.equal(targets[0].count,2);
    assert.equal(root.children.length,3);
    const box=new T.Box3().setFromObject(tableSurfaces[0].mesh);
    assert.ok(Math.abs(box.max.y-.75)<.001);
});
