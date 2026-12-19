"""Build the printable A4 channel list from the actual bundled stations."""
from pathlib import Path
import csv
import re
from reportlab.pdfgen.canvas import Canvas
from reportlab.lib.pagesizes import A4
from reportlab.lib.colors import HexColor
from reportlab.pdfbase import pdfmetrics as pm
from reportlab.pdfbase.ttfonts import TTFont
from pypdf import PdfReader

root=Path(__file__).resolve().parents[1]
src=root/'app'/'assets'/'channels.tsv'
with src.open(encoding='utf-8',newline='') as stream:
    channels={}
    boundaries={}
    number=1
    for row in csv.reader(stream,delimiter='\t'):
        if not row or not row[0].strip():
            continue
        if row[0] in ('[satellite]','[hunan]'):
            boundaries[row[0]]=number
        elif row[0]==f'[skip={number}]':
            number+=1
        else:
            assert len(row)>=3, row[0]
            channels[number]=row
            number+=1
assert boundaries=={'[satellite]':19,'[hunan]':49}
assert set(channels)==set(range(1,55))-{16}
out=root/'output'/'pdf'
out.mkdir(parents=True,exist_ok=True)
filename=out/'onlyTv-大字频道表.pdf'
for key,path in [('normal','msyh.ttc'),('bold','msyhbd.ttc')]:
    pm.registerFont(TTFont(key,'C:/Windows/Fonts/'+path,subfontIndex=0))
c=Canvas(str(filename),pagesize=A4,invariant=1)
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
txt(w-27,58,f'大字频道表    共 {len(channels)} 个台',19,teal,True,'right')
line(28,82,w-28,82,navy,1.8)
for i,(button,action) in enumerate([
    ('上 / 下','看电视时，按上下键换台。'),
    ('短按确定','打开频道表。左右选分类，上下选台，确定观看。'),
    ('长按确定','打开数字键盘。输入台号，选「观看」按确定。'),
    ('返 回','不想换台，按返回键收起频道表或数字键盘。')]):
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
    entries=[i for i in range(start,stop+1) if i in channels]
    numbers=f'{start:02} - {stop:02}' if len(entries)==stop-start+1 else f'共 {len(entries)} 个台'
    txt(x+width-10,top+22,numbers,14,white,True,'right')
    for row,i in enumerate(entries):
        y=top+34+row_h*row
        a=channels[i]
        name=('5+ 体育赛事' if i==18 else a[1]) if i<=18 else a[0]
        if row%2==0:box(x,y,width,row_h,'#EFF4F6')
        baseline=y+row_h/2+6.4
        txt(x+10,baseline,f'{i:02}',16.5,teal,True)
        size=min(17,(width-51)/pm.stringWidth(name,'bold',1))
        txt(x+47,baseline,name,size,navy,True,maxw=width-50)
section(0,1,18,'中央台',246,26)
section(1,19,36,'卫视',246,26)
section(2,37,48,'卫视',246,26)
section(2,49,54,'湖南台',598,26)
txt(116.5,741,'15 台按下键到 17 台',15,teal,True,'center',170)
box(28,755,358,33,'#FFF4CF',5)
txt(207,777,'看湖南地方台，按确定，再按右键到最右边。',16,navy,True,'center',347)
line(28,799,567,799,'#A4B9C2')
txt(w/2,822,'换错台了，先按左键，再按确定键，回到刚才看的台。',17,teal,True,'center',540)
c.showPage()
c.save()
p=PdfReader(str(filename))
assert len(p.pages)==1
text=p.pages[0].extract_text()
assert '按上下键换台' in text and '低延迟' not in text
assert all(x in text for x in ['onlyTv','上 / 下','体育赛事','青海卫视','陕西卫视'])
assert '共 53 个台' in text and '奥林匹克' not in text
assert [int(s) for s in re.findall(r'^([0-9]{2})$',text,re.M)]==list(channels)
for number,station in channels.items():
    name=station[1] if number<=18 else station[0]
    assert f'{number:02}\n'+('5+ ' if number==18 else '')+name in text
print(filename,filename.stat().st_size)
