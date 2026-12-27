import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {BoxGeometry, Scene} from '../../../viewer/v1/vendor/three/three.module.min.js';
import {buildBalconies} from '../../../viewer/v1/amman-theatre.js';
import {buildAuditoriumAccess,restoreWingSurfaces} from '../../../viewer/v1/auditorium.js';
import {studioFromHall} from '../../../viewer/v1/studio-link.js';

function palace(keepSection = () => true) {
    const hall = JSON.parse(readFileSync(new URL('./fixtures/culture-palace.json', import.meta.url)));
    hall.sections = hall.sections.filter(keepSection);
    const keys = new Set(hall.sections.map(s => s.clientKey));
    hall.seats = hall.seats.filter(s => keys.has(s.sectionKey));
    hall.seats.forEach((seat, i) => { seat.seatId = 17001 + i; });
    return studioFromHall(hall);
}

function access({W, H, groups}) {
    const scene = new Scene(), box = new BoxGeometry(), blockers = [];
    const floor = buildAuditoriumAccess({scene, keep: obj => obj, box, blockers,
        groups, W, H, ceiling: W * .22});
    return {floor, scene, blockers};
}

test('side stairs reach the rear landing without changing seating or the standing terrace', () => {
    const hall = palace(), {W, groups} = hall;
    const before = structuredClone(groups);
    const {floor, scene, blockers} = access(hall);
    assert.equal(typeof floor, 'function');
    for (const side of [x => x, x => W - x]) {
        assert.ok(Math.abs(floor(side(100), 945) - 116) < 1);
        const heights = [980, 1040, 1110, 1170].map(z => floor(side(336), z));
        assert.ok(heights[0] > 0 && heights.every((h, i) => !i || h > heights[i - 1]));
        assert.ok(heights.at(-1) <= 204);
    }
    assert.ok(Math.abs(floor(W / 2, 1225) - 204) < 1);
    assert.equal(floor(W / 2, 1090), 0, 'GA treads retain their original floor and hit area');
    assert.deepEqual(groups, before);
    const mesh = scene.getObjectByName('Auditorium access');
    assert.ok(mesh?.isInstancedMesh && mesh.count > 0);
    assert.deepEqual(blockers, [mesh]);
    assert.ok(mesh.instanceMatrix.array.every(Number.isFinite));
    assert.ok(mesh.instanceColor.array.every(Number.isFinite));
    scene.traverse(mesh => {
        assert.equal(mesh.userData.ids, undefined);
        assert.equal(mesh.userData.tableId, undefined);
        if (mesh.isMesh) assert.ok(mesh.geometry.attributes.position.array.every(Number.isFinite));
    });
});

test('landings follow edited terrace heights, independent of section labels', () => {
    const hall = palace();
    const terrace = hall.groups.find(g => g.balcony?.admission).balcony;
    terrace.heights = terrace.heights.map(h => h + 13);
    hall.groups.forEach((g, i) => { g.name = 'New label ' + i; });
    const {floor} = access(hall);
    assert.equal(floor(100, 945), terrace.heights[0]);
    assert.equal(floor(hall.W / 2, 1225), terrace.heights.at(-1));
});

test('a missing terrace, missing wings or occupied rear aisle prevents access scenery', () => {
    const edited = palace();
    edited.groups.push({points: [{x: 110, y: 970}]});
    for (const hall of [
        edited,
        palace(s => s.tiering.mode !== 'TERRACE'),
        palace(s => Math.abs(s.tiering.angle) < 45)
    ]) {
        const {floor, scene, blockers} = access(hall);
        assert.equal(floor, null);
        assert.equal(scene.children.length, 0);
        assert.equal(blockers.length, 0);
    }
});

test('an older hand-edited wing only borrows treads from an exact opposite wing', () => {
    const {groups} = palace();
    const left = groups.find(g => g.o.name === 'Balcony L2 Front');
    const right = groups.find(g => g.o.name === 'Balcony R2 Front');
    left.balcony = undefined;
    left.chairs = [105,157].map((x,i) => ({x:x-left.o.x, y:260-left.o.y, w:43, h:43, seatId:i+8}));
    const before = structuredClone(left.chairs);
    right.points[1].x++;
    restoreWingSurfaces(groups);
    assert.equal(left.balcony, undefined);
    right.points[1].x--;
    restoreWingSurfaces(groups);
    assert.deepEqual(left.balcony.heights, [120,132,144,156,168]);
    assert.deepEqual(left.chairs.map(s=>s.elevation),[156,132]);
    assert.ok(left.chairs.every(s=>s.renderWidth===12));
    for(const [i,seat] of left.chairs.entries()){
        const x = seat.renderCenterX + left.o.x;
        const front = 208+(206-208)*(281.5-274)/16;
        assert.equal(x,front-(i===0?3.5:1.5)*25);
    }
    assert.deepEqual(left.chairs.map(({elevation,renderWidth,renderCenterX,...s})=>s),before);
});

test('private box has open side landings and a shallow canopy behind the chairs', () => {
    const hall = palace();
    const {floor, scene} = access(hall);
    for (const mirror of [x => x, x => hall.W - x]) {
        const x = mirror(638);
        assert.equal(floor(x, 909), 89);
        const path = [855, 864, 873, 883, 894, 909, 921, 928, 938].map(z => floor(x, z));
        assert.ok(path.every((h, i) => h > 0 && (!i || h >= path[i - 1] && h - path[i - 1] <= 5.5)));
        assert.equal(path.at(-1), 103);
        assert.equal(floor(mirror(353), 921), 116);
        assert.equal(floor(mirror(225), 851), 0, 'no access stairs across the elevated wing');
    }
    const mesh = scene.getObjectByName('Auditorium access');
    const parts = mesh.instanceMatrix.array;
    let canopy = false, wall = false;
    for (let i = 0; i < parts.length; i += 16) {
        const w = parts[i], h = parts[i + 5], d = parts[i + 10];
        const x = parts[i + 12], y = parts[i + 13], z = parts[i + 14];
        if (x !== hall.W / 2 || w < 240) continue;
        if (h >= 39 && y === 109 && z > 929 && d < 4) wall = true;
        if (y > 129 && z <= 932 && z - d / 2 >= 919 && Math.abs(d - 46 / 4) < .1) canopy = true;
    }
    assert.ok(wall && canopy);
});

test('an elevated wing joins the straight seats at each saved elevation with no additional steps', () => {
    const hall = palace();
    const wings = hall.groups.filter(g => g.o.name.startsWith('Balcony L1 '));
    const mesh = buildBalconies(wings);
    const p = mesh.geometry.attributes.position;
    const levels = new Set();
    for (let i = 0; i < p.count; i += 3) {
        const y = p.getY(i);
        if (p.getY(i + 1) !== y || p.getY(i + 2) !== y) continue;
        const z = (p.getZ(i) + p.getZ(i + 1) + p.getZ(i + 2)) / 3;
        if (z > 512 && z < 554) levels.add(y);
    }
    assert.deepEqual([...levels].sort((a, b) => a - b), [58, 70, 82, 94]);
});
