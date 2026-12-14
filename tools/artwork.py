"""Rasterize the TV mark and launcher labels used in Android resource folders."""
from PIL import Image, ImageDraw, ImageFont
from pathlib import Path
res=Path(__file__).resolve().parents[1]/'app'/'res'/'drawable-nodpi'
res.mkdir(exist_ok=True,parents=True)
scale=4
def box(*points):return tuple(round(i*scale) for i in points)
gold='#ffd164'
def mark(draw,cx,cy,r):
    def b(a,b,c,d):return box(cx+a*r,cy+b*r,cx+c*r,cy+d*r)
    draw.line(box(cx-.38*r,cy-.95*r, cx,cy-.55*r,cx+.38*r,cy-.95*r),fill=gold,width=int(.125*scale*r),joint='curve')
    draw.rounded_rectangle(b(-1,-.65,1,.88),radius=int(.34*r*scale),fill=gold)
    draw.rounded_rectangle(b(-.83,-.49,.83,.72),radius=int(.20*r*scale),fill='#122c45')
    draw.polygon(box(cx-.19*r,cy-.24*r,cx+.38*r,cy+.11*r,cx-.19*r,cy+.46*r),fill=gold)
for name,w,h in [('icon',256,256),('banner',320,180)]:
    img=Image.new('RGBA',box(w,h))
    d=ImageDraw.Draw(img)
    d.rounded_rectangle(box(0,0,w,h),radius=scale*(56 if w==h else 0), fill='#122c45')
    if w==h:mark(d,128,130,85)
    else:
        mark(d,160,60,36)
        font=ImageFont.truetype('C:/Windows/Fonts/msyhbd.ttc',scale*43)
        d.text(box(160,129),'onlyTv',font=font,fill='#ffffff',anchor='mm')
    img.resize((w,h),Image.Resampling.LANCZOS).save(res/(name+'.png'))
