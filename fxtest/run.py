# Films the page in the real Firefox and looks for frames unlike the ones on both sides of them.
import sys,subprocess,time,os,threading,http.server,functools,numpy as np
from PIL import Image
from selenium import webdriver
W,H=1280,800;V=sys.argv[1];ROOT={'old':'fxtest/old/site/public','new':'site/public'}[V]
class Q(http.server.SimpleHTTPRequestHandler):
    def log_message(s,*a):pass
S=http.server.ThreadingHTTPServer(('127.0.0.1',8123),functools.partial(Q,directory=ROOT));threading.Thread(target=S.serve_forever,daemon=True).start()
os.environ['DISPLAY']=':77';X=subprocess.Popen(['Xvfb',':77','-screen','0',f'{W}x{H}x24']);time.sleep(1)
o=webdriver.FirefoxOptions();o.add_argument('--kiosk');o.add_argument(f'--width={W}');o.add_argument(f'--height={H}')
d=webdriver.Firefox(options=o);print(d.capabilities['browserVersion']);d.get('http://127.0.0.1:8123/');time.sleep(3)
print(d.execute_script("return [innerWidth,innerHeight,devicePixelRatio]"))
js=lambda c:d.execute_script('const e=document.createElement("script");e.textContent=arguments[0];document.head.append(e)',c)
js("""document.documentElement.style.scrollBehavior='auto';window.LOG=[];
for(const e of document.querySelectorAll('video'))for(const k of ['seeking','waiting','stalled','emptied','loadstart','pause','play'])e.addEventListener(k,()=>LOG.push([Math.round(performance.now()),k,(e.currentSrc||'').split('/').pop(),+e.currentTime.toFixed(2)]));
new MutationObserver(m=>{for(const x of m)if(x.target.tagName=='CANVAS')LOG.push([Math.round(performance.now()),'canvas '+x.attributeName,x.target.id])}).observe(document.body,{subtree:true,attributes:true,attributeFilter:['width','height']});""")
def film(name,sec=5,scroll=None):
    js('LOG.length=0;window.N=0;window.Z=0;{const t0=performance.now();let l=t0;(function f(t){N++;Z=Math.max(Z,t-l);l=t;if(performance.now()-t0<%d)requestAnimationFrame(f)})(t0)}'%(sec*1000))
    p=subprocess.Popen(['ffmpeg','-v','error','-f','x11grab','-framerate','30','-video_size',f'{W}x{H}','-draw_mouse','0','-i',':77','-t',str(sec),'-vf','scale=320:200:flags=area','-pix_fmt','rgb24','-f','rawvideo','-'],stdout=subprocess.PIPE)
    if scroll:
        def go():
            for i in range(sec*25):d.execute_script('scrollBy(0,%d)'%scroll);time.sleep(.03)
        th=threading.Thread(target=go);th.start()
    a=np.frombuffer(p.stdout.read(),np.uint8);p.wait()
    if scroll:th.join()
    a=a[:len(a)//192000*192000].reshape(-1,200,320,3).astype(np.int16)
    B=a.reshape(len(a),20,10,32,10,3).mean((2,4))
    D=lambda i,j:np.abs(B[i]-B[j]).max(-1)
    hits=[]
    for i in range(1,len(a)-3):
        for k in (1,2,3):
            if i+k>=len(a):continue
            m=np.minimum(D(i,i-1),D(i,i+k));m=np.where(D(i-1,i+k)<5,m,0);s=float((m>9).mean())
            if s>.002:hits.append((round(s,4),i,k));break
    uni=sum(1 for i in range(1,len(a)) if D(i,i-1).max()>3)
    r=d.execute_script('const w=window.wrappedJSObject||window;return [w.N,Math.round(w.Z),JSON.parse(JSON.stringify(w.LOG)).slice(0,8),w.LOG.length]')
    print(f'{name:16} frames {len(a)} changed {uni} rAF/s {r[0]/sec:.0f} longest {r[1]}ms FLICKER {len(hits)} worst {max(hits)[0] if hits else 0} at {[h[1] for h in hits]}');print('    ',r[3],r[2])
    pick=[];
    for h in sorted(hits,reverse=True):
        if all(abs(h[1]-q[1])>12 for q in pick):pick.append(h)
    pick=sorted(pick,key=lambda h:h[1])[:16]
    if pick:
        im=Image.new('RGB',(960,200*len(pick)))
        for r_,(s_,i,k) in enumerate(pick):
            for n,j in enumerate((i-1,i,i+k)):im.paste(Image.fromarray(a[j].astype(np.uint8)),(n*320,r_*200))
        im.save(f'fxtest/{name}.jpg',quality=88);print('     rows',[h[1] for h in pick])
def go(sel,q):d.execute_script('const e=document.querySelector(arguments[0]);scrollTo(0,e.offsetTop+arguments[1]*(e.offsetHeight-innerHeight))',sel,q);time.sleep(1)
def big(name):
    subprocess.run(['ffmpeg','-v','error','-y','-f','x11grab','-video_size',f'{W}x{H}','-draw_mouse','0','-i',':77','-frames:v','1','-vf','scale=640:-1',f'fxtest/shot-{name}.jpg'])
if V=='old':
    go('.open',0);big('old-hero');film('old-hero',4);film('old-hero-scroll',3,40)
    n=8
    for i in (0,1,4,6):go('.story',(i+.35)/n);film(f'old-story{i}',6)
    go('.chain',1);film('old-chain',3)
else:
    print('gl',d.execute_script("const g=document.createElement('canvas').getContext('webgl');return [!!document.querySelector('.gl'),g&&g.getParameter(g.RENDERER)]"));time.sleep(1);big('new-hero');film('new-loop-a',18);big('new-mid');[(time.sleep(.13),big('turn%d'%i)) for i in range(5)];film('new-loop-b',18);film('new-scroll',4,14);big('new-get')
d.quit();X.kill();os._exit(0)
