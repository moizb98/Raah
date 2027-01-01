# Original environment for Raah, made by script: plates (sky, road), trees, buildings, lamps.
import bpy,sys,math,json,numpy as np,random
from mathutils import Vector
A=json.loads(sys.argv[1]); tod=A['tod']; OUT='/tmp/r/e2/'; spp=A.get('spp',48); sc=A.get('scale',1)
bpy.ops.wm.read_factory_settings(use_empty=True); S=bpy.context.scene
sys.path.insert(0,'/tmp/r/p'); import view as V; CAM=tuple(V.CAM); F=V.F; P=V.PIT; BEND=-.0007
TOD=dict(day=dict(el=33,az=150,sun=4.8,col=(1,.95,.87),sky=.16,exp=-.25,cloud=.9),
         dusk=dict(el=3.4,az=-9,sun=2.2,col=(1,.42,.16),sky=.15,exp=.35,cloud=.85),
         night=dict(el=-8,az=200,sun=.05,col=(.6,.7,1),sky=0,exp=.75,cloud=.05))[tod]
def obj(name,v,f,m,smooth=False,at=None):
    me=bpy.data.meshes.new(name); me.from_pydata([tuple(map(float,p)) for p in v],[],[tuple(map(int,q)) for q in f]); me.update(); 
    if smooth: me.polygons.foreach_set('use_smooth',[True]*len(me.polygons))
    me.materials.append(m); o=bpy.data.objects.new(name,me); S.collection.objects.link(o); return o
class N:
    def __init__(s,tree): s.t=tree
    def __call__(s,t,_in=None,**k):
        n=s.t.nodes.new('ShaderNode'+t)
        for a,b in k.items(): setattr(n,a,b)
        for i,v in (_in or {}).items():
            if hasattr(v,'links') or isinstance(v,bpy.types.NodeSocket): s.t.links.new(v,n.inputs[i])
            else: n.inputs[i].default_value=v
        return n
    def m(s,op,a,b=0,c=0): return s('Math',{0:a,1:b,2:c},operation=op).outputs[0]
    def ramp(s,f,stops):
        r=s('ValToRGB',{0:f}); e=r.color_ramp.elements
        while len(e)<len(stops): e.new(.5)
        for i,(p,c) in enumerate(stops): e[i].position=p; e[i].color=(*c,1)
        return r.outputs[0]
def mat(name,col=(.5,.5,.5),rough=.7,emit=None,es=0,metal=0,var=0,scale=3,alpha=None):
    m=bpy.data.materials.new(name); m.use_nodes=True; n=N(m.node_tree); b=m.node_tree.nodes['Principled BSDF']
    b.inputs['Base Color'].default_value=(*col,1); b.inputs['Roughness'].default_value=rough; b.inputs['Metallic'].default_value=metal
    if emit: b.inputs['Emission Color'].default_value=(*emit,1); b.inputs['Emission Strength'].default_value=es
    if var:
        t=n('TexCoord'); z=n('TexNoise',{'Vector':t.outputs['Object'],'Scale':scale,'Detail':6.}); lo=[c*(1-var) for c in col]; hi=[min(1,c*(1+var)) for c in col]
        m.node_tree.links.new(n.ramp(z.outputs[0],[(.3,lo),(.7,hi)]),b.inputs['Base Color'])
    return m
