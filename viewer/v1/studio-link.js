import {layoutSeatingTiers} from './seating-tiers.js';

// The host supplies only geometry and seat identity. Never infer a seat ID
// from a label, table number, instance index or pricing category.
export function studioFromHall(layout){
    const W=layout.layoutWidth,H=layout.layoutHeight;
    if(!Number.isFinite(W)||!Number.isFinite(H)||W<=0||H<=0||W>12000||H>12000)
        throw Error('Invalid room bounds');
    const ids=new Set(),objects=[];
    let next=0;
    function make(kind,name,x,y,w,h,extra={}){
        const o={kind,name,x,y,w,h,id:next++,angle:0,color:'#475268',pattern:'flat',rows:1,cols:1,count:1,chairs:6,bend:0,...extra};
        objects.push(o);
        return o;
    }
    function polygon(kind,name,points,extra){
        const xs=points.map(p=>p.x),ys=points.map(p=>p.y);
        const x=Math.min(...xs),y=Math.min(...ys),w=Math.max(1,Math.max(...xs)-x),h=Math.max(1,Math.max(...ys)-y);
        return make(kind,name,x,y,w,h,{...extra,points:points.map(p=>[(p.x-x)/w,(p.y-y)/h])});
    }
    if(layout.stagePoints?.length)polygon('stage','Stage',layout.stagePoints,{color:'#30364c'});
    const groups=layout.sections.map((section,i)=>({section,i,seats:[],tables:[]}));
    const loose={seats:[],tables:[]};
    const byKey=new Map(),byName=new Map();
    for(const group of groups){
        const {clientKey,name}=group.section;
        if(clientKey)byKey.set(clientKey,group);
        byName.set(name,byName.has(name)?null:group);
    }
    layout.seats.forEach(seat=>{
        if(!Number.isSafeInteger(seat.seatId)||seat.seatId<1||ids.has(seat.seatId))
            throw Error('Invalid seat ID');
        ids.add(seat.seatId);
        const group=seat.sectionKey?byKey.get(seat.sectionKey):byName.get(seat.sectionName);
        (group||loose).seats.push(seat);
    });
    // Android v1 already passes viewerData on layout objects through to us.
    // This zero-footprint transport record is not furniture or a pick target.
    const viewerData=layout.layoutObjects.find(t=>t.objectType==='SEATING_TIERS')?.viewerData;
    const config=viewerData?.sections||{};
    // A stand owns geometry only. The seat's section key still owns its
    // colour, label, camera target and price, even across multiple stands.
    const stands=viewerData?.stands??[],standKeys=new Set(),standSeats=new Map();
    for(const stand of stands){
        if(!stand.key||standKeys.has(stand.key)||!Array.isArray(stand.seatIds))
            throw Error('Invalid stand key or membership');
        standKeys.add(stand.key);
        for(const id of stand.seatIds){
            if(!ids.has(id)||standSeats.has(id))throw Error('Invalid stand seat ID');
            standSeats.set(id,stand);
        }
    }
    const offers=new Map();
    for(const offer of layout.tables??[]){
        if(!Number.isSafeInteger(offer.tableId)||offer.tableId<1||offers.has(offer.tableId))
            throw Error('Invalid table ID');
        if(offer.seatIds?.some(id=>standSeats.has(id)))throw Error('Ambiguous stand and table seat');
        offers.set(offer.tableId,offer);
    }
    const seenTables=new Set();
    layout.layoutObjects.forEach(t=>{
        if(t.objectType==='SEATING_TIERS')return;
        if(t.objectType!=='TABLE'){
            make('gate',t.label||t.objectType,t.layoutX,t.layoutY,t.layoutWidth,t.layoutDepth,
                {angle:t.rotationDegrees,source:t});
            return;
        }
        const offer=offers.get(t.id);
        if(offer){
            if(seenTables.has(t.id))throw Error('Ambiguous table ID');
            seenTables.add(t.id);
            const owner=byKey.get('section:'+offer.sectionId);
            if(owner){
                owner.tables.push(t);
                return;
            }
        }
        const x=t.layoutX+t.layoutWidth/2,y=t.layoutY+t.layoutDepth/2;
        const group=groups.find(g=>insideZone(g.section.points||[],{x,y}));
        const matching=[...groups,loose].filter(g=>t.label&&g.seats.some(s=>s.rowLabel===t.label));
        (group||(matching.length===1?matching[0]:loose)).tables.push(t);
    });
    if(seenTables.size!==offers.size)throw Error('Missing table geometry');
    if(loose.tables.length||loose.seats.length)groups.push(loose);
    for(const group of groups.flatMap(g=>cameraZones(g,standSeats))){
        const {section,seats,tables}=group;
        const corners=[...seats,...tables].flatMap(t=>[{x:t.layoutX,y:t.layoutY},
            {x:t.layoutX+t.layoutWidth,y:t.layoutY+(t.layoutHeight??t.layoutDepth)}]);
        const bounded=!group.shared&&section?.points?.length>=3;
        const points=bounded?section.points:corners.length?corners:[{x:0,y:0},{x:layout.layoutWidth,y:layout.layoutHeight}];
        const o=polygon('section',section?.name||'Unassigned',points,{
            color:/^#[0-9a-f]{6}$/i.test(section?.color)?section.color:'#64748b',
            imported:true,unassigned:!section,source:section,manual:[],loose:[],pattern:'rect'
        });
        if(group.stand)o.zoneStand=group.stand.key;
        if(!bounded)delete o.points;
        const linked=new Map(),members=new Map();
        for(const [i,t] of tables.entries()){
            const offer=offers.get(t.id);
            const spec={num:i+1,source:t,shape:t.shape,x:t.layoutX+t.layoutWidth/2-o.x,y:t.layoutY+t.layoutDepth/2-o.y,
                tableId:offer?.tableId,display:offer?.label,w:t.layoutWidth,d:t.layoutDepth,size:12,count:0,members:[]};
            o.manual.push(spec);
            if(offer){
                for(const id of offer.seatIds??[])members.set(id,spec);
            }else if(t.label)linked.set(t.label,linked.has(t.label)?null:spec);
        }
        // Older maps display "9" on the table and use e.g. "B9" for the row.
        // Never infer across sections or where more than one row shares that suffix.
        const aliases=new Map();
        if(section)for(const row of new Set(seats.map(s=>s.rowLabel))){
            const number=/^[^0-9]+([0-9]+)$/.exec(row)?.[1];
            if(number&&linked.has(number))aliases.set(number,aliases.has(number)?null:row);
        }
        for(const [number,row] of aliases){
            if(row&&!linked.has(row)&&!seats.some(s=>s.rowLabel===number))linked.set(row,linked.get(number));
        }
        for(const seat of seats){
            const spec=standSeats.has(seat.seatId)?null:members.get(seat.seatId)??linked.get(seat.rowLabel);
            const s={seatId:seat.seatId,label:seat.label,rowLabel:seat.rowLabel,
                x:seat.layoutX-o.x,y:seat.layoutY-o.y,w:seat.layoutWidth,h:seat.layoutHeight,rotation:seat.rotationDegrees};
            if(spec){
                s.x-=spec.x;s.y-=spec.y;
                spec.members.push(s);spec.size=s.w;spec.count++;
            }else o.loose.push(s);
        }
    }
    const layoutGroups=objects.map(group);
    // A vacant surface contributes geometry even without a single bookable seat.
    const groups3d=stands.length?splitStands(layoutGroups,stands,standSeats,polygon,viewerData?.hallScene):layoutGroups;
    const screens=layout.layoutObjects.filter(t=>t.objectType==='SCREEN');
    const legacyArena=screens.some(t=>t.label==='BOOTH');
    for(const g of groups3d){
        if(g.o.kind!=='section'||g.o.unassigned||g.o.standKey)continue;
        const section=g.o.source;
        layoutSeatingTiers(g,config[section.clientKey]??section.tiering,legacyArena);
    }
    // Adding a stand to a ballroom should not also replace its room style.
    const arena=screens.some(t=>t.label==='STAND')||legacyArena&&groups3d.some(g=>g.tiers?.length);
    const stage=groups3d.find(g=>g.o.kind==='stage');
    const hallScene=viewerData?.hallScene??layout.sections.find(s=>s.hallScene)?.hallScene;
    if(stage&&arena)orientRig(stage,W,H);
    else if(stage&&hallScene){
        if(stage.points.length>=3&&stage.points.length<64)alignBackdrop(stage);
        else orientRig(stage,W,H);
        stage.o.deckSign=builderDeckSign(stage,hallScene.outline);
    }
    return {W,H,hallScene,groups:groups3d,layoutGroups,venueStyle:viewerData?.baseStyle??layout.venueStyle,arena,
        architectureTemplate:layout.architectureTemplate??viewerData?.architectureTemplate,
        rendererKey:layout.rendererKey??viewerData?.rendererKey,
        rendererVersion:layout.rendererVersion??viewerData?.rendererVersion,
        appearance:layout.appearance??viewerData?.appearance};
}

