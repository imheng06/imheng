"""Draw HUD, health bars, names and combat effects over a rendered scene and extend its label map.
classes: 0 bg 1 hero 2 minion 3 monster 4 turret 5 ui 6 effect"""
import cv2,numpy as np,math,glob
from PIL import Image,ImageDraw,ImageFont
FONTS=[f for f in glob.glob('/usr/share/fonts/truetype/**/*.ttf',recursive=True) if any(k in f.lower() for k in('sans','arimo','open','roboto','lato','free'))and not any(k in f.lower() for k in('emoji','symbol','math'))][:30]
_f={}
def font(p,s):
    return _f.setdefault((p,s),ImageFont.truetype(p,s))
def word(r):
    a='abcdefghijklmnopqrstuvwxyz';n=''.join(r.choice(list(a+a.upper()+'0123456789.')) for _ in range(r.integers(3,11)));return n
def text(d,m,x,y,s,size,col,r,anchor='mm',fp=None):
    f=font(fp or FONTS[0],max(6,int(size)));d.text((x,y),s,font=f,fill=col,anchor=anchor,stroke_width=1 if r.random()<.6 else 0,stroke_fill=(15,15,15))
    m.rectangle(d.textbbox((x,y),s,font=f,anchor=anchor),fill=5)
def effects(im,lab,r,meta,t,ph):
    H,W=lab.shape
    for k in range(r.integers(0,4)):
        o=meta[r.integers(len(meta))] if meta and r.random()<.7 else None
        cx,cy=((o['x']+o['fx'])/2,(o['y']+o['fy'])/2) if o else (r.uniform(0,W),r.uniform(0,H));lay=np.zeros((H,W),np.float32)
        kind=r.integers(5);R=r.uniform(12,60);th=int(r.integers(1,4))
        jit=r.uniform(.7,1.3,12);a0=r.uniform(0,6)+t*2;span=r.uniform(40,360);ang=r.uniform(0,6.3)
        if kind==0: cv2.ellipse(lay,(int(cx),int(cy+8)),(int(R),int(R*.65)),0,math.degrees(a0),math.degrees(a0)+span,1,th,cv2.LINE_AA)
        elif kind==1:
            p=np.array([[cx+R*.7*j*math.cos(i*math.pi/6+a0*.2),cy+R*.9*j*math.sin(i*math.pi/6+a0*.2)] for i,j in enumerate(jit)],np.int32);cv2.polylines(lay,[p],True,1,th+1,cv2.LINE_AA)
            if r.random()<.5: cv2.fillPoly(lay,[p],.45)
        elif kind==2: 
            q=(int(cx+2.4*R*math.cos(ang)),int(cy+1.6*R*math.sin(ang)));cv2.line(lay,(int(cx),int(cy)),q,1,int(r.integers(2,9)),cv2.LINE_AA)
        elif kind==3: cv2.circle(lay,(int(cx),int(cy)),int(R*.35),1,-1,cv2.LINE_AA)
        else:
            for j in range(12): cv2.circle(lay,(int(cx+R*(jit[j]-1)*3),int(cy+R*(jit[(j*5+3)%12]-1)*3)),int(1+2*jit[j]),1,-1,cv2.LINE_AA)
        glow=cv2.GaussianBlur(lay,(0,0),r.uniform(2,6));col=np.array(cv2.cvtColor(np.uint8([[[r.integers(180),r.integers(90,256),255]]]),cv2.COLOR_HSV2RGB)[0,0],np.float32)
        a=np.clip(lay*r.uniform(.6,1)+glow*.8,0,1)[...,None];core=np.clip(lay,0,1)[...,None]
        im[:]=np.clip(im*(1-a*.55)+col*a*.8+core*90,0,255);lab[((lay>.35)|(glow>.3))&(lab==0)]=6
