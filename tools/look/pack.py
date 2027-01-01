# Packs the rendered layers as small pictures for the app (home/src/main/res/drawable-nodpi).
from PIL import Image
import numpy as np,os,sys
O='/home/user/Raah/home/src/main/res/drawable-nodpi/'; os.makedirs(O,exist_ok=True); M='/tmp/r/m/'; E='/tmp/r/e2/'
def w(im,n,q=88,**k): im.save(O+n+'.webp',quality=q,method=6,**k); print(n,im.size,os.path.getsize(O+n+'.webp')//1024,'KB')
CAR=(90,222,710,612)   # where the car is in the road picture; the same corner is CAR_X, CAR_Y in Road.kt
def clean(im,both,t):   # takes away the floor's own faint shade, which would show the picture's edges
    c=np.asarray(im).astype(float); A=c[...,3]/255; h,w_=A.shape; yy,xx=np.mgrid[0:h,0:w_]; rim=np.r_[A[-1],A[h*2//3:,-1]]; base=float(np.percentile(rim,35)); print(t,'floor',[round(float(np.percentile(rim,q)),3) for q in(0,10,35,60,90)])
    A=np.clip((A-base)/(1-base),0,1); e=np.minimum((w_-1-xx)/24,(h-1-yy)/20); e=np.minimum(e,xx/12) if both else e; c[...,3]=A*np.clip(e,0,1)*255; return Image.fromarray(c.astype('uint8'))
for t in('day','dusk','night'):
    w(Image.open(E+f'plate_{t}.png').convert('RGB'),f'road_{t}',100,lossless=True)
    for k in('broad','round','shrub'): w(Image.open(E+f'tree_{k}_{t}.png').convert('RGBA').resize((320,320) if k!='shrub' else (160,160),1),f'tree_{k}_{t}',82)
    w(clean(Image.open(M+f'hc_{t}.png').convert('RGBA').crop(CAR),True,t),f'yaris_{t}',100,lossless=True)   # without loss, because grade.py brightens the dark one and saves it small
for k in('rim','key','lamps'): w(Image.open(M+f'wel_{k}.png').convert('RGB'),f'welcome_{k}',95)
w(Image.open(M+'tape.png').convert('RGBA'),'tape',90); w(Image.open(M+'reel.png').convert('RGBA'),'reel',90)
