import bpy,sys,math,json,numpy as np
sys.path.insert(0,'/tmp/r/m')
from mathutils import Matrix,Vector
from cams import CAM,SZ,project
from ba import R as Rm
C=dict(view='rear',out='/tmp/r/m/r.png',k=2,spp=24,wheel='alloy',steer=0,clay=0,paint=[.024,.029,.092],exp=0,env='studio'); C.update(json.loads(sys.argv[1]) if len(sys.argv)>1 else {})
view=C['view']; D='/tmp/r/m/'
if C['env']=='studio': bpy.ops.wm.read_factory_settings(use_empty=True); EN=None
else:
    src=open('/tmp/r/p/env2.py').read().split("world(); meta={}")[0]; EN={'__name__':'env'}; a=sys.argv[:]; sys.argv=['x',json.dumps(dict(tod=C['env'],do=[]))]; exec(src,EN); sys.argv=a
S=bpy.context.scene
def mesh(name,v,f,mt,n=None,smooth=True):
    m=bpy.data.meshes.new(name); m.from_pydata(np.asarray(v).tolist(),[],np.asarray(f).tolist()); m.update(); m.polygons.foreach_set('use_smooth',[smooth]*len(m.polygons))
    if n is not None: m.normals_split_custom_set_from_vertices(np.asarray(n,float).tolist())
    m.materials.append(mt); o=bpy.data.objects.new(name,m); S.collection.objects.link(o); return o
def mat(name,col,rough=.5,metal=0,coat=0,em=None,es=0,spec=.5):
    m=bpy.data.materials.new(name); m.use_nodes=True; b=m.node_tree.nodes['Principled BSDF']; I=b.inputs
    I['Base Color'].default_value=(*col,1); I['Roughness'].default_value=rough; I['Metallic'].default_value=metal; I['Coat Weight'].default_value=coat; I['Coat Roughness'].default_value=.03; I['Specular IOR Level'].default_value=spec
    if em: I['Emission Color'].default_value=(*em,1); I['Emission Strength'].default_value=es
    return m
def paintmat(view):
    m=bpy.data.materials.new('body'); m.use_nodes=True; t=m.node_tree; N=t.nodes; K=t.links.new; b=N['Principled BSDF']; out=N['Material Output']
    def n(ty,**k):
        x=N.new('ShaderNode'+ty); [setattr(x,a,v) for a,v in k.items()]; return x
    def M(op,a,b_=0.):
        x=n('Math',operation=op)
        for i,v in enumerate((a,b_)): 
            if isinstance(v,(int,float)): x.inputs[i].default_value=v
            else: K(v,x.inputs[i])
        return x.outputs[0]
    P=C['paint']; lw=n('LayerWeight'); lw.inputs[0].default_value=.4; fl=n('Mix',data_type='RGBA'); K(lw.outputs['Facing'],fl.inputs[0]); fl.inputs[6].default_value=(*[c*1.35 for c in P],1); fl.inputs[7].default_value=(*[c*.45 for c in P],1)
    I=b.inputs
    if C['clay']: I['Base Color'].default_value=(.25,.25,.27,1); I['Roughness'].default_value=.3
    else:
        uv=n('UVMap'); uv.uv_map=view
        def T(s,srgb=False): x=n('TexImage',extension='EXTEND',interpolation='Cubic'); x.image=bpy.data.images.load(f'{D}{view}_{s}.png'); x.image.colorspace_settings.name='Non-Color'; K(uv.outputs[0],x.inputs[0]); return x.outputs[0]
        sq=lambda c:(lambda x:(K(c,x.inputs[0]),K(c,x.inputs[1]),x.outputs[0])[2])(n('VectorMath',operation='MULTIPLY'))
        mr=n('SeparateColor'); K(T('mr'),mr.inputs[0]); pa=mr.outputs[2]; ro=mr.outputs[1]; me=mr.outputs[0]   # file is B,G,R
        mx=n('Mix',data_type='RGBA'); K(pa,mx.inputs[0]); K(sq(T('col')),mx.inputs[6]); K(fl.outputs[2],mx.inputs[7]); K(mx.outputs[2],I['Base Color'])
        r=n('Mix'); K(pa,r.inputs[0]); K(ro,r.inputs[2]); r.inputs[3].default_value=.32; K(r.outputs[0],I['Roughness']); q=n('Mix'); K(pa,q.inputs[0]); K(me,q.inputs[2]); q.inputs[3].default_value=.55; K(q.outputs[0],I['Metallic']); K(pa,I['Coat Weight']); I['Coat Roughness'].default_value=.025
        K(sq(T('em')),I['Emission Color']); I['Emission Strength'].default_value=C.get('lamp',1.)
        bu=n('Bump'); bu.inputs['Strength'].default_value=1; bu.inputs['Distance'].default_value=.012; K(T('h'),bu.inputs['Height']); K(bu.outputs[0],I['Normal']); K(bu.outputs[0],I['Coat Normal'])
    g=n('NewGeometry'); s=n('SeparateXYZ'); K(g.outputs['Position'],s.inputs[0]); X,Y,Z=s.outputs; hole=None
    for wx in(1.278,-1.278):
        d=M('SQRT',M('ADD',M('POWER',M('ABSOLUTE',M('SUBTRACT',X,wx)),2.),M('POWER',M('ABSOLUTE',M('SUBTRACT',Z,.325)),2.)),0.); h=M('MULTIPLY',M('LESS_THAN',d,.366),M('GREATER_THAN',M('ABSOLUTE',Y),.55)); hole=h if hole is None else M('MAXIMUM',hole,h)
    tr=n('BsdfTransparent'); ms=n('MixShader'); K(hole,ms.inputs[0]); K(b.outputs[0],ms.inputs[1]); K(tr.outputs[0],ms.inputs[2]); K(ms.outputs[0],out.inputs[0]); return m
