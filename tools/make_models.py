"""Generates the jewellery GLB models (real-life size, metres) with PBR metal / gem materials."""
import json, math, struct, sys, os

def torus(R, r, seg=128, side=32, flatten=1.0):
    v, n, idx = [], [], []
    for i in range(seg + 1):
        u = 2 * math.pi * i / seg
        dx, dy = math.cos(u), math.sin(u)
        for j in range(side + 1):
            w = 2 * math.pi * j / side
            cr, cz = math.cos(w) * r, math.sin(w) * r * flatten
            v.append((dx * (R + cr), dy * (R + cr), cz))
            nx, ny, nz = dx * math.cos(w), dy * math.cos(w), math.sin(w) / flatten
            l = math.sqrt(nx * nx + ny * ny + nz * nz)
            n.append((nx / l, ny / l, nz / l))
    row = side + 1
    for i in range(seg):
        for j in range(side):
            a = i * row + j; b = a + row
            idx += [a, b, a + 1, b, b + 1, a + 1]
    return v, n, idx

def gem(radius, crown, pavilion, facets=16):
    v, n, idx = [], [], []
    tr = radius * 0.55
    top = (0, crown, 0); tip = (0, -pavilion, 0)
    def tri(a, b, c):
        ux, uy, uz = b[0]-a[0], b[1]-a[1], b[2]-a[2]
        wx, wy, wz = c[0]-a[0], c[1]-a[1], c[2]-a[2]
        nx, ny, nz = uy*wz-uz*wy, uz*wx-ux*wz, ux*wy-uy*wx
        l = math.sqrt(nx*nx+ny*ny+nz*nz) or 1
        k = len(v); v.extend([a, b, c]); n.extend([(nx/l, ny/l, nz/l)] * 3); idx.extend([k, k+1, k+2])
    for i in range(facets):
        a0, a1 = 2*math.pi*i/facets, 2*math.pi*(i+1)/facets
        g0 = (math.cos(a0)*radius, 0, math.sin(a0)*radius); g1 = (math.cos(a1)*radius, 0, math.sin(a1)*radius)
        t0 = (math.cos(a0)*tr, crown, math.sin(a0)*tr); t1 = (math.cos(a1)*tr, crown, math.sin(a1)*tr)
        tri(top, t0, t1); tri(t0, g0, g1); tri(t0, g1, t1); tri(g0, tip, g1)
    return v, n, idx

def cylinder(rt, rb, h, seg=48):
    v, n, idx = [], [], []
    for i in range(seg + 1):
        a = 2*math.pi*i/seg; c, s = math.cos(a), math.sin(a)
        v += [(c*rb, -h/2, s*rb), (c*rt, h/2, s*rt)]; n += [(c, 0, s), (c, 0, s)]
    for i in range(seg):
        a = i*2; idx += [a, a+1, a+2, a+2, a+1, a+3]
    return v, n, idx

def sphere(r, seg=64, rings=32):
    v, n, idx = [], [], []
    for i in range(rings + 1):
        th = math.pi * i / rings
        for j in range(seg + 1):
            ph = 2 * math.pi * j / seg
            d = (math.sin(th) * math.cos(ph), math.cos(th), math.sin(th) * math.sin(ph))
            v.append(tuple(c * r for c in d)); n.append(d)
    row = seg + 1
    for i in range(rings):
        for j in range(seg):
            a = i * row + j; b = a + row
            idx += [a, a + 1, b, b, a + 1, b + 1]
    return v, n, idx

def box(sx, sy, sz):
    v, n, idx = [], [], []
    faces = [((1,0,0),(0,1,0),(0,0,1)), ((-1,0,0),(0,1,0),(0,0,-1)), ((0,1,0),(0,0,1),(1,0,0)),
             ((0,-1,0),(0,0,-1),(1,0,0)), ((0,0,1),(1,0,0),(0,1,0)), ((0,0,-1),(-1,0,0),(0,1,0))]
    for nrm, a, b in faces:
        k = len(v)
        for su, sv in ((-1,-1),(1,-1),(1,1),(-1,1)):
            p = [nrm[i]*0.5 + a[i]*0.5*su + b[i]*0.5*sv for i in range(3)]
            v.append((p[0]*sx, p[1]*sy, p[2]*sz)); n.append(nrm)
        idx += [k, k+2, k+1, k, k+3, k+2]
    return v, n, idx

