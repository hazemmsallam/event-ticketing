import {selectionModel,tapTracker} from './seat-input.js';

const orange='#ff923d',grey='#716e77';
const tint=s=>/^#[0-9a-f]{6}$/i.test(s)?s:'#588acf';
const clamp=(x,a,b)=>Math.min(b,Math.max(a,x));

// Use a chord inside the polygon. A bounding-box centre can fall in the
// orchestra pit of an arc or in the stage cutout of a general admission area.
export function anchor(points){
    let top=Infinity,bottom=-Infinity;
    for(const p of points){top=Math.min(top,p.y);bottom=Math.max(bottom,p.y);}
    let best={span:0};
    for(const f of [.5,.35,.65,.2,.8]){
        const y=top+(bottom-top)*f, crossings=[];
        let a=points.at(-1);
        for(const b of points){
            if((a.y>y)!==(b.y>y))crossings.push(a.x+(b.x-a.x)*(y-a.y)/(b.y-a.y));
            a=b;
        }
        crossings.sort((a,b)=>a-b);
        for(let i=1;i<crossings.length;i+=2){
            const span=crossings[i]-crossings[i-1];
            if(span>best.span*1.25)best={span,y,x:crossings[i]-span/2};
        }
    }
    return best;
}

function zone(s){
    const path=new Path2D();
    for(const p of s.points)path.lineTo(p.x,p.y);
    path.closePath();
    return {...s,path,...anchor(s.points),color:tint(s.color)};
}

function footprint(o){
    const w=o.layoutWidth,h=o.layoutHeight??o.layoutDepth;
    const angle=(o.rotationDegrees||0)*Math.PI/180;
    return {x:o.layoutX+w/2,y:o.layoutY+h/2,w,h,angle,cos:Math.cos(angle),sin:Math.sin(angle),
        round:['ROUND','CIRCLE','OVAL','ELLIPSE'].includes(o.shape),label:o.label};
}

export function inventory(layout){
    const owners=new Map(),offers=new Set();
    for(const t of layout.tables??[]){
        offers.add(t.tableId);
        for(const id of t.seatIds??[])owners.set(id,t.tableId);
    }
    const colors=new Map(layout.sections.map(s=>[s.clientKey,tint(s.color)]));
    const seats=layout.seats.map(s=>({...footprint(s),seatId:s.seatId,tableId:owners.get(s.seatId),
        color:colors.get(s.sectionKey)??'#588acf'}));
    const tables=layout.layoutObjects.filter(t=>t.objectType==='TABLE').map(t=>({...footprint(t),
        tableId:offers.has(t.id)?t.id:null}));
    return {seats,tables};
}

export function hit(items,x,y){
    for(let i=items.length-1;i>=0;i--){
        const p=items[i],dx=x-p.x,dy=y-p.y;
        const u=2*(dx*p.cos+dy*p.sin)/p.w,v=2*(dy*p.cos-dx*p.sin)/p.h;
        if(p.round?u*u+v*v<=1:Math.abs(u)<=1&&Math.abs(v)<=1)return p;
    }
}