// Keep the physical stand for label elevation and seat preview even when a
// price zone has an explicit polygon. A shared fare still needs local targets.
function cameraZones(g,standSeats){
    if(!standSeats.size||!g.seats.some(seat=>standSeats.has(seat.seatId)))return [g];
    const zones=new Map();
    if(g.tables.length)zones.set(undefined,{...g,seats:[]});
    for(const seat of g.seats){
        const stand=standSeats.get(seat.seatId);
        if(!zones.has(stand))zones.set(stand,{stand,section:g.section,seats:[],tables:[]});
        zones.get(stand).seats.push(seat);
    }
    if(zones.size>1)for(const zone of zones.values())zone.shared=true;
    return [...zones.values()];
}

// Build each platform once from the entire physical row, independently of
// the sales boundaries. Keep ordinary floor chairs, tables and GA in place.
function splitStands(layoutGroups,stands,standSeats,polygon,scene){
    const physical=[],byId=new Map(),zones=new Map();
    const floors=new Map();
    for(const stand of stands){
        if(stand.type==='FLAT'&&stand.tiering?.base>0){
            for(const id of stand.flatSectionIds??[])floors.set('section:'+id,stand.tiering.base);
        }
        const ids=stand.admissionSectionIds??[];
        if(!Array.isArray(ids))
            throw Error('Invalid admission stand membership');
        for(const id of ids){
            const key='section:'+id;
            if(!Number.isSafeInteger(id)||id<=0||ids.indexOf(id)!==ids.lastIndexOf(id))throw Error('Invalid admission section ID');
            zones.set(key,null);
        }
    }
    for(const g of layoutGroups){
        const key=g.o.source?.clientKey;
        const base=floors.get(key);
        if(base){
            g.floorHeight=base;
            for(const item of [...g.chairs,...g.tables])item.elevation=base;
        }
        if(zones.has(key)){
            if(zones.get(key)||g.chairs.length||g.tables.length||!(g.o.source.points?.length>=3))
                throw Error('Invalid admission section geometry');
            zones.set(key,g);
            continue;
        }
        const floor=g.chairs.filter(seat=>{
            if(!standSeats.has(seat.seatId))return true;
            byId.set(seat.seatId,{seat,o:g.o});
            return false;
        });
        if(floor.length===g.chairs.length)physical.push(g);
        else if(floor.length||g.tables.length)physical.push({...g,chairs:floor});
    }
    for(const stand of stands){
        const flat=stand.type==='FLAT',empty=!stand.seatIds.length&&!(flat&&stand.hasSeating);
        // Older layouts could include an unused link with no footprint or levels.
        const admission=stand.admissionSectionIds?.map(id=>zones.get('section:'+id));
        if(admission?.some(g=>!g))throw Error('Missing admission section');
        if(empty&&!flat&&stand.steps==null&&!admission?.length)continue;
        if(!(stand.points?.length>=3)||stand.tiering?.mode!==(flat?'FLAT':'TIERED'))throw Error('Invalid stand geometry');
        const o=polygon('section',stand.name,stand.points,{standKey:stand.key,source:stand,
            surfaceType:stand.type,surfaceUse:admission?.length?'GENERAL_ADMISSION':empty?'EMPTY':'SEATED'});
        o.loose=stand.seatIds.map(id=>{
            const {o:owner,seat}=byId.get(id);
            return {...seat,x:seat.x+owner.x-o.x,y:seat.y+owner.y-o.y,
                section:owner.source,color:owner.color};
        });
        const platform=group(o);
        // Keep the original zone groups for section hit testing and pricing. Only
        // the shared surface owns geometry, even for a front/back division.
        if(admission?.length)platform.admissionZones=admission;
        let tiering=stand.tiering;
        const builder=stand.key.startsWith('hall-')&&Number.isInteger(stand.steps);
        // Only layouts predating the structure switch infer suspension from a key.
        const suspended=tiering.structure==null?builder&&/^hall-balc(?:-\d+)?$/.test(stand.key)
            :tiering.structure==='SUSPENDED';
        if(flat&&tiering.base>0)platform.floorHeight=tiering.base;
        if((empty||admission?.length||builder)&&!flat){
            if(!Number.isInteger(stand.steps)||stand.steps<1||stand.steps>30)throw Error('Invalid stand steps');
            const heights={};
            for(let i=1;i<=stand.steps;i++)heights[i]=tiering.heights?.[i]??tiering.base+(i-1)*tiering.rise;
            tiering={...tiering,mode:admission?.length?'TERRACE':tiering.mode,heights};
        }
        if(builder&&!flat){
            platform.treadFrame=scene?.treadFrames?.[stand.key];
            if(!suspended)
                platform.entrances=scene?.props?.filter(p=>p.type==='door'||p.type==='exit');
        }
        layoutSeatingTiers(platform,tiering);
        if(suspended){
            // The designer draws a suspended 45 cm slab, not a solid podium.
            const underside=Math.max(0,tiering.base-24*.45);
            platform.underside=underside;
            if(platform.balcony)platform.balcony.underside=underside;
            for(const tread of platform.curvedTreads??[])tread.underside=underside;
        }
        for(const chair of platform.chairs){
            const {seat}=byId.get(chair.seatId);
            seat.elevation=chair.elevation;
            seat.rotation=chair.rotation;
        }
        physical.push(platform);
    }
    return physical;
}