def world():
    w=bpy.data.worlds.new('w'); S.world=w; w.use_nodes=True; t=w.node_tree; n=N(t); bg=t.nodes['Background']
    c=n('TexCoord'); d=c.outputs['Generated']; s=n('SeparateXYZ',{0:d}); z=n.m('MAXIMUM',s.outputs[2],.02)
    # clouds: a flat layer seen in perspective, so they thin and crowd towards the horizon
    u=n.m('DIVIDE',s.outputs[0],n.m('ADD',z,.10)); v=n.m('DIVIDE',s.outputs[1],n.m('ADD',z,.10)); p=n('CombineXYZ',{0:n.m('MULTIPLY',u,.55),1:v,2:3.1})
    a=n('TexNoise',{'Vector':p.outputs[0],'Scale':.62,'Detail':9.,'Roughness':.58,'Distortion':.35}).outputs[0]
    q=n('VectorMath',{0:p.outputs[0],1:(.10,-.10,0)},operation='ADD'); a2=n('TexNoise',{'Vector':q.outputs[0],'Scale':.62,'Detail':9.,'Roughness':.58,'Distortion':.35}).outputs[0]
    dens=n('MapRange',{0:a,1:.47,2:.62}).outputs[0]; lit=n('MapRange',{0:n.m('SUBTRACT',a,a2),1:-.10,2:.10}).outputs[0]
    hz=n('MapRange',{0:s.outputs[2],1:.03,2:.11}).outputs[0]; mask=n.m('MULTIPLY',n.m('MULTIPLY',dens,hz),TOD['cloud'])
    if tod=='night':
        base=n.ramp(s.outputs[2],[(0,(.10,.066,.046)),(.05,(.045,.042,.050)),(.16,(.014,.021,.040)),(.8,(.003,.006,.016))]); cc=n.ramp(lit,[(0,(.01,.012,.02)),(1,(.05,.05,.06))]); k=1.
    else:
        az=math.radians(TOD['az']); sk=n('TexSky',sky_type='MULTIPLE_SCATTERING'); sk.sun_disc=False; sk.sun_elevation=math.radians(TOD['el']); sk.sun_rotation=math.pi/2-az
        sk.air_density=1.; sk.aerosol_density=1.6 if tod=='day' else 2.4
        base=sk.outputs[0]; k=TOD['sky']
        cc=n.ramp(lit,[(0,(3.0,3.5,4.2)),(1,(10,9.8,9.5))]) if tod=='day' else n.ramp(lit,[(0,(.9,.62,.85)),(1,(9,3.6,1.7))])
    mx=n('Mix',data_type='RGBA'); t.links.new(mask,mx.inputs[0]); t.links.new(base,mx.inputs[6]); t.links.new(cc,mx.inputs[7]); t.links.new(mx.outputs[2],bg.inputs[0]); bg.inputs[1].default_value=k
def sun():
    l=bpy.data.lights.new('s','SUN'); l.energy=TOD['sun']; l.color=TOD['col']; l.angle=.012; o=bpy.data.objects.new('s',l); S.collection.objects.link(o); e,a=math.radians(max(3,TOD['el'])),math.radians(TOD['az'])
    o.rotation_euler=Vector((-math.cos(e)*math.cos(a),-math.cos(e)*math.sin(a),-math.sin(e))).to_track_quat('-Z','Y').to_euler()
def area(loc,to,sx,sy,e,col,cam=False):
    l=bpy.data.lights.new('a','AREA'); l.shape='RECTANGLE'; l.size=sx; l.size_y=sy; l.energy=e; l.color=col; o=bpy.data.objects.new('a',l); S.collection.objects.link(o); o.location=loc; o.rotation_euler=(Vector(to)-Vector(loc)).to_track_quat('-Z','Y').to_euler(); o.visible_camera=cam; return o
by=lambda x: BEND*(x-4)**2 if x>4 else 0
def strip(name,y0,y1,z0,z1,m,x0=-60,x1=900):
    xs=np.concatenate([np.arange(x0,60,1.),np.arange(60,x1,6.)]); v=[];f=[]
    for i,x in enumerate(xs):
        b=by(min(x,420))+(0 if x<420 else 2*BEND*416*(x-420)); v+=[(x,y0+b,z0),(x,y1+b,z1)]
        if i: k=2*i; f.append((k-2,k,k+1,k-1))
    return obj(name,v,f,m,True)
def streak(name,cols,rough,fine=14.,scale=.02,spec=.3,wide=.9):
    # texture drawn out along the road, as the eye sees a surface rushing past
    m=bpy.data.materials.new(name); m.use_nodes=True; t=m.node_tree; n=N(t); b=t.nodes['Principled BSDF']; g=n('NewGeometry'); s=n('SeparateXYZ',{0:g.outputs['Position']})
    X=s.outputs[0]; Y=n.m('SUBTRACT',s.outputs[1],n.m('MULTIPLY',n.m('POWER',n.m('MAXIMUM',n.m('SUBTRACT',X,4.),0.),2.),BEND))
    a=n('TexNoise',{'Vector':n('CombineXYZ',{0:n.m('MULTIPLY',X,scale),1:Y}).outputs[0],'Scale':fine,'Detail':8.,'Roughness':.72}).outputs[0]
    c=n('TexNoise',{'Vector':n('CombineXYZ',{0:n.m('MULTIPLY',X,scale*.6),1:Y}).outputs[0],'Scale':wide,'Detail':4.}).outputs[0]
    f=n.m('ADD',n.m('MULTIPLY',a,.6),n.m('MULTIPLY',c,.4)); col=n.ramp(f,cols); t.links.new(col,b.inputs['Base Color']); b.inputs['Roughness'].default_value=rough; b.inputs['Specular IOR Level'].default_value=spec
    return m,n,t,b,X,Y
