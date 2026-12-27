const bands = [
    {clientKey: 'orchestra', name: 'Orchestra', color: '#ae3d2c', radius: 160, base: 10},
    {clientKey: 'gallery', name: 'Gallery', color: '#167772', radius: 326, base: 84},
    {clientKey: 'upper-circle', name: 'Upper Circle', color: '#355887', radius: 492, base: 158}
];
const rows = 7, rowPitch = 20, wedges = 7, sweep = Math.PI / wedges;
const width = 12, height = 10;

function polar(angle, radius) {
    return {x: 700 + radius * Math.sin(angle), y: 665 - radius * Math.cos(angle)};
}

function arc(radius) {
    const segments = wedges * 8;
    return Array.from({length: segments + 1}, (_, i) =>
        polar(-Math.PI / 2 + i * Math.PI / segments, radius));
}

function section({clientKey, name, color, radius, base}) {
    const inner = radius - rowPitch / 2;
    const outer = inner + rows * rowPitch;
    return {
        clientKey, name, color, bookingMode: 'SEATED', capacity: null, serviceFeePerTicket: 0,
        shapeKind: 'POLYGON', points: [...arc(outer), ...arc(inner).reverse()],
        tiering: {mode: 'TIERED', setting: 'OUTDOOR', angle: 180, base, rise: 10}
    };
}

function seatRow(band, radius, rowIndex) {
    const seats = [];
    const rowLabel = String.fromCharCode(64 + rowIndex);
    // Leave room for the rotated corners and rounding to integer coordinates.
    // A 17-unit chord keeps the centre spacing above 15.5 even after rounding.
    const pitch = 2 * Math.asin(17 / (2 * radius));
    const inset = margin => Math.asin((margin + width / 2 + 1.5) / radius);
    const aisle = inset(18 / 2), side = inset(10);
    for (let i = 0; i < wedges; i++) {
        const start = -Math.PI / 2 + i * sweep + (i === 0 ? side : aisle);
        const end = -Math.PI / 2 + (i + 1) * sweep - (i === wedges - 1 ? side : aisle);
        // Allow extra shoulder room in the two wedges beside the entrances.
        const edge = i === 0 || i === wedges - 1;
        const count = 1 + Math.floor((end - start) / pitch - (edge ? 0.5 : 0));
        for (let j = 0; j < count; j++) {
            const angle = start + (end - start) * j / (count - 1);
            const {x, y} = polar(angle, radius);
            const degrees = Math.round(180 + angle * 180 / Math.PI);
            const seatNumber = seats.length + 1;
            seats.push({
                label: rowLabel + '-' + String(seatNumber).padStart(2, '0'),
                rowLabel, rowIndex, seatNumber,
                layoutX: Math.round(x) - width / 2, layoutY: Math.round(y) - height / 2,
                layoutWidth: width, layoutHeight: height,
                rotationDegrees: degrees > 180 ? degrees - 360 : degrees,
                sectionKey: band.clientKey, sectionName: band.name
            });
        }
    }
    return seats;
}

function entrance(label, centerX) {
    return {
        objectType: 'ENTRANCE', label, shape: 'RECTANGLE',
        layoutX: centerX - 64, layoutY: 701, layoutZ: 0, rotationDegrees: 0,
        layoutWidth: 128, layoutDepth: 24, objectHeight: 72
    };
}

/** Fresh portable V1 layout for the Amman Roman Theatre preview. */
export function ammanLayout() {
    const seats = [];
    for (const [i, band] of bands.entries()) {
        for (let row = 0; row < rows; row++) {
            seats.push(...seatRow(band, band.radius + row * rowPitch, i * rows + row + 1));
        }
    }
    return {
        schema: 'event-ticketing.hall-layout', schemaVersion: 1,
        layoutWidth: 1400, layoutHeight: 900, venueStyle: 'GOLD-GOLD',
        stagePoints: [
            {x: 447, y: 694}, {x: 463, y: 678}, {x: 937, y: 678},
            {x: 953, y: 694}, {x: 953, y: 782}, {x: 447, y: 782}
        ],
        sections: bands.map(section),
        layoutObjects: [entrance('West Gate', 260), entrance('East Gate', 1140)],
        seats
    };
}
