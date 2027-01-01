# Measure the car from the four photos together: every landmark must agree in all the photos that show it.
import numpy as np,math,json,cv2
from scipy.optimize import least_squares
SZ=dict(side=(588,321),rear=(547,365),front=(588,393),face=(415,738))
# name: start(x,y,z), then views. n = near side in that photo, f = far side (mirrored y). y sign: near=+ .  side photo is the car's right, mirrored = same shape
L={
'fw':((1.275,.85,.30),dict(side_n=(491,209),rear_n=(82,222),front_n=(409,300))),
'rw':((-1.275,.85,.30),dict(side_n=(138,218),rear_n=(206,270),front_n=(541,243))),
'fwb':((1.275,.77,0),dict(side_n=(487,246),front_n=(413,362))),
'rwb':((-1.275,.77,0),dict(side_n=(138,256),rear_n=(213,321),front_n=(530,291),rear_f=(417,332))),
'fh':((-.05,.87,.84),dict(side_n=(307,138),rear_n=(146,161),front_n=(494,155))),
'rh':((-1.04,.87,.86),dict(side_n=(170,135),rear_n=(202,165),front_n=(530,141))),
'tltip':((-1.7,.83,.93),dict(side_n=(78,126),rear_n=(251,163))),
'bgap':((-.25,.82,1.02),dict(side_n=(279,110),rear_n=(171,137))),
'bgapb':((-.25,.86,.27),dict(side_n=(284,212),rear_n=(145,241))),
'qtip':((-1.4,.72,1.1),dict(side_n=(120,96),rear_n=(247,128))),
'hltip':((1.35,.80,.98),dict(side_n=(513,123),front_n=(400,160),face_n=(358,335))),
'hlin':((2.0,.30,.72),dict(front_n=(246,205),front_f=(113,201),face_n=(206,414),face_f=(49,393))),
'grb':((2.05,.45,.28),dict(front_n=(274,317),face_n=(240,550),face_f=(20,503))),
'gru':((1.95,.62,.60),dict(front_n=(328,228),face_n=(307,447))),
'fogb':((1.9,.60,.33),dict(side_n=(574.5,199),front_n=(321,314),face_n=(297,542))),
'fogt':((1.75,.80,.62),dict(side_n=(552,165),front_n=(387,228),face_n=(363,424))),
'fogo':((1.9,.74,.34),dict(side_n=(572,198),front_n=(369,300),face_n=(349,514))),
'lampl':((1.7,.72,.80),dict(side_n=(545,139),front_n=(362,200),face_n=(326,417))),
'seam':((1.55,.83,.68),dict(side_n=(531,160),front_n=(414,201))),
'emb':((2.05,0,.72),dict(front_n=(169,213),face_n=(109,422))),
'wsb':((1.0,.66,1.0),dict(front_n=(398,128),front_f=(161,132),face_n=(350,285),face_f=(101,285))),
'wst':((.2,.53,1.40),dict(front_n=(418,58),front_f=(232,62),face_n=(347,200),face_f=(178,202))),
'remb':((-2.25,0,.95),dict(rear_n=(416,181))),
'tlin':((-2.25,.33,.86),dict(rear_n=(372,189),rear_f=(452,197))),
'rgt':((-1.0,.52,1.34),dict(rear_n=(270,100),rear_f=(372,104))),
'rgb':((-1.65,.60,1.07),dict(rear_n=(300,142),rear_f=(452,161))),
'plb':((-2.27,.33,.64),dict(rear_n=(342,229),rear_f=(470,242))),
'fda':((.95,.85,1.0),dict(side_n=(441,117),front_n=(443,133))),
'fdb':((.75,.86,.28),dict(side_n=(425,209),front_n=(453,266))),
'rara':((-1.275,.86,.66),dict(side_n=(133,169),rear_n=(210,204))),
'fara':((1.275,.86,.66),dict(side_n=(500,158),front_n=(425,206),rear_n=(78,169))),
'roof':((-.15,0,1.472),dict(side_n=(272,44.5))),
'nose':((2.13,0,.49),dict(side_n=(579,163))),
'tail':((-2.29,0,.55),dict(side_n=(15,155))),
}
names=list(L); V=['side','rear','front','face']
def R(y,p,r):
    cy,sy,cp,sp,cr,sr=math.cos(y),math.sin(y),math.cos(p),math.sin(p),math.cos(r),math.sin(r)
    f=np.array([cy*cp,sy*cp,-sp]); rt=np.array([sy,-cy,0]); up=np.cross(rt,f); return np.array([rt*cr+up*sr,-(up*cr-rt*sr),f])