// Hall Builder stores a polygon, not its transient dock().free flag. Test its
// rear edge against the actual walls, including angled corners and recesses.
function builderDeckSign({o,path,points},outline){
    if(!outline?.length||points.length<3)return;
    const scale=24,eps=.001;
    if(points.length!==64){ // The circular deck always carries its artwork flat.
        const [a,b]=points,dx=b.x-a.x,dy=b.y-a.y,w=Math.hypot(dx,dy);
        if(w<1)return;
        // Rear edge [0,w] in local pixels, with positive y behind the stage.
        const wall=outline.map(p=>({x:((p.x-a.x)*dx+(p.y-a.y)*dy)/w,
                                    y:((p.x-a.x)*dy-(p.y-a.y)*dx)/w}));
        for(let i=0;i<wall.length;i++){
            const p=wall[i],q=wall[(i+1)%wall.length],u=q.x-p.x,v=q.y-p.y;
            const distance=(x,y)=>{
                const t=Math.max(0,Math.min(1,((x-p.x)*u+(y-p.y)*v)/(u*u+v*v||1)));
                return Math.hypot(x-p.x-t*u,y-p.y-t*v);
            };
            // Free stages have 3.2 m behind the centre. Corner stages touch
            // the two walls when extended 30 cm backwards along their normal.
            if(distance(w/2,0)<3.2*scale-eps||distance(0,.3*scale)<eps||distance(w,.3*scale)<eps)return;
            // On a narrow wall dock() tries progressively deeper placements
            // until the entire rear edge fits, even on a curved room boundary.
            if(Math.abs(v)<eps&&Math.max(p.x,q.x)>=0&&Math.min(p.x,q.x)<=w){
                const step=(p.y/scale-.35)/.4;
                if(p.y>0&&p.y<6*scale&&Math.abs(step-Math.round(step))<eps)return;
            }
        }
    }
    // A runway extends the bounding box. Keep the artwork on the main deck.
    const depth=path.length===8?path[2].y:o.h;
    const width=Math.min(o.w*.70,depth*.78*16/7),height=width*7/16;
    const x=o.w/2,y=path.length===35?path[2].y+o.w*.2:depth/2; // semicircular apron
    if(width>0&&[-1,1].every(i=>[-1,1].every(j=>insideZone(path,{x:x+i*width/2,y:y+j*height/2})))){
        return {centre:rotate(o,x,y),width,height};
    }
}

