// All positions are in the viewer's world coordinates. A tap on a gap or a
// label resolves only within its own section, including duplicate names.
export function nearestSeatId(section,point,chairs){
    let best,minimum=Infinity;
    for(const {seatId} of section.chairs){
        const chair=chairs.get(seatId);
        if(!chair)continue;
        const distance=(point.x-chair.x)**2+(point.y-chair.z)**2;
        if(distance<minimum){best=seatId;minimum=distance;}
    }
    return best;
}

// The editor supplies seat widths and the renderer computes the height of
// each riser. Estimate seated eye height from the model, below the ceiling.
export function seatedPose(chair,stage,ceiling,eye=2.25,rise){
    const {x,z,w,base}=chair;
    const y=Math.min(ceiling-8,base+(rise??Math.max(40,eye*w)));
    return facingStage(x,y,z,stage);
}

// The GA preview uses the same standing height as the walk-through.
export function standingPose(point,floor,stage,ceiling,theatre,rise=theatre?65:70){
    const y=Math.min(ceiling-8,floor+rise);
    return facingStage(point.x,y,point.y,stage);
}

function facingStage(x,y,z,stage){
    const dx=stage.x-x,dz=stage.z-z;
    return {x,y,z,yaw:Math.atan2(dx,-dz),pitch:Math.atan2(stage.y-y,Math.hypot(dx,dz))};
}
