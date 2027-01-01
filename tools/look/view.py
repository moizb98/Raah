# The app's camera: close behind the car and a little to its right, looking straight along the road.
import math
F=1600.; PPX,PPY=600.,262.; CAM=[-9.3,-1.35,1.47]; YAW=0.; PIT=0.
cp,sp,cw,sw=math.cos(PIT),math.sin(PIT),math.cos(YAW),math.sin(YAW); B=-.0007
def P(x,y,z):
    a,b,c=x-CAM[0],y-CAM[1],z-CAM[2]; h=a*cw+b*sw; d=h*cp-c*sp; return PPX+F*(a*sw-b*cw)/d,PPY-F*(h*sp+c*cp)/d,d
by=lambda x:B*(x-4)**2 if x>4 else 0
