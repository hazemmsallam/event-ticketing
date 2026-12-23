// A tap can request a change. Only a new host state can change the markers.
export function selectionModel(seats,toggle,announce){
    return choices(new Map(seats.map(s=>[s.seatId,[s.sectionName,s.label]])),toggle,announce);
}

// Table and chair IDs can overlap. Never infer a sale from a furniture label.
export function tableSelectionModel(layout,toggle,announce){
    const byId=new Map();
    const sections=new Map((layout.sections??[]).map(s=>[s.clientKey,s.name]));
    for(const t of layout.tables??[]){
        if(!Number.isSafeInteger(t.tableId)||t.tableId<1)continue;
        const guests=t.guestCapacity;
        byId.set(t.tableId,[sections.get('section:'+t.sectionId),'Table '+t.label,
            guests===1?'1 guest':guests+' guests']);
    }
    return choices(byId,toggle,announce);
}

function choices(byId,toggle,announce){
    let selected=new Set(),available=new Set();
    function status(id){
        if(selected.has(id))return 'selected';
        return available.has(id)?'available':'unavailable';
    }
    return {
        status,
        state(update){
            selected=new Set(update.selected);
            available=new Set(update.available);
        },
        tap(id){
            const name=byId.get(id);
            if(!name)return;
            const disabled=status(id)==='unavailable';
            announce([...name,disabled?'Unavailable':''].filter(Boolean).join(' · '));
            if(!disabled)toggle(id);
        }
    };
}

// Keep a multi-touch gesture cancelled until all its pointers are released.
export function tapTracker(onTap,onHold){
    const pointers=new Set();
    const holdDelay=550;
    let candidate,holdTimer;
    function cancelHold(){
        clearTimeout(holdTimer);
        holdTimer=undefined;
    }
    function hold(){
        const start=candidate;
        candidate=null;
        cancelHold();
        if(start)onHold(start);
    }
    function move(e){
        if(candidate && Math.hypot(candidate.clientX-e.clientX,candidate.clientY-e.clientY)>6){
            cancelHold();
            candidate=null;
        }
    }
    return {
        start(e){
            cancelHold();
            pointers.add(e.pointerId);
            candidate=pointers.size===1 && e.isPrimary && !e.button && !e.shiftKey && !e.ctrlKey ? e:null;
            if(candidate && onHold)holdTimer=setTimeout(hold,holdDelay);
        },
        move,
        end(e){
            move(e);
            if(pointers.delete(e.pointerId) && candidate){
                if(e.timeStamp-candidate.timeStamp<holdDelay)onTap(e);
                else if(holdTimer!==undefined)hold(); // busy render delayed the timer
            }
            cancelHold();
            candidate=null;
        },
        cancel(e){
            cancelHold();
            pointers.delete(e.pointerId);
            candidate=null;
        },
        active:e=>pointers.has(e.pointerId),
        cancelHold
    };
}

// Resolve hits on release. A second gesture owns the pending tap until we know
// whether it was another tap, a drag or a pinch. Never select during navigation.
export function sectionTaps(hit,onSeat,onSection,onArea,onTable,{onHold,onPin}={}){
    const delay=280;
    let pending,timer;
    function reset(){
        tracker.cancelHold();
        clearTimeout(timer);
        pending=null;
    }
    function flush(){
        const {seatId,tableId,section}=pending??{};
        reset();
        if(seatId!=null)onSeat(seatId);
        else if(tableId!=null)onTable?.(tableId);
        else if(section!=null)onArea?.(section);
    }
    const tracker=tapTracker(e=>{
        const {seatId,tableId,section,point,pin}=hit(e)??{};
        if(pin){
            reset();
            onPin?.();
            return;
        }
        const elapsed=e.timeStamp-pending?.time;
        if(section!=null && section===pending?.section && elapsed>=0 && elapsed<=delay &&
            Math.hypot(e.clientX-pending.x,e.clientY-pending.y)<=24){
            reset();
            onSection(section,point);
            return;
        }
        flush();
        if(section==null){
            if(seatId!=null)onSeat(seatId);
            else if(tableId!=null)onTable?.(tableId);
            return;
        }
        pending={seatId,tableId,section,x:e.clientX,y:e.clientY,time:e.timeStamp};
        timer=setTimeout(flush,delay);
    },onHold && (e=>{
        reset();
        // A floating sign is not the floor below the finger.
        const {seatId,tableId,section,point}=hit(e,true)??{};
        if(seatId==null && tableId==null && section && point)onHold(section,point);
    }));
    return {
        start(e){
            if(!e.isPrimary || e.button || e.shiftKey || e.ctrlKey)reset();
            else if(pending)clearTimeout(timer);
            tracker.start(e);
        },
        move:tracker.move,
        end(e){
            const previous=pending;
            tracker.end(e);
            if(previous && pending===previous)reset();
        },
        cancel(e){reset();tracker.cancel(e);},
        lostCapture(e){
            // Normal pointerup also releases capture. Its single tap may still be pending.
            if(tracker.active(e)){reset();tracker.cancel(e);}
        },
        reset
    };
}

// The nearest hit must be a chair. A table or stage can obscure one behind it.
export function pickedSeat(ray,objects){
    const first=ray.intersectObjects(objects,false)[0];
    if(!first)return;
    const data=first.object.userData;
    return data.seatId??data.ids?.[first.instanceId];
}
