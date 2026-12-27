import {openPlan} from './renderer-2d.js';

// A single host session survives view changes. Never import the scene on a 2D start.
export function openSwitcher(host,layout,events,plan=openPlan,load=()=>import('./viewer.js')){
    const config=layout.viewerConfig;
    const initial=config?.defaultMode==='2D'?'2D':'3D';
    const dual=config?.modes?.includes('2D')&&config.modes.includes('3D');
    const modes=document.getElementById('modes'), nav=document.querySelector('nav');
    const buttons=Array.from(modes.children);
    let generation=0,active,scene,state,camera,timer,closed=false;

    function change(mode){
        if(closed||mode===active||(!dual&&mode!==initial))return;
        const ticket=++generation;
        active=mode;
        clearTimeout(timer);
        scene?.dispose();
        scene=null;
        nav.hidden=mode!=='3D';
        modes.hidden=!dual;
        for(const b of buttons)b.setAttribute('aria-pressed',String(b.textContent===mode));
        const current=()=>!closed&&ticket===generation;
        function failed(){
            if(!current())return;
            if(mode==='3D'&&dual){
                change('2D');
                events.announce('3D unavailable · Showing the floor plan');
            }else events.failed();
        }
        function mount(open){
            if(!current())return;
            try{
                const next=open(host,layout,{...events,failed,rendered(){
                    if(!current())return;
                    clearTimeout(timer);
                    events.announce('');
                    events.rendered();
                }});
                if(!current()){next.dispose();return;}
                scene=next;
                if(state)scene.state(state);
                if(camera){scene.camera(...camera);camera=null;}
            }catch{failed();}
        }
        if(mode==='2D'){
            document.getElementById('help3').textContent='Pinch to zoom · Drag to pan · Tap to select';
            mount(plan);
        }else{
            events.announce('Loading 3D…',true);
            if(dual)timer=setTimeout(failed,17000);
            load().then(module=>mount(module.openMobile)).catch(failed);
        }
    }
    for(const b of buttons)b.onclick=()=>change(b.textContent);
    change(initial);
    return {
        state(value){state=value;scene?.state(value);},
        camera(...args){if(scene)scene.camera(...args);else camera=args;},
        dispose(){
            closed=true;
            clearTimeout(timer);
            for(const b of buttons)b.onclick=null;
            scene?.dispose();
        }
    };
}
