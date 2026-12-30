// Ballroom and builder both use the original folded cloth, chair pivots and baked vertex shading.
export function banquetShapes(T,kit){
    const half=Math.PI/2,TAU=Math.PI*2,{smoothstep}=T.MathUtils;
    function bytes(text){
        const raw=atob(text),out=new Uint8Array(raw.length);
        for(let i=0;i<raw.length;i++)out[i]=raw.charCodeAt(i);
        return out;
    }
    function kitGeometry(name,group){
        const {s,p,n,c,i}=kit[name][group];
        const g=new T.BufferGeometry();
        g.setAttribute('position',new T.BufferAttribute(Float32Array.from(new Int16Array(bytes(p).buffer),v=>v/32767*s),3));
        g.setAttribute('normal',new T.BufferAttribute(Float32Array.from(new Int8Array(bytes(n).buffer),v=>v/127),3));
        g.setAttribute('color',new T.BufferAttribute(Float32Array.from(bytes(c),v=>(v/255)**2.2),3));
        g.setIndex(new T.BufferAttribute(new Uint16Array(bytes(i).buffer),1));
        return g;
    }
    // Quads with their own colour and texture coordinates, merged into one geometry.
    function quads(){
        const P=[],U=[],C=[],I=[];
        return {
            add(corners,uv,shade=1){
                const b=P.length/3,tone=Array.isArray(shade)?shade:[shade,shade,shade,shade];
                corners.forEach((v,k)=>{P.push(...v);U.push(...uv[k]);C.push(tone[k],tone[k],tone[k]);});
                I.push(b,b+1,b+2,b,b+2,b+3);
            },
            geometry(){
                const g=new T.BufferGeometry();
                g.setAttribute('position',new T.Float32BufferAttribute(P,3));
                g.setAttribute('uv',new T.Float32BufferAttribute(U,2));
                g.setAttribute('color',new T.Float32BufferAttribute(C,3));
                g.setIndex(I);g.computeVertexNormals();return g;
            }
        };
    }
    // The miniature chair uses the same pivot and fabric/trim colours as the kit.
    function miniatureChair(frame){
        const q=quads(),uv=[[0,0],[1,0],[1,1],[0,1]];
        function box(x,y,z,w,h,d){
            const v=Array.from({length:8},(_,i)=>[x+(i&1?w:0),y+(i&2?h:0),z+(i&4?d:0)]);
            for(const face of [[0,2,3,1],[4,5,7,6],[0,4,6,2],[1,3,7,5],[2,6,7,3],[0,1,5,4]])
                q.add(face.map(i=>v[i]),uv,face[0]===2?1:.84);
        }
        if(frame){
            for(const x of [-.51,.43]){
                box(x,0,-.48,.08,1,.08);
                box(x,0,.41,.08,2.13,.09);
            }
            box(-.48,2.11,.43,.96,.09,.13);
        }else{
            box(-.5,.93,-.5,1,.19,1);
            box(-.44,1.1,.39,.88,1.02,.16);
        }
        return q.geometry();
    }

    // Floor-length cloth with folds. Valleys and the hem are darker, so it needs no extra light to read as fabric.
    function clothGeometry(w,d,h,round,seed=1){
        const ring=[];
        if(round){
            const n=Math.max(40,Math.round(Math.PI*w/4.6));
            for(let i=0;i<n;i++){const t=i/n*TAU;ring.push({x:Math.sin(t)*w/2,z:Math.cos(t)*w/2,u:Math.sin(t),v:Math.cos(t),c:0});}
        }else{
            const r=2.2,x=w/2,z=d/2;
            const edge=(ax,az,bx,bz,u,v)=>{
                const len=Math.hypot(bx-ax,bz-az),n=Math.max(3,Math.round(len/4.6));
                for(let i=0;i<n;i++){const k=i/n;ring.push({x:ax+(bx-ax)*k,z:az+(bz-az)*k,u,v,c:Math.max(0,1-Math.min(k,1-k)*len/12)});}
            };
            const corner=(cx,cz,a0)=>{for(let i=0;i<4;i++){const a=a0+i/4*half;ring.push({x:cx+Math.sin(a)*r,z:cz+Math.cos(a)*r,u:Math.sin(a),v:Math.cos(a),c:1});}};
            edge(-x+r,z,x-r,z,0,1);corner(x-r,z-r,0);edge(x,z-r,x,-z+r,1,0);corner(x-r,-z+r,half);
            edge(x-r,-z,-x+r,-z,0,-1);corner(-x+r,-z+r,Math.PI);edge(-x,-z+r,-x,z-r,-1,0);corner(-x+r,z-r,3*half);
        }
        const n=ring.length;let along=0;
        ring.forEach((p,i)=>{p.s=along;const q=ring[(i+1)%n];along+=Math.hypot(q.x-p.x,q.z-p.z);});
        const n1=Math.round(along/17),n2=Math.round(along/9.7),rows=[0,.035,.13,.31,.53,.77,1];
        const P=[],C=[],I=[];
        for(const t of rows)for(const p of ring){
            const s=p.s/along*TAU;
            const f=Math.sin(s*n1+1.4*Math.sin(s*3+seed))*.62+Math.sin(s*n2+seed*2.1)*.38;
            const out=t?.35+1.3*t+f*(.15+2.1*t**1.15)*(1+.5*p.c)+p.c*3.2*t:-.7;
            P.push(p.x+p.u*out,h*(1-t)+.35*t,p.z+p.v*out);
            const shade=Math.max(.26,(1-(.08+.42*t**.8)*(.5-.5*f)-.28*smoothstep(t,.60,1))*(1-.17*smoothstep(t,0,.1)));
            C.push(shade,shade,shade);
        }
        for(let j=0;j<rows.length-1;j++)for(let i=0;i<n;i++){
            const a=j*n+i,b=j*n+(i+1)%n,c=a+n,e=b+n;I.push(a,c,e,a,e,b);
        }
        const skirt=new T.BufferGeometry();
        skirt.setAttribute('position',new T.Float32BufferAttribute(P,3));skirt.setIndex(I);skirt.computeVertexNormals();
        const N=[...skirt.attributes.normal.array],base=P.length/3;
        for(const p of ring){P.push(p.x-p.u*.7,h,p.z-p.v*.7);N.push(0,1,0);C.push(1,1,1);}
        P.push(0,h,0);N.push(0,1,0);C.push(1,1,1);
        for(let i=0;i<n;i++)I.push(base+n,base+i,base+(i+1)%n);
        skirt.setAttribute('position',new T.Float32BufferAttribute(P,3));
        skirt.setAttribute('normal',new T.Float32BufferAttribute(N,3));
        skirt.setAttribute('color',new T.Float32BufferAttribute(C,3));
        skirt.setIndex(I);return skirt;
    }
    // A ball of rendered flower cards: roses outside, leaves tucked underneath.
    function bouquetGeometry(radius=1,count=24){
        const P=[],N=[],U=[],C=[],I=[],n=new T.Vector3(),a=new T.Vector3(),b=new T.Vector3(),v=new T.Vector3();
        for(let i=0;i<count;i++){
            const leaf=i%4===3,kind=leaf?3:[0,1,0,2,1,0,0,1][i%8];
            const y=1-(i+.4)/count*1.28,r=Math.sqrt(Math.max(0,1-y*y)),t=i*2.39996;
            n.set(Math.cos(t)*r,y,Math.sin(t)*r).normalize();
            a.set(0,1,0).cross(n);if(a.lengthSq()<1e-4)a.set(1,0,0);a.normalize();b.crossVectors(n,a);
            const size=radius*(leaf?.62:.44+.10*((i*7)%5)/5),lift=radius*(leaf?.74:.86+.08*((i*3)%4)/4),spin=i*1.7,c=Math.cos(spin),s=Math.sin(spin),k0=P.length/3;
            for(let q=0;q<9;q++){
                const x=q%3-1,z=Math.floor(q/3)-1,dome=-.24*(x*x+z*z)*size;
                v.copy(n).multiplyScalar(lift+dome).addScaledVector(a,(x*c-z*s)*size).addScaledVector(b,(x*s+z*c)*size);
                P.push(v.x,v.y*.86,v.z);
                v.copy(n).addScaledVector(a,(x*c-z*s)*.35).addScaledVector(b,(x*s+z*c)*.35).normalize();N.push(v.x,v.y,v.z);
                U.push(((kind%2)+.5+x*.49)/2,1-((kind>>1)+.5-z*.49)/2);
                const shade=(leaf?.6:.72)+.36*Math.max(0,y);C.push(shade,shade,shade);
            }
            for(const q of [0,1,3,4])I.push(k0+q,k0+q+1,k0+q+4,k0+q,k0+q+4,k0+q+3);
        }
        const g=new T.BufferGeometry();
        for(const [name,data,size] of [['position',P,3],['normal',N,3],['uv',U,2],['color',C,3]])g.setAttribute(name,new T.Float32BufferAttribute(data,size));
        g.setIndex(I);return g;
    }
    return {kitGeometry,quads,miniatureChair,clothGeometry,bouquetGeometry};
}
