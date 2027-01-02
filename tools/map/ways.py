"""Overture's road segments -> roads.bin and names.txt, which ways.cpp turns into roads.map. Usage: ways.py <folder> cut, then ways.py <folder>

One edge is a road between two junctions, with its direction, kind, speed, name and shape. A loop becomes two halves.
"""
import numpy as np, pyarrow.parquet as pq, pyarrow as pa, pyarrow.compute as pc, shapely, collections, time, math, sys, os
t0=time.time(); R=sys.argv[1]+'/'
# The map's own rules for names, speed limits and world units.
src=open(os.path.join(os.path.dirname(os.path.abspath(__file__)),'build.py')).read(); keep=sys.argv; sys.argv=['x',sys.argv[1],'/dev/null']
exec(src[:src.index('def varint')],globals()); sys.argv=keep

# ---- drivable roads in Pakistan
# The first step has a run of its own, because both together need more than 12 GB of memory.
if sys.argv[2:]==['cut']:
    land=[shapely.from_wkb(r['geometry']) for r in pq.read_table(R+'division_area.parquet',columns=['geometry','country','subtype','class']).to_pylist() if (r['country'],r['subtype'],r['class'])==('PK','country','land')][0]
    land=shapely.simplify(land,.0005); shapely.prepare(land)
    DRIVE=pa.array(['motorway','trunk','primary','secondary','tertiary','unclassified','residential','living_street','service','track','unknown'])
    out=[]
    for b in pq.ParquetFile(R+'segment.parquet').iter_batches(400000):
        t=pa.Table.from_batches([b]); t=t.filter(pc.and_(pc.equal(t['subtype'],'road'),pc.is_in(t['class'],DRIVE)))
        bb=t['bbox'].combine_chunks(); f=lambda k:pc.struct_field(bb,k).to_numpy()
        t=t.filter(pa.array(shapely.contains_xy(land,(f('xmin')+f('xmax'))/2,(f('ymin')+f('ymax'))/2)))
        if t.num_rows: out.append(t.drop_columns(['bbox','level_rules','subtype']))
    pq.write_table(pa.concat_tables(out),R+'pk.parquet')
    sys.exit()

# ---- junctions, directions, names
T=pq.read_table(R+'pk.parquet').combine_chunks(); n=T.num_rows
con=T['connectors'].combine_chunks(); off=con.offsets.to_numpy(); v=con.flatten()
ids=pc.struct_field(v,'connector_id').dictionary_encode().indices.to_numpy(); at=pc.struct_field(v,'at').to_numpy()
seg=np.repeat(np.arange(n),np.diff(off)); off=off-off[0]
cnt=np.bincount(ids); keep=(cnt[ids]>1)|(at<=1e-9)|(at>=1-1e-9)
ids,at,seg=ids[keep],at[keep],seg[keep]
o=np.lexsort((at,seg)); ids,at,seg=ids[o],at[o],seg[o]
m=seg[1:]==seg[:-1]
es=seg[1:][m]; a,b=ids[:-1][m],ids[1:][m]; fa,fb=at[:-1][m],at[1:][m]
ok=(fb-fa)>1e-9; es,a,b,fa,fb=(z[ok] for z in(es,a,b,fa,fb))
print('edges',len(es),'nodes used',len(np.unique(np.r_[a,b])),round(time.time()-t0))
g=geoms(T['geometry'])
whole=(fa<=1e-9)&(fb>=1-1e-9)
E=np.empty(len(es),object); E[whole]=g[es[whole]]
w=np.nonzero(~whole)[0]; pts=None
# cut by distance, vectorised per segment
L=shapely.length(g)
co,ix=shapely.get_coordinates(g,return_index=True)
st=np.searchsorted(ix,np.arange(n+1)); d=np.r_[0,np.hypot(*np.diff(co,axis=0).T)]; d[st[:-1]]=0; cum=np.cumsum(d); cum-=np.repeat(cum[st[:-1]],np.diff(st))
W=[]; WI=[]
for k,i,x,y in zip(w.tolist(),es[w].tolist(),(fa[w]*L[es[w]]).tolist(),(fb[w]*L[es[w]]).tolist()):
    s,e=st[i],st[i+1]; c=cum[s:e]; p=co[s:e]
    i0=np.searchsorted(c,x+20,'left'); i1=np.searchsorted(c,y-20,'right')   # 20 units = 0.6 m
    f=lambda z:(np.interp(z,c,p[:,0]),np.interp(z,c,p[:,1]))
    W.append(np.vstack([f(x),p[i0:i1],f(y)]) if i1>i0 else np.array([f(x),f(y)])); WI.append(k)