def draw(rgb,lab,meta,seed,t=0.,hud=None):
    r=np.random.default_rng(seed);im=rgb.astype(np.float32);H,W=lab.shape;lab=lab.copy()
    effects(im,lab,r,meta,t,0)
    pi=Image.fromarray(im.astype(np.uint8));d=ImageDraw.Draw(pi);ml=Image.fromarray(lab);m=ImageDraw.Draw(ml);fp=FONTS[r.integers(len(FONTS))]
    k=r.uniform(.75,1.2);bst=r.integers(3)
    for i,o in enumerate(sorted(meta,key=lambda o:o['fy'])):
        rr=np.random.default_rng(seed*31+meta.index(o));x,y=o['x']+rr.uniform(-2,2),o['y']-rr.uniform(2,9);c=o['cls'];self_=rr.random()<.25
        col=[(215,40,45),(60,150,225) if rr.random()<.6 else (70,200,80),(225,120,40)][o['team']]
        w,h={1:(46,5),2:(22,3),3:(40,4),4:(52,5)}[c];w=int(w*k*rr.uniform(.85,1.2));h=max(2,int(round(h*k)))
        if c!=1 and rr.random()<.06: continue
        x0=int(x-w/2);y0=int(y-h);v=rr.uniform(.15,1) if rr.random()<.7 else 1
        hh=h+(max(2,h-2) if c==1 else 0)
        d.rectangle([x0-1,y0-1,x0+w+1,y0+hh+1],fill=(18,20,24));d.rectangle([x0,y0,x0+int(w*v),y0+h-1],fill=col)
        if v<.95 and rr.random()<.4:d.rectangle([x0+int(w*v),y0,min(x0+w,x0+int(w*v)+4),y0+h-1],fill=(235,235,235))
        m.rectangle([x0-1,y0-1,x0+w+1,y0+hh+1],fill=5)
        if c==1:
            d.rectangle([x0,y0+h,x0+int(w*rr.uniform(.2,1)),y0+hh],fill=(50,100,230) if rr.random()<.8 else (230,200,60))
            for q in range(x0+6,x0+int(w*v),max(5,int(w*rr.uniform(.13,.25)))):d.line([q,y0,q,y0+h//2],fill=(10,10,10))
            R=h+rr.uniform(3,6);cx,cy=x0-R*.6,y0+hh/2;e=[cx-R,cy-R,cx+R,cy+R];d.ellipse(e,fill=(25,25,28),outline=(225,170,50));m.ellipse(e,fill=5);text(d,m,cx,cy,str(rr.integers(1,16)),R*1.3,(240,240,240),rr,fp=fp)
            if rr.random()<.9:text(d,m,x,y0-5*k,(word(rr).upper()[:4]+' ' if rr.random()<.4 else '')+word(rr),8*k+1,(240,240,235) if rr.random()<.7 else (230,220,110),rr,fp=fp)
        if rr.random()<.15:text(d,m,x+rr.uniform(-20,20),y0-rr.uniform(6,22),str(rr.integers(20,2500)),rr.uniform(8,14),[(255,240,240),(250,210,60),(220,90,250),(90,240,110)][rr.integers(4)],rr,fp=fp)
    im=np.array(pi);
    if hud if hud is not None else r.random()<.72:
        r=np.random.default_rng(seed//2 if hud is None else 77+seed)
        def circ(x,y,R,a=1.):
            nonlocal im
            lay=im.copy();c=[int(v) for v in r.integers(20,230,3)];cv2.circle(lay,(x,y),R,c,-1,cv2.LINE_AA)
            for _ in range(3):cv2.line(lay,(x+int(r.integers(-R,R)*.6),y+int(r.integers(-R,R)*.6)),(x+int(r.integers(-R,R)*.6),y+int(r.integers(-R,R)*.6)),[int(v) for v in r.integers(60,256,3)],int(r.integers(1,5)),cv2.LINE_AA)
            cv2.circle(lay,(x,y),R,(215,200,140) if r.random()<.5 else (150,170,200),2,cv2.LINE_AA);im=cv2.addWeighted(lay,a,im,1-a,0);m.ellipse([x-R,y-R,x+R,y+R],fill=5)
        bx,by=W-int(r.uniform(60,110)),H-int(r.uniform(50,75));circ(bx,by,int(r.uniform(30,42)),.85)
        for a in np.linspace(math.pi*.98,math.pi*1.55,int(r.integers(3,5))):circ(int(bx+88*math.cos(a)),int(by+88*math.sin(a)),int(r.uniform(18,25)),.95)
        for j in range(3):circ(bx-int(140+44*j),H-28,int(r.uniform(13,18)),.9)
        jx,jy=int(r.uniform(110,170)),H-int(r.uniform(80,110))
        lay=im.copy();cv2.circle(lay,(jx,jy),52,(170,180,190),2,cv2.LINE_AA);cv2.circle(lay,(jx,jy),20,(200,205,210),-1,cv2.LINE_AA);im=cv2.addWeighted(lay,.45,im,.55,0);m.ellipse([jx-22,jy-22,jx+22,jy+22],fill=5)
        if r.random()<.85:
            s=int(r.uniform(95,125));x0=int(r.uniform(0,45));mp=cv2.resize(r.integers(20,90,(7,7,3)).astype(np.uint8),(s,s),interpolation=cv2.INTER_CUBIC);cv2.line(mp,(0,s),(s,0),(90,100,110),5)
            for _ in range(14):cv2.circle(mp,tuple(int(v) for v in r.integers(5,s-5,2)),int(r.integers(2,6)),[(60,140,230),(220,60,60)][r.integers(2)],-1)
            im[2:2+s,x0:x0+s]=(im[2:2+s,x0:x0+s]*.2+mp*.8);m.rectangle([x0,2,x0+s,2+s],fill=5)
        pi=Image.fromarray(im);d=ImageDraw.Draw(pi);cx=W/2+r.uniform(-20,20);d.rectangle([cx-75,0,cx+75,16],fill=(25,35,50));m.rectangle([cx-75,0,cx+75,16],fill=5)
        text(d,m,cx-45,9,str(r.integers(0,40)),13,(90,190,240),r,fp=fp);text(d,m,cx,9,f'{r.integers(0,25):02d}:{r.integers(60):02d}',10,(230,230,230),r,fp=fp);text(d,m,cx+45,9,str(r.integers(0,40)),13,(240,90,90),r,fp=fp)
        for j in range(5):
            if r.random()<.6:text(d,m,r.uniform(W*.62,W-50),r.uniform(8,60),str(r.integers(0,9999)),r.uniform(8,13),(240,225,160),r,fp=fp)
        im=np.array(pi)
    return im,np.array(ml)
