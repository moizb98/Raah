import json,math
J=json.load(open('/tmp/r/p/cam.json'))['rear']; S=1.14; PPX,PPY=915.,418.; F=J['f']*S; CAM=J['cam']; YAW=math.radians(J['yaw']); PIT=math.radians(J['pitch'])
cp,sp,cw,sw=math.cos(PIT),math.sin(PIT),math.cos(YAW),math.sin(YAW); B=-.0007
def P(x,y,z):
    a,b,c=x-CAM[0],y-CAM[1],z-CAM[2]; h=a*cw+b*sw; d=h*cp-c*sp; return PPX+F*(a*sw-b*cw)/d,PPY-F*(h*sp+c*cp)/d,d
by=lambda x:B*(x-4)**2 if x>4 else 0
