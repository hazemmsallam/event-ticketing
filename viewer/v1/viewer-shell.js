import './viewer-port.js';
import {attachViewer} from './viewer-session.js';
import {openSwitcher} from './view-switcher.js';

if(typeof document!=='undefined'){
    const status=document.getElementById('status');
    let timer;
    function announce(text,persistent=false){
        clearTimeout(timer);
        status.textContent=text;
        status.hidden=!text;
        if(!persistent && text)timer=setTimeout(()=>{status.hidden=true;},1900);
    }
    try {

        const viewer=attachViewer(document.getElementById('scene'),msg=>window.venueSend(msg),openSwitcher,announce);
        window.venueView=Object.freeze({receive:viewer.receive});
        window.addEventListener('pagehide',viewer.dispose,{once:true});
        window.venueSend({type:'ready',version:1});
    }catch{
        announce('Seat map unavailable',true);
        window.venueSend({type:'error'});
    }
}
