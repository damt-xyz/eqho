"""objects3d.py <bars|wave> <out.png> <width> <height> <samples> <threads>: the 3D objects of the Store pictures, on a transparent background.

Needs Blender as a Python module (pip install bpy). See README.md in this folder."""
import math, os, sys, time
import bpy
from mathutils import Vector
WHAT, OUT, RX, RY, SPP, THREADS = sys.argv[1], os.path.abspath(sys.argv[2]), *map(int, sys.argv[3:7]); t0 = time.time()
FONTS = os.path.abspath(os.path.join(os.path.dirname(__file__), '../../../assets/fonts'))
bpy.ops.wm.read_factory_settings(use_empty=True); S = bpy.context.scene; C = S.collection
def lin(h):
    v = [int(h[i:i+2], 16)/255 for i in (1, 3, 5)]; return tuple(c/12.92 if c <= .04045 else ((c+.055)/1.055)**2.4 for c in v)
def mat(name, color, rough=.35, metal=0., coat=0., sheen=0., emit=0., trans=0., spec=.5):
    m = bpy.data.materials.new(name); m.use_nodes = True; b = m.node_tree.nodes['Principled BSDF']; c = (*lin(color), 1)
    for k, v in {'Base Color': c, 'Roughness': rough, 'Metallic': metal, 'Coat Weight': coat, 'Coat Roughness': .12, 'Sheen Weight': sheen, 'Emission Color': c, 'Emission Strength': emit, 'Transmission Weight': trans, 'Specular IOR Level': spec}.items(): b.inputs[k].default_value = v
    return m
def glow(name, color):  # flat, exact color, no light on it
    m = mat(name, '#000000', 1., spec=0); b = m.node_tree.nodes['Principled BSDF']; b.inputs['Emission Color'].default_value = (*lin(color), 1); b.inputs['Emission Strength'].default_value = 1; return m
def add(name, data, m=None, loc=(0, 0, 0), rot=(0, 0, 0), parent=None):
    o = bpy.data.objects.new(name, data); C.objects.link(o); o.location = loc; o.rotation_euler = [math.radians(a) for a in rot]; o.parent = parent
    if m: data.materials.append(m)
    return o
def group(loc=(0, 0, 0), rot=(0, 0, 0)): return add('g', None, None, loc, rot)
def slab(w, h, radii, d, bevel, m, loc, parent=None, rot=(0, 0, 0)):
    tl, tr, br, bl = radii if isinstance(radii, tuple) else (radii,)*4; p = []
    for cx, cy, a, r in ((w/2-tr, h/2-tr, 0, tr), (-w/2+tl, h/2-tl, 90, tl), (-w/2+bl, -h/2+bl, 180, bl), (w/2-br, -h/2+br, 270, br)):
        p += [(cx+r*math.cos(math.radians(a+90*i/28)), cy+r*math.sin(math.radians(a+90*i/28))) for i in range(29)]
    n = len(p); me = bpy.data.meshes.new('slab'); me.from_pydata([(x, y, -d/2) for x, y in p]+[(x, y, d/2) for x, y in p], [], [tuple(range(n-1, -1, -1)), tuple(range(n, 2*n))]+[(i, (i+1) % n, n+(i+1) % n, n+i) for i in range(n)])
    for q in me.polygons: q.use_smooth = True
    o = add('slab', me, m, loc, rot, parent); b = o.modifiers.new('b', 'BEVEL'); b.width = bevel; b.segments = 10; b.limit_method = 'ANGLE'; b.angle_limit = math.radians(50); o.modifiers.new('w', 'WEIGHTED_NORMAL').keep_sharp = True; return o
def capsule(r, h, m, loc, parent=None, rot=(0, 0, 0), seg=48):
    s = max(h/2-r, 0); pr = [(r*math.sin(a), -s-r*math.cos(a)) for a in [math.pi/2*i/16 for i in range(17)]]+[(r*math.cos(a), s+r*math.sin(a)) for a in [math.pi/2*i/16 for i in range(17)]]
    v = [(x*math.cos(2*math.pi*j/seg), y, x*math.sin(2*math.pi*j/seg)) for x, y in pr for j in range(seg)]; k = len(pr)
    f = [(i*seg+j, i*seg+(j+1) % seg, (i+1)*seg+(j+1) % seg, (i+1)*seg+j) for i in range(k-1) for j in range(seg)]
    me = bpy.data.meshes.new('cap'); me.from_pydata(v, [], [q[::-1] for q in f]); 
    for q in me.polygons: q.use_smooth = True
    return add('cap', me, m, loc, rot, parent)
def text(s, size, m, loc, parent=None, weight='Bold', ax='LEFT', track=.965, ext=.012, bev=.004):
    c = bpy.data.curves.new('t', 'FONT'); c.body = s; c.font = bpy.data.fonts.load(os.path.join(FONTS, f'Inter-{weight}.otf'), check_existing=True); c.size = size; c.align_x = ax; c.space_character = track; c.extrude = ext; c.bevel_depth = bev; c.bevel_resolution = 2; c.resolution_u = 16
    o = add('t', c, m, loc, (0, 0, 0), parent); o.visible_shadow = False; bpy.context.view_layer.update(); return o
