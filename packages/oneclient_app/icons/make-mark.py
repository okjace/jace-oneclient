# Block faces with gaps cut by moving shared edges inward (no masks, so any SVG renderer draws it)
import math
def offset_poly(pts, offs):
    # pts clockwise-ish; each edge i (pts[i]->pts[i+1]) moved toward the polygon's centre by offs[i]
    cx = sum(p[0] for p in pts)/len(pts); cy = sum(p[1] for p in pts)/len(pts)
    lines = []
    n = len(pts)
    for i in range(n):
        (x1,y1),(x2,y2) = pts[i], pts[(i+1)%n]
        dx,dy = x2-x1, y2-y1; L = math.hypot(dx,dy)
        nx,ny = -dy/L, dx/L
        if (cx-x1)*nx + (cy-y1)*ny < 0: nx,ny = -nx,-ny
        lines.append(((x1+nx*offs[i], y1+ny*offs[i]), (dx,dy)))
    out = []
    for i in range(n):
        (p1,d1),(p2,d2) = lines[i-1], lines[i]
        det = d1[0]*(-d2[1]) - d1[1]*(-d2[0])
        t = ((p2[0]-p1[0])*(-d2[1]) - (p2[1]-p1[1])*(-d2[0]))/det
        out.append((p1[0]+d1[0]*t, p1[1]+d1[1]*t))
    return out
T,R,C,L = (172,92),(248,136),(172,180),(96,136)
D,LL,RR = (172,268),(96,224),(248,224)
g = 11.5
top   = offset_poly([T,R,C,L],   [0,g,g,0])
left  = offset_poly([L,C,D,LL],  [g,g,0,0])
right = offset_poly([C,R,RR,D],  [g,0,0,g])
def d(p): return "M" + " ".join(f"{x:.1f} {y:.1f}" for x,y in p) + "Z"
J = '<path d="M348 108v196a92 92 0 0 1-178 34" fill="none" stroke="{c}" stroke-width="62" stroke-linecap="round"/>'
def faces(c1, c2, c3, mono=False):
    if mono:
        return (f'<g fill="currentColor" stroke="currentColor" stroke-width="12" stroke-linejoin="round">'
                f'<path d="{d(top)}"/><g opacity=".72"><path d="{d(left)}"/></g><g opacity=".45"><path d="{d(right)}"/></g></g>')
    return (f'<g stroke-width="12" stroke-linejoin="round">'
            f'<path d="{d(top)}" fill="{c1}" stroke="{c1}"/><path d="{d(left)}" fill="{c2}" stroke="{c2}"/>'
            f'<path d="{d(right)}" fill="{c3}" stroke="{c3}"/></g>')
tile = '''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">
  <title>Jace OneClient</title>
  <defs><linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#4fe896"/><stop offset="1" stop-color="#2fcf77"/></linearGradient></defs>
  <!-- Jace's green tile, a block, and the Jace J -->
  <rect width="512" height="512" rx="144" fill="url(#bg)"/>
  ''' + faces("#0c1410","#17402b","#1f6b45") + "\n  " + J.format(c="#0c1410") + "\n</svg>\n"
open("jace-oneclient-icon.svg","w").write(tile)
mono_inner = faces(0,0,0,mono=True) + J.format(c="currentColor")
open("mono-inner.txt","w").write(mono_inner)
# macOS Icon Composer layer: dark mark on transparent, 32x32 box
dark_inner = faces("#0c1410","#17402b","#1f6b45") + J.format(c="#0c1410")
open("jace-mark.svg","w").write(f'<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32" viewBox="64 64 384 384">\n  {dark_inner}\n</svg>\n')
# in-app mark (currentColor), outlined tile like before
open("icon-logo.svg","w").write(f'<svg width="80" height="80" viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">\n<rect x="2" y="2" width="28" height="28" rx="8" stroke="currentColor" stroke-width="2.6"/>\n<g transform="translate(3.5 3.5) scale(0.0488)">{mono_inner}</g>\n</svg>\n')
