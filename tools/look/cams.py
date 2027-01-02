import json,numpy as np
from ba import R,SZ
J=json.load(open('/tmp/r/m/ba.json')); CAM=J['cam']; PT={k:np.array(v) for k,v in J['P'].items()}
def project(v,P):
    c=CAM[v]; P=np.atleast_2d(P); w,h=SZ[v]; q=(P-c[1:4])@R(*c[4:7]).T; u=w/2+c[0]*1000*q[:,0]/q[:,2]; 
    if v=='side': u=588-u
    return np.c_[u,h/2+c[0]*1000*q[:,1]/q[:,2]]
def ray(v,uv):
    c=CAM[v]; uv=np.atleast_2d(np.array(uv,float)); w,h=SZ[v]; u=588-uv[:,0] if v=='side' else uv[:,0]
    d=np.c_[(u-w/2)/(c[0]*1000),(uv[:,1]-h/2)/(c[0]*1000),np.ones(len(uv))]@R(*c[4:7]); return np.array(c[1:4]),d
def on(v,uv,ax,val):
    o,d=ray(v,uv); t=(np.asarray(val)-o[ax])/d[:,ax]; return o+d*np.reshape(t,(-1,1))