z=np.load(D+'body.npz'); tex=dict(rear=['rear'],front=['front'],face=['front'],side=['side'])[view]; w,h=SZ[view]; pad=40
body=mesh('body',z['v'],z['f'],paintmat(tex[0]),z['n'])
for t in tex:
    a,b=SZ[t]; uvp=project(t,z['v']); uvn=np.c_[(uvp[:,0]+pad)/(a+2*pad),1-(uvp[:,1]+pad)/(b+2*pad)]; L=body.data.uv_layers.new(name=t); L.data.foreach_set('uv',uvn[z['f'].ravel()].astype('f4').ravel())
if len(tex)>1: body.data.materials.append(paintmat(tex[1])); body.data.polygons.foreach_set('material_index',(z['v'][z['f'][:,0],0]>.885).astype(int))
blk=mat('blk',(.004,.004,.005),.8); rub=mat('rub',(.008,.008,.009),.7); alloy=mat('al',(.72,.73,.75),.25,.9); adark=mat('ad',(.005,.005,.006),.5,0); chrome=mat('ch',(.75,.76,.78),.10,1); disc=mat('disc',(.25,.25,.26),.35,1); cap=mat('cap',(.62,.63,.65),.32,.6)
mgl=mat('mgl',(.01,.012,.014),.04); paint2=mat('p2',[c*1.1 for c in C['paint']],.32,.55,1)
def box(a,b,mt): x0,y0,z0=a;x1,y1,z1=b; return mesh('box',[(x0,y0,z0),(x1,y0,z0),(x1,y1,z0),(x0,y1,z0),(x0,y0,z1),(x1,y0,z1),(x1,y1,z1),(x0,y1,z1)],[(0,3,2,1),(4,5,6,7),(0,1,5,4),(1,2,6,5),(2,3,7,6),(3,0,4,7)],mt,smooth=False)
box((-1.85,-.52,.30),(1.75,.52,.62),blk); box((-.84,-.76,.30),(.84,.76,.6),blk)
def lathe(name,prof,mt,n=144):
    v=[(r*math.cos(2*math.pi*i/n),r*math.sin(2*math.pi*i/n),d) for i in range(n) for r,d in prof]; k=len(prof); return mesh(name,v,[(i*k+j,((i+1)%n)*k+j,((i+1)%n)*k+j+1,i*k+j+1) for i in range(n) for j in range(k-1)],mt)