RIGHT=-9.25
def hills():
    xs=np.concatenate([np.linspace(160,900,110),np.linspace(915,5200,190)]); ys=np.concatenate([np.linspace(-4200,-900,110),np.linspace(-890,890,230),np.linspace(900,4200,110)]); X,Y=np.meshgrid(xs,ys,indexing='ij')
    from scipy.ndimage import map_coordinates
    rs=np.random.RandomState(12); g=[rs.rand(64,64) for _ in range(8)]
    def no(x,y,k): return map_coordinates(g[k],[(x%64),(y%64)],order=3,mode='grid-wrap')
    def ridg(x,y,o):
        t=0;a=1;w=1
        for k in range(o): n=1-np.abs(2*no(x*2**k+7*k,y*2**k+3*k,k)-1); n=np.maximum(n,0); n=(n**1.25 if k==0 else n*n)*w; t=t+a*n; w=np.clip(n*1.35,0,1); a*=.44
        return t
    h=ridg(X/1150+3.3,Y/1150+9.1,7)
    near=np.clip((X-260)/900,0,1)**1.5; side=np.clip(np.abs(Y+X*.02)/620,0,1)**1.3; far=np.clip((X-1500)/2200,0,1)
    Z=h*(62*near*side+185*far*(.55+.45*np.clip(np.abs(Y+500)/1600,0,1)))-3+no(X/40,Y/40,2)*2.5*near
    Z[X<175]=-3
    n,m=X.shape; v=np.c_[X.ravel(),Y.ravel(),Z.ravel()]; i=np.arange(n*m).reshape(n,m); f=np.stack([i[:-1,:-1],i[1:,:-1],i[1:,1:],i[:-1,1:]],-1).reshape(-1,4)
    hz={'day':(.47,.58,.72),'dusk':(.62,.30,.19),'night':(.020,.025,.040)}[tod]
    M=bpy.data.materials.new('hill'); M.use_nodes=True; t=M.node_tree; q=N(t); b=t.nodes['Principled BSDF']; p=q('NewGeometry'); P_=p.outputs['Position']
    a1=q('TexNoise',{'Vector':P_,'Scale':.012,'Detail':10.,'Roughness':.66}).outputs[0]; a2=q('TexNoise',{'Vector':P_,'Scale':.11,'Detail':6.,'Roughness':.7}).outputs[0]
    sl=q('SeparateXYZ',{0:p.outputs['Normal']}).outputs[2]; f_=q.m('ADD',q.m('MULTIPLY',a1,.55),q.m('MULTIPLY',a2,.45)); veg=q.ramp(f_,[(.38,(.045,.055,.020)),(.50,(.13,.115,.055)),(.64,(.27,.20,.115))]); rock=q.ramp(a2,[(.3,(.12,.075,.050)),(.7,(.30,.195,.125))])
    mx=q('Mix',data_type='RGBA'); t.links.new(q('MapRange',{0:sl,1:.72,2:.90,3:1.,4:0.}).outputs[0],mx.inputs[0]); t.links.new(veg,mx.inputs[6]); t.links.new(rock,mx.inputs[7]); t.links.new(mx.outputs[2],b.inputs[0]); b.inputs['Roughness'].default_value=.95; b.inputs['Specular IOR Level'].default_value=.1
    d=q('CameraData').outputs['View Distance']; k=q.m('SUBTRACT',1.,q.m('EXPONENT',q.m('DIVIDE',d,{'day':-5200.,'dusk':-3600.,'night':-3200.}[tod]))); em=q('Emission',{0:(*hz,1),1:{'day':.95,'dusk':.85,'night':1.}[tod]}); sh=q('MixShader',{0:k,1:b.outputs[0],2:em.outputs[0]}); t.links.new(sh.outputs[0],t.nodes['Material Output'].inputs[0])
    obj('hills',v,f,M,True)
