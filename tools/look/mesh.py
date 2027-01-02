import numpy as np
from scipy.spatial import cKDTree
from scipy.interpolate import PchipInterpolator
from body import *
import body
def grid(P):
    n,m=P.shape[:2]; i=np.arange(n*m).reshape(n,m); return P.reshape(-1,3),np.c_[i[:-1,:-1].ravel(),i[1:,:-1].ravel(),i[1:,1:].ravel(),i[:-1,1:].ravel()]
def vn(v,f):
    n=np.cross(v[f[:,2]]-v[f[:,0]],v[f[:,3]]-v[f[:,1]]); N=np.zeros_like(v)
    for k in range(4): np.add.at(N,f[:,k],n)
    return N/np.maximum(np.linalg.norm(N,axis=1,keepdims=True),1e-12)
def build():
    R0=body.ROW.copy(); R0[...,0]-=-.032*np.clip((-R0[...,0]-1.9)/.4,0,1); body.ROW=R0
    S=sides(); SL=loft(S,210)                       # lower body, wrapping round nose and tail
    # wheel arch lips swell outwards
    for wx in(1.278,-1.278):
        r=np.hypot(SL[...,0]-wx,SL[...,2]-.325); SL[...,1]+=.010*np.exp(-((r-.39)/.045)**2)*(SL[...,1]>.6)
    T=strip(110)
    # side window panel between belt and roof rail
    e,te=spl(ROW[5],0,True); q=e(np.interp(np.linspace(6,11,900),range(16),te)); r,tr=spl(RAIL,0); p=r(np.linspace(0,tr[-1],900)); xs=np.linspace(1.008,-1.718,500); f=lambda c:np.c_[xs,np.interp(-xs,-c[:,0],c[:,1]),np.interp(-xs,-c[:,0],c[:,2])]; B,U=f(q),f(p); t=np.linspace(0,1,70)[:,None,None]
    C=B+(U-B)*t; C[...,1]+=.022*np.sin(np.pi*t[...,0])*np.clip((U[:,2]-B[:,2])/.25,0,1)
    V=[];F=[];n=0
    for P in(SL,T,C): v,f_=grid(P); V.append(v);F.append(f_+n);n+=len(v)
    V=np.concatenate(V);F=np.concatenate(F); N=vn(V,F)
    out=V-np.array([0,0,.7]); s=np.sign((N*np.c_[V[:,0]*.25,V[:,1]*1.5,(V[:,2]-.75)*1.5]).sum(1)); s[s==0]=1
    # orient per patch
    o=0
    for P in(SL,T,C): k=P.shape[0]*P.shape[1]; g=np.sign(s[o:o+k].sum()); N[o:o+k]*=g; 
        # (faces flipped to match)
    return V,F,N,s,[P.shape[0]*P.shape[1] for P in(SL,T,C)]
def final():
    V,F,_,s,ks=build(); o=0
    for k in ks:
        if s[o:o+k].sum()<0: m=(F[:,0]>=o)&(F[:,0]<o+k); F[m]=F[m][:,::-1]
        o+=k
    V2=np.r_[V,V*[1,-1,1]]; F2=np.r_[F,F[:,::-1]+len(V)]; N=vn(V2,F2)
    tr=cKDTree(V2); sub=np.arange(len(V2)); r=.022   # blend the shading across the joins, like the rounded edges of pressed steel
    acc=np.zeros_like(N); rng=cKDTree(V2[::1])
    d,i=rng.query(V2,k=48,distance_upper_bound=r,workers=-1); ok=np.isfinite(d); i=np.where(ok,i,0); w=np.where(ok,np.exp(-(d/(r*.5))**2),0); w=w*((N[i]*N[:,None]).sum(2)>.1); N2=(N[i]*w[...,None]).sum(1); N2/=np.maximum(np.linalg.norm(N2,axis=1,keepdims=True),1e-9)
    return V2,F2,np.where(np.isfinite(N2)&(np.abs(N2).sum(1,keepdims=True)>.5),N2,N)
if __name__=='__main__': V,F,N=final(); np.savez('body.npz',v=V.astype('f4'),f=F,n=N.astype('f4')); print(V.shape,F.shape,V.min(0),V.max(0))
