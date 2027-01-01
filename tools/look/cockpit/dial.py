# A glass instrument set in brushed metal, and a row of real keys. One unit is 100 picture points; the camera looks straight down.
import bpy,sys,math,random
from mathutils import Vector
spp=int(sys.argv[1]); pc=int(sys.argv[2]); out=sys.argv[3]
bpy.ops.wm.read_factory_settings(use_empty=True); S=bpy.context.scene
P=lambda x,y:((x-640)/100,(360-y)/100)
def curve(name,sp,z,ext,bev,mt,res=6):
    c=bpy.data.curves.new(name,'CURVE'); c.dimensions='2D'; c.fill_mode='BOTH'; c.extrude=ext; c.bevel_depth=bev; c.bevel_resolution=res; c.offset=-bev
    for pts in sp:
        s=c.splines.new('POLY'); s.points.add(len(pts)-1); s.use_cyclic_u=True
        for p,q in zip(s.points,pts): p.co=(*P(*q),0,1)
    c.materials.append(mt); o=bpy.data.objects.new(name,c); o.location.z=z; S.collection.objects.link(o); return o
def rr(x0,y0,x1,y1,r,n=40):
    o=[]
    for cx,cy,a in((x1-r,y1-r,0),(x0+r,y1-r,90),(x0+r,y0+r,180),(x1-r,y0+r,270)): o+=[(cx+r*math.cos(math.radians(a+90*i/n)),cy+r*math.sin(math.radians(a+90*i/n))) for i in range(n+1)]
    return o
ci=lambda x,y,r,n=220:[(x+r*math.cos(2*math.pi*i/n),y+r*math.sin(2*math.pi*i/n)) for i in range(n)]
def mat(name,col,rough=.4,metal=0,coat=0,trans=0,em=None,es=0,aniso=0):
    m=bpy.data.materials.new(name); m.use_nodes=True; b=m.node_tree.nodes['Principled BSDF'].inputs; b['Base Color'].default_value=(*col,1); b['Roughness'].default_value=rough; b['Metallic'].default_value=metal; b['Coat Weight'].default_value=coat; b['Transmission Weight'].default_value=trans; b['Coat Roughness'].default_value=.02
    if em: b['Emission Color'].default_value=(*em,1); b['Emission Strength'].default_value=es
    return m
def node(m,t,**k): n=m.node_tree.nodes.new('ShaderNode'+t); [setattr(n,a,v) for a,v in k.items()]; return n
def brushed(name,col,rough,mode,centre=None,amt=.10,bump=.008):
    # fine lines in the metal: along x, or around a centre
    m=mat(name,col,rough,1); t=m.node_tree; K=t.links.new; b=t.nodes['Principled BSDF']; g=node(m,'NewGeometry'); s=node(m,'SeparateXYZ'); c=node(m,'CombineXYZ')
    if mode=='x': K(g.outputs['Position'],s.inputs[0]); mp=node(m,'Math',operation='MULTIPLY'); K(s.outputs[0],mp.inputs[0]); mp.inputs[1].default_value=.25; K(mp.outputs[0],c.inputs[0]); mq=node(m,'Math',operation='MULTIPLY'); K(s.outputs[1],mq.inputs[0]); mq.inputs[1].default_value=150; K(mq.outputs[0],c.inputs[1])
    else:
        v=node(m,'VectorMath',operation='SUBTRACT'); K(g.outputs['Position'],v.inputs[0]); v.inputs[1].default_value=(*P(*centre),0); w=node(m,'VectorMath',operation='MULTIPLY'); K(v.outputs[0],w.inputs[0]); w.inputs[1].default_value=(1,1,0); l=node(m,'VectorMath',operation='LENGTH'); K(w.outputs[0],l.inputs[0]); mq=node(m,'Math',operation='MULTIPLY'); K(l.outputs['Value'],mq.inputs[0]); mq.inputs[1].default_value=150; K(mq.outputs[0],c.inputs[0])
        tg=node(m,'Tangent',direction_type='RADIAL',axis='Z')
    b.inputs['Anisotropic'].default_value=.85
    if mode!='x':
        vc=node(m,'VectorMath',operation='CROSS_PRODUCT'); K(w.outputs[0],vc.inputs[0]); vc.inputs[1].default_value=(0,0,1); K(vc.outputs[0],b.inputs['Tangent'])
    else: cx=node(m,'CombineXYZ'); cx.inputs[0].default_value=1; K(cx.outputs[0],b.inputs['Tangent'])
    n=node(m,'TexNoise'); n.inputs['Scale'].default_value=1; n.inputs['Detail'].default_value=3; K(c.outputs[0],n.inputs['Vector']); r=node(m,'MapRange'); K(n.outputs[0],r.inputs[0]); r.inputs[1].default_value=.25; r.inputs[2].default_value=.75; r.inputs[3].default_value=rough-amt; r.inputs[4].default_value=rough+amt; K(r.outputs[0],b.inputs['Roughness'])
    bu=node(m,'Bump'); bu.inputs['Strength'].default_value=.25; bu.inputs['Distance'].default_value=bump; K(n.outputs[0],bu.inputs['Height']); K(bu.outputs[0],b.inputs['Normal']); return m