def disk(r_in, r_out, seg=96):
    v, n, idx = [], [], []
    for i in range(seg + 1):
        a = 2 * math.pi * i / seg; c, s = math.cos(a), math.sin(a)
        v += [(c*r_in, 0, s*r_in), (c*r_out, 0, s*r_out)]; n += [(0,1,0),(0,1,0)]
    for i in range(seg):
        a = i * 2; idx += [a, a+1, a+2, a+2, a+1, a+3, a, a+2, a+1, a+2, a+3, a+1]
    return v, n, idx

def xform(mesh, rot_x=0.0, offset=(0, 0, 0)):
    v, n, idx = mesh
    c, s = math.cos(math.radians(rot_x)), math.sin(math.radians(rot_x))
    def r(p): return (p[0], p[1]*c - p[2]*s, p[1]*s + p[2]*c)
    v2 = [tuple(a+b for a, b in zip(r(p), offset)) for p in v]
    n2 = [r(p) for p in n]
    return v2, n2, idx

MATS = {
    "gold":    {"baseColorFactor": [1.0, 0.77, 0.34, 1], "metallicFactor": 1.0, "roughnessFactor": 0.12},
    "rose":    {"baseColorFactor": [0.93, 0.63, 0.53, 1], "metallicFactor": 1.0, "roughnessFactor": 0.14},
    "silver":  {"baseColorFactor": [0.96, 0.96, 0.97, 1], "metallicFactor": 1.0, "roughnessFactor": 0.1},
    "diamond": {"baseColorFactor": [0.95, 0.98, 1.0, 1], "metallicFactor": 0.5, "roughnessFactor": 0.02},
    "planet":  {"baseColorFactor": [0.25, 0.45, 0.85, 1], "metallicFactor": 0.0, "roughnessFactor": 0.6},
    "ringmat": {"baseColorFactor": [0.75, 0.62, 0.42, 0.55], "metallicFactor": 0.2, "roughnessFactor": 0.5},
    "chrome":  {"baseColorFactor": [0.9, 0.9, 0.92, 1], "metallicFactor": 1.0, "roughnessFactor": 0.05},
    "neon":    {"baseColorFactor": [0.2, 0.9, 1.0, 1], "metallicFactor": 0.0, "roughnessFactor": 0.3, },
    "ruby":    {"baseColorFactor": [0.78, 0.04, 0.12, 1], "metallicFactor": 0.4, "roughnessFactor": 0.03},
}

