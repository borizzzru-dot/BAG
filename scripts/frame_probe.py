import subprocess as sp, time, io, pathlib
from PIL import Image
out=pathlib.Path("proof")
out.mkdir(exist_ok=True)
def adb(*args):return sp.check_output(["adb",*args],timeout=30)
def dismiss_launcher():
    import xml.etree.ElementTree as ET
    adb("shell","uiautomator","dump","/sdcard/ui.xml")
    ui=ET.fromstring(adb("exec-out","cat","/sdcard/ui.xml"))
    if any("Pixel Launcher" in n.get("text","") and "responding" in n.get("text","") for n in ui.iter()):
        for n in ui.iter():
            if n.get("text")=="Close app" and n.get("package")=="android":
                import re
                l,t,r,b=map(int,re.findall(r"\d+",n.get("bounds")))
                adb("shell","input","tap",str((l+r)//2),str((t+b)//2))
                print("Closed unrelated Pixel Launcher ANR dialog")
                time.sleep(1)
                break
adb("install","-r","app/build/outputs/apk/debug/app-debug.apk")
dismiss_launcher()
print(adb("shell","am","start","-W","-n","app.bag.messenger/.ui.call.RotationProbe").decode())
def shot():
    return Image.open(io.BytesIO(adb("exec-out","screencap","-p"))).convert("L")
def check(im, mode, ratio):
    w,h=im.size
    im=im.crop((0,int(h*.07),w,int(h*.92)))
    rect=im.point(lambda p:255 if p>165 else 0).getbbox()
    assert rect, 'missing frame'
    l,t,r,b=rect
    dw,dh=r-l,b-t
    print(mode,rect,dw,dh,round(dw/dh,3),flush=True)
    assert dw>=110 and dh>=100
    assert abs(dw/dh/ratio-1)<.04, 'aspect'
    assert abs(l+r-w)<8
    x,y=(l+r)//2,(t+b)//2
    assert 48<im.getpixel((x,y))<150
    for pt in [(l+int(.03*dw),y),(r-1-int(.03*dw),y),(x,t+int(.03*dh)),(x,b-1-int(.03*dh))]:
        assert im.getpixel(pt)>165, 'missing edge'
    return dw,dh
dims=[]
for i,mode in enumerate(["normal90","normal0","fullscreen180","fullscreen270","mini0","mini90","pip0","pip90","chat0"]):
    time.sleep(4 if i==0 else 1.1)
    for retry in range(10):
        if retry in (1,5): dismiss_launcher()
        frame=shot()
        frame.save(out/(mode+".png"))
        try:
            d=check(frame,mode,9/16 if i in (0,3,5,7) else 16/9)
            if i==2: assert d[0]==dims[1][0]
            if i==4: assert d[0]<dims[1][0]*.5
            if i==6: assert d[0]>dims[4][0]
            if i==8: assert d[0]<dims[4][0]
            dims.append(d)
            break
        except AssertionError:
            if retry==9: raise
            time.sleep(1)
    if i<=8: adb("shell","input","tap",str(frame.width//2),str(frame.height//2))
print("PASS: 9 rotated frames; border, proportional sizing and centering")

time.sleep(2)
def tile(name):
    im=shot()
    im.save(out/(name+".png"))
    w,h=im.size
    top=int(h*.07)
    l,t,r,b=im.crop((0,top,w,int(h*.92))).point(lambda p:255 if p>165 else 0).getbbox()
    assert (r-l)<w*.72 and (b-t)<h*.45 and r-l>100
    return ((l+r)//2,(t+b)//2+top)
x,y=tile("float-start")
adb("shell","input","swipe",str(x),str(y),"280","1520","700")
time.sleep(1)
xx,yy=tile("float-dragged")
print("DRAG",x,y,xx,yy,flush=True)
assert xx < x-140 and yy>y+350
adb("shell","input","tap",str(xx),str(yy))
time.sleep(1)
restored=shot()
assert restored.getpixel((540,1100))>220 and restored.getpixel((180,350))>220
print("PASS: floating renderer moved and tap returned to call callback")