from skimage.measure import marching_cubes
def spokes():
    h=.003; a=np.arange(-.2,.2001,h); d=np.arange(-.05,.03,h); A,B,Z=np.meshgrid(a,a,d,indexing='ij'); r=np.hypot(A,B); th=np.arctan2(B,A); k=2*np.pi/10; t=(th+k/2)%k-k/2; off=np.abs(r*np.sin(t)); face=.014-.026*np.clip((r-.03)/.15,0,1)**1.6
    wd=np.interp(r,[.03,.06,.12,.19],[.0165,.0125,.0120,.0150]); f=np.maximum(off-wd,np.abs(Z-face+.011)-.011); hub=np.maximum(np.maximum(r-.033,np.abs(Z-face+.012)-.012),-np.maximum(np.abs(r-.022)-.004,face-.006-Z)); k5=2*np.pi/5; t5=(th+k5/2)%k5-k5/2; hub=np.maximum(hub,-np.maximum(np.hypot(r*np.cos(t5)-.050,r*np.sin(t5))-.009,-Z-.05)); rim=np.maximum(np.abs(r-.190)-.0065,np.abs(Z+.010)-.016); f=np.minimum(np.minimum(f,hub),rim); f=np.where(r>.1985,np.maximum(f,.002),f)
    v,q,_,_=marching_cubes(f.astype('f4'),0,spacing=(h,h,h)); return v+[a[0],a[0],d[0]],q[:,::-1]
def covers():
    h=.003; a=np.arange(-.21,.2101,h); d=np.arange(-.05,.04,h); A,B,Z=np.meshgrid(a,a,d,indexing='ij'); r=np.hypot(A,B); th=np.arctan2(B,A); face=.022-.026*np.clip((r-.05)/.145,0,1)**2; f=np.maximum(np.abs(Z-face+.008)-.008,r-.197)
    for n0,ph,w0,w1,r0,r1 in((6,0,.013,.026,.100,.172),(6,np.pi/6,.005,.0075,.085,.172)):
        k=2*np.pi/n0; t=(th+ph+k/2)%k-k/2; w=np.interp(r,[r0,r1],[w0,w1]); f=np.maximum(f,-np.maximum(r*np.abs(np.sin(t))-w,np.abs(r-(r0+r1)/2)-(r1-r0)/2))
    v,q,_,_=marching_cubes(f.astype('f4'),0,spacing=(h,h,h)); return v+[a[0],a[0],d[0]],q[:,::-1]
pr=[]
if C['wheel']=='alloy': pr.append(mesh('w',*spokes(),alloy)); pr.append(lathe('barrel',[(.001,-.055),(.06,-.045),(.15,-.060),(.186,-.045),(.188,-.01)],adark))
else: pr.append(mesh('w',*covers(),cap)); pr.append(lathe('bk',[(.001,-.03),(.196,-.03)],blk))
pr.append(lathe('tyre',[(.190,-.02),(.1965,.004),(.204,.020),(.225,.034),(.255,.038),(.280,.030),(.294,.014),(.3005,-.006),(.302,-.03),(.302,-.13),(.29,-.16),(.20,-.165)],rub)); pr.append(lathe('dd',[(.05,-.05),(.14,-.05),(.14,-.056)],disc))
for o in pr: S.collection.objects.unlink(o)
for wx in(1.278,-1.278):
    for s in(1,-1):
        p=bpy.data.objects.new('hub',None); S.collection.objects.link(p); p.location=(wx,s*.800,.302); p.rotation_mode='XYZ'; p.rotation_euler=(-s*math.pi/2,0,0)
        if wx>0: p.rotation_euler=(Matrix.Rotation(math.radians(C['steer']),3,'Z')@Matrix.Rotation(-s*math.pi/2,3,'X')).to_euler()
        for q in pr:
            o=bpy.data.objects.new('wp',q.data); S.collection.objects.link(o); o.parent=p
            if q is pr[0]: o.rotation_euler=(0,0,math.radians(C.get('spin',8)))
