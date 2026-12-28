// Compare the synthetic booking snapshots emitted by BookingContractComparisonTest.
const assert = require('node:assert/strict');
const fs = require('node:fs');

const paths = process.argv.slice(2);
if (paths.length !== 2) throw new Error('Usage: node docs/compare-bookings.cjs before.json after.json');
const [before, after] = paths.map(file => JSON.parse(fs.readFileSync(file, 'utf8')));
const stages = ['available', 'oneBlocked', 'reopened', 'threeHeld', 'held', 'threePaid',
    'soldOut', 'mixedHeld', 'mixedInitial', 'mixedEdited', 'mixedChanged', 'mixedPaid', 'mixedFinal'];
for (const run of [before, after]) {
    assert.deepEqual(Object.keys(run).sort(), [...stages].sort());
    assert.equal(run.threePaid.totalAmount, 93);
    assert.equal(run.mixedPaid.totalAmount, 64);
    assert.equal(run.threePaid.tickets.length, 3);
    assert.equal(run.mixedPaid.tickets.length, 4);
}
assert.equal(before.oneBlocked.eventPricing[0].available, 3);
assert.equal(after.oneBlocked.eventPricing[0].available, 2);
for (const stage of stages) {
    const expected = structuredClone(before[stage]);
    if (stage === 'oneBlocked') expected.eventPricing[0].available = 2;
    assert.deepEqual(after[stage], expected, stage + ' differs from the expected contract');
    console.log(stage, stage === 'oneBlocked' ? 'OK (eventPricing[0].available 3 -> 2)' : 'identical');
}
