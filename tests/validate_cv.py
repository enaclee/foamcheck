"""Desktop OpenCV analogue of Region.java / Scanner.java; not an Android instrumentation test.
Usage: python tests/validate_cv.py /path/to/closeup-image
"""
import cv2 as cv
import numpy as np
import sys

def order(p):
    p=np.asarray(p,dtype=np.float32); c=p.mean(axis=0)
    p=p[np.argsort(np.arctan2(p[:,1]-c[1],p[:,0]-c[0]))]
    d=np.linalg.norm(p-np.roll(p,-1,axis=0),axis=1)
    if d[0]+d[2]<d[1]+d[3]:p=np.roll(p,-1,axis=0)
    return p

def propose(im):
    g=cv.cvtColor(im,cv.COLOR_BGR2GRAY); s=min(1,900/max(g.shape));g=cv.resize(g,None,fx=s,fy=s,interpolation=cv.INTER_AREA)
    d=cv.subtract(cv.GaussianBlur(g,(0,0),12),g);m=cv.threshold(d,9,255,cv.THRESH_BINARY)[1]
    m=cv.morphologyEx(m,cv.MORPH_CLOSE,cv.getStructuringElement(cv.MORPH_ELLIPSE,(19,19)))
    m=cv.morphologyEx(m,cv.MORPH_OPEN,cv.getStructuringElement(cv.MORPH_ELLIPSE,(5,5)))
    cs,_=cv.findContours(m,cv.RETR_EXTERNAL,cv.CHAIN_APPROX_SIMPLE);best=None;score=0
    for c in cs:
        r=cv.minAreaRect(c);w,h=sorted(r[1],reverse=True);a=cv.contourArea(c)
        if h<25 or not 1.6<=w/h<=8 or a<g.size*.009 or a/(w*h)<.28:continue
        v=a*(1-min(.65,np.hypot(r[0][0]/g.shape[1]-.5,r[0][1]/g.shape[0]-.5)))
        if v>score:best=r;score=v
    if best is None:return None
    p=cv.boxPoints((best[0],(best[1][0]*1.07,best[1][1]*1.12),best[2]))/s
    p=np.clip(p,[0,0],[im.shape[1]-1,im.shape[0]-1]);return order(p)

def rectify(im,p):
    p=order(p);d=np.linalg.norm(p-np.roll(p,-1,axis=0),axis=1);w=round((d[0]+d[2])/2);h=round((d[1]+d[3])/2)
    assert w>=650 and h>=130 and 1.6<=w/h<=7.5,(w,h)
    s=min(1,1600/w);w=int(w*s);h=int(h*s)
    return cv.warpPerspective(im,cv.getPerspectiveTransform(p,np.float32([[0,0],[w-1,0],[w-1,h-1],[0,h-1]])),(w,h))

def prepare(im):
    g=cv.cvtColor(im,cv.COLOR_BGR2GRAY);g=cv.resize(g,(900,round(900*g.shape[0]/g.shape[1])),interpolation=cv.INTER_AREA if g.shape[1]>900 else cv.INTER_LINEAR)
    p5,p95=np.percentile(g,[5,95]);sharp=cv.Laplacian(g,cv.CV_64F).var();n=cv.createCLAHE(2,(8,4)).apply(g);k,d=cv.SIFT_create(1200,3,.018,10,1.6).detectAndCompute(n,None)
    normalized_sharp=cv.Laplacian(n,cv.CV_64F).var()
    span=np.ptp(np.array([point.pt for point in k]),axis=0) if k else (0,0)
    ok=p95-p5>=18 and p95>=55 and p5<=235 and (g==255).mean()<=.25 and 45<=len(k)<=2500 and d is not None and normalized_sharp>=3 and not (normalized_sharp<12 and len(k)<120) and span[0]>=g.shape[1]*.45 and span[1]>=g.shape[0]*.35
    return g,k,d,ok,(p95-p5,sharp,len(k))