def weave():   # the dashboard around it: soft dark suede
    m=mat('suede',(.022,.024,.029),.9); t=m.node_tree; n=node(m,'TexNoise'); n.inputs['Scale'].default_value=34; n.inputs['Detail'].default_value=9; g=node(m,'NewGeometry'); t.links.new(g.outputs['Position'],n.inputs['Vector']); bu=node(m,'Bump'); bu.inputs['Strength'].default_value=.55; bu.inputs['Distance'].default_value=.02; t.links.new(n.outputs[0],bu.inputs['Height']); b=t.nodes['Principled BSDF']; t.links.new(bu.outputs[0],b.inputs['Normal']); b.inputs['Sheen Weight'].default_value=.5; b.inputs['Sheen Roughness'].default_value=.4; return m
bpy.ops.mesh.primitive_plane_add(size=40,location=(0,0,-.55)); bpy.context.object.data.materials.append(mat('deep',(.004,.005,.007),.5))
Lx,Ly,Lr=262,292,218; Kx,Ky,Kr=1036,292,150
body=rr(30,62,1250,522,230)
gun=brushed('gun',(.34,.36,.39),.34,'x'); alu=brushed('alu',(.74,.755,.78),.22,'x'); chrome=mat('chrome',(.8,.81,.83),.07,1); kgun=brushed('kgun',(.085,.092,.105),.36,'x'); blackg=mat('blackg',(.0035,.0045,.0065),.09,0,1); matt=mat('matt',(.010,.011,.013),.55)
keys=[(46+i*200.4,574,46+i*200.4+186,690) for i in range(6)]
sue=weave(); curve('dash',[[( -60,-60),(1340,-60),(1340,780),(-60,780)],body]+[rr(a-4,b-4,c+4,d+4,24) for a,b,c,d in keys],-.10,.10,.04,sue)
# outer frame in two steps, a gap that the light runs in, then the glass
i1=rr(44,76,1236,508,216); i2=rr(50,82,1230,502,210); i3=rr(57,89,1223,495,203)
curve('rim1',[body,i1],.02,.14,.035,alu); curve('groove',[i1,i2],-.16,.02,0,mat('gr',(.002,.002,.002),.4)); curve('rim2',[i2,i3],.0,.09,.02,gun)
curve('glass',[i3,ci(Lx,Ly,Lr-20),ci(Kx,Ky,Kr+26)],-.02,.05,.012,blackg)
# left: a deep round well with steps
for k,(r0,r1,z,m) in enumerate(((Lr-16,Lr-27,.05,chrome),(Lr-27,Lr-44,-.06,brushed('ringa',(.33,.345,.37),.27,'c',(Lx,Ly))),(Lr-44,Lr-49,-.13,chrome))): curve(f'w{k}',[ci(Lx,Ly,r0),ci(Lx,Ly,r1)],z,.05,.012,m)
curve('dial',[ci(Lx,Ly,Lr-46)],-.24,.02,0,brushed('dialm',(.030,.036,.046),.34,'c',(Lx,Ly),.05,.006))
tick=mat('tick',(.85,.88,.92),.35); 
for i in range(0,33):
    a=math.radians(135+270*i/32); big=i%4==0; r0=Lr-54; r1=r0-(20 if big else 10); w=2.6 if big else 1.4; c,s=math.cos(a),math.sin(a); nx,ny=-s*w/2,c*w/2
    curve('t',[[(Lx+r0*c+nx,Ly+r0*s+ny),(Lx+r1*c+nx,Ly+r1*s+ny),(Lx+r1*c-nx,Ly+r1*s-ny),(Lx+r0*c-nx,Ly+r0*s-ny)][::-1]],-.19,.012,0,tick)
