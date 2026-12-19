"""Create the one-page A4 remote guide for the 1.8 TV interface."""
from pathlib import Path
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen.canvas import Canvas
from reportlab.lib.pagesizes import A4
from reportlab.lib.colors import HexColor
from pypdf import PdfReader

dest = Path(__file__).resolve().parents[1] / 'output/pdf/onlyTv-遥控器指南.pdf'
dest.parent.mkdir(parents=True, exist_ok=True)
for key, file in [('plain','msyh.ttc'),('bold','msyhbd.ttc')]:
    pdfmetrics.registerFont(TTFont(key,'C:/Windows/Fonts/'+file,subfontIndex=0))

page = Canvas(str(dest),pagesize=A4,invariant=1)
page.setTitle('onlyTv 1.8 遥控器指南')
page.setAuthor('onlyTv')
w, h = A4
ink='#10283F'
teal='#005956'
gold='#FFD365'
sub='#355163'


def text(x, y, s, size, color=ink, bold=False, center=False, limit=530):
    face='bold' if bold else 'plain'
    width=pdfmetrics.stringWidth(s, face, size)
    left=x-width/2 if center else x
    assert width<=limit and left>=26 and left+width<=w-26, (s,width)
    page.setFillColor(HexColor(color))
    page.setFont(face,size)
    page.drawString(left,h-y,s)


def box(x,y,width,height,color,r=0):
    page.setFillColor(HexColor(color))
    page.roundRect(x,h-y-height,width,height,r,stroke=0,fill=1)


def disk(x,y,r,color):
    page.setFillColor(HexColor(color))
    page.circle(x,h-y,r,stroke=0,fill=1)


text(35,62,'电视遥控器指南',32,ink,True)
text(435,57,'onlyTv  1.8',20,teal,True)
box(35,82,525,3,teal)
text(35,124,'看电视时',24,teal,True)
disk(131,232,89,ink)
for angle in range(0,360,90):
    page.saveState()
    page.translate(131,h-232)
    page.rotate(angle)
    page.setFillColor(HexColor('#FFFFFF'))
    arrow=page.beginPath()
    arrow.moveTo(-12,55)
    arrow.lineTo(12,55)
    arrow.lineTo(0,72)
    arrow.close()
    page.drawPath(arrow,fill=1,stroke=0)
    page.restoreState()
disk(131,232,39,gold)
text(131,240,'确定',20,ink,True,True)
box(76,335,110,41,ink,19)
text(131,363,'返回',20,'#FFFFFF',True,True)
for i,(title,body) in enumerate([
        ('换台','按上键或下键。'),
        ('选台','按中间的确定键。'),
        ('回到刚才看的台','先按左键，再按确定键。')]):
    y=171+i*84
    text(255,y,title,23,ink,True,limit=305)
    text(255,y+32,body,20,sub,limit=305)

box(34,400,527,189,'#EDF5F5',13)
text(54,438,'打开频道表以后',23,teal,True)
for i,s in enumerate(['按左右键选分类。湖南台在最右边。',
                      '按上下键移动黄条，按确定键观看。',
                      '不想换台，按返回键收起频道表。']):
    y=479+i*41
    disk(68,y-7,13,teal)
    text(68,y-1,str(i+1),15,'#FFFFFF',True,True)
    text(96,y,s,20,ink,limit=448)

text(35,634,'遇到这些情况',23,teal,True)
for i,(title,body) in enumerate([
        ('还在等画面','想回原来的台，按一次返回键。'),
        ('网络断了','连上网后，电视会自动接着播。'),
        ('退出应用','看电视时，连按两次返回键。')]):
    y=685+i*53
    text(35,y,title,20,ink,True,limit=135)
    text(185,y,body,20,ink,limit=373)
    if i<2: box(35,y+18,525,1,'#C6D5DC')
page.showPage()
page.save()
reader=PdfReader(dest)
assert len(reader.pages)==1
content=reader.pages[0].extract_text()
assert all(s in content for s in ('确定键','黄条','返回键','自动接着播','湖南台'))
print(dest)