ln=[len(q) for q in W]; E[np.array(WI)]=shapely.linestrings(np.vstack(W),indices=np.repeat(np.arange(len(W)),ln))
print('cut',round(time.time()-t0))
# access
way=np.full(len(es),3,np.uint8); priv=np.zeros(len(es),np.uint8)
ar=T['access_restrictions'].to_pylist(); mid=(fa+fb)/2
CAR={'motor_vehicle','car'}
for j,s in enumerate(es.tolist()):
    r=ar[s]
    if not r: continue
    gen=True; nf=nb=False; p=0        # open at all, closed forward, closed backward
    for q in r:
        if q['between'] and not q['between'][0]<=mid[j]<=q['between'][1]: continue
        h=q['when'] or {}; mo=h.get('mode')
        if mo and not CAR&set(mo): continue
        if h.get('during') or h.get('vehicle'): continue
        al=q['access_type']!='denied'; hd=h.get('heading')
        if h.get('recognized') or h.get('using'):
            if al: p=1
            continue
        if hd=='backward': nb=not al
        elif hd=='forward': nf=not al
        else:
            gen=al
            if al: p=0
    if p: gen=True
    f=gen and not nf; bk=gen and not nb
    way[j]=f|bk<<1; priv[j]=p
cls=T['class'].to_pylist(); CL={'motorway':1,'trunk':2,'primary':3,'secondary':4,'tertiary':5,'unclassified':6,'residential':7,'living_street':7,'service':8,'track':9,'unknown':9}
uc=np.array([any('is_under_construction' in x['values'] or 'is_abandoned' in x['values'] for x in r or []) for r in T['road_flags'].to_pylist()])[es]; way[uc]=0
link=np.array([x=='link' for x in T['subclass'].to_pylist()])[es]
c=np.array([CL[x] for x in cls],np.uint8)[es]
lim=np.zeros(len(es),np.int32); sl=T['speed_limits'].to_pylist(); exec('\n'.join(['def limits'+src.split('def limits')[1].split('\nf = pq')[0]]))
for j,s in enumerate(es.tolist()):
    if sl[s]:
        for x,y,val in limits(sl[s]):
            if x<=mid[j]<=y: lim[j]=val
names={'':0}; nm=T['names'].to_pylist(); rt=T['routes'].to_pylist(); REF=re.compile(r'^([MNESH])[- ]?(\d{1,3})$')
sn=np.zeros(n,np.int32); sr=np.zeros(n,np.int32)
for i in range(n):
    e=english(nm[i]) if nm[i] else None
    if e: sn[i]=names.setdefault(e,len(names))
    for r in rt[i] or []:
        q=REF.match((r['ref'] or '').strip())
        if q: sr[i]=names.setdefault(f'{q[1]}-{q[2]}',len(names)); break
# metres
xy0=shapely.get_coordinates(shapely.get_point(E,0)); xy1=shapely.get_coordinates(shapely.get_point(E,-1))
lat=(2*np.arctan(np.exp(np.pi*(1-2*xy0[:,1]/WORLD)))-np.pi/2); metres=shapely.length(E)*40075017/WORLD*np.cos(lat)
# turn rules
sid={s:i for i,s in enumerate(T['id'].to_pylist())}; cid=pc.struct_field(v,'connector_id').dictionary_encode().dictionary.to_pylist(); cid={s:i for i,s in enumerate(cid)}
rules=[]
for i,r in enumerate(T['prohibited_transitions'].to_pylist()):
    for q in r or []:
        rules.append((i,(q['when'] or {}).get('heading'),[(sid.get(z['segment_id'],-1),cid.get(z['connector_id'],-1)) for z in q['sequence']],q['final_heading']))
