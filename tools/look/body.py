# The Yaris body as surfaces stretched over curves measured from the photos (metres; x forward, y to the left side, z up). Half a car, mirrored.
import numpy as np
from scipy.interpolate import make_interp_spline,PchipInterpolator
A=np.array
#      F0             F1              F2              F3 corner       F4              F5 arch          F6              mid              mid              mid             R arch             R1                corner            R.55             R.28              R0
ROW=A([
[(2.085,0,.285),(2.075,.25,.285),(2.03,.48,.285),(1.915,.68,.300),(1.65,.785,.318),(1.275,.82,.30),(.90,.815,.290),(.35,.81,.285),(-.25,.81,.285),(-.80,.815,.290),(-1.275,.82,.30),(-1.65,.815,.315),(-2.05,.755,.345),(-2.235,.55,.360),(-2.30,.28,.365),(-2.315,0,.365)],
[(2.135,0,.40),(2.12,.25,.40),(2.065,.50,.40),(1.925,.70,.41),(1.66,.80,.42),(1.275,.845,.42),(.90,.83,.40),(.35,.822,.40),(-.25,.822,.40),(-.80,.828,.40),(-1.275,.845,.42),(-1.65,.83,.43),(-2.06,.775,.45),(-2.25,.56,.45),(-2.315,.28,.455),(-2.33,0,.455)],
[(2.13,0,.55),(2.11,.25,.565),(2.035,.50,.59),(1.895,.68,.61),(1.65,.795,.62),(1.275,.855,.64),(.90,.835,.62),(.35,.828,.61),(-.25,.828,.61),(-.80,.835,.62),(-1.275,.858,.65),(-1.65,.835,.65),(-2.06,.775,.66),(-2.24,.56,.66),(-2.30,.28,.66),(-2.31,0,.66)],
[(2.095,0,.615),(2.06,.25,.665),(1.965,.47,.705),(1.83,.635,.745),(1.63,.765,.775),(1.275,.837,.80),(.90,.83,.80),(.35,.828,.82),(-.25,.828,.83),(-.80,.832,.84),(-1.275,.842,.85),(-1.65,.82,.86),(-2.04,.76,.87),(-2.215,.54,.87),(-2.275,.28,.87),(-2.29,0,.87)],
[(2.065,0,.655),(2.03,.25,.707),(1.92,.445,.755),(1.775,.595,.80),(1.585,.725,.84),(1.275,.808,.885),(.93,.818,.885),(.35,.815,.935),(-.25,.805,.985),(-.80,.80,1.015),(-1.275,.80,1.02),(-1.65,.785,1.00),(-2.02,.735,.985),(-2.19,.53,.985),(-2.25,.28,.985),(-2.265,0,.985)],
[(2.025,0,.683),(1.985,.25,.738),(1.865,.42,.79),(1.715,.545,.832),(1.54,.655,.877),(1.275,.72,.930),(1.01,.72,.965),(.35,.745,1.025),(-.25,.738,1.055),(-.80,.73,1.095),(-1.29,.71,1.165),(-1.72,.685,1.085),(-2.0,.64,1.04),(-2.13,.50,1.038),(-2.18,.28,1.042),(-2.19,0,1.045)]])
RAIL=A([(1.01,.72,.965),(.85,.675,1.084),(.70,.645,1.175),(.48,.600,1.290),(.27,.565,1.375),(0,.545,1.422),(-.37,.54,1.442),(-.70,.545,1.425),(-.95,.555,1.38),(-1.16,.58,1.315),(-1.345,.605,1.255),(-1.55,.640,1.175),(-1.72,.685,1.085)])
# centre line of bonnet, windscreen, roof, rear glass and boot; same index as its edge: r5 stations 1..6, the rail, r5 stations 11..14
CEN=A([(2.0,.702),(1.90,.772),(1.745,.836),(1.55,.886),(1.28,.938),(1.08,.985),(.95,1.075),(.77,1.17),(.55,1.295),(.34,1.395),(.05,1.45),(-.37,1.474),(-.72,1.462),(-.98,1.43),(-1.19,1.38),(-1.40,1.305),(-1.62,1.21),(-1.84,1.095),(-2.02,1.062),(-2.12,1.055),(-2.17,1.05)])
EDG=np.r_[ROW[5][1:6],RAIL,ROW[5][12:15]]
def spl(P,n,mir=False,k=3):
    """smooth curve through the points, evenly sampled; mirrored ends keep it round across the middle of the car"""
    P=A(P,float)
    if mir: P=np.r_[P[3:0:-1]*[1,-1,1],P,P[-2:-5:-1]*[1,-1,1]]
    t=np.r_[0,np.cumsum(np.linalg.norm(np.diff(P,axis=0),axis=1)**.7)]; s=make_interp_spline(t,P,k=k)
    a,b=(t[3],t[-4]) if mir else (t[0],t[-1]); return s,t[3:-3] if mir else t
NS=420
def sides():
    rows=[]; 
    for r in ROW:
        s,t=spl(r,0,True); u=np.interp(np.linspace(0,15,NS*2),range(16),t); rows.append(s(u))
    return A(rows)
def loft(rows,n,w=None):
    d=np.r_[0,np.cumsum(np.linalg.norm(np.diff(rows,axis=0),axis=2).mean(1))]; return PchipInterpolator(d,rows,axis=0)(np.linspace(0,d[-1],n)) if w is None else make_interp_spline(d,rows,k=3,axis=0)(np.linspace(0,d[-1],n))
def strip(nt=90):
    a,ta=spl(EDG,0,k=3); c3=np.c_[CEN[:,0],np.zeros(len(CEN)),CEN[:,1]]; c,tc=spl(c3,0,k=3); q=np.linspace(0,len(EDG)-1,NS*2); E=a(np.interp(q,range(len(ta)),ta)); C=c(np.interp(q,range(len(tc)),tc)); t=np.linspace(0,1,nt)[:,None]
    return np.stack([C[:,0]+(E[:,0]-C[:,0])*t**2,E[:,1]*t,C[:,2]+(E[:,2]-C[:,2])*t**2.6],2)
if __name__=='__main__':
    import cv2; from cams import project
    S=sides(); T=strip(40)
    for v in('side','rear','front','face'):
        im=cv2.imread(f'/tmp/r/ref/{v}.jpg'); k=3 if v!='face' else 2; im=cv2.resize(im,None,fx=k,fy=k,interpolation=cv2.INTER_CUBIC)
        def L(P,c,w=1): 
            q=project(v,P)*k; cv2.polylines(im,[np.round(q).astype(np.int32)],False,c,w,cv2.LINE_AA)
        for i,r in enumerate(S): L(r,[(0,255,255),(0,160,255),(0,255,0),(255,255,0),(0,0,255),(255,0,255)][i],1)
        L(T[0],(255,255,255)); L(spl(RAIL,0)[0](np.linspace(0,spl(RAIL,0)[1][-1],200)),(0,255,255),1)
        for s in(ROW[:,i] for i in range(16)): L(s,(200,200,200))
        if v in('front','face'): L(S[5]*[1,-1,1],(255,0,255)); L(S[1]*[1,-1,1],(0,160,255))
        if v=='rear': L(S[5]*[1,-1,1],(255,0,255)); L(S[2]*[1,-1,1],(0,255,0))
        cv2.imwrite(f'o_{v}.png',im)