# arch liners
for wx in(1.278,-1.278):
    for s in(1,-1):
        n=48; v=[];f=[]
        for i in range(n+1):
            a=-.02+(math.pi+.04)*i/n; 
            for y in(.855,.45): v.append((wx+.372*math.cos(a),s*y*(1 if y<.8 else .962),.325+.372*math.sin(a)))
            if i: k=2*i; f.append((k-2,k-1,k+1,k))
        mesh('liner',v,f,blk)
# handles and mirrors
def blob(fn,lo,hi,h,mt):
    g=[np.arange(a,b,h) for a,b in zip(lo,hi)]; v,q,_,_=marching_cubes(fn(*np.meshgrid(*g,indexing='ij')).astype('f4'),0,spacing=(h,h,h)); return mesh('b',v+[c[0] for c in g],q[:,::-1],mt)
for s in(1,-1):
    for x,y,z_ in((-.062,.822,.872),(-1.018,.812,.915)):
        blob(lambda X,Y,Z:np.sqrt(np.maximum(np.abs(X-x)-.092,0)**2+((Z-z_)*1.15)**2+((Y*s-y-.022+.7*(X-x)**2)*1.2)**2)-.019,(x-.14,s*y-.06,z_-.04),(x+.14,s*y+.06,z_+.04),.004,chrome)
        blob(lambda X,Y,Z:np.sqrt((X-x)**2+((Z-z_+.006)*1.3)**2+((Y*s-y+.005)*4)**2)-.042,(x-.07,s*y-.03,z_-.05),(x+.07,s*y+.03,z_+.05),.004,blk)
    # mirror: painted shell, black foot
    mx,my,mz=C.get('mir',(.80,.905,1.075))
    def shell(X,Y,Z): Y=Y*s; u=(Y-my); return ((np.abs((X-mx-.10*u)/.062)**2.5+np.abs(u/.118)**3+np.abs((Z-mz-.05*u)/(.066-.10*u))**2.6)**(1/2.6)-1)*.05
    blob(shell,(mx-.1,min(s*(my-.15),s*(my+.15)),mz-.1),(mx+.1,max(s*(my-.15),s*(my+.15)),mz+.1),.005,paint2)
    blob(lambda X,Y,Z:((np.abs((X-mx+.062-.10*(Y*s-my))/.02)**2.5+np.abs((Y*s-my)/.098)**3+np.abs((Z-mz-.05*(Y*s-my))/(.052-.09*(Y*s-my)))**2.6)**(1/2.6)-1)*.05,(mx-.12,min(s*(my-.15),s*(my+.15)),mz-.1),(mx+.02,max(s*(my-.15),s*(my+.15)),mz+.1),.004,mgl)
    blob(lambda X,Y,Z:np.maximum(np.hypot(X-mx-.01,(Z-(mz-.058)-.15*(Y*s-my))*1.5)-.034,np.abs(Y*s-.83)-.10),(mx-.06,min(s*.72,s*.94),mz-.14),(mx+.06,max(s*.72,s*.94),mz),.005,blk)
def tube(a,b,r0,r1,mt):
    a,b=Vector(a),Vector(b); q=(b-a).to_track_quat('Z','Y'); v=[];f=[];n=10
    for i,(p,r) in enumerate(((a,r0),(b,r1))): v+=[tuple(p+q@Vector((r*math.cos(2*math.pi*j/n),r*math.sin(2*math.pi*j/n),0))) for j in range(n)]
    mesh('aer',v,[(j,(j+1)%n,(j+1)%n+n,j+n) for j in range(n)],mt)
