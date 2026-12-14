"""Build the printable remote guide from the actual bundled station list."""
from pathlib import Path
import csv
from reportlab.pdfgen.canvas import Canvas
from reportlab.lib.pagesizes import A4
from reportlab.lib.colors import HexColor
from reportlab.pdfbase import pdfmetrics as pm
from reportlab.pdfbase.ttfonts import TTFont
from pypdf import PdfReader

root=Path(__file__).resolve().parents[1]
src=root/'app'/'assets'/'channels.tsv'
with src.open(encoding='utf-8',newline='') as stream:
    channels=[]
    boundaries={}
    for row in csv.reader(stream,delimiter='\t'):
        if not row or not row[0].strip():
            continue
        if row[0] in ('[satellite]','[hunan]'):
            boundaries[row[0]]=len(channels)
        else:
            channels.append(row)
assert boundaries.get('[satellite]')==18 and boundaries.get('[hunan]',len(channels))==48
assert 48<=len(channels)<=54
has_local=len(channels)>48
out=root/'output'/'pdf'
out.mkdir(parents=True,exist_ok=True)
filename=out/'onlyTv-大字频道表.pdf'
for key,path in [('normal','msyh.ttc'),('bold','msyhbd.ttc')]:
    pm.registerFont(TTFont(key,'C:/Windows/Fonts/'+path,subfontIndex=0))
c=Canvas(str(filename),pagesize=A4)
c.setTitle('onlyTv  |  大字频道表与遥控器用法')
c.setAuthor('onlyTv')
w,h=A4
navy='#102A43'
teal='#005B68'
gold='#FFD163'
white='#FFFFFF'
def box(x,y,width,height,color,corner=0):
    c.setFillColor(HexColor(color))
    c.roundRect(x,h-y-height,width,height,corner,fill=1,stroke=0)
def txt(x,y,string,size=17,color=navy,strong=False,alignment='left',maxw=600):
    font='bold' if strong else 'normal'
    assert pm.stringWidth(string,font,size)<maxw,(string,size)
    c.setFillColor(HexColor(color))
    c.setFont(font,size)
    {'left':c.drawString,'right':c.drawRightString,'center':c.drawCentredString}[alignment](x,h-y,string)
def line(x,y,x2,y2,col,thick=1):
    c.setLineWidth(thick)
    c.setStrokeColor(HexColor(col))
    c.line(x,h-y,x2,h-y2)
c.drawImage(str(root/'app/res/drawable-nodpi/icon.png'),27,h-69,42,42,mask='auto')
txt(81,59,'onlyTv',28,navy,True)
txt(w-27,58,'遥控器和频道表',19,teal,True,'right')
line(28,82,w-28,82,navy,1.8)
for i,(button,action) in enumerate([
    ('上 / 下','看电视时，按上键或下键直接换台。'),
    ('确 定','打开频道表。上下选台，再按确定观看。'),
    ('左 / 右','在频道表里，按左右键切换分类。'),
    ('返 回','按一次收起菜单。看电视时连按两次退出。')]):
    y=94+i*35
    box(28,y,88,29,gold if i==1 else '#E7EFF4',5)
    txt(72,y+21,button,17,navy,True,'center')
    txt(131,y+21,action,18,navy,False,maxw=440)
nx=[28,209,390]
width=177
def section(col,start,stop,title,top,row_h):
    x=nx[col]
    box(x,top,width,33,teal if title=='湖南台' else navy)
    txt(x+10,top+23,title,17,white,True)
    numbers=f'{start:02} - {stop:02}' if start!=stop else f'{start:02}'
    txt(x+width-10,top+22,numbers,14,white,True,'right')
    for i in range(start,stop+1):
        y=top+34+row_h*(i-start)
        a=channels[i-1]
        name=('5+ 体育赛事' if i==18 else a[1]) if i<=18 else a[0]
        if (i-start)%2==0:box(x,y,width,row_h,'#EFF4F6')
        baseline=y+row_h/2+6.4
        txt(x+10,baseline,f'{i:02}',16.5,teal,True)
        size=min(17,(width-51)/pm.stringWidth(name,'bold',1))
        txt(x+47,baseline,name,size,navy,True,maxw=width-50)
if has_local:
    section(0,1,18,'中央台',246,26)
    section(1,19,36,'卫视',246,26)
    section(2,37,48,'卫视',246,26)
    section(2,49,len(channels),'湖南台',598,26)
    box(28,755,358,33,'#FFF4CF',5)
    txt(207,777,'看湖南台，按确定，再按右键到最右边。',16,navy,True,'center',347)
else:
    section(0,1,18,'中央台',246,28.2)
    section(1,19,33,'卫视',246,28.2)
    section(2,34,48,'卫视',246,28.2)
    box(209,712,358,75,'#FFF4CF',5)
    txt(223,738,'想看卫视，先按确定，再按右键。',17,navy,True)
    txt(223,768,'用上下键找到喜欢的台，按确定。',17)
line(28,799,567,799,'#A4B9C2')
txt(w/2,822,'打开就能看上次的台。按上下键换台，按确定键选台。',17,teal,True,'center',540)
c.showPage()
c.save()
p=PdfReader(str(filename))
assert len(p.pages)==1
text=p.pages[0].extract_text()
assert '按上下键换台' in text and '低延迟' not in text
assert all(x in text for x in ['onlyTv','上 / 下','体育赛事','青海卫视','陕西卫视'])
if has_local:
    assert '湖南台' in text and all(a[0] in text for a in channels[48:])
print(filename,filename.stat().st_size)