def rail(y,m,d):
    for z0,z1,o0,o1 in ((.48,.54,0,.05),(.54,.60,.05,.05),(.60,.645,.05,.0),(.645,.69,0,.05),(.69,.75,.05,.05),(.75,.80,.05,0)): strip('rail',y+d*o0,y+d*o1,z0,z1,m)
def plate():
    g,*_=streak('grass',[(.34,(.060,.066,.024)),(.47,(.135,.125,.055)),(.58,(.24,.195,.105)),(.68,(.33,.27,.17))],.95,7,.035,.1)
    strip('v1',5.0,11,.02,-.35,g); strip('v1b',11,90,-.35,-1.2,g); strip('v2',-21.6,-130,0,-1.2,g); far=mat('far',(.17,.15,.075),.95,var=.45,scale=.02); obj('ground',[(-900,-4200,-3.2),(6000,-4200,-3.2),(6000,4200,-3.2),(-900,4200,-3.2)],[(0,1,2,3)],far)
    gr,*_=streak('gravel',[(.35,(.13,.115,.095)),(.65,(.27,.24,.20))],.95,30,.05,.1); strip('gr',4.35,5.0,.005,.02,gr)
    r,n,t,b,X,Y=streak('road',[(.34,(.040,.040,.041)),(.5,(.066,.066,.066)),(.66,(.105,.103,.099))],.7,30,.010,.3,1.1)
    tr=None
    for c in (.78,-.78,-2.8,-4.35,-6.4,-7.95):
        d=n.m('DIVIDE',n.m('SUBTRACT',Y,c),.36); e=n.m('EXPONENT',n.m('MULTIPLY',n.m('MULTIPLY',d,d),-1.)); tr=e if tr is None else n.m('ADD',tr,e)
    col=b.inputs['Base Color'].links[0].from_socket; mx=n('Mix',data_type='RGBA',blend_type='MULTIPLY'); t.links.new(n.m('MULTIPLY',tr,.30),mx.inputs[0]); t.links.new(col,mx.inputs[6]); mx.inputs[7].default_value=(.42,.42,.43,1); t.links.new(mx.outputs[2],b.inputs['Base Color']); t.links.new(n.m('SUBTRACT',.72,n.m('MULTIPLY',tr,.10)),b.inputs['Roughness'])
    strip('road',4.4,RIGHT-.9,0,0,r)
    w=mat('line',(.60,.60,.56),.6); y_=mat('yl',(.55,.36,.05),.6); strip('l1',1.93,1.80,.006,.006,w); strip('l2',RIGHT+.25,RIGHT+.38,.006,.006,y_)
    cb,*_=streak('conc',[(.35,(.24,.23,.21)),(.65,(.42,.40,.37))],.85,12,.03,.2)
    y0=RIGHT-.9
    for a_,b_,z0,z1 in ((0,-.10,0,.08),(-.10,-.24,.08,.33),(-.24,-.31,.33,.88),(-.31,-.47,.88,.88)): strip('nj',y0+a_,y0+b_,z0,z1,cb)
    r2,*_=streak('road2',[(.34,(.040,.040,.041)),(.5,(.066,.066,.066)),(.66,(.105,.103,.099))],.7,30,.010,.3,1.1); strip('road2',y0-.47,-21.6,0,0,r2); strip('l3',-20.7,-20.83,.006,.006,w); strip('l4',-11.0,-11.13,.006,.006,y_)
    st=mat('steel',(.46,.48,.49),.38,metal=.8); rail(4.75,st,-1); rail(-21.3,st,1)
    hills()
    if tod=='night':
        random.seed(6); gm=mat('win',(0,0,0),1,(1,.70,.36),7); v=[];f=[]
        for i in range(70):
            x=random.uniform(900,1500); y=random.gauss(random.choice([-620,330,560]),70); z=random.uniform(6,26); q=random.uniform(.5,1.1); k=len(v); v+=[(x,y,z),(x,y+q,z),(x,y+q,z+q),(x,y,z+q)]; f.append((k,k+1,k+2,k+3))
        obj('win',v,f,gm); area((3,0,5.5),(9,0,0),3,4,330,(1,.93,.82))