tube((-.92,0,1.445),(-1.07,0,1.62),.006,.003,rub); tube((-.90,0,1.44),(-.94,0,1.468),.016,.009,rub)
if C.get('plate',1):
    def pl(c,rot,txt): 
        o=mesh('pl',[(-.185,-.058,0),(.185,-.058,0),(.185,.058,0),(-.185,.058,0)],[(0,1,2,3)],mat('pl',(.80,.80,.78),.45),smooth=False); o.matrix_world=Matrix.Translation(c)@rot.to_4x4()
        cu=bpy.data.curves.new('t','FONT'); cu.body=txt; cu.size=.093; cu.align_x='CENTER'; cu.align_y='CENTER'; cu.offset=.0015; cu.materials.append(mat('tx',(.01,.01,.012),.5)); t=bpy.data.objects.new('t',cu); S.collection.objects.link(t); t.parent=o; t.location=(0,-.002,.003)
    B=lambda yaw,tilt:Matrix.Rotation(math.radians(yaw),3,'Z')@Matrix.Rotation(math.radians(90+tilt),3,'X')
    pl(C.get('rpl',(-2.315,0,.80)),B(-90,-6),'LEB 123'); pl(C.get('fpl',(2.145,0,.485)),B(90,0),'LEB 123')
cam=bpy.data.cameras.new('c'); co=bpy.data.objects.new('c',cam); S.collection.objects.link(co); S.camera=co; Rr=S.render
if C.get('scene'):   # the road's own camera, level horizon
    sys.path.insert(0,'/tmp/r/p'); 
if EN and not C.get('photo'):
    import view as V
    co.location=V.CAM; lk=Vector([V.CAM[0]+V.cw*V.cp,V.CAM[1]+V.sw*V.cp,V.CAM[2]-V.sp]); co.rotation_euler=(lk-Vector(V.CAM)).to_track_quat('-Z','Y').to_euler(); cam.angle=2*math.atan(640/V.F); cam.shift_x=(640-V.PPX)/1280; cam.shift_y=(V.PPY-360)/1280; w,h=1280,720
else:
    c=CAM[view]; A=Rm(*c[4:7]); co.matrix_world=Matrix.Translation(c[1:4])@Matrix(np.array([A[0],-A[1],-A[2]]).T.tolist()).to_4x4(); cam.sensor_fit='HORIZONTAL'; cam.sensor_width=36; cam.lens=c[0]*1000/w*36

if C.get('welcome'):
    w,h=1280,720; d=Vector((1,.36,.13)).normalized(); tgt=Vector((.55,.1,.62)); co.location=tgt+d*9.0; co.rotation_euler=(-d).to_track_quat('-Z','Y').to_euler(); cam.sensor_fit='HORIZONTAL'; cam.sensor_width=36; cam.lens=62; cam.shift_x=C.get('sx',-.17); cam.shift_y=C.get('sy',-.02)
Rr.resolution_x=w*C['k']; Rr.resolution_y=h*C['k']
def area(loc,to,sx,sy,e,col=(1,1,1)):
    l=bpy.data.lights.new('a','AREA'); l.shape='RECTANGLE'; l.size=sx; l.size_y=sy; l.energy=e; l.color=col; o=bpy.data.objects.new('a',l); S.collection.objects.link(o); o.location=loc; o.rotation_euler=(Vector(to)-Vector(loc)).to_track_quat('-Z','Y').to_euler(); o.visible_camera=False
