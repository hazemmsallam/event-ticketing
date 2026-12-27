import test from 'node:test';
import assert from 'node:assert/strict';
import {ammanLayout} from './fixtures/amman-layout.mjs';
import {ammanPlan,buildTheatre,hillside} from '../../../viewer/v1/amman-theatre.js';
import {Color, Matrix4, Raycaster, Scene, Vector3} from '../../../viewer/v1/vendor/three/three.module.min.js';
import {pickFurniture,romanThemePlan} from '../../../viewer/v1/studio-camera.js';
import {seatedPose} from '../../../viewer/v1/stage-guide.js';
import {insideZone, rotate, studioFromHall} from '../../../viewer/v1/studio-link.js';

const layout = ammanLayout();
const {sections, seats, stagePoints, layoutObjects} = layout;

test('only a compatible layout with the Roman theme opens the Amman scene',()=>{
    const map=ammanLayout();
    map.seats.forEach((seat,i)=>{seat.seatId=9001+i;});
    const studio=studioFromHall(map);
    for(const venueStyle of ['GOLD-GOLD','AUDITORIUM-GOLD','NIGHT-SILVER',undefined])
        assert.equal(romanThemePlan({...studio,venueStyle}),null);
    assert.ok(romanThemePlan({...studio,venueStyle:'ROMAN-SILVER'}));
    assert.equal(romanThemePlan({groups:[],venueStyle:'ROMAN-GOLD'}),null);
});

function theatrePlan() {
    const map = ammanLayout();
    map.seats.forEach((seat, i) => { seat.seatId = 9001 + i; });
    return ammanPlan(studioFromHall(map));
}

test('Amman daylight has blue sky and broken clouds without fetching an external panorama', () => {
    const plan = theatrePlan();
    const sky = hillside(plan).getObjectByName('Sky');
    assert.equal(sky.material.map.isDataTexture, true);
    const {width, height, data} = sky.material.map.image;
    let blue = 0, cloud = 0;
    // Sample the visible portion above the hills, excluding the pale horizon.
    const start = Math.floor(height * .4) * width;
    const end = Math.floor(height * .7) * width;
    for (let i = start * 4; i < end * 4; i += 4) {
        if (data[i+2] - data[i] > 90) blue++;
        if (data[i] > 223 && data[i+1] > 225 && data[i+2] > 230) cloud++;
    }
    assert.ok(blue > (end - start) * .1);
    assert.ok(cloud > (end - start) * .01);
    assert.deepEqual(hillside(plan).getObjectByName('Sky').material.map.image.data, data);
});

test('hillside homes surround the theatre while leaving seats and the stage apron clear', () => {
    const plan = theatrePlan();
    const city = hillside(plan);
    const homes = city.getObjectByName('Hillside homes');
    const last = plan.rows.at(-1), edge = last.r + last.pitch / 2;
    const matrix = new Matrix4(), directions = new Set();
    city.updateMatrixWorld();
    for (let i = 0; i < homes.count; i++) {
        homes.getMatrixAt(i, matrix);
        const {x, z} = new Vector3().setFromMatrixPosition(matrix).applyMatrix4(homes.matrixWorld);
        const dx = x - plan.cx, dz = z - plan.cy;
        if (dz < 0) assert.ok(Math.hypot(dx, dz) > edge);
        else assert.ok(x < plan.apron.left || x > plan.apron.right || z > plan.apron.back);
        directions.add(Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? 'east' : 'west') : (dz > 0 ? 'south' : 'north'));
    }
    assert.equal(directions.size, 4);
    let batches = 0;
    city.traverse(mesh => {
        assert.equal(mesh.userData.ids, undefined);
        if (mesh.isMesh) batches++;
        if (mesh.isInstancedMesh) assert.ok(mesh.instanceMatrix.array.every(Number.isFinite));
    });
    assert.ok(batches <= 8, 'scenery should stay batched for the mobile viewer');
});

test('Android v1 tier metadata and section keys restore the theatre without event or hall IDs', () => {
    const map = ammanLayout();
    const settings = {};
    map.sections.forEach((s,i)=>{
        const key = 'section:' + (430+i);
        for(const chair of map.seats)if(chair.sectionKey===s.clientKey){
            chair.sectionKey=key;
            chair.sectionName='Class';
        }
        s.name='Class';
        s.clientKey=key;
        settings[key]=s.tiering;
        delete s.tiering;
    });
    map.seats.forEach((s,i)=>{s.seatId=6001+i;});
    map.layoutObjects.push({objectType:'SEATING_TIERS',viewerData:{sections:settings}});
    const plan = ammanPlan(studioFromHall(map));
    assert.equal(plan.seats.length,1266);
    assert.equal(plan.rows.length,21);
    assert.equal(plan.floor(700,665-386),114);
    assert.equal(plan.floor(700,730),21);
    assert.equal(plan.floor(700,640),0);
    const seat = plan.seats.find(s=>s.label==='K-31');
    assert.equal(seat.id,map.seats.find(s=>s.label==='K-31').seatId);
    assert.equal(seat.base,114);
    assert.equal(seat.color,'#167772');
    // Never apply the cutaway to an ordinary stand or to off-arc seating.
    settings['section:430'].setting='INDOOR';
    assert.equal(ammanPlan(studioFromHall(map)),null);
    settings['section:430'].setting='OUTDOOR';
    map.seats[0].layoutX+=25;
    assert.equal(ammanPlan(studioFromHall(map)),null);
});

