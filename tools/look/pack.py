# Packs the rendered layers as small pictures for the app (home/src/main/res/drawable-nodpi).
from PIL import Image,ImageDraw,ImageFilter
import numpy as np,os,sys
O='/home/user/Raah/home/src/main/res/drawable-nodpi/'; os.makedirs(O,exist_ok=True); M='/tmp/r/m/'; E='/tmp/r/e2/'
def w(im,n,q=88,**k): im.save(O+n+'.webp',quality=q,method=6,**k); print(n,im.size,os.path.getsize(O+n+'.webp')//1024,'KB')
CAR=(676,284,1196,600); STONE=(0,320,360,620)
WH=((676,434,736,542),(814,458,884,590))   # front and rear wheel cells; one row per wheel, 12 positions and a blurred one
EL=((705.8,487.9,10.8,29.5,0),(847.7,524.6,14.0,37.2,0))
def clean(im,both,t):   # takes away the floor's own faint shade, which would show the picture's edges
    c=np.asarray(im).astype(float); A=c[...,3]/255; h,w_=A.shape; yy,xx=np.mgrid[0:h,0:w_]; rim=np.r_[A[-1],A[h*2//3:,-1]]; base=float(np.percentile(rim,35)); print(t,'floor',[round(float(np.percentile(rim,q)),3) for q in(0,10,35,60,90)])
    A=np.clip((A-base)/(1-base),0,1); e=np.minimum((w_-1-xx)/24,(h-1-yy)/20); e=np.minimum(e,xx/12) if both else e; c[...,3]=A*np.clip(e,0,1)*255; return Image.fromarray(c.astype('uint8'))
def lit(im,t):   # at night the headlights catch the stone, so that its words can be read
    if t!='night': return im
    a=np.asarray(im).astype(float); a[...,:3]=255*np.clip(a[...,:3]/255*1.75,0,1)**.92; return Image.fromarray(a.astype('uint8'))
for t in('day','dusk','night'):
    w(Image.open(E+f'plate_{t}.png').convert('RGB'),f'road_{t}',95)
    for k in('broad','round','shrub'): w(Image.open(E+f'tree_{k}_{t}.png').convert('RGBA').resize((320,320) if k!='shrub' else (160,160),1),f'tree_{k}_{t}',82)
    if os.path.exists(M+f'stone_{t}.png'): w(lit(clean(Image.open(M+f'stone_{t}.png').convert('RGBA').crop(STONE),False,t),t),f'stone_{t}',88)
    if not os.path.exists(M+f'sp_{t}_11.png'): continue
    w(clean(Image.open(M+f'hc_{t}.png').convert('RGBA').crop(CAR),True,t),f'yaris_{t}',90)
    fr=[np.asarray(Image.open(M+f'sp_{t}_{i}.png').convert('RGBA')).astype(float) for i in range(12)]; fr.append(np.mean(fr,0))
    sh=Image.new('RGBA',(70*13,108+132))
    for j,(c,e) in enumerate(zip(WH,EL)):
        W,H=c[2]-c[0],c[3]-c[1]; m=Image.new('L',(W*4,H*4)); cx,cy=(e[0]-c[0])*4,(e[1]-c[1])*4; ImageDraw.Draw(m).ellipse((cx-e[2]*4,cy-e[3]*4,cx+e[2]*4,cy+e[3]*4),fill=255); m=m.resize((W,H),1).filter(ImageFilter.GaussianBlur(.6))
        for i,f in enumerate(fr):
            a=Image.fromarray(np.clip(f,0,255).astype('uint8')).crop((c[0]-680,c[1]-430,c[2]-680,c[3]-430)); a=a.convert('RGB').convert('RGBA'); a.putalpha(m); sh.paste(a,(70*i,0 if j==0 else 108))
    w(sh,f'wheels_{t}',92)
for k in('rim','key','lamps'): w(Image.open(M+f'wel_{k}.png').convert('RGB'),f'welcome_{k}',95)
w(Image.open(M+'tape.png').convert('RGBA'),'tape',90); w(Image.open(M+'reel.png').convert('RGBA'),'reel',90)
