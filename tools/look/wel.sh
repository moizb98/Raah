cd /tmp/r/m; K=${1:-1}; P=${2:-16}
for l in rim key lamps; do python3 ren2.py "{\"view\":\"front\",\"layer\":\"$l\",\"welcome\":1,\"steer\":-10,\"wheel\":\"cover\",\"plate\":0,\"k\":$K,\"spp\":$P,\"lamp\":$([ $l = lamps ] && echo 3.2 || echo 0.0),\"exp\":0.3,\"out\":\"/tmp/r/m/w_$l.png\"}" > lw_$l 2>&1 & done; wait
python3 - <<'P'
from PIL import Image,ImageChops,ImageFilter
import numpy as np
I=lambda l:Image.open(f'/tmp/r/m/w_{l}.png').convert('RGB').resize((1280,720),1)
a,b,c=I('rim'),I('key'),I('lamps')
# glow around the lamps only, not the floor
n=np.asarray(c).astype(float); m=n.copy(); m[420:]=0; m*= (m.max(2,keepdims=True)>120)
n[470:]*=np.linspace(1,.45,250)[:,None,None]; g=0
for r_,w_ in((5,.6),(20,1.2),(80,2.6)): g=g+w_*np.asarray(Image.fromarray(m.astype('uint8')).filter(ImageFilter.GaussianBlur(r_))).astype(float)
c=Image.fromarray(np.clip(n+g*[1,.97,.9],0,255).astype('uint8'))
for k,v in(('rim',a),('key',b),('lamps',c)): v.save(f'/tmp/r/m/wel_{k}.png')
ImageChops.add(ImageChops.add(a,b),c).save('/tmp/a.png')
P
