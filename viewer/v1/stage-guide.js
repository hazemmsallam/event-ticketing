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

// Clip the stage's viewing axis to the actual room, not the padded canvas.
// Both the builder (metres) and viewer (layout pixels) use plan coordinates here.
export function hallEntry(outline,target,angle,inset,{distance=Infinity,preferredDistance=0,sightPoints=[],clear=()=>true}={}){
    if(!outline || outline.length<3 || !(inset>0))return null;
    // A ray may graze a sloped wall or run along a re-entrant corner.
    function usable(x,y){
        let a=outline.at(-1);
        for(const b of outline){
            const dx=b.x-a.x,dy=b.y-a.y;
            const t=Math.max(0,Math.min(1,((x-a.x)*dx+(y-a.y)*dy)/(dx*dx+dy*dy||1)));
            if((x-a.x-t*dx)**2+(y-a.y-t*dy)**2<(inset/3)**2)return false;
            a=b;
        }
        return clear(x,y);
    }
    const axis=(origin,turn)=>{
        const dx=Math.sin(turn),dy=Math.cos(turn),crossings=[];
        const side=p=>(p.x-origin.x)*dy-(p.y-origin.y)*dx;
        let a=outline.at(-1),u=side(a);
        for(const b of outline){
            const v=side(b);
            if((u>0)!==(v>0)){
                const t=u/(u-v);
                crossings.push((a.x+t*(b.x-a.x)-origin.x)*dx+(a.y+t*(b.y-a.y)-origin.y)*dy);
            }
            a=b;u=v;
        }
        crossings.sort((a,b)=>a-b);
        return {dx,dy,crossings};
    };
    if(target){
        // A narrow room or a platform with a runway may need an off-centre view.
        let best=null;
        for(const turn of [0,.5,-.5,1,-1,1.25,-1.25,Math.PI/2,-Math.PI/2,Math.PI]){
            const {dx,dy,crossings}=axis(target,angle+turn);
            for(let i=1;i<crossings.length;i+=2){
                const lo=crossings[i-1],hi=crossings[i];
                if(lo>1e-6 || hi<=inset)continue;
                // Only the span containing the stage is visible across a U-shaped room.
                const step=Math.min(inset,hi/3);
                for(let d=Math.min(distance,hi-step);d>=step;d-=step){
                    const x=target.x+d*dx,y=target.y+d*dy;
                    if(!usable(x,y))continue;
                    // Even with the centre visible, an inward corner can hide part of the deck.
                    // Compare the first clear position on each ray, preferring a complete view.
                    const visible=sightPoints.every(p=>{
                        const dx=p.x-x,dy=p.y-y,length=Math.hypot(dx,dy);
                        return !axis({x,y},Math.atan2(dx,dy)).crossings.some(t=>t>0&&t<length-1e-6);
                    });
                    if(visible&&d>=preferredDistance)return {x,y,aim:target};
                    if(!best||(visible&&!best.visible)||(visible===best.visible&&d>best.distance)){
                        best={x,y,distance:d,visible};
                    }
                    break;
                }
            }
        }
        if(best)return {x:best.x,y:best.y,aim:target};
    }
    // No usable stage. The midpoint of the room's bounds can itself be outside.
    // Aim along an uninterrupted chord, favouring the middle of the room.
    const xs=outline.map(p=>p.x),left=Math.min(...xs),width=Math.max(...xs)-left;
    let fallback=null;
    for(const f of [.5,.25,.75]){
        const x=left+f*width,{crossings}=axis({x,y:0},0);
        for(let i=1;i<crossings.length;i+=2){
            const lo=crossings[i-1],hi=crossings[i],span=hi-lo;
            if(span<=0)continue;
            const y=hi-Math.min(inset,span/3);
            if(usable(x,y))return {x,y,aim:{x,y:lo}};
            fallback??={x,y:lo+span/2,aim:{x,y:lo}};
        }
    }
    return fallback;
}