export function openPlan(host,layout,events){
    const canvas=document.createElement('canvas'),ctx=canvas.getContext('2d');
    if(!ctx||!(layout.layoutWidth>0&&layout.layoutHeight>0))throw Error('Invalid plan');
    const choice=selectionModel(layout.seats,events.toggle,events.announce);
    const {seats,tables}=inventory(layout);
    const scene=layout.layoutObjects.find(o=>o.objectType==='SEATING_TIERS')?.viewerData?.hallScene
        ??layout.sections.find(s=>s.hallScene)?.hallScene;
    const room=scene?.outline?.length>=3?zone({points:scene.outline}):null;
    const zones=layout.sections.filter(s=>s.points?.length>=3).map(zone);
    const stage=layout.stagePoints?.length>=3?zone({points:layout.stagePoints,name:'STAGE'}):null;
    const W=layout.layoutWidth,H=layout.layoutHeight;
    const stadium=layout.hallType==='STADIUM';
    const gates=layout.layoutObjects.filter(o=>['GATE','ENTRANCE','GATE_LINE','GATE_RECESS'].includes(o.objectType))
        .map(o=>({...footprint(o),kind:o.objectType}));
    let width,height,dpr,scale,fit,x,y,raf,admissions={},soldOut=new Set(),first=true,closed=false;
    function request(){
        if(raf||closed)return;
        raf=requestAnimationFrame(()=>{
            raf=null;
            try{draw();}catch{events.failed();}
        });
    }
    function bound(){
        const pad=Math.min(width,height)*.18;
        x=clamp(x,pad-W*scale,width-pad);
        y=clamp(y,pad-H*scale,height-pad);
        request();
    }
    function reset(){
        scale=fit;
        x=(width-W*scale)/2;y=(height-H*scale)/2;
        request();
    }
    function resize(){
        const oldW=width,oldH=height,oldFit=fit;
        width=host.clientWidth;height=host.clientHeight;
        dpr=Math.min(2,devicePixelRatio||1);
        canvas.width=Math.round(width*dpr);canvas.height=Math.round(height*dpr);
        fit=.94*Math.min(width/W,height/H);
        if(!oldFit||scale===oldFit)return reset();
        x=width/2-(oldW/2-x)*fit/oldFit;
        y=height/2-(oldH/2-y)*fit/oldFit;
        scale*=fit/oldFit;
        bound();
    }
    function zoom(factor,cx,cy,dx=0,dy=0){
        if(!scale)return;
        const next=clamp(scale*factor,fit,fit*128);
        x=cx+dx-(cx-x)*next/scale;y=cy+dy-(cy-y)*next/scale;
        scale=next;
        bound();
    }
    function camera(action,id){
        if(action==='fit')reset();
        if(action==='zoomIn'||action==='zoomOut')zoom(action==='zoomIn'?1.4:1/1.4,width/2,height/2);
        if(action==='focusSeat'){
            const p=seats.find(s=>s.seatId===id);
            if(!p)return;
            scale=clamp(42/p.w,fit,fit*128);
            x=width/2-p.x*scale;y=height/2-p.y*scale;
            events.announce(p.label);
            bound();
        }
    }
    function text(value,cx,cy,size,max,color='#fff'){
        if(!value||max<6)return;
        ctx.font='bold '+size+'px system-ui,sans-serif';
        ctx.fillStyle=color;
        ctx.fillText(value,cx,cy,max);
    }
    function tile(p,table){
        const cx=x+p.x*scale,cy=y+p.y*scale,w=p.w*scale,h=p.h*scale,r=Math.max(w,h);
        if(cx<-r||cy<-r||cx>width+r||cy>height+r)return;
        const status=p.tableId?events.tableStatus(p.tableId):table?null:choice.status(p.seatId);
        const selected=status==='selected';
        const color=selected?orange:status==='unavailable'?grey:table?status?'#e8d5bc':'#5e5147':p.color;
        ctx.fillStyle=color;
        if(!table&&r<5&&!selected){
            ctx.fillRect(cx-w*.43,cy-h*.43,Math.max(.7,w*.86),Math.max(.7,h*.86));
            return;
        }
        ctx.save();
        ctx.translate(cx,cy);ctx.rotate(p.angle);
        ctx.beginPath();
        if(p.round)ctx.ellipse(0,0,w*.48,h*.48,0,0,Math.PI*2);
        else{
            const k=table ? .47 : .44;
            if(ctx.roundRect)ctx.roundRect(-w*k,-h*k,w*k*2,h*k*2,Math.min(w,h)*.18);
            else ctx.rect(-w*k,-h*k,w*k*2,h*k*2);
        }
        ctx.fill();
        ctx.lineWidth=selected?1.6:1;
        ctx.strokeStyle=selected?'#ffe6bf':'#ffffff44';
        if(selected||r>9)ctx.stroke();
        ctx.restore();
        if(w>18&&h>11){
            const value=selected&&w<30?'✓':p.label;
            const size=Math.min(13,h*.46);
            if(!selected&&(!table||!status)){
                ctx.font='bold '+size+'px system-ui,sans-serif';
                ctx.strokeStyle='#0009';ctx.lineWidth=2;
                ctx.strokeText(value||'',cx,cy,w*.77);
            }
            text(value,cx,cy,size,w*.77,selected||(table&&status)?'#231510':'#fff');
        }
    }
    function access(p){
        const w=p.w*scale,h=p.h*scale;
        ctx.save();
        ctx.translate(x+p.x*scale,y+p.y*scale);
        ctx.rotate(p.angle);
        ctx.strokeStyle='#b4c3d6';ctx.lineWidth=clamp(5*scale,1,4);
        if(p.kind==='GATE_LINE'||p.kind==='GATE_RECESS'){
            ctx.beginPath();
            if(p.kind==='GATE_LINE'){ctx.moveTo(-w/2,0);ctx.lineTo(w/2,0);}
            else{
                ctx.moveTo(-w/2,-h/2);ctx.lineTo(-w/2,h/2);
                ctx.lineTo(w/2,h/2);ctx.lineTo(w/2,-h/2);
            }
            ctx.stroke();
        }else{
            ctx.fillStyle='#214641';ctx.fillRect(-w/2,-h/2,w,h);
            if(h>8)text(p.label||'↑',0,0,Math.min(h*.72,12),w*.95);
        }
        ctx.restore();
    }
    function draw(){
        if(!scale)return;
        ctx.setTransform(dpr,0,0,dpr,0,0);
        ctx.clearRect(0,0,width,height);
        ctx.textAlign='center';ctx.textBaseline='middle';
        ctx.save();ctx.translate(x,y);ctx.scale(scale,scale);
        if(room){
            ctx.strokeStyle='#c6bcaf';ctx.lineWidth=3/scale;ctx.stroke(room.path);
            ctx.clip(room.path);
        }
        ctx.lineWidth=1.3/scale;
        for(const z of zones){
            const selected=admissions[z.clientKey]>0;
            const color=soldOut.has(z.clientKey)?grey:z.color;
            ctx.fillStyle=selected?'#ff923d55':color+(events.isAdmission(z.clientKey)?'66':'22');
            ctx.strokeStyle=selected?orange:color;
            ctx.fill(z.path);ctx.stroke(z.path);
        }
        if(stage){
            ctx.fillStyle=stadium?'#204838':'#40384b';ctx.fill(stage.path);
            ctx.strokeStyle='#c0afcf';ctx.stroke(stage.path);
        }
        ctx.setTransform(dpr,0,0,dpr,0,0);
        for(const p of gates)access(p);
        for(const p of tables)tile(p,true);
        for(const p of seats)tile(p,false);
        if(stage)text(stadium?'PITCH':'STAGE',x+stage.x*scale,y+stage.y*scale,11,stage.span*scale*.7);
        const labels=[];
        for(const z of zones){
            const qty=admissions[z.clientKey]||0,ga=events.isAdmission(z.clientKey);
            if(!z.span||(!ga&&(scale>fit*1.8||z.span*scale<50)))continue;
            const cx=x+z.x*scale,cy=y+z.y*scale;
            if(cx<0||cy<0||cx>width||cy>height)continue;
            const name=z.name+(qty?' × '+qty:soldOut.has(z.clientKey)?' · Sold out':'');
            ctx.font='bold 11px system-ui,sans-serif';
            const w=Math.min(170,z.span*scale*.95,ctx.measureText(name).width+16);
            if(!qty&&(w<30||labels.some(l=>Math.abs(l.y-cy)<24&&Math.abs(l.x-cx)<(w+l.w)/2+3)))continue;
            // Keep individual chair labels and table numbers clear at readable zoom.
            if(!ga&&[seats,tables].some(items=>items.some(p=>p.w*scale>14&&
                Math.abs(x+p.x*scale-cx)<(w+p.w*scale)/2&&Math.abs(y+p.y*scale-cy)<11+p.h*scale/2)))continue;
            labels.push({x:cx,y:cy,w});
            ctx.fillStyle=qty?orange:'#110f18ef';
            ctx.beginPath();
            if(ctx.roundRect)ctx.roundRect(cx-w/2,cy-10,w,20,7);
            else ctx.rect(cx-w/2,cy-10,w,20);
            ctx.fill();
            text(w<30?'×'+qty:name,cx,cy,11,w-9,qty?'#28150b':'#fff');
        }
        ctx.restore();
        if(first){first=false;events.rendered();}
    }
    function local(e){
        const box=canvas.getBoundingClientRect();
        return {x:e.clientX-box.left,y:e.clientY-box.top};
    }
    function tap(e){
        const point=local(e),u=(point.x-x)/scale,v=(point.y-y)/scale;
        if(room){
            ctx.save();ctx.resetTransform();
            const inside=ctx.isPointInPath(room.path,u,v)&&!(stage&&ctx.isPointInPath(stage.path,u,v));
            ctx.restore();
            if(!inside)return;
        }
        const p=hit(seats,u,v)??hit(tables,u,v);
        if(p?.tableId)return events.toggleTable(p.tableId);
        if(p?.seatId)return choice.tap(p.seatId);
        if(p)return;
        // isPointInPath uses device pixels under the current transform.
        ctx.save();ctx.resetTransform();
        const z=zones.find(s=>events.isAdmission(s.clientKey)&&ctx.isPointInPath(s.path,u,v));
        ctx.restore();
        if(z&&soldOut.has(z.clientKey)&&!admissions[z.clientKey])events.announce(z.name+' · Sold out');
        else if(z)events.chooseAdmission(z.clientKey);
    }
    const taps=tapTracker(tap),pointers=new Map();
    function gesture(){
        const [a,b]=pointers.values();
        return b?{x:(a.x+b.x)/2,y:(a.y+b.y)/2,d:Math.max(1,Math.hypot(a.x-b.x,a.y-b.y))}:{...a,d:1};
    }
    canvas.onpointerdown=e=>{
        canvas.setPointerCapture(e.pointerId);
        pointers.set(e.pointerId,local(e));taps.start(e);
    };
    canvas.onpointermove=e=>{
        if(!pointers.has(e.pointerId))return;
        taps.move(e);
        const prev=gesture();
        pointers.set(e.pointerId,local(e));
        const next=gesture();
        zoom(next.d/prev.d,prev.x,prev.y,next.x-prev.x,next.y-prev.y);
    };
    canvas.onpointerup=e=>{pointers.delete(e.pointerId);taps.end(e);};
    canvas.onpointercancel=canvas.onlostpointercapture=e=>{
        if(pointers.delete(e.pointerId))taps.cancel(e);
    };
    canvas.onwheel=e=>{
        e.preventDefault();
        const p=local(e);
        zoom(Math.exp(-e.deltaY*.002),p.x,p.y);
    };
    const observer=new ResizeObserver(resize);
    host.appendChild(canvas);
    observer.observe(host);
    resize();
    return {
        state(value){
            choice.state(value);
            admissions=value.admissions??{};
            soldOut=new Set(value.unavailableAdmissions);
            request();
        },
        camera,
        dispose(){closed=true;observer.disconnect();cancelAnimationFrame(raf);canvas.remove();}
    };
}
