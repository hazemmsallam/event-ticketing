const {test} = require('node:test');
const assert = require('node:assert/strict');
const {profiles, pack} = require('./pack-mobile.cjs');
const {assets} = require('./sign-mobile.cjs');
const {createProfiles} = require('./mobile-profiles.cjs');
const registry = require('../src/main/resources/venue-viewer/profiles-v1.json');

test('v1 bundles keep the existing profile names and byte entry order', () => {
    const plan = ['index.html', 'viewer.css', 'bridge.js'];
    const scene = [...plan, 'viewer.js', 'mobile-core.js'];
    const standard = [...scene, 'venue/linen.webp'];
    const stadium = [...scene, 'plugins/stadium-screen-v1.js'];
    const textures = names => names.split(' ').map(name => 'venue/' + name + '.webp');
    assert.equal(typeof pack, 'function');
    assert.deepEqual(profiles, {
        plan, standard, custom: standard,
        auditorium: [...scene, 'mobile-auditorium.js'],
        ballroom: [...standard, 'mobile-ballroom.js', ...textures('carpet ceiling facade flowers setting stage walls')],
        roman: [...scene, 'mobile-roman.js', ...textures('deck homes-light homes leaves rubble stone-n stone')],
        stadium: [...stadium, 'plugins/stadium-v1.js'],
        'custom-stadium': [...stadium, 'plugins/custom-stadium-v1.js'],
        'custom-hall': [...standard, 'plugins/custom-hall-v1.js','plugins/banquet-kit-v1.js',
            'plugins/banquet-shapes-v1.js','plugins/finishes-v1.js',...textures('flowers setting')]
    });
});

test('release assets match the independent signing allowlist', () => {
    const included = new Set(Object.values(profiles).flat());
    assert.deepEqual([...included].sort(), [...assets].sort());
});

test('invalid metadata cannot introduce path escapes or duplicate names', () => {
    const add = renderer => createProfiles({...registry, renderers: [...registry.renderers, renderer]});
    for (const key of ['plan', 'stadium', '../escape', 'custom/stadium', 'Roman', ''])
        assert.throws(() => add({key, assets: []}), /Invalid or duplicate/);
    for (const name of ['../viewer.js', 'plugins/../file.js', 'bridge.js', 'C:\\private.js'])
        assert.throws(() => add({key: 'future', assets: [name]}), /asset/);
    assert.throws(() => createProfiles({...registry, renderers: []}), /Missing/);
});