test('3D preview uses the saved seat IDs, arc rotations and elevation at each viewpoint', () => {
    const map = ammanLayout();
    map.seats.forEach((s,i)=>{ s.seatId=9000+i*3; });
    const model=buildTheatre(new Scene(),map);
    const matrix=new Matrix4(), fabric=new Color();
    assert.equal(model.pads.count,map.seats.length);
    assert.equal(model.ids.size,map.seats.length);
    for(const seat of map.seats){
        const i=model.ids.get(seat.seatId);
        const s=model.seats[i];
        assert.equal(model.pads.userData.ids[i],seat.seatId);
        assert.equal(s.label,seat.label);
        assert.equal(s.angle,-seat.rotationDegrees*Math.PI/180);
        assert.equal(s.base,s.section.tiering.base+((seat.rowIndex-1)%7)*10);
        model.pads.getColorAt(i,fabric);
        assert.equal('#'+fabric.getHexString(),s.section.color);
        model.pads.getMatrixAt(i,matrix);
        assert.ok(Math.abs(matrix.elements[0]-Math.cos(s.angle)*seat.layoutWidth)<1e-5);
        assert.ok(Math.abs(matrix.elements[2]+Math.sin(s.angle)*seat.layoutWidth)<1e-5);
        assert.equal(matrix.elements[12],seat.layoutX+seat.layoutWidth/2);
        assert.equal(matrix.elements[14],seat.layoutY+seat.layoutHeight/2);
        const eye=seatedPose(s,model.aim,340);
        assert.ok(eye.y>matrix.elements[13] && Number.isFinite(eye.yaw) && Number.isFinite(eye.pitch));
    }
});

test('Roman masonry has repeatable local surface detail and stays batched on a full seating plan', () => {
    function render() {
        const scene = new Scene();
        const hall = ammanLayout();
        hall.seats.forEach((s, i) => { s.seatId = i + 1; });
        buildTheatre(scene, hall);
        const meshes = [];
        scene.traverse(o => { if (o.isMesh) meshes.push(o); });
        // Bound the number of geometry batches, including subgroups with separate materials.
        const batches = meshes.reduce((sum, mesh) =>
            sum + (Array.isArray(mesh.material) ? mesh.geometry.groups.length : 1), 0);
        assert.ok(batches <= 16, 'Batch the arcade and steps instead of drawing each block separately');
        for (const mesh of meshes) {
            const {attributes, index} = mesh.geometry;
            for (const attr of Object.values(attributes)) {
                assert.equal(attr.count, attributes.position.count);
                assert.ok(attr.array.every(Number.isFinite));
            }
            if (index) assert.ok(index.array.every(v => v < attributes.position.count));
            if (mesh.isInstancedMesh) assert.ok(mesh.instanceMatrix.array.every(Number.isFinite));
        }
        const stone = meshes.find(m => m.material.name === 'Limestone' && !m.isInstancedMesh);
        assert.ok(stone?.material.isMeshStandardMaterial);
        const {index, attributes: {uv, color}} = stone.geometry;
        assert.ok(uv && uv.array.some((v, i) => v !== uv.array[i % 2]));
        // Varying the tint between blocks alone does not shade the contact edges.
        assert.ok(stone.material.vertexColors && index.array.some((v, i, ids) =>
            i % 3 !== 0 && color.getX(v) !== color.getX(ids[i - 1])), 'Expected shading within a triangle');
        return stone.material;
    }
    const first = render(), next = render();
    for (const [name, channel] of [['map', 0], ['normalMap', 0], ['roughnessMap', 1]]) {
        const texture = first[name];
        assert.ok(texture?.isDataTexture, name + ' must work offline');
        const {data, width, height} = texture.image;
        const stride = data.length / (width * height);
        assert.ok(data.some((v, i) => i % stride === channel && v !== data[channel]), name + ' is flat');
        assert.deepEqual(data, next[name].image.data, name + ' changed when reopening the same venue');
    }
});