// Builder stages start with their back edge. Rebase the local polygon
// without rotating its world-space footprint, including on diagonal walls.
function alignBackdrop({o,points,path}){
    const [a,b]=points,angle=Math.atan2(b.y-a.y,b.x-a.x);
    const c=Math.cos(angle),s=Math.sin(angle);
    const u=points.map(p=>p.x*c+p.y*s),v=points.map(p=>p.y*c-p.x*s);
    const left=Math.min(...u),top=Math.min(...v);
    o.w=Math.max(...u)-left;o.h=Math.max(...v)-top;
    const x=left+o.w/2,y=top+o.h/2;
    o.x=x*c-y*s-o.w/2;o.y=x*s+y*c-o.h/2;o.angle=angle*180/Math.PI;
    path.forEach((p,i)=>{p.x=u[i]-left;p.y=v[i]-top});
}

// Align the lighting truss and the Inside camera with the wall behind the
// stage. Keep the original world polygon for the extruded stage and its rim.
function orientRig({o,path},W,H){
    const cx=o.x+o.w/2,cy=o.y+o.h/2;
    const dx=cx/W-.5,dy=cy/H-.5;
    o.angle=Math.abs(dx)>Math.abs(dy)?(dx<0?-90:90):(dy<0?0:180);
    if(!o.angle)return;
    const {w,h}=o;
    for(const p of path){
        const {x,y}=p;
        if(o.angle===-90){p.x=h-y;p.y=x;}
        else if(o.angle===90){p.x=y;p.y=w-x;}
        else{p.x=w-x;p.y=h-y;}
    }
    if(Math.abs(o.angle)===90){
        o.w=h;o.h=w;o.x=cx-h/2;o.y=cy-w/2;
    }
}

