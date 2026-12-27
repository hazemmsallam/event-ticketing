import test from 'node:test';
import assert from 'node:assert/strict';
import {layoutSeatingTiers} from '../../../viewer/v1/seating-tiers.js';

function bank(samples,depth,heights,mode='TIERED',chairs=[]){
    const edge=y=>Array.from({length:samples},(_,i)=>({x:i*16,y:y+(samples>2?i*i/8:0)}));
    const points=[...edge(0),...edge(depth).reverse()];
    const g={o:{points,x:0,y:0,w:16*(samples-1),h:depth,angle:0},points,chairs,tables:[]};
    const config={mode,setting:'INDOOR',base:heights[0],rise:heights[1]-heights[0],angle:0,
        heights:Object.fromEntries(heights.map((h,i)=>[i+1,h]))};
    layoutSeatingTiers(g,config);
    return g;
}

test('a sampled indoor bank retains the same treads with sparse, empty or GA inventory',()=>{
    const args=[17,100,[58,70,82,94]];
    const empty=bank(...args);
    const ga=bank(...args,'TERRACE');
    const sparse=bank(...args,'TIERED',[
        {x:58,y:83.5,w:12,h:12,seatId:107,rowLabel:'Custom',rotation:47}
    ]);
    for(const g of [empty,ga,sparse]){
        assert.deepEqual(g.balcony.edges,ga.balcony.edges);
        assert.deepEqual(g.balcony.heights,args[2]);
        assert.equal(g.levels.length,4);
        assert.equal(g.balcony.admission,g===ga);
        assert.equal(g.chairs.length,g===sparse?1:0);
    }
    assert.deepEqual(sparse.levels.map(l=>l.seats),[0,0,0,1]);
    assert.equal(sparse.chairs[0].seatId,107);
    assert.equal(sparse.chairs[0].rotation,47);
    assert.equal(sparse.chairs[0].elevation,94);
});

test('manual chairs stay on their own tread even when their centres are off the row line',()=>{
    const chair={x:58,y:51,w:12,h:12,seatId:108,rowLabel:'R',rotation:90};
    const g=bank(17,100,[58,70,82,94],'TIERED',[chair]);
    assert.deepEqual(g.balcony.heights,[58,70,82,94]);
    assert.equal(chair.elevation,82);
    assert.equal(chair.rotation,90);
    assert.equal(chair.y,51);
});

test('the shallow floor leaves a cross aisle without increasing the number of physical rows',()=>{
    const heights=Array.from({length:17},(_,i)=>i+1);
    for(const mode of ['TERRACE','TIERED']){
        const g=bank(9,340,heights,mode);
        assert.equal(g.balcony.edges.length,19);
        assert.deepEqual(g.balcony.heights.slice(-5),[14,14,15,16,17]);
        assert.deepEqual(g.levels.map(l=>l.height),heights);
        assert.equal(g.chairs.length,0);
    }
});

test('a four-corner rear terrace keeps the original footprint when emptied or numbered',()=>{
    const args=[2,228,Array.from({length:12},(_,i)=>116+8*i)];
    const ga=bank(...args,'TERRACE');
    const empty=bank(...args);
    const numbered=bank(...args,'TIERED',[{x:2,y:3.5,w:12,h:12,rotation:0}]);
    assert.deepEqual(ga.balcony.edges,empty.balcony.edges);
    assert.deepEqual(empty.balcony.edges,numbered.balcony.edges);
    assert.equal(numbered.chairs[0].elevation,116);
    assert.equal(ga.tiers.length,12);
    assert.equal(ga.balcony.edges[0].length,2);
});