def area(loc, size, power, target=(0, 0, 0), color='#ffffff'):
    l = bpy.data.lights.new('a', 'AREA'); l.shape = 'RECTANGLE'; l.size, l.size_y = size; l.energy = power; l.color = lin(color); o = add('a', l, None, loc); o.rotation_euler = (Vector(target)-Vector(loc)).to_track_quat('-Z', 'Y').to_euler(); return o
def world(color, s):
    w = bpy.data.worlds.new('w'); S.world = w; w.use_nodes = True; n = w.node_tree.nodes['Background']; n.inputs[0].default_value = (*lin(color), 1); n.inputs[1].default_value = s
def aim(loc, target, lens):
    c = bpy.data.cameras.new('c'); c.lens = lens; c.sensor_width = 36; o = add('c', c, None, loc); z = (Vector(loc)-Vector(target)).normalized(); x = Vector((0, 1, 0)).cross(z).normalized(); y = z.cross(x)
    from mathutils import Matrix
    o.rotation_euler = Matrix((x, y, z)).transposed().to_euler(); S.camera = o; return c
def floor(size=60):
    me = bpy.data.meshes.new('f'); me.from_pydata([(-size, 0, -size), (size, 0, -size), (size, 0, size), (-size, 0, size)], [], [(3, 2, 1, 0)]); o = add('f', me, mat('f', '#ffffff', 1.)); o.is_shadow_catcher = True; return o
if WHAT == 'bars':
    # The words of the seven days in the app's own test data, Sunday to Saturday. Today is blue.
    days = [1842, 1376, 2158, 947, 2413, 614, 1987]; floor()
    w, b = mat('w', '#d5e2f1', .45, coat=.12), mat('b', '#0062c4', .38, coat=.25, spec=.3); ink = glow('ink', '#7d8694'); now = glow('now', '#0a6fce')
    for i, d in enumerate(days):
        h = d/2413*3.9; x = (i-3)*1.16
        slab(.84, .84, .26, h, .16, b if i == 6 else w, (x, h/2, 0), None, (-90, 0, 0))
        t = text('SMTWTFS'[i], .60, now if i == 6 else ink, (x, .01, 1.22), None, 'SemiBold', 'CENTER', 1., .001, 0); t.rotation_euler = (math.radians(-90), 0, 0)
    area((-7, 10, 6), (6, 6), 900, (0, 1, 0)); area((9, 5, 7), (3, 8), 420, (0, 1.5, 0), '#dcebff'); world('#e6f0fb', .62)
    aim((-6.4, 5.6, 13.2), (.15, 1.72, 0), 52)
elif WHAT == 'wave':
    # A recording as a row of rounded bars. It starts near the camera and runs away from it.
    n = 46; import random; r = random.Random(11); hs = []
    for i in range(n): hs.append(.22 + 1.75*abs(math.sin(i*.42+.6))*(.45+.55*abs(math.sin(i*.13+.4)))*(.72+.5*r.random()))
    from colorsys import hls_to_rgb
    def tone(k): a, z = (20, 110, 226), (150, 215, 255); return '#%02x%02x%02x' % tuple(round(p+(q-p)*k) for p, q in zip(a, z))
    g = group((0, 0, 0), (0, 0, 0))
    for i, h in enumerate(hs): capsule(.098, h*1.5, mat(f'm{i}', tone(i/(n-1)), .3, coat=.5, emit=.22), (i*.34, 0, -i*.42), g)
    area((-4, 7, 7), (5, 5), 900, (3, 0, -4)); area((3, -6, 4), (10, 1.5), 260, (5, 0, -5), '#4aa6ff'); area((14, 5, -8), (4, 8), 900, (9, 0, -10), '#cfe8ff'); world('#1c4a85', .5)
    c = aim((2.1, .55, 6.6), (4.15, .02, -3.2), 40); c.dof.use_dof = True; c.dof.focus_distance = 13.5; c.dof.aperture_fstop = .55
S.render.engine = 'CYCLES'; S.cycles.device = 'CPU'; S.cycles.samples = SPP; S.cycles.use_denoising = True; S.cycles.max_bounces = 6; S.render.threads_mode = 'FIXED'; S.render.threads = THREADS; S.render.film_transparent = True
S.view_settings.view_transform = 'Standard'; S.render.resolution_x, S.render.resolution_y = RX, RY; S.render.filter_size = 1.2; S.render.image_settings.file_format = 'PNG'; S.render.image_settings.color_mode = 'RGBA'; S.render.filepath = OUT
bpy.ops.render.render(write_still=True); print('rendered', WHAT, round(time.time()-t0, 1), 's')