def proj(c,P,w,h): q=(P-c[1:4])@R(*c[4:7]).T; return np.c_[w/2+c[0]*1000*q[:,0]/q[:,2],h/2+c[0]*1000*q[:,1]/q[:,2]]
old=json.load(open('/tmp/r/p/cam.json')); d=math.radians
C0=dict(side=[.9,-.05,6.5,1.35,d(-90),d(4),0],rear=[old['rear']['f']/1000,*old['rear']['cam'],d(old['rear']['yaw']),d(old['rear']['pitch']),d(old['rear']['roll'])],front=[old['front']['f']/1000,*old['front']['cam'],d(old['front']['yaw']),d(old['front']['pitch']),d(old['front']['roll'])],face=[.6,5.2,1.2,1.7,d(-160),d(17),0])
# the side photo shows the right side (facing right): mirror it, so it becomes the left side facing left in the picture
obs=[]
for i,n in enumerate(names):
    for k,(u,v) in L[n][1].items():
        vw,s=k.split('_'); 
        if vw=='side': u=588-u
        obs.append((i,V.index(vw),1 if s=='n' else -1,u,v))
P0=np.array([L[n][0] for n in names],float)
def unpack(x): return x[:28].reshape(4,7),x[28:].reshape(-1,3)
def res(x):
    c,P=unpack(x); r=[]
    for i,k,s,u,v in obs: q=proj(c[k],P[i:i+1]*[1,s,1],*SZ[V[k]])[0]; r+=[(q[0]-u),(q[1]-v)]
    pr=(P-P0)/np.array([.12,.05,.06]); 
    for n,w in(('fw',(.004,.02,.004)),('rw',(.004,.02,.004)),('fwb',(.02,.03,.003)),('rwb',(.02,.03,.003)),('roof',(.1,.0005,.003)),('nose',(.02,.0005,.06)),('tail',(.02,.0005,.06)),('emb',(.1,.0005,.1)),('remb',(.1,.0005,.1))): i=names.index(n); pr[i]=(P[i]-P0[i])/np.array(w)
    return np.r_[np.array(r)/1.5,pr.ravel()*.5,(c[:,0]-np.array([C0[v][0] for v in V]))*.5,(c[0,6])*50,(c[0,5]-d(3))*12]
if __name__=='__main__':
    x0=np.r_[np.array([C0[v] for v in V]).ravel(),P0.ravel()]; b=least_squares(res,x0,loss='soft_l1',x_scale='jac',max_nfev=400); c,P=unpack(b.x)
    for v,q in zip(V,c): print(v,'f',round(q[0]*1000),q[1:4].round(2),np.degrees(q[4:]).round(1))
    r=res(b.x)[:2*len(obs)].reshape(-1,2)*1.5
    for i,n in enumerate(names): print(n.ljust(6),P[i].round(3),' '.join(f'{V[k]}{"+" if s>0 else "-"}{np.hypot(*e):.1f}' for (j,k,s,_,_),e in zip(obs,r) if j==i))
    json.dump(dict(cam={v:list(q) for v,q in zip(V,c)},P={n:P[i].tolist() for i,n in enumerate(names)}),open('ba.json','w'))
