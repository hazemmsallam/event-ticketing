import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {openSwitcher} from '../../../viewer/v1/view-switcher.js';
import {anchor,inventory,hit} from '../../../viewer/v1/renderer-2d.js';

test('phone entry does not preload a 3D dependency',()=>{
    const html=readFileSync(new URL('../../../viewer/v1/index.html',import.meta.url),'utf8');
    assert.doesNotMatch(html,/viewer\.js|mobile-core|modulepreload/);
    const bridge=readFileSync(new URL('../../../viewer/v1/bridge.js',import.meta.url),'utf8');
    assert.match(bridge,/import\("\.\/viewer\.js"\)/);
    assert.ok(bridge.length<65536);
});

test('rotated tables and members resolve to the offer, never a chair with the same id',()=>{
    const geometry=inventory({sections:[],tables:[{tableId:7,seatIds:[12]}],
        seats:[7,12].map((seatId,i)=>({seatId,layoutX:i*10,layoutY:0,layoutWidth:8,layoutHeight:8})),
        layoutObjects:[{objectType:'TABLE',id:7,layoutX:10,layoutY:40,layoutWidth:40,layoutDepth:10,rotationDegrees:90}]});
    assert.equal(hit(geometry.tables,30,60).tableId,7);
    assert.equal(hit(geometry.tables,15,45),undefined);
    assert.equal(hit(geometry.seats,12,4).tableId,7);
    assert.equal(hit(geometry.seats,4,4).tableId,undefined);
    const label=anchor([[0,0],[100,0],[100,100],[80,100],[80,10],[0,10]].map(([x,y])=>({x,y})));
    assert.ok(label.x>=80||label.y<10);
});

function controls(t){
    const buttons=['2D','3D'].map(textContent=>({textContent,setAttribute(){}}));
    const group={children:buttons},nav={};
    globalThis.document={getElementById:()=>group,querySelector:()=>nav};
    t.after(()=>delete globalThis.document);
    return buttons.map(b=>()=>b.onclick());
}
const both={viewerConfig:{defaultMode:'2D',modes:['2D','3D']}};
const tick=()=>new Promise(resolve=>setImmediate(resolve));

test('switches replay the newest host selection and camera, never an obsolete load',async t=>{
    const [flat,solid]=controls(t),renders=[],states=[],actions=[];
    let loads=0,disposed=0;
    const factory=mode=>()=>{renders.push(mode);return {
        state:s=>states.push(s),camera:(...a)=>actions.push(a),dispose(){disposed++;}
    };};
    const viewer=openSwitcher({},both,{announce(){},failed:assert.fail},factory('2D'),
        async()=>{loads++;return {openMobile:factory('3D')};});
    t.after(()=>viewer.dispose());
    const first={selected:[1]},changed={selected:[2],selectedTableIds:[1],admissions:{'section:3':2}};
    viewer.state(first);
    assert.equal(loads,0);
    solid();flat();
    await tick();
    assert.deepEqual(renders,['2D','2D']);
    solid();viewer.state(changed);viewer.camera('focusSeat',2);
    await tick();
    flat();
    assert.deepEqual(states,[first,first,changed,changed]);
    assert.deepEqual(actions,[['focusSeat',2]]);
    assert.equal(disposed,3);
});

test('3D failure uses the server plan only when enabled, and old clients keep 3D',async t=>{
    const [flat,solid]=controls(t);
    let plans=0,errors=0;
    const create=layout=>openSwitcher({},layout,{announce(){},failed(){errors++;}},
        ()=>{plans++;return {dispose(){}};},async()=>{throw Error('WebGL');});
    const dual=create(both);
    solid();await tick();
    assert.equal(plans,2);
    assert.equal(errors,0);
    dual.dispose();
    const legacy=create({});
    flat();await tick();
    assert.equal(errors,1);
    assert.equal(plans,2);
    legacy.dispose();
    const only=create({viewerConfig:{defaultMode:'2D',modes:['2D']}});
    solid();await tick();
    assert.equal(errors,1);
    assert.equal(plans,3);
    only.dispose();
});
