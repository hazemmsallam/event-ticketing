// The admin already loads all renderers and uses a synchronous scene handle.
import {openVenue as openScene,planVenue,loadPlugin} from './venue-core.js';
import {buildBallroom,ballroomHeight} from './ballroom.js';
import {openTheatre} from './theatre-scene.js';
import {restoreWingSurfaces,auditoriumShell,buildAuditoriumAccess,velvet} from './auditorium.js';
export * from './venue-core.js';

export async function prepareVenue(layout){
    const {plugin}=planVenue(layout);
    const extension=plugin?await loadPlugin(plugin):{};
    return (host,data,events)=>openVenue(host,data,events,extension);
}

export function openVenue(host,layout,events,extension={}){
    return openScene(host,layout,events,planVenue(layout),{
        ...extension,buildBallroom,ballroomHeight,openTheatre,restoreWingSurfaces,
        auditoriumShell,buildAuditoriumAccess,velvet
    });
}