if C.get('layer'):
    LY=C['layer']; fl=mat('fl',(.018,.019,.022),.24); mesh('fl',[(-40,-40,0),(40,-40,0),(40,40,0),(-40,40,0)],[(0,1,2,3)],fl,smooth=False)
    w_=bpy.data.worlds.new('w'); S.world=w_; w_.use_nodes=True; w_.node_tree.nodes['Background'].inputs[1].default_value=0
    if LY=='rim':
        l0=area((-2.6,-.9,3.6),(-1.6,-.2,.9),.5,2.2,45,(.80,.88,1)); area((.2,2.6,3.0),(0,.4,.9),5.5,.12,45,(.80,.88,1))
        l_=area((-5.5,-3.5,2.4),(-1,0,.9),.25,5,120,(.72,.82,1)); S.collection.objects[-1].visible_glossy=False; area((-7,-6,1.6),(-1,-.3,.9),2,2,90,(.72,.82,1)); S.collection.objects[-1].visible_glossy=False
    if LY=='key': area((3.5,6.5,2.6),(.6,.3,.7),5,1.6,190,(1,.95,.88)); area((8,-1,3.2),(1.6,0,.6),5,1.2,190,(.9,.95,1))
    if LY=='lamps':
        for s_ in(1,-1):
            l=bpy.data.lights.new('s','SPOT'); l.energy=75; l.spot_size=math.radians(95); l.spot_blend=1; l.shadow_soft_size=.06; l.color=(1,.95,.86); o=bpy.data.objects.new('s',l); S.collection.objects.link(o); o.location=(2.25,s_*.66,.66); o.rotation_euler=Vector((1,s_*.05,.05)).to_track_quat('-Z','Y').to_euler()
elif C['env']=='studio':
    fl=mat('fl',(.03,.03,.033),.3); mesh('fl',[(-30,-30,0),(30,-30,0),(30,30,0),(-30,30,0)],[(0,1,2,3)],fl,smooth=False)
    w_=bpy.data.worlds.new('w'); S.world=w_; w_.use_nodes=True; bg=w_.node_tree.nodes['Background']; bg.inputs[0].default_value=(.55,.60,.70,1); bg.inputs[1].default_value=.10
    for x in(-2.6,-.6,1.4): area((x,0,4.6),(x,0,0),.35,6,110)
    area((-5,8,.9),(-.5,0,.7),3.5,1.3,70,(.85,.92,1)); area((4,8,.9),(.5,0,.7),2.5,1.3,45,(.85,.92,1)); area((-8,1.5,2.2),(-2,0,.7),5,2.2,160 if view=='rear' else 25); area((8,2,2.4),(2,0,.7),5,2.2,200 if view!='side' else 40)
else:
    if C.get('az') is not None: EN['TOD']['az']=C['az']
    EN['world'](); EN['sun'](); fl=mat('fl',(.06,.06,.06),.62 if C['env']!='night' else .5); F_=mesh('fl',[(-30,-30,0),(30,-30,0),(30,30,0),(-30,30,0)],[(0,1,2,3)],fl,smooth=False); F_.is_shadow_catcher=True; Rr.film_transparent=True
    if C['env']=='night': area((-2.5,1.5,6.5),(-.5,0,0),9,7,140,(.8,.88,1)); l_=area((-9,6,2.2),(-1.5,0,.7),6,3,90,(.8,.88,1)); S.collection.objects[-1].visible_glossy=False
Rr.engine='CYCLES'; S.cycles.samples=C['spp']; S.cycles.use_denoising=True; S.cycles.denoiser='OPENIMAGEDENOISE'; S.cycles.max_bounces=5; S.cycles.transparent_max_bounces=8; S.view_settings.view_transform='AgX'; S.view_settings.look='AgX - Medium High Contrast'; S.view_settings.exposure=C['exp']; Rr.image_settings.file_format='PNG'; Rr.filepath=C['out']; 
if C.get('border'):
    x0,y0,x1,y1=C['border']; Rr.use_border=True; Rr.use_crop_to_border=True; Rr.border_min_x=x0/w; Rr.border_max_x=x1/w; Rr.border_min_y=1-y1/h; Rr.border_max_y=1-y0/h
if C.get('spins'):
    W=[o for o in S.objects if o.parent and o.parent.name.startswith('hub') and o.data is pr[0].data]
    for i in range(C['spins']):
        for o in W: o.rotation_euler=(0,0,math.radians(8+60*i/C['spins']))
        Rr.filepath=C['out'].replace('#',str(i)); bpy.ops.render.render(write_still=True)
else: bpy.ops.render.render(write_still=True)
