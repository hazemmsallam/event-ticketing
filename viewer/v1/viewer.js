import {tableSelectionModel} from './seat-input.js';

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
        const {openVenue}=await import('./studio-camera.js');
        const viewer=attachViewer(document.getElementById('scene'),msg=>window.venueSend(msg),openVenue,announce);
        window.venueView=Object.freeze({receive:viewer.receive});
        window.addEventListener('pagehide',viewer.dispose,{once:true});
        window.venueSend({type:'ready',version:1});
    }catch{
        announce('3D view unavailable',true);
        window.venueSend({type:'error'});
    }
}