def write_glb(path, parts):
    """parts: list of (name, (v, n, idx), material_key)"""
    bin_ = bytearray(); views = []; accessors = []; meshes = []; nodes = []
    mat_keys = sorted({p[2] for p in parts}); mats = [dict({"name": k, "doubleSided": True, "pbrMetallicRoughness": MATS[k]}, **({"alphaMode": "BLEND"} if MATS[k]["baseColorFactor"][3] < 1 else {})) for k in mat_keys]
    def add(data, target):
        while len(bin_) % 4: bin_.append(0)
        off = len(bin_); bin_.extend(data)
        views.append({"buffer": 0, "byteOffset": off, "byteLength": len(data), "target": target})
        return len(views) - 1
    for name, (v, n, idx), mk in parts:
        pv = add(b"".join(struct.pack("<3f", *p) for p in v), 34962)
        mn = [min(p[i] for p in v) for i in range(3)]; mx = [max(p[i] for p in v) for i in range(3)]
        accessors.append({"bufferView": pv, "componentType": 5126, "count": len(v), "type": "VEC3", "min": mn, "max": mx})
        pa = len(accessors) - 1
        nv = add(b"".join(struct.pack("<3f", *p) for p in n), 34962)
        accessors.append({"bufferView": nv, "componentType": 5126, "count": len(n), "type": "VEC3"}); na = len(accessors) - 1
        iv = add(b"".join(struct.pack("<I", i) for i in idx), 34963)
        accessors.append({"bufferView": iv, "componentType": 5125, "count": len(idx), "type": "SCALAR"}); ia = len(accessors) - 1
        meshes.append({"name": name, "primitives": [{"attributes": {"POSITION": pa, "NORMAL": na}, "indices": ia, "material": mat_keys.index(mk)}]})
        nodes.append({"name": name, "mesh": len(meshes) - 1})
    while len(bin_) % 4: bin_.append(0)
    gltf = {"asset": {"version": "2.0", "generator": "3D Universe tools"}, "scene": 0,
            "scenes": [{"nodes": list(range(len(nodes)))}], "nodes": nodes, "meshes": meshes,
            "materials": mats, "accessors": accessors, "bufferViews": views, "buffers": [{"byteLength": len(bin_)}]}
    js = json.dumps(gltf, separators=(",", ":")).encode()
    while len(js) % 4: js += b" "
    total = 12 + 8 + len(js) + 8 + len(bin_)
    with open(path, "wb") as f:
        f.write(struct.pack("<III", 0x46546C67, 2, total))
        f.write(struct.pack("<II", len(js), 0x4E4F534A)); f.write(js)
        f.write(struct.pack("<II", len(bin_), 0x004E4942)); f.write(bin_)

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
# Ring stands upright (hole faces +Z, the viewer), bottom touches y=0
write_glb(f"{out}/ring.glb", [
    ("band", xform(torus(0.0095, 0.0013), offset=(0, 0.0108, 0)), "gold"),
    ("setting", xform(cylinder(0.0022, 0.0016, 0.0025), offset=(0, 0.0213, 0)), "gold"),
    ("stone", xform(gem(0.0032, 0.0018, 0.0030), offset=(0, 0.0238, 0)), "diamond"),
])
write_glb(f"{out}/silver-ring.glb", [
    ("band", xform(torus(0.0095, 0.0013), offset=(0, 0.0108, 0)), "silver"),
    ("setting", xform(cylinder(0.0022, 0.0016, 0.0025), offset=(0, 0.0213, 0)), "silver"),
    ("stone", xform(gem(0.0032, 0.0018, 0.0030), offset=(0, 0.0238, 0)), "ruby"),
])
write_glb(f"{out}/rose-band.glb", [
    ("band", xform(torus(0.0095, 0.0022, flatten=1.8), offset=(0, 0.0117, 0)), "rose"),
])
write_glb(f"{out}/pendant.glb", [
    ("stone", xform(gem(0.006, 0.003, 0.005, 20), rot_x=90, offset=(0, 0.011, 0)), "diamond"),
    ("bezel", xform(torus(0.0062, 0.0008, 64, 16), offset=(0, 0.011, 0)), "gold"),
    ("bail", xform(torus(0.0018, 0.0006, 32, 12), offset=(0, 0.0195, 0)), "gold"),
])
# Universe objects (bigger, shown at real size)
write_glb(f"{out}/planet.glb", [
    ("planet", xform(sphere(0.12), offset=(0, 0.25, 0)), "planet"),
    ("rings", xform(disk(0.17, 0.21), rot_x=25, offset=(0, 0.25, 0)), "ringmat"),
])
write_glb(f"{out}/chrome-sphere.glb", [("sphere", xform(sphere(0.08), offset=(0, 0.08, 0)), "chrome")])
write_glb(f"{out}/cube.glb", [("cube", xform(box(0.12, 0.12, 0.12), offset=(0, 0.06, 0)), "neon")])
write_glb(f"{out}/pillar.glb", [
    ("base", xform(box(0.2, 0.03, 0.2), offset=(0, 0.015, 0)), "chrome"),
    ("column", xform(cylinder(0.04, 0.04, 0.5), offset=(0, 0.28, 0)), "neon"),
    ("orb", xform(sphere(0.07), offset=(0, 0.6, 0)), "chrome"),
])
print("ok")
