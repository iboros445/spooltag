"""Build app/src/main/assets/{catalog.json,dumps.bin} from a checkout of
https://github.com/queengooborg/Bambu-Lab-RFID-Library (GPL-3.0).

usage: python tools/build_catalog.py <library-dir> <assets-dir> [max-dumps-per-color]
"""
import colorsys, glob, json, os, struct, subprocess, sys

lib, assets = sys.argv[1], sys.argv[2]
MAX = int(sys.argv[3]) if len(sys.argv) > 3 else 16
CAT_ORDER = ["PLA", "PETG", "ABS", "ASA", "TPU", "PA", "PC", "Support Material"]

def s(b): return b.split(b"\0")[0].decode("ascii", "replace").strip()
def u16(b): return struct.unpack("<H", b)[0]

def valid(d):
    if len(d) != 1024: return False
    blk = [d[i*16:(i+1)*16] for i in range(64)]
    u = blk[0]
    if u[0]^u[1]^u[2]^u[3] != u[4] or u[5] != 0x08: return False          # BCC + SAK
    for sec in range(16):
        t = blk[sec*4+3]
        if t[:6] in (b"\0"*6, b"\xff"*6) or t[10:] in (b"\0"*6, b"\xff"*6): return False
    if any(blk[i] == b"\0"*16 for i in (1, 2, 4, 5, 6)): return False
    if all(blk[i] == b"\0"*16 for i in range(40, 64) if i % 4 != 3): return False  # RSA signature
    return True

def colors(d):
    blk = lambda i: d[i*16:(i+1)*16]
    out = [blk(5)[:4].hex().upper()]
    if blk(16)[:2] == b"\x02\x00" and u16(blk(16)[2:4]) == 2:
        out.append(blk(16)[4:8][::-1].hex().upper())
    return out

def sort_key(hexes):
    r, g, b = (int(hexes[0][i:i+2], 16) / 255 for i in (0, 2, 4))
    h, l, sat = colorsys.rgb_to_hls(r, g, b)
    return (0, l, 0) if sat < 0.15 or l < 0.08 or l > 0.94 else (1, round(h * 24), l)

groups = {}  # (cat, material, color) -> [paths]
for f in glob.glob(os.path.join(lib, "*", "*", "*", "*", "*-dump.bin")):
    parts = os.path.relpath(f, lib).replace("\\", "/").split("/")
    cat, mat, col = parts[0], parts[1], parts[2].replace("Grey", "Gray")
    groups.setdefault((cat, mat, col), []).append(f)

blob, materials = bytearray(), {}
for (cat, mat, col), files in groups.items():
    good = []
    for f in sorted(files):
        d = open(f, "rb").read()
        if valid(d) and d[:4] not in (g[:4] for g in good):
            good.append(d)
        if len(good) >= MAX: break
    if not good: continue
    d0 = good[0]; b6 = d0[96:112]
    dumps = []
    for d in good:
        dumps.append({"i": len(blob) // 1024, "u": d[:4].hex().upper()})
        blob += d
    m = materials.setdefault((cat, mat), {"category": cat, "name": mat, "total": 0, "colors": []})
    m["total"] += len(files)
    m["colors"].append({
        "name": col, "hex": colors(d0),
        "type": s(d0[32:48]), "variant": s(d0[16:24]), "materialId": s(d0[24:32]),
        "nozzleMin": u16(b6[10:12]), "nozzleMax": u16(b6[8:10]), "bed": u16(b6[6:8]),
        "dryTemp": u16(b6[0:2]), "dryHours": u16(b6[2:4]),
        "dumps": dumps,
    })

ordered = sorted(materials.values(), key=lambda m: (
    CAT_ORDER.index(m["category"]) if m["category"] in CAT_ORDER else 99, -m["total"], m["name"]))
for m in ordered:
    m["colors"].sort(key=lambda c: sort_key(c["hex"]))
    del m["total"]
try:
    rev = subprocess.run(["git", "-C", lib, "rev-parse", "--short", "HEAD"], capture_output=True, text=True).stdout.strip()
except Exception:
    rev = ""
os.makedirs(assets, exist_ok=True)
json.dump({"source": "queengooborg/Bambu-Lab-RFID-Library", "rev": rev, "materials": ordered},
          open(os.path.join(assets, "catalog.json"), "w"), separators=(",", ":"))
open(os.path.join(assets, "dumps.bin"), "wb").write(blob)
print(f"{len(ordered)} materials, {sum(len(m['colors']) for m in ordered)} colors, {len(blob)//1024} dumps, rev {rev}")
