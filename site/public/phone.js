// The phone as a real 3D body, drawn with WebGL: a metal frame with rounded edges, glass with the app on it, buttons,
// and a back with cameras. It is one canvas, so no browser has to sort layers. Without WebGL, main.js keeps its flat phone.
// Lengths are in widths of the phone.
function makePhone(cv) {
  const gl = cv.getContext('webgl', {alpha: true, antialias: true}); if (!gl) return null;
  const HT = 2.09, D = .06, V = [];
  const vert = (p, n, m) => V.push(...p, ...n, m);
  // a rounded box around x, y, from z0 (front) to z1 (back), whose edges are round by b
  function solid(x, y, w, h, r, z0, z1, b, side, front, back) {
    const seg = 12, pts = [], prof = [];
    [[1, 1, 0], [-1, 1, 1], [-1, -1, 2], [1, -1, 3]].forEach(([sx, sy, q]) => { for (let i = 0; i <= seg; i++) { const a = (q + i / seg) * Math.PI / 2; pts.push([sx * (w / 2 - r), sy * (h / 2 - r), Math.cos(a), Math.sin(a)]); } });
    for (let i = 0; i <= 5; i++) { const a = i / 5 * Math.PI / 2; prof.push([b * (Math.sin(a) - 1), z0 - b * (1 - Math.cos(a)), Math.sin(a), Math.cos(a)]); }
    for (let i = 5; i >= 0; i--) { const a = i / 5 * Math.PI / 2; prof.push([b * (Math.sin(a) - 1), z1 + b * (1 - Math.cos(a)), Math.sin(a), -Math.cos(a)]); }
    const at = (p, f) => [[x + p[0] + p[2] * (r + f[0]), y + p[1] + p[3] * (r + f[0]), f[1]], [p[2] * f[2], p[3] * f[2], f[3]]], n = pts.length;
    for (let j = 0; j < prof.length - 1; j++) for (let i = 0; i < n; i++) { const A = at(pts[i], prof[j]), B = at(pts[(i + 1) % n], prof[j]), E = at(pts[(i + 1) % n], prof[j + 1]), F = at(pts[i], prof[j + 1]); for (const q of [A, B, E, A, E, F]) vert(q[0], q[1], side); }
    [[0, 1, front, z0], [prof.length - 1, -1, back, z1]].forEach(([j, s, m, z]) => { for (let i = 0; i < n; i++) { vert([x, y, z], [0, 0, s], m); vert(at(pts[i], prof[j])[0], [0, 0, s], m); vert(at(pts[(i + 1) % n], prof[j])[0], [0, 0, s], m); } });
  }
  solid(0, 0, 1, HT, .16, D, -D, .022, 0, 1, 2);
  // buttons, then the cameras on the back
  solid(.5, .32, .02, .24, .009, .02, -.02, .008, 0, 0, 0); solid(-.5, .42, .02, .15, .009, .02, -.02, .008, 0, 0, 0); solid(-.5, .22, .02, .15, .009, .02, -.02, .008, 0, 0, 0);
  solid(.245, .79, .4, .4, .11, -D, -D - .022, .012, 4, 4, 4);
  [[.155, .88], [.155, .7], [.335, .79]].forEach(([x, y]) => solid(x, y, .15, .15, .0749, -D - .02, -D - .045, .008, 0, 3, 3));
  const sh = (t, s) => { const o = gl.createShader(t); gl.shaderSource(o, s); gl.compileShader(o); return o; }, P = gl.createProgram();
  gl.attachShader(P, sh(gl.VERTEX_SHADER, `attribute vec3 p,n;attribute float m;uniform mat3 R;uniform vec2 S;varying vec3 o,w;varying float k;
void main(){o=p;w=R*n;k=m;vec3 q=R*p;gl_Position=vec4(q.xy*S,-q.z*.3,(4.7-q.z)/4.7);}`));
  gl.attachShader(P, sh(gl.FRAGMENT_SHADER, `precision highp float;varying vec3 o,w;varying float k;uniform sampler2D app,top,rear;uniform float yaw;
float box(vec2 p,vec2 b,float r){vec2 q=abs(p)-b+r;return length(max(q,0.))+min(max(q.x,q.y),0.)-r;}
void main(){vec3 n=normalize(w),c;
 // a wide lamp above, one at each side, as in a studio
 float up=smoothstep(-.2,1.,n.y),side=smoothstep(.45,.95,abs(n.x)),face=max(n.z,0.),edge=pow(1.-face,3.);
 if(k<.5){c=vec3(.23,.28,.32)*(.55+.5*face)+vec3(.62,.72,.78)*(.55*up*up+.42*side*side)+vec3(.2,.45,.52)*edge*.25+vec3(.55,.68,.74)*.3*smoothstep(.05,.0,abs(o.z-.018))*(1.-abs(n.y));}
 else if(k<1.5){vec2 b=vec2(.474,1.019);float d=box(o.xy,b,.136);vec2 t=vec2(o.x/b.x*.5+.5,.5-o.y/b.y*.5);
  float bar=.0418;vec3 s=t.y<bar?vec3(.043,.063,.086):texture2D(app,vec2(t.x,(t.y-bar)/(1.-bar))).rgb;
  if(t.y<bar){vec4 z=texture2D(top,vec2(t.x,t.y/bar));s=mix(s,z.rgb,z.a);}
  c=mix(s,vec3(.012,.02,.027),smoothstep(-.003,.003,d));
  float g=o.x+o.y*.42+yaw*1.7;c+=vec3(.75,.9,1.)*.05*smoothstep(.0,.02,g+.2)*smoothstep(.62,.0,g);}
 else if(k<2.5){vec2 t=vec2(.5-o.x,.5-o.y/${HT.toFixed(2)});c=texture2D(rear,t).rgb*(.62+.45*up+.3*face)+vec3(.8,.95,1.)*.16*smoothstep(.35,.0,abs(o.x*.7+o.y*.5-sin(yaw)*1.4));}
 else if(k<3.5){c=vec3(.015,.03,.045)+vec3(.12,.3,.42)*pow(face,6.)*.5;}
 else{c=vec3(.05,.33,.41)*(.6+.5*up+.35*face)+vec3(.3)*edge*.4;}
 gl_FragColor=vec4(c,1.);}`));
  gl.linkProgram(P); if (!gl.getProgramParameter(P, gl.LINK_STATUS)) return null; gl.useProgram(P);
  gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer()); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(V), gl.STATIC_DRAW);
  [['p', 3, 0], ['n', 3, 12], ['m', 1, 24]].forEach(([a, s, o]) => { const l = gl.getAttribLocation(P, a); gl.enableVertexAttribArray(l); gl.vertexAttribPointer(l, s, gl.FLOAT, false, 28, o); });
  const U = n => gl.getUniformLocation(P, n), uR = U('R'), uS = U('S'), uY = U('yaw');
  const tex = i => { const t = gl.createTexture(); gl.activeTexture(gl.TEXTURE0 + i); gl.bindTexture(gl.TEXTURE_2D, t); for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, k, v); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, 1, 1, 0, gl.RGBA, gl.UNSIGNED_BYTE, new Uint8Array([11, 16, 22, 255])); };
  ['app', 'top', 'rear'].forEach((n, i) => { tex(i); gl.uniform1i(U(n), i); });
  const put = (i, src) => { gl.activeTexture(gl.TEXTURE0 + i); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, src); };
  const flat = (w, h, f) => { const c = document.createElement('canvas'); c.width = w; c.height = h; f(c.getContext('2d')); return c; };
  const paper = () => {
    put(1, flat(600, 54, g => { g.fillStyle = '#EEF3F7'; g.font = '700 23px "Red Hat Display",system-ui,sans-serif'; g.textBaseline = 'middle'; g.fillText('9:41', 52, 31); g.strokeStyle = '#EEF3F7'; g.lineWidth = 2; g.beginPath(); g.roundRect(518, 21, 32, 17, 5); g.stroke(); g.fillRect(522, 25, 19, 9); g.fillStyle = '#04070A'; g.beginPath(); g.arc(300, 30, 10, 0, 7); g.fill(); }));
    put(2, flat(256, 535, g => { const b = g.createLinearGradient(0, 0, 256, 535); b.addColorStop(0, '#12839F'); b.addColorStop(1, '#0A5468'); g.fillStyle = b; g.fillRect(0, 0, 256, 535); g.strokeStyle = 'rgba(255,255,255,.92)'; g.lineCap = 'round'; g.translate(90, 240); g.scale(3.2, 3.2); g.lineWidth = 2; g.stroke(new Path2D('M3 21V12a9 9 0 0 1 18 0v9M8 21v-8a4 4 0 0 1 8 0v8')); }));
  };
  paper(); document.fonts?.ready.then(paper);
  gl.enable(gl.DEPTH_TEST); gl.clearColor(0, 0, 0, 0);
  return {
    app: src => { try { put(0, src); return true; } catch { return false; } },
    // w: the phone's width in CSS pixels. The canvas is somewhat larger, for the corners that come forward
    size(w) { const d = Math.min(devicePixelRatio || 1, 2), W = w * 1.5, H = w * 2.5; cv.style.width = W + 'px'; cv.style.height = H + 'px'; cv.width = Math.round(W * d); cv.height = Math.round(H * d); gl.viewport(0, 0, cv.width, cv.height); gl.uniform2f(uS, 2 / 1.5, 2 / 2.5); },
    draw(yaw, pitch, roll) {
      const [a, b, c, d, e, f] = [Math.cos(yaw), Math.sin(yaw), Math.cos(pitch), Math.sin(pitch), Math.cos(roll), Math.sin(roll)];
      // roll · pitch · yaw, column by column
      gl.uniformMatrix3fv(uR, false, [e * a - f * d * b, f * a + e * d * b, -c * b, -f * c, e * c, d, e * b + f * d * a, f * b - e * d * a, c * a]);
      gl.uniform1f(uY, Math.sin(yaw)); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.drawArrays(gl.TRIANGLES, 0, V.length / 7);
    },
  };
}
