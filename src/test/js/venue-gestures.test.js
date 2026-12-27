import test from 'node:test';
import assert from 'node:assert/strict';
import {sectionTaps} from '../../../viewer/v1/seat-input.js';

function fixture(t,enableHold=false){
    t.mock.timers.enable({apis:['setTimeout']});
    const calls=[],section={name:'VIP'};
    const taps=sectionTaps(e=>e.target,id=>calls.push(['seat',id]),(s,point)=>calls.push(['section',s,point]),
        s=>calls.push(['area',s]),id=>calls.push(['table',id]),enableHold?{
            onHold:(s,point)=>calls.push(['hold',s,point]),onPin:()=>calls.push(['pin'])
        }:undefined);
    function event(timeStamp,seatId=1,owner=section,clientX=10){
        return {pointerId:1,isPrimary:true,timeStamp,clientX,clientY:20,target:{seatId,section:owner,point:{x:clientX}}};
    }
    function tap(...args){
        const e=event(...args);
        taps.start(e);
        taps.end({...e,timeStamp:e.timeStamp+10});
    }
    return {calls,taps,section,event,tap,tick:ms=>t.mock.timers.tick(ms)};
}

test('single chair waits for a double tap, ungrouped chair toggles immediately',t=>{
    const {tap,tick,calls}=fixture(t);
    tap(0);
    tick(279);
    assert.deepEqual(calls,[]);
    tick(1);
    tap(300,2,null);
    assert.deepEqual(calls,[['seat',1],['seat',2]]);
});

test('two nearby taps on the same section only focus it, including blank floor',t=>{
    const {tap,tick,calls,section}=fixture(t);
    tap(0);
    tap(200,2,section,34);
    tap(500,null);
    tap(590,3);
    tick(500);
    assert.deepEqual(calls,[['section',section,{x:34}],['section',section,{x:10}]]);
});

test('equal display names are independent, and distance or time separates taps',t=>{
    const {tap,tick,calls,section}=fixture(t);
    tap(0);
    tap(100,2,{name:'VIP'});
    assert.deepEqual(calls,[['seat',1]]);
    tap(200,3,section);
    tap(300,4,section,35);
    tap(600,5,section,35);
    tick(500);
    assert.deepEqual(calls,[1,2,3,4,5].map(id=>['seat',id]));
});

test('a drag, pinch or cancellation suppresses pending chair selection',t=>{
    const {tap,taps,event,tick,calls}=fixture(t);
    tap(0);
    taps.start(event(100));
    taps.move(event(110,2,null,40));
    tick(400);
    taps.end(event(200));
    tap(500);
    taps.start(event(550));
    const secondary={...event(560),pointerId:2,isPrimary:false};
    taps.start(secondary);
    taps.end(secondary);
    taps.end(event(600));
    tap(700);
    taps.start(event(720));
    taps.cancel(event(730));
    tick(400);
    assert.deepEqual(calls,[]);
});

test('reset clears pending callback without breaking pointer tracking',t=>{
    const {tap,taps,event,tick,calls}=fixture(t);
    tap(0);
    taps.reset();
    tick(400);
    taps.start(event(500));
    taps.reset();
    taps.end(event(540));
    tick(300);
    assert.deepEqual(calls,[['seat',1]]);
});

test('a single tap on an admission area requests a quantity, double tap only zooms',t=>{
    const {tap,tick,calls,section}=fixture(t);
    tap(0,null);
    tick(280);
    tap(400,null);
    tap(510,null);
    tick(300);
    assert.deepEqual(calls,[['area',section],['section',section,{x:10}]]);
});

test('a stationary GA hold consumes release and a pin tap never requests tickets',t=>{
    const {calls,section,event,taps,tick}=fixture(t,true);
    const down=event(0,null);
    taps.start(down);
    tick(549);
    assert.deepEqual(calls,[]);
    tick(1);
    assert.deepEqual(calls,[['hold',section,{x:10}]]);
    taps.end(event(600,null));
    taps.lostCapture(down);
    const pin={...event(700,null),target:{pin:true}};
    taps.start(pin);taps.end({...pin,timeStamp:750});
    tick(600);
    assert.deepEqual(calls,[['hold',section,{x:10}],['pin']]);
});

test('GA short taps still pick a quantity after normal capture release, double taps zoom',t=>{
    const {calls,tap,section,taps,event,tick}=fixture(t,true);
    tap(0,null);
    taps.lostCapture(event(10,null));
    tick(280);
    tap(420,null);tap(520,null);
    tick(800);
    assert.deepEqual(calls,[['area',section],['section',section,{x:10}]]);
});

test('drag, pinch, cancellation, lost capture and reset cancel the pending pin',t=>{
    const {calls,event,taps,tick}=fixture(t,true);
    const first=event(0,null),second={...first,pointerId:2,isPrimary:false};
    for(const stop of [
        ()=>taps.move({...first,clientY:30}),
        ()=>{taps.start(second);taps.end(second);},
        ()=>taps.cancel(first),
        ()=>taps.lostCapture(first),
        ()=>taps.reset()
    ]){
        taps.start(first);stop();tick(800);
        taps.end({...first,timeStamp:901});tick(400);
    }
    assert.deepEqual(calls,[]);
});

test('only an empty floor hit can request a preview and a hold suppresses a prior tap',t=>{
    const {calls,tap,taps,event,tick,section}=fixture(t,true);
    for(const target of [event(0),{...event(0,null),target:{section,point:{x:10},tableId:2}},event(0,null,null)]){
        taps.start(target);tick(600);taps.end({...target,timeStamp:601});
    }
    tap(1000,null);taps.start(event(1100,null));
    tick(600);taps.end(event(1700,null));tick(500);
    assert.deepEqual(calls,[['hold',section,{x:10}]]);
});

test('a table tap toggles once, a double tap zooms and a drag cancels the pending tap',t=>{
    const {taps,event,tick,calls,section}=fixture(t);
    function table(time,owner=section){
        const e=event(time,null,owner);
        e.target.tableId=23;
        taps.start(e);
        taps.end({...e,timeStamp:time+10});
    }
    table(0);
    tick(280);
    table(400);
    table(520);
    tick(280);
    table(900);
    taps.start(event(980));
    taps.move(event(1020,null,section,75));
    taps.end(event(1070));
    tick(300);
    assert.deepEqual(calls,[['table',23],['section',section,{x:10}]]);
    table(1400,null);
    assert.deepEqual(calls.at(-1),['table',23]);
});
