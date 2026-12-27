import test from 'node:test';
import assert from 'node:assert/strict';
import {createHash,generateKeyPairSync,verify} from 'node:crypto';
import {readFileSync,mkdtempSync,copyFileSync,mkdirSync,rmSync,realpathSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {gunzipSync} from 'node:zlib';
import {fileURLToPath} from 'node:url';
import {join,dirname,basename} from 'node:path';
import signer from '../../../viewer/sign-mobile.cjs';
import packer from '../../../viewer/pack-mobile.cjs';

const root = fileURLToPath(new URL('../../../viewer/v1/',import.meta.url));
const {privateKey,publicKey} = generateKeyPairSync('ed25519');
const hash = data => createHash('sha256').update(data).digest('hex');

test('one pack per profile, with the same signed plan and no unrelated stadium textures', t => {
    const dir = mkdtempSync(join(tmpdir(),'viewer-release-'));
    t.after(() => {
        const target = realpathSync(dir);
        assert.equal(dirname(target), realpathSync(tmpdir()));
        assert.equal(basename(target), basename(dir));
        rmSync(target,{recursive:true,force:true});
    });
    for (const sub of ['venue','plugins']) mkdirSync(join(dir,sub));
    for (const name of signer.assets) copyFileSync(join(root,name),join(dir,name));
    const {envelope} = signer.release(dir,privateKey,51);
    const manifest = Buffer.from(JSON.stringify(envelope));
    const signed = JSON.parse(Buffer.from(envelope.payload,'base64')).files;
    packer.pack(dir,manifest);
    for (const [profile, entries] of Object.entries(packer.profiles)) {
        const file = join(dir,'bundles',profile+'.bin');
        const raw = gunzipSync(readFileSync(file+'.gz'));
        assert.deepEqual(raw,readFileSync(file));
        assert.equal(raw.toString('ascii',0,4),'TVB1');
        assert.deepEqual(raw.subarray(10,10+raw.readUInt32BE(4)),manifest);
        let offset = 10+manifest.length;
        const files = [];
        for (let i=0;i<raw.readUInt16BE(8);i++) {
            const size = raw.readUInt16BE(offset);
            offset += 2;
            const path = raw.toString('utf8',offset,offset+size);
            offset += size;
            const meta = signed[path];
            assert.equal(hash(raw.subarray(offset,offset+meta.size)),meta.sha256);
            offset += meta.size;
            files.push(path.slice('/viewer/v1/'.length));
        }
        assert.equal(offset,raw.length);
        assert.deepEqual(files,entries);
        assert.deepEqual(files.slice(0,3),['index.html','viewer.css','bridge.js']);
        if (profile === 'plan') assert.equal(files.length,3);
        if (profile === 'stadium') assert.ok(!files.some(f=>f.endsWith('.webp')));
    }
    copyFileSync(join(dir,'viewer.js'),join(dir,'bridge.js'));
    assert.throws(()=>packer.pack(dir,manifest),/changed asset/);
});

test('release signs the exact bytes of the mobile distribution', () => {
    const {envelope,publicKey:pin} = signer.release(root,privateKey,43,100);
    const payload = Buffer.from(envelope.payload,'base64');
    const sig = Buffer.from(envelope.signature,'base64');
    assert.equal(envelope.keyId,hash(Buffer.from(pin,'base64')));
    assert.equal(verify(null,payload,publicKey,sig),true);
    const data = JSON.parse(payload);
    assert.equal(data.version,43);
    assert.equal(data.scope,'ticketing/viewer/v1');
    assert.equal(data.expiresAt-data.issuedAt,90*86400);
    assert.equal(Object.keys(data.files).length,signer.assets.length);
    assert.ok(!data.files['/viewer/v1/manifest.json']);
    for(const name of signer.assets){
        const file = readFileSync(join(root,name));
        assert.deepEqual(data.files['/viewer/v1/'+name],{size:file.length,sha256:hash(file)});
    }
    payload[0] ^= 1;
    assert.equal(verify(null,payload,publicKey,sig),false);
});

test('refuse a public key, invalid versions and missing assets', () => {
    assert.throws(()=>signer.release(root,publicKey,1),/signing key/);
    for(const v of [0,-1,1.1,Number.MAX_SAFE_INTEGER+1]){
        assert.throws(()=>signer.release(root,privateKey,v),/release number/);
    }
    assert.throws(()=>signer.release(join(root,'missing'),privateKey,1),/ENOENT/);
});
