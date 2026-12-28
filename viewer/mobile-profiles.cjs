// Release metadata only. The signed asset list and the app trust policy are independently reviewed.
const registry = require('../src/main/resources/venue-viewer/profiles-v1.json');

function assetList(names) {
    if (!Array.isArray(names) || names.length === 0 || new Set(names).size !== names.length)
        throw Error('Expected a non-empty list of unique viewer assets');
    for (const name of names) {
        if (typeof name !== 'string' || !/^(?:(?:venue|plugins)\/)?[a-z][a-z0-9-]*\.(?:html|css|js|webp)$/.test(name))
            throw Error('Invalid viewer asset path');
    }
    return Object.freeze([...names]);
}

function createProfiles({plan, scene, renderers}) {
    if (!Array.isArray(renderers) || !renderers.length) throw Error('Missing v1 viewer renderers');
    const profiles = {plan: assetList(plan)};
    const runtime = [...profiles.plan, ...assetList(scene)];
    for (const {key, assets} of renderers) {
        if (typeof key !== 'string' || !/^[a-z][a-z0-9-]{0,47}$/.test(key) || Object.hasOwn(profiles, key))
            throw Error('Invalid or duplicate v1 viewer profile');
        if (!Array.isArray(assets)) throw Error('Missing asset list for ' + key);
        profiles[key] = assetList([...runtime, ...assets]);
    }
    return Object.freeze(profiles);
}

module.exports = {profiles: createProfiles(registry), createProfiles};
