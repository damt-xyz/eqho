"""cut.py <work folder>: cuts the search field and the rows of History out of the app's own pictures (dump/) into ui/, and turns the raw pill into a PNG.

The three file buttons in the middle of a row are left out, so that the words are larger."""
from PIL import Image
import os, sys
D=os.path.join(sys.argv[1],''); os.makedirs(D+'ui',exist_ok=True)
a=Image.open(D+'dump/store3_search_light.png').convert('RGB'); b=Image.open(D+'dump/store3_history_light.png').convert('RGB'); W=2040
def rows(im, x=1300, top=400):
    "Top and bottom of every white card below the header"
    out=[]; on=None
    for y in range(top, im.height):
        w=im.getpixel((60,y))==(255,255,255)
        if w and on is None: on=y
        if not w and on is not None:
            if y-on>60: out.append((on-3,y+3))
            on=None
    return out
def edge(im, y):
    xs=[x for x in range(30,2640) if im.getpixel((x,y))==(255,255,255)]; return xs[0]-3, xs[-1]+4
def narrow(im, box, right, W=W):
    l,t,r,bt=box; o=Image.new('RGB',(W,bt-t),'#ffffff'); tail=im.crop((right,t,r,bt)); head=im.crop((l,t,l+W-tail.width,bt)); o.paste(head,(0,0)); o.paste(tail,(W-tail.width,0)); return o
ra, rb = rows(a), rows(b)
l,r=edge(b,rb[0][0]+90)
found=narrow(a,(l,ra[0][0],r,ra[0][1]),2275,1710); found.save(D+'ui/found.png')
for i,(t,bt) in enumerate(rb[:4]): narrow(b,(l,t,r,bt),2275).save(D+f'ui/r{i+1}.png')
ys=[y for y in range(180,340) if a.getpixel((1200,y))==(255,255,255)]; t,bt=ys[0]-3,ys[-1]+4
f=a.crop((l,t,l+2060,bt)); xs=[x for x in range(1500,2060) if f.getpixel((x,40))==(255,255,255)]; e=xs[-1]+4
W=1710; o=Image.new('RGB',(W,bt-t),'#ffffff'); o.paste(f.crop((0,0,1200,bt-t)),(0,0)); o.paste(f.crop((e-(W-1200),0,e,bt-t)),(1200,0)); o.save(D+'ui/search.png')

if os.path.exists(D+'pill.raw'):
    import numpy as np
    p=np.fromfile(D+'pill.raw',np.uint8).reshape(306,1680,4).astype(np.float32); k=np.maximum(p[...,3:],1); p[...,:3]=np.minimum(p[...,:3]*255/k,255); Image.fromarray((p+.5).astype('uint8'),'RGBA').save(D+'ui/pill.png')
