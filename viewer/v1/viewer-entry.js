import {openVenue,planVenue,loadPlugin} from './venue-core.js';

const renderers={
    roman:()=>import('./theatre-scene.js'),
    ballroom:()=>import('./ballroom.js'),
    auditorium:()=>import('./auditorium.js'),
};

// WebView may send availability or a camera action before the module arrives.
// Keep the newest state and never attach a stale scene after navigation.
export function openMobile(host,layout,events,loaders=renderers,open=openVenue){
    const plan=planVenue(layout);
    const load=plan.plugin?()=>loadPlugin(plan.plugin):loaders[plan.kind];
    if(!load)return open(host,layout,events,plan,{});
    let scene,closed=false,pendingState,pendingCamera;
    load().then(modules=>{
        if(closed)return;
        scene=open(host,layout,events,plan,modules);
        if(closed){scene.dispose();return;}
        if(pendingState)scene.state(pendingState);
        if(pendingCamera)scene.camera(...pendingCamera);
        pendingState=pendingCamera=null;
    }).catch(()=>{if(!closed)events.failed();});
    return {
        state(value){if(scene)scene.state(value);else pendingState=value;},
        camera(...args){if(scene)scene.camera(...args);else pendingCamera=args;},
        dispose(){closed=true;scene?.dispose();}
    };
}
