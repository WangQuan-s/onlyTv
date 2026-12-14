"""Measure relative arrival of matching CCTV-1 frames (not absolute time).
Use only textured pictures, ignore logos, and reject ambiguous static/repeated scenes.
"""
import json,sys
import numpy as np
from PIL import Image
from pathlib import Path
root=Path(__file__).resolve().parents[1]/'build'/'delay'/sys.argv[1]
def read(k):
    data=root/(k+'.jsonl')
    if not data.is_file():
        print(k,'no playback samples')
        return np.array([]),np.array([]),[]
    rows=[json.loads(l) for l in data.read_text().splitlines() if l]
    frames=[]; times=[];names=[]
    for r in rows:
        if r.get('ready',0)<3 or r['ms']>350:continue
        with Image.open(root/r['file']) as im:
            w,h=im.size
            pix=np.array(im.crop((w*.14,h*.2,w*.86,h*.79)).convert('L').resize((28,15)),dtype='float32').ravel()
            if pix.std()<14:continue
            pix-=pix.mean();pix/=np.linalg.norm(pix)
            frames.append(pix);times.append(r['ts']);names.append(r['file'])
    print(k,'n',len(times),'ready',sum(r.get('ready',0)>=3 for r in rows),'of',len(rows),
        'edge median',round(float(np.median([r['edge']-r['pos'] for r in rows if r.get('edge')])),2))
    return np.array(frames),np.array(times),names
def compare(base,new):
    a,at,an=read(base); b,bt,bn=read(new)
    if len(a)<3 or len(b)<3:return
    scores=a@b.T
    matches=[]
    for i,row in enumerate(scores):
        j=np.argmax(row)
        if row[j]<.92 or scores[:,j].argmax()!=i: continue
        others=row[np.abs(bt-bt[j])>3]
        if not len(others) or others.max()+.025>row[j]:continue
        matches.append((float(at[i]-bt[j]),an[i],bn[j],round(float(row[j]),3)))
    if not matches:print('no reliable matches');return
    gaps=np.array([r[0] for r in matches])
    print(new,'earlier by seconds (p10 / median / p90)',np.round(np.percentile(gaps,[10,50,90]),2),'matches',len(matches))
    print('Matching frames within 3 seconds of each other:',np.count_nonzero(np.abs(gaps)<=3),'of',len(matches))
    for gap,*details in matches[::max(1,len(matches)//6)]:print(round(gap,2),*details)
for new in sys.argv[3:]:
    compare(sys.argv[2],new)