def compare(a,b):
    g,ka,da,ok,_=a; gb,kb,db,okb,_=b
    if not ok or not okb:return 0,0,0,0
    bf=cv.BFMatcher(cv.NORM_L2)
    def ratios(x,y):return {p.queryIdx:p for pair in bf.knnMatch(x,y,k=2) if len(pair)==2 for p,q in [pair] if p.distance<.76*q.distance}
    ab=ratios(da,db);ba=ratios(db,da);matches=[m for m in ab.values() if m.trainIdx in ba and ba[m.trainIdx].trainIdx==m.queryIdx]
    if len(matches)<18:return 0,0,0,0
    x=np.float32([kb[m.trainIdx].pt for m in matches]);y=np.float32([ka[m.queryIdx].pt for m in matches]);h,mask=cv.findHomography(x,y,cv.RANSAC,3)
    if h is None:return 0,0,0,0
    keep=mask.ravel()!=0;n=keep.sum();span=np.ptp(y[keep],axis=0)
    if n<18 or n<.4*len(matches) or span[0]<g.shape[1]*.45 or span[1]<g.shape[0]*.35:return 0,0,0,0
    hh,ww=gb.shape;p=cv.perspectiveTransform(np.float32([[[0,0],[ww,0],[ww,hh],[0,hh]]]),h)[0]
    if not cv.isContourConvex(p) or not .55<=cv.contourArea(p,oriented=True)/g.size<=1.8:return 0,0,0,0
    size=(g.shape[1],g.shape[0]);w=cv.warpPerspective(gb,h,size);valid=cv.erode(cv.warpPerspective(np.full(gb.shape,255,np.uint8),h,size,flags=cv.INTER_NEAREST),np.ones((13,13),np.uint8))!=0;coverage=valid.mean()
    if coverage<.55:return 0,0,0,0
    a=g.astype(np.float32);b=w.astype(np.float32);a=(a-cv.GaussianBlur(a,(0,0),3))[valid];b=(b-cv.GaussianBlur(b,(0,0),3))[valid]
    detail=max(0,min(1,float(a@b)/(np.linalg.norm(a)*np.linalg.norm(b)+1e-12)));score=.78*detail+.12*min(1,n/100)+.10*coverage
    return score,detail,n,coverage

def rotate(im,deg):
    h,w=im.shape[:2];m=cv.getRotationMatrix2D((w/2,h/2),deg,1);c=abs(m[0,0]);s=abs(m[0,1]);nw=int(w*c+h*s);nh=int(h*c+w*s);m[0,2]+=nw/2-w/2;m[1,2]+=nh/2-h/2
    return cv.warpAffine(im,m,(nw,nh),borderMode=cv.BORDER_CONSTANT,borderValue=(180,190,195))

def main():
    if len(sys.argv)>1:
        im=cv.imread(sys.argv[1]);assert im is not None
    else:
        rng=np.random.default_rng(42);im=np.full((1200,1800,3),(185,201,211),np.uint8)
        for i,ch in enumerate('260817'):
            x=300+i*200;cv.rectangle(im,(x,455),(x+170,745),(133,151,154),-1)
            cv.putText(im,ch,(x+15,680),cv.FONT_HERSHEY_SIMPLEX,6,(185,201,211),13,cv.LINE_AA)
            for _ in range(150):
                xx=int(rng.integers(x+2,x+168));yy=int(rng.integers(457,743));cv.circle(im,(xx,yy),int(rng.integers(1,5)),(185,201,211),-1)
        noise=rng.normal(0,2,im.shape[:2]).astype(np.float32);im=np.clip(im.astype(np.float32)+noise[...,None],0,255).astype(np.uint8)
    p=propose(im);assert p is not None;ref=rectify(im,p);a=prepare(ref);print('reference',a[3:]);assert a[3]
    for deg in [0,90,180,270,30,-47,123]:
        r=rotate(im,deg);p=propose(r);assert p is not None;crop=rectify(r,p);b=prepare(crop);score,detail,n,coverage=compare(a,b);print(f'{deg:4d} deg: score={score:.3f}, detail={detail:.3f}, inliers={n}, coverage={coverage:.2f}');assert n>=18 and score>=.42 and detail>=.30 and coverage>=.55
    # Mild exposure changes, same stamp.
    b=prepare(np.clip(ref.astype(np.float32)*.85+12,0,255).astype(np.uint8));print('exposure:',compare(a,b));assert compare(a,b)[0]>=.42
    # Regression: faded, softly rendered stamp must not be rejected solely by raw Laplacian.
    if len(sys.argv)==1:
        soft=cv.GaussianBlur(ref,(0,0),2.5)
        soft=np.clip(soft.astype(np.float32)*.75+40,0,255).astype(np.uint8)
        b=prepare(soft);print("faded stamp:",b[3:]);assert b[3] and b[4][1]<35
    # Quality controls should reject strongly defocused / blank crops.
    for name,x in [('blur',cv.GaussianBlur(ref,(0,0),12)),('blank',np.full_like(ref,185))]:
        b=prepare(x);print(name,b[3:]);assert not b[3]
    print('Desktop synthetic checks passed; no physical identity accuracy inferred.')
if __name__=='__main__':main()
