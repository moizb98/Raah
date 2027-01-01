# The kilometre stone (stands on the road's verge) and the cassette with its reel.
import bpy,sys,math,json,os
sys.path.insert(0,'/tmp/r/p'); import view as V
from mathutils import Vector
what=sys.argv[1]; D='/tmp/r/m/'
def curve(name,splines,ext,bev,mt,res=24):
    c=bpy.data.curves.new(name,'CURVE'); c.dimensions='2D'; c.fill_mode='BOTH'; c.extrude=ext; c.bevel_depth=bev; c.bevel_resolution=4; c.offset=-bev
    for pts in splines:
        s=c.splines.new('POLY'); s.points.add(len(pts)-1); s.use_cyclic_u=True
        for p,q in zip(s.points,pts): p.co=(q[0],q[1],0,1)
    c.materials.append(mt); o=bpy.data.objects.new(name,c); bpy.context.scene.collection.objects.link(o); return o
def rr(x0,y0,x1,y1,r,n=10):
    o=[]
    for cx,cy,a in((x1-r,y1-r,0),(x0+r,y1-r,90),(x0+r,y0+r,180),(x1-r,y0+r,270)): o+=[(cx+r*math.cos(math.radians(a+90*i/n)),cy+r*math.sin(math.radians(a+90*i/n))) for i in range(n+1)]
    return o
circ=lambda x,y,r,n=64:[(x+r*math.cos(2*math.pi*i/n),y+r*math.sin(2*math.pi*i/n)) for i in range(n)]
def pmat(name,col,rough=.5,bump=0,scale=30,metal=0,coat=0,var=0):
    m=bpy.data.materials.new(name); m.use_nodes=True; t=m.node_tree; b=t.nodes['Principled BSDF']; b.inputs['Base Color'].default_value=(*col,1); b.inputs['Roughness'].default_value=rough; b.inputs['Metallic'].default_value=metal; b.inputs['Coat Weight'].default_value=coat
    if bump or var:
        g=t.nodes.new('ShaderNodeNewGeometry'); z=t.nodes.new('ShaderNodeTexNoise'); z.inputs['Scale'].default_value=scale; z.inputs['Detail'].default_value=8; t.links.new(g.outputs['Position'],z.inputs['Vector'])
        if bump: u=t.nodes.new('ShaderNodeBump'); u.inputs['Strength'].default_value=bump; u.inputs['Distance'].default_value=.01; t.links.new(z.outputs[0],u.inputs['Height']); t.links.new(u.outputs[0],b.inputs['Normal'])
        if var:
            z2=t.nodes.new('ShaderNodeTexNoise'); z2.inputs['Scale'].default_value=scale/9; z2.inputs['Detail'].default_value=9; z2.inputs['Roughness'].default_value=.7; t.links.new(g.outputs['Position'],z2.inputs['Vector']); r=t.nodes.new('ShaderNodeValToRGB'); e=r.color_ramp.elements; e[0].position=.33; e[0].color=(*[c*(1-var) for c in col],1); e[1].position=.55; e[1].color=(*col,1); t.links.new(z2.outputs[0],r.inputs[0]); t.links.new(r.outputs[0],b.inputs['Base Color'])
    return m
def finish(S,w,h,spp,out,exp=0):
    R=S.render; R.resolution_x=w; R.resolution_y=h; R.film_transparent=True; R.engine='CYCLES'; S.cycles.samples=spp; S.cycles.use_denoising=True; S.view_settings.view_transform='AgX'; S.view_settings.look='AgX - Medium High Contrast'; S.view_settings.exposure=exp; R.image_settings.file_format='PNG'; R.image_settings.color_mode='RGBA'; R.filepath=out; bpy.ops.render.render(write_still=True)
if what=='stone':
    t=sys.argv[2]; src=open('/tmp/r/p/env2.py').read().split("world(); meta={}")[0]; EN={'__name__':'env'}; a=sys.argv[:]; sys.argv=['x',json.dumps(dict(tod=t,do=[]))]; exec(src,EN); sys.argv=a; S=bpy.context.scene; EN['world'](); EN['sun']()
    f=Vector((V.cw,V.sw,0)); l=Vector((-V.sw,V.cw,0)); d=8.35; lat=(V.PPX-100)/V.F*d; pos=Vector(V.CAM)+f*d+l*lat; pos.z=0
    W,Hs=.38,.90   # half width, height to where the round top starts
    arch=[(-W,-.1),(W,-.1),(W,Hs)]+[(W*math.cos(math.radians(a)),Hs+W*math.sin(math.radians(a))) for a in range(6,180,6)]+[(-W,Hs)]
    white=pmat('wh',(.74,.72,.66),.85,.35,22,var=.28); yel=pmat('ye',(.80,.46,.035),.8,.3,22,var=.3)
    o=curve('stone',[arch],.085,.022,white); 
    # painted cap: the same round top, a hair larger
    cap=[(W,Hs)]+[(W*math.cos(math.radians(a)),Hs+W*math.sin(math.radians(a))) for a in range(6,180,6)]+[(-W,Hs)]
    o2=curve('cap',[cap],.088,.022,yel); foot=curve('foot',[rr(-W-.07,-.1,W+.07,.07,.02)],.14,.02,pmat('co',(.30,.28,.25),.95,.6,30,var=.35))
    from mathutils import Matrix
    to=(Vector(V.CAM)-pos); to.z=0; to.normalize(); xa=Vector((0,0,1)).cross(to); M=Matrix((xa,Vector((0,0,1)),to)).transposed().to_4x4()
    M=M@Matrix.Rotation(math.radians(7),4,'Y')
    for q in(o,o2,foot): q.matrix_world=Matrix.Translation(pos)@M
    bpy.ops.mesh.primitive_plane_add(size=40); p=bpy.context.object; p.is_shadow_catcher=True; p.data.materials.append(pmat('g',(.1,.1,.1),1))
    if t=='night': EN['area'](tuple(pos-f*5+Vector((0,0,2.6))+l*1),tuple(pos+Vector((0,0,.8))),3,2,38,(1,.93,.82))
    cam=bpy.data.cameras.new('c'); co=bpy.data.objects.new('c',cam); S.collection.objects.link(co); S.camera=co; co.location=V.CAM; lk=Vector([V.CAM[0]+V.cw*V.cp,V.CAM[1]+V.sw*V.cp,V.CAM[2]-V.sp]); co.rotation_euler=(lk-Vector(V.CAM)).to_track_quat('-Z','Y').to_euler(); cam.angle=2*math.atan(640/V.F); cam.shift_x=(640-V.PPX)/1280; cam.shift_y=(V.PPY-360)/1280
    print('FACE',[[round(c,1) for c in V.P(*(o.matrix_world@Vector((x,y,.107))))[:2]] for x,y in((-W,Hs+W),(W,Hs+W),(W,.07),(-W,.07))], 'CAPLINE',V.P(*(o.matrix_world@Vector((0,Hs,.107)))))
    finish(S,1280,720,48,f'{D}stone_{t}.png',{'day':-.1,'dusk':.35,'night':.55}[t])