def tree(kind,seed):
    R=random.Random(seed); np.random.seed(seed); seg=[]; tips=[]
    if kind=='palm':
        h=7.5; pts=[(.5*math.sin(i/12*1.2)*i/12,0,h*i/12) for i in range(13)]; 
        for i in range(12): seg.append((pts[i],pts[i+1],.20-.05*i/12+.02*(i%2),.20-.05*(i+1)/12))
        lv=[]; lf=[]; top=Vector(pts[-1])
        for k in range(34):
            a=k*2.399; el=R.uniform(-.35,1.25); d=Vector((math.cos(a),math.sin(a),0)); p=top.copy(); L=R.uniform(2.3,3.1); side=Vector((-d.y,d.x,0)); v=(d*math.cos(el)+Vector((0,0,math.sin(el))))
            for j in range(26):
                v=(v+Vector((0,0,-.075))).normalized(); q=p+v*L/26
                for s in(1,-1):
                    l=.62*math.sin(math.pi*(j+2)/30); e=q+(side*s*.8+v*.6).normalized()*l+Vector((0,0,-.18*l)); i=len(lv); lv+=[p[:],(p+v*.045)[:],e[:]]; lf.append((i,i+1,i+2))
                p=q
        return seg,lv,lf
    h={'broad':3.0,'tall':5.0,'round':2.2,'shrub':.25}[kind]
    def grow(p,d,L,r,n):
        q=p+d*L; seg.append((p[:],q[:],r,r*.72))
        if n==0: tips.append(q); return
        for i in range(R.choice([2,3,3]) if n>1 else 3):
            sp={'broad':.85,'tall':.45,'round':.95,'shrub':1.1}[kind]; e=(d+Vector((R.gauss(0,sp),R.gauss(0,sp),R.gauss(.12,.4)))).normalized(); 
            if n<4: tips.append(p+d*L*R.uniform(.6,1))
            grow(q,e,L*R.uniform(.66,.86),r*.66,n-1)
    grow(Vector((0,0,0)),Vector((R.gauss(0,.05),R.gauss(0,.05),1)),h,{'broad':.24,'tall':.2,'round':.2,'shrub':.05}[kind],5 if kind!='shrub' else 4)
    T=np.array([t[:] for t in tips]); per={'broad':46,'tall':36,'round':52,'shrub':40}[kind]; c=np.repeat(T,per,0)+np.random.normal(0,{'broad':.34,'tall':.30,'round':.30,'shrub':.16}[kind],(len(T)*per,3)); c=c[c[:,2]>(.1 if kind=='shrub' else 1.2)]
    m=len(c); u=np.random.normal(size=(m,3)); u/=np.linalg.norm(u,axis=1)[:,None]; w=np.cross(u,np.random.normal(size=(m,3))); w/=np.linalg.norm(w,axis=1)[:,None]; s=(np.random.uniform(.07,.13,m)*(.7 if kind=='shrub' else 1))[:,None]
    v=np.stack([c-u*s*1.5,c+w*s*.6,c+u*s*1.5,c-w*s*.6],1).reshape(-1,3); return seg,v.tolist(),[(4*i,4*i+1,4*i+2,4*i+3) for i in range(m)]
def tubes(seg,m):
    v=[];f=[]
    for p,q,a,b in seg:
        p,q=Vector(p),Vector(q); d=(q-p).normalized(); s=d.cross(Vector((.3,.9,.1))).normalized(); t=d.cross(s); i=len(v)
        for c,r in((p,a),(q,b)): v+=[(c+(s*math.cos(k*math.pi/4)+t*math.sin(k*math.pi/4))*r)[:] for k in range(8)]
        f+=[(i+k,i+(k+1)%8,i+8+(k+1)%8,i+8+k) for k in range(8)]
    return obj('wood',v,f,m,True)
def leafmat(col):
    m=bpy.data.materials.new('leaf'); m.use_nodes=True; t=m.node_tree; n=N(t); t.nodes.remove(t.nodes['Principled BSDF']); g=n('NewGeometry'); hi=[min(1,c*1.9) for c in col]; c=n.ramp(g.outputs['Random Per Island'],[(0,[x*.55 for x in col]),(.6,col),(1,hi)])
    d=n('BsdfDiffuse',{0:c}); tr=n('BsdfTranslucent',{0:c}); gl=n('BsdfGlossy',{1:.45}); gl.inputs[0].default_value=(.5,.55,.5,1); x=n('MixShader',{0:.42,1:d.outputs[0],2:tr.outputs[0]}); y=n('MixShader',{0:.06,1:x.outputs[0],2:gl.outputs[0]}); t.links.new(y.outputs[0],t.nodes['Material Output'].inputs[0]); return m