u,inv=np.unique(np.r_[a,b],return_inverse=True); A=inv[:len(a)]; B=inv[len(a):]
N=np.zeros((len(u),2)); N[A]=xy0; N[B]=xy1
back={int(x):i for i,x in enumerate(u)}
rules=[(i,h,[(s,back.get(k,-1)) for s,k in q],f) for i,h,q,f in rules]
S=shapely.simplify(E,100)   # about 3 m
z=dict(A=A,B=B,N=N,way=way,priv=priv,c=c,link=link,lim=lim,name=sn[es],ref=sr[es],metres=metres,seg=es,nc=shapely.get_num_coordinates(S),geo=shapely.get_coordinates(S)); names=list(names)

# ---- speeds, turn bans, and the file
A,B,w,c,N=z['A'].copy(),z['B'].copy(),z['way'],z['c'],z['N']; m=z['metres']; nc=z['nc']; st=np.r_[0,np.cumsum(nc)]; geo=np.rint(z['geo']).astype('<i4'); N=np.rint(N).astype('<i4')
geo[st[:-1]]=N[A]; geo[st[1:]-1]=N[B]
ls=shapely.linestrings(geo.astype(float),indices=np.repeat(np.arange(len(A)),nc)); ls=np.where(c>=6,shapely.simplify(ls,200),ls)      # small roads to about 6 m
nc=shapely.get_num_coordinates(ls); geo=shapely.get_coordinates(ls).astype('<i4'); st=np.r_[0,np.cumsum(nc)]
# km/h by kind of road, a little below what an open road allows
sp=np.array([0,105,70,48,42,38,30,18,12,12])[c].astype(float); sp[z['link']]=np.minimum(sp[z['link']],40)
l=z['lim']; q=l>0; fast=c<=2
sp[q]=np.where(fast[q],np.minimum(l[q]*.95,110),np.minimum(sp[q],l[q]*.95)); sp[z['priv']>0]=6
use=w>0; deg=np.bincount(np.r_[A[use],B[use]],minlength=len(N)); t=m/sp*36
# 1.5 s for every junction
t+=np.where(c>=2,15*((deg[A]>2)*.5+(deg[B]>2)*.5),0); t=np.maximum(1,np.rint(t)).astype(int)
seg=z['seg']; F=c.astype(int)|z['link'].astype(int)<<4|w.astype(int)<<5|(z['priv']>0).astype(int)<<7
E=[]; G=[]; X=[]; n=len(N); where={}
for e in np.nonzero(use&(A==B))[0]:            # a loop road becomes two halves
    p=geo[st[e]:st[e+1]]; k=len(p)//2
    if len(p)<3: continue
    X.append(p[k]); v=n+len(X)-1
    for a,b,pp in((A[e],v,p[:k+1]),(v,B[e],p[k:])): E.append((a,b,F[e],z['name'][e],z['ref'][e],l[e],max(1,t[e]//2),len(pp))); G.append(pp)
k=np.nonzero(use&(A!=B))[0]; keep=np.repeat(use&(A!=B),nc); new=np.full(len(A),-1); new[k]=np.arange(len(k))
cols=np.stack([A,B,F,z['name'],z['ref'],l,t,nc],1)[k]; cols=np.vstack([cols,np.array(E)]).astype('<i4') if E else cols.astype('<i4'); geo2=np.vstack([geo[keep],*G]).astype('<i4'); N=np.vstack([N,*[x[None] for x in X]]).astype('<i4')
bans=set(); edges_of=lambda s:range(np.searchsorted(seg,s),np.searchsorted(seg,s,'right'))
for s,h,qq,f in rules:
    if len(qq)!=1: continue
    s2,v=qq[0]
    for e in edges_of(s):
        if (B[e] if h=='forward' else A[e])!=v or new[e]<0: continue
        for e2 in edges_of(s2):
            if (A[e2] if f=='forward' else B[e2])==v and new[e2]>=0: bans.add((int(new[e])*2+(h!='forward'),int(new[e2])*2+(f!='forward')))
bans=np.array(sorted(bans),'<i4')
with open(R+'roads.bin','wb') as o:
    np.array([len(N),len(cols),len(geo2),len(bans)],'<i4').tofile(o); N.tofile(o); cols.tofile(o); geo2.tofile(o); bans.tofile(o)
open(R+'names.txt','w').write('\n'.join(names)); print(len(N),len(cols),len(geo2),'loops',len(E)//2,'bans',len(bans))