else:
    bpy.ops.wm.read_factory_settings(use_empty=True); S=bpy.context.scene; w=bpy.data.worlds.new('w'); S.world=w; w.use_nodes=True; w.node_tree.nodes['Background'].inputs[0].default_value=(.8,.85,1,1); w.node_tree.nodes['Background'].inputs[1].default_value=.35
    def area(loc,sx,sy,e,col=(1,1,1)):
        l=bpy.data.lights.new('a','AREA'); l.shape='RECTANGLE'; l.size=sx; l.size_y=sy; l.energy=e; l.color=col; o=bpy.data.objects.new('a',l); S.collection.objects.link(o); o.location=loc; o.rotation_euler=(-Vector(loc)).to_track_quat('-Z','Y').to_euler()
    area((-5,7,8),4,4,900); area((7,3,6),1.5,6,260,(.85,.92,1))
    cam=bpy.data.cameras.new('c'); cam.type='ORTHO'; co=bpy.data.objects.new('c',cam); S.collection.objects.link(co); S.camera=co; co.location=(0,0,20)
    if what=='tape':   # units: centimetres
        sh=pmat('sh',(.052,.056,.064),.42,.10,60); HX,HY=2.125,.28
        win=rr(-3.35,HY-1.18,3.35,HY+1.18,1.17,18); outer=rr(-5.02,-3.19,5.02,3.19,.28)
        curve('shell',[outer,win],.34,.07,sh)
        lip=rr(-3.47,HY-1.30,3.47,HY+1.30,1.29,18); curve('lip',[lip,win],.05,.03,pmat('lip',(.16,.17,.19),.3)).location.z=.36
        tz=[(-3.35,-3.19),(3.35,-3.19),(3.02,-1.98),(-3.02,-1.98)]; q=curve('foot',[tz,circ(-2.5,-2.72,.17),circ(2.5,-2.72,.17),circ(-1.15,-2.78,.13),circ(1.15,-2.78,.13)],.06,.05,sh); q.location.z=.42
        met=pmat('m',(.62,.62,.64),.28,metal=1); dk=pmat('dk',(.004,.004,.004),.8)
        for x,y in((-4.68,2.86),(4.68,2.86),(-4.68,-2.86),(4.68,-2.86),(0,-2.42)):
            z=.40 if y!=-2.42 else .53
            s=curve('scr',[circ(x,y,.15)],.02,.02,met); s.location.z=z
            for a in(20,110): b=curve('sl',[[(-.10,-.022),(.10,-.022),(.10,.022),(-.10,.022)]],.005,0,dk); b.location=(x,y,z+.045); b.rotation_euler=(0,0,math.radians(a+x*13))
        for y in(-1.72,-1.80,-1.88): 
            for s_ in(-1,1): e=curve('rib',[[(s_*3.45,y-.018),(s_*4.75,y-.018),(s_*4.75,y+.018),(s_*3.45,y+.018)]],.01,.01,sh); e.location.z=.42
        cam.ortho_scale=10.24; finish(S,1024,652,64,D+'tape.png',.25)
    else:
        wh=pmat('hub',(.80,.79,.75),.38); o=curve('hub',[circ(0,0,1.06),circ(0,0,.52)],.14,.04,wh)
        curve('ring',[circ(0,0,.66),circ(0,0,.50)],.06,.03,wh).location.z=.18
        for i in range(6): t_=curve('t',[[(.36,-.06),(.60,-.085),(.60,.085),(.36,.06)]],.15,.02,wh); t_.rotation_euler=(0,0,math.radians(60*i)); t_.location.z=.05
        for i in range(3): g=curve('n',[rr(.76,-.14,.98,.14,.08)],.01,0,pmat('nn',(.25,.25,.24),.6)); g.rotation_euler=(0,0,math.radians(120*i+30)); g.location.z=.19
        curve('spindle',[circ(0,0,.27)],.1,.05,pmat('sp',(.35,.36,.38),.25,metal=1)); 
        cam.ortho_scale=2.4; finish(S,256,256,64,D+'reel.png',.2)