def building(seed):
    R=random.Random(seed); G={}
    def box(m,x0,x1,y0,y1,z0,z1):
        v,f=G.setdefault(m,([],[])); i=len(v); v+=[(x,y,z) for z in(z0,z1) for x,y in((x0,y0),(x1,y0),(x1,y1),(x0,y1))]; f+=[(i,i+1,i+5,i+4),(i+1,i+2,i+6,i+5),(i+2,i+3,i+7,i+6),(i+3,i,i+4,i+7),(i+4,i+5,i+6,i+7)]
    fl=R.choice([2,3,3,4]) if seed!=3 else 6; W=R.uniform(11,16); D=R.uniform(9,12); H=3.3; wall={0:'plaster',1:'brick',2:'cream',3:'conc'}[seed%4]
    # road side is y=0 (looking along +x, the building sits behind it in +y); near end wall is x=0
    box(wall,0,W,.25,D,0,fl*H)
    for k in range(fl):
        z=k*H
        if k: box('conc',-.12,W+.12,-.75 if R.random()<.6 else .05,.3,z-.14,z+.06)
        n=int(W/3); w=W/n
        for i in range(n):
            a=i*w
            if k==0: box('shut' if R.random()<.5 else 'glassw',a+.35,a+w-.35,.16,.3,.15,2.6); box(R.choice(['aw1','aw2','aw3']),a+.1,a+w-.1,-.15,.26,2.66,3.1)
            else:
                lit=R.random()<.45; box('lit' if lit else 'glassw',a+.6,a+w-.6,.20,.3,z+.9,z+2.5); box('conc',a+.5,a+w-.5,.02,.28,z+.78,z+.9); box('conc',a+.5,a+w-.5,-.25,.28,z+2.55,z+2.66); box('conc',a+w/2-.03,a+w/2+.03,.15,.25,z+.9,z+2.5)
                if k and R.random()<.4: box('ac',a+.8,a+1.6,-.2,.25,z+.15,z+.7)
        for j in range(int(D/3.2)): 
            if k: lit=R.random()<.4; box('lit' if lit else 'glassw',-.05,.1,1.3+j*3,2.6+j*3,z+.95,z+2.4); box('conc',-.25,.1,1.2+j*3,2.7+j*3,z+2.45,z+2.55)
    z=fl*H; box('conc',-.15,W+.15,.1,.4,z,z+.9); box('conc',-.15,.15,.1,D,z,z+.9); box('conc',-.15,W+.15,D-.2,D,z,z+.9); box(wall,W*.55,W*.55+3.2,3,6.2,z,z+2.7)
    box('tank',W*.2,W*.2+1.3,3,4.3,z+.6,z+2.0)
    nt=tod=='night'; es={'day':0,'dusk':.9,'night':1.3}[tod]
    M=dict(plaster=mat('p',(.56,.50,.42),.9,var=.25,scale=.8),brick=mat('b',(.30,.125,.075),.9,var=.35,scale=2.5),cream=mat('c',(.62,.56,.45),.9,var=.2,scale=.7),conc=mat('co',(.42,.41,.39),.9,var=.25,scale=1.5),shut=mat('sh',(.20,.23,.25),.5,metal=.3,var=.3,scale=4),glassw=mat('gw',(.02,.028,.035),.08),lit=mat('li',(.05,.05,.05),.2,(1,.66,.33),es),aw1=mat('a1',(.35,.05,.04),.7,(.9,.12,.08),.5 if nt else 0),aw2=mat('a2',(.04,.13,.27),.7,(.1,.35,.9),.5 if nt else 0),aw3=mat('a3',(.55,.38,.06),.7,(1,.7,.2),.6 if nt else 0),ac=mat('ac',(.6,.6,.58),.6),tank=mat('tk',(.05,.09,.16),.5))
    root=bpy.data.objects.new('root',None); S.collection.objects.link(root)
    for k,(v,f) in G.items(): obj(k,v,f,M[k]).parent=root
    return root,W,D,fl*H+3
