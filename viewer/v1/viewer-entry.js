import {openVenue,planVenue,loadPlugin} from './venue-core.js';
import {tableSelectionModel} from './seat-input.js';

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

// Only the native host owns selection. The viewer never reserves a seat.
export function attachViewer(host, send, open, announce) {
    let scene, tables, rendered=false, stopped=false;
    // Only hosts that supply quantities understand section gestures. Older
    // apps receive exactly their original seat-only messages.
    const enabled=new Map();
    function setAdmissions(message){
        enabled.clear();
        for(const section of message.layout.sections??[]){
            const key=section.clientKey;
            const id=Number(/^section:([1-9]\d*)$/.exec(key)?.[1]);
            if(Number.isSafeInteger(id)&&Number.isInteger(message.admissions?.[key]))
                enabled.set(key,id);
        }
    }
    function chooseAdmission(key){
        const sectionId=enabled.get(key);
        if(rendered&&!stopped&&sectionId)send({type:'chooseAdmission',sectionId});
    }
    function failed(){
        if(stopped)return;
        stopped=true;
        announce('3D view unavailable',true);
        send({type:'error'});
        scene?.dispose();
    }
    function toggle(seatId){
        if(!stopped && rendered && Number.isSafeInteger(seatId) && seatId>0)
            send({type:'toggleSeat',seatId});
    }
    function state(message){
        tables?.state({selected:message.selectedTableIds,available:message.availableTableIds});
        scene?.state(message);
    }
    function receive(message){
        if(stopped)return;
        try {
            if(message.type==='layout'){
                if(message.version!==1)throw Error('Unsupported protocol');
                rendered=false;
                scene?.dispose();
                setAdmissions(message);
                const current=tableSelectionModel(message.layout,
                    tableId=>send({type:'toggleTable',tableId}),announce);
                tables=current;
                scene=open(host,message.layout,{
                    toggle,announce,failed,chooseAdmission,
                    tableStatus:current.status,
                    toggleTable(id){
                        if(!stopped&&rendered&&current===tables)current.tap(id);
                    },
                    isAdmission:key=>enabled.has(key),
                    rendered(){
                        if(!stopped&&!rendered){
                            rendered=true;
                            announce('');
                            send({type:'rendered'});
                        }
                    }
                });
                state(message);
            }else if(message.type==='state'){
                state(message);
            }else if(message.type==='camera'){
                scene?.camera(message.action,message.seatId);
            }
        }catch{failed();}
    }
    return {receive,dispose(){if(!stopped){stopped=true;scene?.dispose();}}};
}

if(typeof window!=='undefined'){
    const status=document.getElementById('status');
    let timer;
    function announce(text,persistent=false){
        clearTimeout(timer);
        status.textContent=text;
        status.hidden=!text;
        if(!persistent && text)timer=setTimeout(()=>{status.hidden=true;},1900);
    }
    try {

        const viewer=attachViewer(document.getElementById('scene'),msg=>window.venueSend(msg),openMobile,announce);
        window.venueView=Object.freeze({receive:viewer.receive});
        window.addEventListener('pagehide',viewer.dispose,{once:true});
        window.venueSend({type:'ready',version:1});
    }catch{
        announce('3D view unavailable',true);
        window.venueSend({type:'error'});
    }
}