test('architectural details leave the numbered pads pickable and add no seats to standing tiers', () => {
    const hall = ammanLayout();
    const terrace = hall.sections.at(-1);
    terrace.bookingMode = 'GENERAL_ADMISSION';
    terrace.capacity = 150;
    Object.assign(terrace.tiering, {mode: 'TERRACE', heights: {1: 158, 2: 190, 3: 215}});
    hall.seats = hall.seats.filter(s => s.sectionKey !== terrace.clientKey);
    hall.seats.forEach((s, i) => { s.seatId = 5001 + i * 17; });
    const plan = ammanPlan(studioFromHall(hall));
    const scene = new Scene();
    const {pads, obstructions} = buildTheatre(scene, hall, plan);
    scene.updateMatrixWorld();
    const pick = (x, z) => pickFurniture(
        new Raycaster(new Vector3(x, 450, z), new Vector3(0, -1, 0)), [pads], obstructions, []);
    assert.equal(pads.count, hall.seats.length);
    for (const row of [plan.rows[0], plan.rows.at(-4)]) {
        for (const s of [row.members[0], row.members[Math.floor(row.members.length / 2)], row.members.at(-1)]) {
            assert.equal(pick(s.x, s.z).seatId, s.id);
        }
    }
    for (const row of plan.rows.slice(-3)) {
        const hit = pick(...plan.polar(row.r, 0));
        assert.equal(hit.seatId, undefined);
        assert.ok(hit.point.y >= row.height && hit.point.y < row.height + 3);
    }
});

function footprint(item) {
    const {layoutX: x, layoutY: y, layoutWidth: w, rotationDegrees: angle} = item;
    const h = item.layoutHeight ?? item.layoutDepth;
    return [[0, 0], [w, 0], [w, h], [0, h]].map(([u, v]) => rotate({x, y, w, h, angle}, u, v));
}

function edges(points) {
    return points.map((p, i) => [p, points[(i + 1) % points.length]]);
}

function meet([a, b], [c, d]) {
    const cross = (p, q, r) => (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x);
    return Math.min(a.x, b.x) <= Math.max(c.x, d.x) && Math.max(a.x, b.x) >= Math.min(c.x, d.x)
        && Math.min(a.y, b.y) <= Math.max(c.y, d.y) && Math.max(a.y, b.y) >= Math.min(c.y, d.y)
        && cross(a, b, c) * cross(a, b, d) <= 0 && cross(c, d, a) * cross(c, d, b) <= 0;
}

function touching(a, b) {
    const other = edges(b);
    return edges(a).some(e => other.some(f => meet(e, f)));
}

test('Amman exports independent, JSON-safe V1 layouts with three outdoor seating bands', () => {
    const original = JSON.parse(JSON.stringify(layout));
    const copy = ammanLayout();
    assert.deepEqual(copy, original);
    copy.sections[0].points[0].x = copy.sections[0].tiering.base = copy.seats[0].layoutX = -1;
    copy.stagePoints[0].x = copy.layoutObjects[0].layoutX = -1;
    assert.deepEqual(layout, original);
    assert.deepEqual(ammanLayout(), original);
    assert.equal(layout.schema, 'event-ticketing.hall-layout');
    assert.equal(layout.schemaVersion, 1);
    assert.equal(layout.venueStyle, 'GOLD-GOLD');
    assert.deepEqual([layout.layoutWidth, layout.layoutHeight], [1400, 900]);
    assert.equal(seats.length, 1266);
    assert.equal(new Set(seats.map(s => s.label)).size, seats.length);
    assert.equal(new Set(sections.map(s => s.clientKey)).size, 3);
    assert.deepEqual(sections.map(s => [s.name, s.color, seats.filter(t => t.sectionKey === s.clientKey).length]), [
        ['Orchestra', '#ae3d2c', 202], ['Gallery', '#167772', 421], ['Upper Circle', '#355887', 643]
    ]);
    for (const [i, section] of sections.entries()) {
        assert.ok(section.clientKey.trim());
        assert.equal(section.shapeKind, 'POLYGON');
        assert.equal(section.bookingMode, 'SEATED');
        assert.equal(section.capacity, null);
        assert.deepEqual(section.tiering, {
            mode: 'TIERED', setting: 'OUTDOOR', angle: 180, base: [10, 84, 158][i], rise: 10
        });
    }
    for (const item of [...sections, ...seats, ...layoutObjects]) {
        assert.ok(!('id' in item || 'seatId' in item || 'sectionId' in item));
    }
});