def setup(w,h,transparent):
    R=S.render; R.engine='CYCLES'; c=S.cycles; c.samples=spp; c.use_denoising=True; c.denoiser='OPENIMAGEDENOISE'; c.max_bounces=5; c.transparent_max_bounces=8; c.sample_clamp_indirect=6
    R.resolution_x=int(w*sc); R.resolution_y=int(h*sc); R.film_transparent=transparent; R.image_settings.file_format='PNG'; R.image_settings.color_mode='RGBA'; S.view_settings.view_transform='AgX'; S.view_settings.look='AgX - Medium High Contrast'; S.view_settings.exposure=TOD['exp']
    if A.get('threads'): R.threads_mode='FIXED'; R.threads=A['threads']
def cam(loc,to,ortho=None,ang=None):
    c=bpy.data.cameras.new('c'); o=bpy.data.objects.new('c',c); S.collection.objects.link(o); S.camera=o; o.location=loc; o.rotation_euler=(Vector(to)-Vector(loc)).to_track_quat('-Z','Y').to_euler(); c.clip_end=9000
    if ortho: c.type='ORTHO'; c.ortho_scale=ortho
    else: c.angle=ang or 2*math.atan(640/F)
    if not ortho and not ang: c.shift_x=(640-V.PPX)/1280; c.shift_y=(V.PPY-360)/1280
def go(n): S.render.filepath=OUT+n+'.png'; bpy.ops.render.render(write_still=True)
def wipe():
    for o in list(S.collection.objects): bpy.data.objects.remove(o)
home=(CAM,(CAM[0]+V.cw*V.cp,CAM[1]+V.sw*V.cp,CAM[2]-V.sp))
world(); meta={}
def lights(side=0):
    sun()
    if tod=='night': area((-4,-3*side if side else -2,9),(0,0,3),2,2,520,(1,.76,.46)); area((6,2,6),(0,0,3),3,3,70,(.5,.65,1))
for what in A['do']:
    wipe()
    if what=='plate': sun(); plate(); setup(1280,720,False); cam(*home); go('plate_'+tod)
    elif what.startswith('tree_'):
        k=what[5:]; lights(); seg,lv,lf=tree(k,{'broad':5,'tall':11,'round':8,'shrub':3,'palm':2}[k]); tubes(seg,mat('bark',(.13,.095,.065),.95,var=.5,scale=6)); obj('leaves',lv,lf,leafmat({'broad':(.050,.090,.022),'tall':(.085,.110,.050),'round':(.038,.080,.020),'shrub':(.060,.10,.025),'palm':(.070,.105,.030)}[k]))
        gnd=obj('g',[(-40,-40,0),(40,-40,0),(40,40,0),(-40,40,0)],[(0,1,2,3)],mat('g',(.08,.10,.04),1)); gnd.visible_camera=False
        H={'broad':11,'tall':14.5,'round':9.5,'shrub':2.4,'palm':11.5}[k]; setup(440,440,True); cam((-54,30,H/2+1.2),(0,0,H/2-.1),ortho=H); go(f'{what}_{tod}')
    elif what.startswith('bld_'):
        i=int(what[4:]); lights(); root,W,D,H=building(i); gnd=obj('g',[(-60,-60,0),(60,-60,0),(60,60,0),(-60,60,0)],[(0,1,2,3)],mat('g',(.10,.11,.07),1)); gnd.visible_camera=False
        # a building 22 m to the left, seen from about 45 m behind it; the right-hand ones are mirrored
        setup(620,520,True); c0=(-46,-23,1.9); a=math.atan2(23+D/2,46+W/2); S_=2*math.atan(.5*max(W+9,H*1.2+4)*1.05/52); cam(c0,(W/2,D/2-3,H/2-.5),ang=S_); go(f'{what}_{tod}')
        from bpy_extras.object_utils import world_to_camera_view as wc
        bpy.context.view_layer.update(); f=lambda p:[round(v,5) for v in wc(S,S.camera,Vector(p))[:2]]; json.dump(dict(W=W,H=H,a=f((0,0,0)),b=f((W,0,0)),t=f((0,0,H-3)),top=H),open(f'{OUT}{what}.json','w'))
