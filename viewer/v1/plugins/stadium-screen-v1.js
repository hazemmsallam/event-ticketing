// Project a 16:9 iframe onto the board. Entries map the unit square into
// normalized viewport coordinates, with perspective division by (1+g*u+h*v).
export function projection(T,mesh,camera) {
    camera.updateMatrixWorld();
    mesh.updateWorldMatrix(true,false);
    const m=new T.Matrix4().multiplyMatrices(camera.projectionMatrix,camera.matrixWorldInverse).multiply(mesh.matrixWorld);
    const pt=(x,y)=>new T.Vector4(x*17.7,y*9.5,0,1).applyMatrix4(m);
    const p=pt(-.5,.5),r=pt(.5,.5),b=pt(-.5,-.5),q=pt(.5,-.5);
    const corners=[p,r,b,q];
    if(corners.some(v=>v.w<=0||v.z< -v.w||v.z>v.w))return null;
    const x=v=>(v.x+v.w)/2/p.w, y=v=>(v.w-v.y)/2/p.w;
    const a=x(r)-x(p),c=x(b)-x(p),d=y(b)-y(p),e=x(p),f=y(p),j=y(r)-f,g=r.w/p.w-1,h=b.w/p.w-1;
    if((a-e*g)*(d-f*h)-(c-e*h)*(j-f*g)<.00003)return null;
    const xy=corners.map(v=>[x(v)*p.w/v.w,y(v)*p.w/v.w]);
    if([0,1].some(i=>xy.every(t=>t[i]<0)||xy.every(t=>t[i]>1)))return null;
    const entries=[a,j,c,d,e,f,g,h];
    return entries.every(n=>Number.isFinite(n)&&Math.abs(n)<8)?entries:null;
}

// Flutter covers the entire WebView, including the nav and help rows.
// Translate after the perspective divide: offsets also affect the u/v terms.
export function toViewport([a,b,c,d,e,f,g,h],rect,width,height){
    const x=rect.left/width,y=rect.top/height,w=rect.width/width,k=rect.height/height;
    return [w*a+x*g,k*b+y*g,w*c+x*h,k*d+y*h,w*e+x,k*f+y,g,h];
}

export function seatClearance(furniture,X,Z,S,side,min) {
    // The arms, feet and frame must all clear the last occupied row.
    for(const {p,t} of furniture)if(t.seatId!=null&&Math.abs((p.y-Z)/S)<11)
        min=Math.max(min,side*(p.x-X)/S+4);
    return min;
}

// The mobile player is composited above the whole WebView. Keep its controls
// outside the canvas so moving the camera cannot place a board on a button.
export function mountStadiumControl(host,button,keep) {
    if(typeof window.venueSend!=='function'||host.id!=='scene'){
        host.append(button);
        return;
    }
    let bar=document.getElementById('stadium-controls');
    if(!bar){
        bar=document.createElement('div');
        bar.id='stadium-controls';
        bar.setAttribute('role','group');
        bar.setAttribute('aria-label',document.documentElement.lang==='ar'?'خيارات الستاد':'Stadium controls');
        host.after(bar);
        keep({dispose:()=>bar.remove()});
    }
    button.removeAttribute('style');
    bar.append(button);
}

// For a visible board the perspective denominator is positive. Its vertical
// extrema are at its corners. Park the player if it would cover either toolbar.
export function fitsCanvas([,b,,d,,f,g,h]){
    return f>=0 && f<=1 && f+b>=0 && f+b<=1+g && f+d>=0 && f+d<=1+h &&
        f+b+d>=0 && f+b+d<=1+g+h;
}

