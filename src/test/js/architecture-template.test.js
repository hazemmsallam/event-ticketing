import test from 'node:test';
import assert from 'node:assert/strict';
import {ammanLayout} from './fixtures/amman-layout.mjs';
import {planVenue} from '../../../viewer/v1/venue-core.js';

test('architecture wins over legacy hints, including via the existing Flutter bridge',()=>{
    const map=ammanLayout();
    map.seats.forEach((seat,i)=>seat.seatId=i+1);
    map.venueStyle='ROMAN-GOLD';
    assert.equal(planVenue(map).kind,'roman');
    for(const [architectureTemplate,kind] of [['STANDARD','standard'],['CUSTOM','standard'],
            ['ROMAN_THEATRE','roman'],['CULTURE_PALACE','auditorium']]){
        const data={architectureTemplate,baseStyle:'NIGHT-SILVER'};
        const layoutObjects=[{objectType:'SEATING_TIERS',viewerData:data},...map.layoutObjects];
        const plan=planVenue({...map,layoutObjects});
        assert.equal(plan.kind,kind);
        assert.equal(plan.studio.venueStyle,'NIGHT-SILVER');
        assert.equal(planVenue({...map,architectureTemplate}).kind,kind);
    }
});

test('renderer key is independent of template name, including Flutter v1 transport',()=>{
    const layout={layoutWidth:600,layoutHeight:450,sections:[],seats:[],layoutObjects:[],
        architectureTemplate:'SECOND_PALACE',venueStyle:'GOLD-GOLD'};
    const meta={rendererKey:'auditorium',rendererVersion:1};
    assert.equal(planVenue({...layout,...meta}).kind,'auditorium');
    assert.equal(planVenue({...layout,layoutObjects:[{objectType:'SEATING_TIERS',viewerData:meta}]}).kind,'auditorium');
    assert.equal(planVenue({...layout,...meta,rendererKey:'opera'}).plugin,'opera');
    for(const rendererKey of ['../x','https://example.org','dir/file','a.js','a?b','a#b',''])
        assert.throws(()=>planVenue({...layout,...meta,rendererKey}));
    assert.throws(()=>planVenue({...layout,...meta,rendererVersion:2}));
});