test('Amman section polygons, stage and entrances are simple, disjoint and inside the hall', () => {
    assert.deepEqual(layoutObjects.map(o => [o.label, o.layoutX + 64, o.layoutY + 12]),
        [['West Gate', 260, 713], ['East Gate', 1140, 713]]);
    for (const o of layoutObjects) {
        assert.equal(o.objectType, 'ENTRANCE');
        assert.equal(o.shape, 'RECTANGLE');
        assert.deepEqual([o.layoutWidth, o.layoutDepth, o.rotationDegrees], [128, 24, 0]);
        assert.ok(o.layoutZ >= 0 && o.layoutZ <= 400 && o.objectHeight >= 6 && o.objectHeight <= 300);
    }
    const xs = stagePoints.map(p => p.x), ys = stagePoints.map(p => p.y);
    assert.deepEqual([Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)], [447, 953, 678, 782]);
    const polygons = [...sections.map(s => s.points), stagePoints, ...layoutObjects.map(footprint)];
    for (const [i, points] of polygons.entries()) {
        const n = points.length;
        assert.ok(n >= 3 && n <= 128);
        assert.equal(new Set(points.map(p => p.x + ',' + p.y)).size, n);
        assert.ok(points.every(p => p.x >= 0 && p.x <= 1400 && p.y >= 0 && p.y <= 900));
        const outline = edges(points);
        for (let a = 0; a < n; a++) {
            for (let b = a + 2; b < n; b++) {
                if (a === 0 && b === n - 1) continue;
                assert.ok(!meet(outline[a], outline[b]), 'self-intersection in polygon ' + i);
            }
        }
        for (const other of polygons.slice(0, i)) {
            assert.ok(!touching(points, other) && !insideZone(points, other[0]) && !insideZone(other, points[0]));
        }
    }
});

test('Amman rotated seats face the centre, fit their bands and leave all six stair paths clear', () => {
    for (const seat of seats) {
        const section = sections.find(s => s.clientKey === seat.sectionKey);
        assert.equal(section.name, seat.sectionName);
        assert.deepEqual([seat.layoutWidth, seat.layoutHeight], [12, 10]);
        assert.ok([seat.layoutX, seat.layoutY, seat.rotationDegrees].every(Number.isInteger));
        assert.ok(Math.abs(seat.rotationDegrees) <= 180);
        const angle = Math.atan2(seat.layoutX + 6 - 700, 665 - seat.layoutY - 5);
        const error = seat.rotationDegrees * Math.PI / 180 - angle - Math.PI;
        assert.ok(Math.cos(error) > Math.cos(Math.PI / 180), seat.label + ' faces away from the stage');
        const corners = footprint(seat);
        assert.ok(corners.every(p => insideZone(section.points, p)) && !touching(corners, section.points), seat.label);
        for (const p of corners) {
            assert.ok(665 - p.y >= 10, seat.label + ' blocks the side margin');
            for (let i = 1; i < 7; i++) {
                const a = -Math.PI / 2 + i * Math.PI / 7;
                const distance = (p.x - 700) * Math.cos(a) + (p.y - 665) * Math.sin(a);
                assert.ok(Math.abs(distance) >= 9, seat.label + ' blocks stair ' + i);
            }
        }
    }
});

test('Amman rows A–U grow outwards with clearance along each arc and between rows', () => {
    let previousCount = 0, previousRadius = 0;
    const diameter = Math.hypot(12, 10);
    for (let i = 0; i < 21; i++) {
        const label = String.fromCharCode(65 + i);
        const row = seats.filter(s => s.rowIndex === i + 1);
        const band = Math.floor(i / 7);
        const radius = [160, 326, 492][band] + (i % 7) * 20;
        assert.ok(row.length > previousCount);
        const wedges = new Set();
        let outermost = 0;
        for (const [j, seat] of row.entries()) {
            assert.equal(seat.sectionKey, sections[band].clientKey);
            assert.equal(seat.rowLabel, label);
            assert.equal(seat.seatNumber, j + 1);
            assert.equal(seat.label, label + '-' + String(j + 1).padStart(2, '0'));
            const x = seat.layoutX + 6 - 700, y = 665 - seat.layoutY - 5;
            const r = Math.hypot(x, y);
            assert.ok(Math.abs(r - radius) <= Math.SQRT1_2, seat.label);
            assert.ok(r - previousRadius > diameter, seat.label + ' is too close to the previous row');
            outermost = Math.max(outermost, r);
            wedges.add(Math.floor((Math.atan2(x, y) / Math.PI + 0.5) * 7));
            if (j > 0) {
                const dx = seat.layoutX - row[j - 1].layoutX, dy = seat.layoutY - row[j - 1].layoutY;
                assert.ok(dx > 0 && Math.hypot(dx, dy) >= Math.max(15.5, diameter), seat.label);
            }
        }
        assert.equal(wedges.size, 7);
        previousRadius = outermost;
        previousCount = row.length;
    }
});