export function stadiumScreen({T,media,screens,renderer,keep,request,arabic,blockers}) {
    const mobile=typeof window.venueSend==='function',inline=window.venueScreenInline===true;
    const yt=/^[A-Za-z0-9_-]{11}$/.test(media?.youtubeId||'');
    const mp4=media?.mp4Url;
    if((!yt&&!mp4)||(mobile&&(!media.playable||(!inline&&!yt))))return ()=>{};
    // The projected YouTube board on phones is signage. Its entire touch
    // area belongs to the map. Keep manual controls for legacy hosts.
    const displayOnly=mobile&&inline&&yt&&window.venueScreenAutoplay===true;
    const canvas=renderer.domElement,host=canvas.parentElement,ray=new T.Raycaster();
    const play=document.createElement('button');
    play.type='button';
    Object.assign(play.style,{position:'absolute',top:'10px',left:'12px',zIndex:'5',
        background:'#211c29ed',color:'#ffdec0',border:'1px solid #ffffff40',borderRadius:'12px',
        padding:'0 12px',minHeight:'42px',fontSize:'13px',touchAction:'manipulation'});
    for(const type of ['pointerdown','pointermove','pointerup','pointercancel','dblclick'])
        play.addEventListener(type,e=>e.stopPropagation());
    const sound=play.cloneNode(false);
    sound.style.top='60px';
    if(!displayOnly){
        mountStadiumControl(host,play,keep);
        if(mp4)mountStadiumControl(host,sound,keep);
    }
    sound.style.display='none';
    sound.textContent=arabic?'تشغيل الصوت':'Unmute';
    sound.onclick=e=>{e.stopPropagation();if(video){video.muted=false;sound.style.display='none';}};
    let camera,active,frame,video,material,down,raf,last,disposed=false;
    let autoplay=!mobile||(!yt&&inline)||window.venueScreenAutoplay===true;
    let ready=false,timer;
    const label=()=>play.textContent=active?(arabic?'■ إيقاف':'■ Stop'):(arabic?'▶ فيديو الستاد':'▶ Stadium video');
    label();
    function place(matrix) {
        if(mobile){
            const values=matrix?toViewport(matrix,canvas.getBoundingClientRect(),window.innerWidth,window.innerHeight)
                .map(n=>Math.round(n*100000)):[];
            const key=values.join(',');
            if(last!==key)window.venueSend({type:'stadiumFrame',values});
            last=key;
        }else if(frame){
            frame.hidden=!matrix;
            if(!matrix)return;
            const [a,b,c,d,e,f,g,h]=matrix,w=canvas.clientWidth,k=canvas.clientHeight;
            frame.style.transform='matrix3d('+[a*w/640,b*k/640,0,g/640,c*w/360,d*k/360,0,h/360,0,0,1,0,e*w+canvas.offsetLeft,f*k+canvas.offsetTop,0,1].join(',')+')';
        }
    }
    // A hidden board keeps its player. An empty frame is reserved for disposal.
    let parked=false;
    function park(hidden){
        if(parked===hidden)return;
        parked=hidden;
        if(mobile){
            if(hidden){
                window.venueSend({type:'stadiumFrame',values:[0,0,0,0,0,0,0,0]});
                last=null;
            }
        }else if(frame){
            frame.hidden=hidden;
        }
    }
    function stop(){
        parked=false;
        if(active&&yt)place(null);
        frame?.remove();frame=null;
        if(video){
            sound.style.display='none';
            const old=video;video=null;
            old.onerror=old.onplaying=null;old.pause();old.removeAttribute('src');old.load();
            cancelAnimationFrame(raf);
            for(const s of screens)s.material=s.userData.poster;
            material?.map.dispose();material?.dispose();material=null;
        }
        active=null;label();if(!disposed)request();
    }
    function visible(s){
        const m=projection(T,s,camera);
        if(!m||(mobile&&!fitsCanvas(m)))return null;
        const center=s.getWorldPosition(new T.Vector3()).project(camera);
        if(Math.abs(center.x)>1||Math.abs(center.y)>1)return null;
        ray.setFromCamera(center,camera);
        return ray.intersectObjects([s,...blockers],false)[0]?.object===s?m:null;
    }
    function update(cam){
        camera=cam;
        if(disposed||document.hidden)return;
        if(!active){
            if(ready&&autoplay)start();
            return;
        }
        if(!yt)return;
        let m=visible(active);
        if(!m){
            const other=screens.find(s=>s!==active&&visible(s));
            if(other){active=other;m=visible(active);}
        }
        park(!m);
        if(m)place(m);
    }
    function start(screen){
        if(active){autoplay=false;stop();return;}
        if(yt&&mobile&&!inline){window.venueSend({type:'playStadiumVideo'});return;}
        if(yt){
            if(!camera)return;
            active=screen||screens.find(visible)||screens[0];
            if(!active){play.textContent=arabic?'وجّه الكاميرا للشاشة':'Face the screen';return;}
            if(!mobile){
                frame=document.createElement('iframe');
                frame.title='YouTube';frame.width=640;frame.height=360;frame.allow='autoplay; encrypted-media';
                frame.referrerPolicy='strict-origin-when-cross-origin';
                Object.assign(frame.style,{position:'absolute',left:'0',top:'0',transformOrigin:'0 0',border:'0',zIndex:'2'});
                frame.src='https://www.youtube.com/embed/'+media.youtubeId+'?playsinline=1&autoplay=1&loop=1&playlist='+media.youtubeId+'&enablejsapi=1&origin='+encodeURIComponent(location.origin);
                host.append(frame);
            }
            update(camera);
        }else{
            active=screen||screens[0];
            const v=video=document.createElement('video');
            v.crossOrigin='anonymous';v.playsInline=true;v.muted=false;v.loop=true;
            v.onerror=()=>{if(video!==v)return;autoplay=false;stop();play.textContent=arabic?'تعذّر التشغيل · إعادة':'Failed · Retry';};
            v.onplaying=()=>{
                if(video!==v||material)return;
                const texture=new T.VideoTexture(v);texture.colorSpace=T.SRGBColorSpace;
                material=new T.MeshBasicMaterial({map:texture});
                for(const s of screens)s.material=material;
                const tick=()=>{if(video!==v)return;request();if(v.requestVideoFrameCallback)v.requestVideoFrameCallback(tick);else raf=requestAnimationFrame(tick);};
                tick();
            };
            v.src=mobile?'/viewer/v1/stadium.mp4':mp4;
            v.play().catch(err=>{
                if(video!==v)return;
                if(err.name!=='NotAllowedError'){v.onerror?.();return;}
                v.muted=true;
                sound.style.display='inline-flex';
                v.play().catch(()=>v.onerror?.());
            });
        }
        label();
    }
    function hit(e){
        if(!camera)return;
        const r=canvas.getBoundingClientRect();
        ray.setFromCamera({x:2*(e.clientX-r.left)/r.width-1,y:1-2*(e.clientY-r.top)/r.height},camera);
        const first=ray.intersectObjects(screens,false)[0];
        if(!first||ray.intersectObjects(blockers,false)[0]?.distance<first.distance)return;
        return first.object;
    }
    play.onclick=e=>{e.stopPropagation();start();};
    function press(e){
        const s=e.isPrimary&&hit(e);
        down=s?{s,x:e.clientX,y:e.clientY}:null;
        if(s)e.stopImmediatePropagation();
    }
    function release(e){
        const p=down;down=null;
        if(!p)return;
        e.stopImmediatePropagation();
        if(e.type==='pointerup'&&Math.hypot(e.clientX-p.x,e.clientY-p.y)<7&&hit(e)===p.s)start(p.s);
    }
    const events=displayOnly?{}:{pointerdown:press,pointerup:release,pointercancel:release};
    for(const [name,fn] of Object.entries(events))canvas.addEventListener(name,fn,true);
    const hide=()=>{
        // Lifecycle changes are independent of camera motion.
        if(frame)frame.contentWindow?.postMessage(JSON.stringify({event:'command',func:document.hidden?'pauseVideo':'playVideo',args:[]}), 'https://www.youtube.com');
        if(document.hidden)video?.pause();
        else {if(video)video.play().catch(()=>video?.onerror?.());request();}
    };
    timer=setTimeout(()=>{ready=true;if(!disposed)request();},600);
    document.addEventListener('visibilitychange',hide);
    keep({dispose(){disposed=true;clearTimeout(timer);stop();play.remove();sound.remove();document.removeEventListener('visibilitychange',hide);
        for(const [name,fn] of Object.entries(events))canvas.removeEventListener(name,fn,true);}});
    return update;
}
