// Sign only the reviewed mobile distribution. The API server never needs this key.
const fs = require('node:fs');
const path = require('node:path');
const {createHash, createPrivateKey, createPublicKey, sign, verify} = require('node:crypto');
const root = path.join(__dirname, 'v1');
const assets = [
    'index.html', 'viewer.css', 'bridge.js', 'viewer.js', 'mobile-core.js',
    'mobile-roman.js', 'mobile-auditorium.js', 'mobile-ballroom.js',
    'plugins/custom-hall-v1.js', 'plugins/custom-stadium-v1.js',
    'plugins/banquet-kit-v1.js', 'plugins/banquet-shapes-v1.js', 'plugins/finishes-v1.js',
    'plugins/stadium-screen-v1.js', 'plugins/stadium-v1.js',
    ...'carpet ceiling deck facade flowers homes-light homes leaves linen rubble setting stage stone-n stone walls'
        .split(' ').map(name => 'venue/'+name+'.webp')
];
const digest = b => createHash('sha256').update(b).digest('hex');

function release(directory, key, version, now = Math.floor(Date.now()/1000)) {
    if (key.type !== 'private' || key.asymmetricKeyType !== 'ed25519') throw Error('Expected Ed25519 signing key');
    if (!Number.isSafeInteger(version) || version < 1) throw Error('Expected positive, increasing release number');
    const publicKey = createPublicKey(key);
    const pin = Buffer.from(publicKey.export({format:'jwk'}).x, 'base64url');
    const files = {};
    for (const name of assets) {
        const file = path.resolve(directory, name);
        if (fs.realpathSync(file) !== file || !fs.statSync(file).isFile()) throw Error('Invalid asset: '+name);
        const data = fs.readFileSync(file);
        if (!data.length || data.length > 4*1024*1024) throw Error('Invalid asset size: '+name);
        files['/viewer/v1/'+name] = {size:data.length,sha256:digest(data)};
    }
    const payload = Buffer.from(JSON.stringify({
        scope:'ticketing/viewer/v1',version,issuedAt:now,expiresAt:now+90*86400,files
    }));
    const signature = sign(null,payload,key);
    if (!verify(null,payload,publicKey,signature)) throw Error('Release verification failed');
    const envelope = {keyId:digest(pin),payload:payload.toString('base64'),signature:signature.toString('base64')};
    return {envelope,publicKey:pin.toString('base64'),version};
}

if (require.main === module) {
    const key = createPrivateKey({key:Buffer.from(fs.readFileSync(0,'utf8').trim(),'base64'),format:'der',type:'pkcs8'});
    const {envelope,publicKey,version} = release(root,key,Number(process.argv[2]));
    const file = path.join(root,'manifest.json');
    if (fs.existsSync(file)) {
        const previous = JSON.parse(fs.readFileSync(file,'utf8'));
        const last = JSON.parse(Buffer.from(previous.payload,'base64').toString('utf8'));
        if (version <= last.version) throw Error('Use a new, increasing release number');
    }
    const tmp=file+'.'+process.pid+'.tmp';
    const manifest = Buffer.from(JSON.stringify(envelope));
    require('./pack-mobile.cjs').pack(root,manifest);
    fs.writeFileSync(tmp,manifest,{flag:'wx'});
    fs.renameSync(tmp,file);
    console.log(JSON.stringify({VIEWER_PUBLIC_KEY:publicKey,VIEWER_MIN_VERSION:String(version)}));
}
module.exports={release,assets};
