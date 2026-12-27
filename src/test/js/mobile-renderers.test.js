import test from 'node:test';
import assert from 'node:assert/strict';
import {openMobile} from '../../../viewer/v1/viewer-entry.js';

const hall={layoutWidth:600,layoutHeight:450,venueStyle:'AUDITORIUM-GOLD',sections:[],seats:[],layoutObjects:[]};
const tick=()=>new Promise(resolve=>setImmediate(resolve));

test('lazy venue retains the latest availability and camera while loading',async()=>{
    const calls=[];
    const scene=openMobile(null,hall,{failed(){calls.push('error');}},
        {auditorium:async()=>({type:'palace'})},(_host,_layout,_events,plan,modules)=>{
            calls.push(plan.kind,modules.type);
            return {state:s=>calls.push(s),camera:(...args)=>calls.push(args),dispose:()=>calls.push('closed')};
        });
    scene.state({selected:[]});
    scene.camera('top');
    scene.state({selected:[3]});
    scene.camera('focus',3);
    await tick();
    scene.state({selected:[5]});
    scene.dispose();
    assert.deepEqual(calls,['auditorium','palace',{selected:[3]},['focus',3],{selected:[5]},'closed']);
});

test('leaving a map cancels pending work and only active load errors reach Flutter',async()=>{
    let opened=0,failed=0;
    const start=load=>openMobile(null,hall,{failed(){failed++;}},{auditorium:load},()=>{opened++;});
    start(async()=>({})).dispose();
    const reject=async()=>{throw Error('module unavailable');};
    start(reject).dispose();
    start(reject);
    await tick();
    assert.equal(opened,0);
    assert.equal(failed,1);
});

test('a regular floor without tables loads no venue module',()=>{
    const standard={...hall,venueStyle:'GOLD-GOLD'};
    const result=openMobile(null,standard,{}, {},(_h,_l,_e,plan)=>plan.kind);
    assert.equal(result,'standard');
});
