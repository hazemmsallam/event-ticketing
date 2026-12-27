import test from 'node:test';
import assert from 'node:assert/strict';
import * as T from '../../../viewer/v1/vendor/three/three.module.min.js';
import {fitsCanvas,projection,seatClearance,stadiumScreen,toViewport} from '../../../viewer/v1/plugins/stadium-screen-v1.js';

test('mobile YouTube board projects automatically without buttons or map gesture interceptors',async t=>{
    const frames=[],cleanup=[];
    const button=()=>({style:{},addEventListener(){},cloneNode:button,remove(){}});
    globalThis.window={venueSend:m=>frames.push(m),venueScreenInline:true,venueScreenAutoplay:true,
        innerWidth:800,innerHeight:600};
    globalThis.document={createElement:button,addEventListener(){},removeEventListener(){}};
    t.after(()=>{
        for(const item of cleanup)item.dispose();
        delete globalThis.window;
        delete globalThis.document;
    });
    const canvas={parentElement:{append:()=>assert.fail('unexpected video control')},
        addEventListener:()=>assert.fail('unexpected gesture handler'),
        getBoundingClientRect:()=>({left:0,top:0,width:800,height:600})};
    const screen=new T.Mesh(new T.PlaneGeometry(17.7,9.5));
    const camera=new T.PerspectiveCamera(48,4/3,.1,400);
    camera.position.set(0,0,30);
    const ready=Promise.withResolvers();
    const update=stadiumScreen({T,media:{youtubeId:'12345678901',playable:true},
        screens:[screen],renderer:{domElement:canvas},blockers:[],keep:item=>cleanup.push(item),
        request:ready.resolve});
    await ready.promise;
    update(camera);
    assert.equal(frames[0].type,'stadiumFrame');
    assert.equal(frames[0].values.length,8);
    camera.position.z=-30;
    update(camera);
    assert.deepEqual(frames[1].values,Array(8).fill(0));
    camera.position.z=30;
    update(camera);
    assert.deepEqual(frames[2],frames[0]);
});

test('mobile board stays clear of both toolbars even when only one corner crosses',()=>{
    assert.equal(fitsCanvas([.2,0,0,.2,.1,.3,0,0]),true);
    assert.equal(fitsCanvas([.2,-.4,0,.2,.1,.3,0,0]),false);
    assert.equal(fitsCanvas([.2,0,0,.2,.1,.7,0,-.15]),false);
    assert.equal(fitsCanvas([.2,.1,0,.2,.1,.65,0,-.1]),false);
});

test('screen projection tracks all four corners as the camera orbits and rejects its back',()=>{
    const mesh=new T.Mesh(new T.PlaneGeometry(17.7,9.5));
    const camera=new T.PerspectiveCamera(48,1.4,.1,400);
    for(const x of [0,-14,21]){
        camera.position.set(x,7,30);camera.lookAt(0,0,0);
        const [a,b,c,d,e,f,g,h]=projection(T,mesh,camera);
        for(const u of [0,1])for(const v of [0,1]){
            const p=new T.Vector3((u-.5)*17.7,(.5-v)*9.5,0).project(camera);
            assert.ok(Math.abs((p.x+1)/2-(a*u+c*v+e)/(g*u+h*v+1))<1e-6);
            assert.ok(Math.abs((1-p.y)/2-(b*u+d*v+f)/(g*u+h*v+1))<1e-6);
        }
    }
    camera.position.set(0,0,-30);camera.lookAt(0,0,0);
    assert.equal(projection(T,mesh,camera),null);
});
test('clearance follows the last occupied row on each end without shifting the opposite screen',()=>{
    const seats=[{p:{x:400,y:100},t:{seatId:12}},{p:{x:-180,y:100},t:{seatId:13}}];
    assert.equal(seatClearance(seats,100,100,2,1,145),154);
    assert.equal(seatClearance(seats,100,100,2,-1,145),145);
});

test('mobile frame includes the nav and help rows even at an oblique angle',()=>{
    const m=[.5,.1,.08,.36,.18,.23,.12,-.07];
    const [a,b,c,d,e,f,g,h]=toViewport(m,{left:10,top:52,width:390,height:340},410,425);
    for(const u of [0,1])for(const v of [0,1]){
        const w=1+g*u+h*v;
        assert.ok(Math.abs(410*(a*u+c*v+e)/w-(10+390*(m[0]*u+m[2]*v+m[4])/w))<1e-8);
        assert.ok(Math.abs(425*(b*u+d*v+f)/w-(52+340*(m[1]*u+m[3]*v+m[5])/w))<1e-8);
    }
});