function zoneRect(x,y,w,h){return [{x,y},{x:x+w,y},{x:x+w,y:y+h},{x,y:y+h}];}
export function insideZone(points,p){
    let hit=false;
    for(let i=0,j=points.length-1;i<points.length;j=i++){
        const a=points[i],b=points[j];
        if((a.y>p.y)!==(b.y>p.y)&&p.x<(b.x-a.x)*(p.y-a.y)/(b.y-a.y)+a.x)hit=!hit;
    }
    return hit;
}
export function rotate(o,x,y){
    const a=o.angle*Math.PI/180,c=Math.cos(a),s=Math.sin(a);
    return {x:o.x+o.w/2+(x-o.w/2)*c-(y-o.h/2)*s,y:o.y+o.h/2+(x-o.w/2)*s+(y-o.h/2)*c};
}
function group(o){
    const path=o.points?o.points.map(([u,v])=>({x:u*o.w,y:v*o.h})):zoneRect(0,0,o.w,o.h);
    const chairs=[...(o.loose||[])],tables=[];
    for(const t of o.manual||[]){
        const label='table:'+t.num;
        tables.push({x:t.x-t.w/2,y:t.y-t.d/2,w:t.w,d:t.d,shape:t.shape,label,tableId:t.tableId,
            rotation:t.source.rotationDegrees,display:t.display||t.source.label?.replace(/^[A-Z]+:/,'')||String(t.num)});
        for(const seat of t.members)chairs.push({...seat,x:t.x+seat.x,y:t.y+seat.y,rowLabel:label});
    }
    return {o,path,points:path.map(p=>rotate(o,p.x,p.y)),chairs,tables};
}

// Flat surfaces carry table membership, not raised platforms.
export function usesBallroom(groups){
    return groups.some(g=>g.tables?.length)&&!groups.some(g=>g.tiers?.length||
        (g.o.standKey&&g.o.surfaceType!=='FLAT')||g.admissionZones?.length);
}
