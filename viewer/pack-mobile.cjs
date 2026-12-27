// Release-time transport for the existing signed files. No private key required.
const fs = require('node:fs');
const path = require('node:path');
const {createHash} = require('node:crypto');
const {gzipSync} = require('node:zlib');

const plan = ['index.html', 'viewer.css', 'bridge.js'];
const scene = [...plan, 'viewer.js', 'mobile-core.js'];
const textures = names => names.split(' ').map(name => 'venue/' + name + '.webp');
const standard = [...scene, 'venue/linen.webp'];
const stadium = [...scene, 'plugins/stadium-screen-v1.js'];
const profiles = {
    plan, standard, custom:standard,
    auditorium:[...scene, 'mobile-auditorium.js'],
    ballroom:[...standard, 'mobile-ballroom.js', ...textures('carpet ceiling facade flowers setting stage walls')],
    roman:[...scene, 'mobile-roman.js', ...textures('deck homes-light homes leaves rubble stone-n stone')],
    stadium:[...stadium, 'plugins/stadium-v1.js'],
    'custom-stadium':[...stadium, 'plugins/custom-stadium-v1.js'],
    'custom-hall':[...standard, 'plugins/custom-hall-v1.js']
};

function pack(directory, manifest) {
    const envelope = JSON.parse(manifest);
    const {files} = JSON.parse(Buffer.from(envelope.payload, 'base64'));
    const source = new Map();
    for (const name of new Set(Object.values(profiles).flat())) {
        const filename = path.resolve(directory, name);
        if (fs.realpathSync(filename) !== filename) throw Error('Invalid path: ' + name);
        const bytes = fs.readFileSync(filename);
        const meta = files['/viewer/v1/' + name];
        if (!meta || bytes.length !== meta.size || meta.sha256 !== createHash('sha256').update(bytes).digest('hex'))
            throw Error('Re-sign changed asset: ' + name);
        source.set(name, bytes);
    }
    const dest = path.join(directory, 'bundles');
    fs.mkdirSync(dest, {recursive:true});
    if (fs.realpathSync(dest) !== path.resolve(dest)) throw Error('Unexpected bundle directory');
    for (const [profile, names] of Object.entries(profiles)) {
        // TVB1, big-endian manifest length and entry count, then manifest and
        // length-prefixed paths. File sizes come exclusively from the signed manifest.
        const header = Buffer.alloc(10);
        header.write('TVB1');
        header.writeUInt32BE(manifest.length, 4);
        header.writeUInt16BE(names.length, 8);
        const parts = [header, manifest];
        for (const name of names) {
            const uri = Buffer.from('/viewer/v1/' + name);
            const length = Buffer.alloc(2);
            length.writeUInt16BE(uri.length);
            parts.push(length, uri, source.get(name));
        }
        const data = Buffer.concat(parts);
        if (data.length > 8 * 1024 * 1024) throw Error('Oversized bundle: ' + profile);
        for (const [suffix, bytes] of [['.bin', data], ['.bin.gz', gzipSync(data, {level:9})]]) {
            const file = path.join(dest, profile + suffix);
            const tmp = file + '.' + process.pid + '.tmp';
            fs.writeFileSync(tmp, bytes, {flag:'wx'});
            fs.renameSync(tmp, file);
        }
    }
}

if (require.main === module) {
    const directory = path.resolve(__dirname, 'v1');
    pack(directory, fs.readFileSync(path.join(directory, 'manifest.json')));
}
module.exports = {pack, profiles};