curve('hub',[ci(Lx,Ly,104)],-.12,.05,.02,blackg); curve('hubr',[ci(Lx,Ly,108),ci(Lx,Ly,102)],-.10,.05,.012,chrome)
# right: a turning knob of knurled metal
curve('kb',[ci(Kx,Ky,Kr+30),ci(Kx,Ky,Kr+16)],.02,.06,.015,gun); curve('kg',[ci(Kx,Ky,Kr+18)],-.25,.02,0,mat('kg',(.002,.002,.003),.5))
kn=[(Kx+(Kr-(0 if i%2 else 3.2))*math.cos(2*math.pi*i/300),Ky+(Kr-(0 if i%2 else 3.2))*math.sin(2*math.pi*i/300)) for i in range(300)]
curve('knurl',[kn],.10,.30,.03,mat('kn',(.50,.515,.54),.24,1)); curve('kt1',[ci(Kx,Ky,Kr-10),ci(Kx,Ky,Kr-16)],.40,.05,.015,chrome)
curve('kface',[ci(Kx,Ky,Kr-14)],.36,.06,.02,brushed('kf',(.62,.635,.66),.25,'c',(Kx,Ky),.09)); curve('kd',[ci(Kx,Ky,66)],.425,.02,.02,blackg); curve('kdr',[ci(Kx,Ky,71),ci(Kx,Ky,65)],.44,.02,.01,chrome)
# keys
for i,(a,b,c,d) in enumerate(keys):
    curve('kh',[rr(a-3,b-3,c+3,d+3,23)],-.30,.02,0,mat('kh',(.001,.001,.001),.6)); curve('key',[rr(a,b,c,d,20)],-.05,.17,.055,kgun,8); curve('kin',[rr(a+9,b+9,c-9,d-9,13)],.125,.02,.012,blackg)
def area(loc,to,sx,sy,e,col=(1,1,1)):
    l=bpy.data.lights.new('a','AREA'); l.shape='RECTANGLE'; l.size=sx; l.size_y=sy; l.energy=e; l.color=col; o=bpy.data.objects.new('a',l); S.collection.objects.link(o); o.location=loc; o.rotation_euler=(Vector(to)-Vector(loc)).to_track_quat('-Z','Y').to_euler(); o.visible_camera=False
area((-5,7.5,6),(-2,1,0),7,1.2,520,(.85,.92,1)); area((7,5,5),(3,0,0),1.2,5,230,(1,.82,.66)); area((-9,-1,3.5),(-2,0,0),1,6,150,(.55,.72,1)); area((0,-8,5),(0,-2,0),9,.8,110,(1,.9,.8)); area((1.5,3,11),(0,0,0),2,8,170); S.collection.objects[-1].visible_glossy=False; area((0,-3.2,6),(0,-3,0),12,1.4,120,(.9,.95,1))
w=bpy.data.worlds.new('w'); S.world=w; w.use_nodes=True; w.node_tree.nodes['Background'].inputs[0].default_value=(.05,.07,.10,1); w.node_tree.nodes['Background'].inputs[1].default_value=.35
c=bpy.data.cameras.new('c'); o=bpy.data.objects.new('c',c); S.collection.objects.link(o); S.camera=o; o.location=(0,-1.9,26); o.rotation_euler=(math.atan(1.9/26),0,0); c.type='PERSP'; c.sensor_width=36; c.lens=36*math.hypot(26,1.9)/12.8; c.clip_end=100
R=S.render; R.engine='CYCLES'; C=S.cycles; C.samples=spp; C.use_denoising=True; C.denoiser='OPENIMAGEDENOISE'; C.max_bounces=6; C.sample_clamp_indirect=8; R.resolution_x=1280; R.resolution_y=720; R.resolution_percentage=pc; S.view_settings.view_transform='AgX'; S.view_settings.look='AgX - Medium High Contrast'; S.view_settings.exposure=.2; R.filepath=out; bpy.ops.render.render(write_still=True)
