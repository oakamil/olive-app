#!/usr/bin/env python3
# Required Notice: Copyright (c) 2026 Omair Kamil
# See LICENSE file in root directory for license terms.

"""Maintainer tool to build offline `catalog_sources/{hcg,vdb,rcw}.tsv` from CDS VizieR.

Sources:
    - VII/213 (Hickson 1982-1994): Hickson's Compact Groups of Galaxies (`HCG`).
    - VII/21  (van den Bergh 1966): Catalogue of Reflection Nebulae (`vdB`).
    - VII/216 (Rodgers, Campbell & Whiteoak 1960): Southern Milky Way H-alpha Regions (`RCW`).
    - VI/42   (Roman 1987): Official Delporte IAU constellation boundaries (equinox B1875).
"""

import argparse
import csv
import math
import os
import re
import urllib.request

VIZIER_BASE = "https://vizier.cfa.harvard.edu/viz-bin/asu-tsv"
VIZIER_URLS = {
    "hcg_groups.tsv": f"{VIZIER_BASE}?-source=VII/213/groups&-out.add=_RAJ,_DEJ&-out.all&-out.max=500",
    "hcg_dynamics.tsv": f"{VIZIER_BASE}?-source=VII/213/dynamics&-out.all&-out.max=500",
    "hcg_galaxies.tsv": f"{VIZIER_BASE}?-source=VII/213/galaxies&-out.add=_RAJ,_DEJ&-out.all&-out.max=1000",
    "vdb_full.tsv": f"{VIZIER_BASE}?-source=VII/21/catalog&-out.add=_RAJ,_DEJ&-out.all&-out.max=500",
    "rcw.tsv": f"{VIZIER_BASE}?-source=VII/216&-out.add=_RAJ,_DEJ&-out.all&-out.max=500",
    "vi42_const.tsv": f"{VIZIER_BASE}?-source=VI/42&-out.all&-out.max=500",
}

IAU_CONSTELLATIONS = {
    "And": "Andromeda", "Ant": "Antlia", "Aps": "Apus", "Aql": "Aquila",
    "Aqr": "Aquarius", "Ara": "Ara", "Ari": "Aries", "Aur": "Auriga",
    "Boo": "Bootes", "Cae": "Caelum", "Cam": "Camelopardalis", "Cap": "Capricornus",
    "Car": "Carina", "Cas": "Cassiopeia", "Cen": "Centaurus", "Cep": "Cepheus",
    "Cet": "Cetus", "Cha": "Chamaeleon", "Cir": "Circinus", "CMa": "Canis Major",
    "CMi": "Canis Minor", "Cnc": "Cancer", "Col": "Columba", "Com": "Coma Berenices",
    "CrA": "Corona Australis", "CrB": "Corona Borealis", "Crt": "Crater", "Cru": "Crux",
    "Crv": "Corvus", "CVn": "Canes Venatici", "Cyg": "Cygnus", "Del": "Delphinus",
    "Dor": "Dorado", "Dra": "Draco", "Equ": "Equuleus", "Eri": "Eridanus",
    "For": "Fornax", "Gem": "Gemini", "Gru": "Grus", "Her": "Hercules",
    "Hor": "Horologium", "Hya": "Hydra", "Hyi": "Hydrus", "Ind": "Indus",
    "Lac": "Lacerta", "Leo": "Leo", "Lep": "Lepus", "Lib": "Libra",
    "LMi": "Leo Minor", "Lup": "Lupus", "Lyn": "Lynx", "Lyr": "Lyra",
    "Men": "Mensa", "Mic": "Microscopium", "Mon": "Monoceros", "Mus": "Musca",
    "Nor": "Norma", "Oct": "Octans", "Oph": "Ophiuchus", "Ori": "Orion",
    "Pav": "Pavo", "Peg": "Pegasus", "Per": "Perseus", "Phe": "Phoenix",
    "Pic": "Pictor", "PsA": "Piscis Austrinus", "Psc": "Pisces", "Pup": "Puppis",
    "Pyx": "Pyxis", "Ret": "Reticulum", "Scl": "Sculptor", "Sco": "Scorpius",
    "Sct": "Scutum", "Ser": "Serpens", "Ser1": "Serpens", "Ser2": "Serpens",
    "Sex": "Sextans", "Sge": "Sagitta", "Sgr": "Sagittarius", "Tau": "Taurus",
    "Tel": "Telescopium", "TrA": "Triangulum Australe", "Tri": "Triangulum",
    "Tuc": "Tucana", "UMa": "Ursa Major", "UMi": "Ursa Minor", "Vel": "Vela",
    "Vir": "Virgo", "Vol": "Volans", "Vul": "Vulpecula",
}

HCG_COMMON_NAMES = {
    44: "Leo Quartet",
    57: "Copeland's Septet",
    61: "Box",
    79: "Seyfert's Sextet",
    92: "Stephan's Quintet",
}

VDB_COMMON_NAMES = {
    20: "Electra Nebula",
    21: "Maia Nebula",
    22: "Merope Nebula",
    23: "Alcyone Nebula",
    28: "Hind's Variable Nebula",
    100: "Blue Horsehead Nebula",
    106: "Rho Ophiuchi Nebula",
    139: "Iris Nebula",
    141: "Ghost Nebula",
    142: "Elephant's Trunk",
    152: "Wolf's Cave Nebula",
}

RCW_PROPER_NAMES = {
    2: "Seagull Nebula",
    5: "Thor's Helmet",
    53: "Carina Nebula",
    62: "Running Chicken Nebula",
    108: "Fighting Dragons of Ara",
    124: "Bug Nebula",
    127: "Cat's Paw Nebula",
    131: "Lobster Nebula",
    146: "Lagoon Nebula",
    147: "Trifid Nebula",
    160: "Omega Nebula",
    165: "Eagle Nebula",
}

VDB_TYPES = {
    "I": "Type I (illuminating star embedded in nebula)",
    "II": "Type II (illuminating star outside nebula)",
    "I-II": "Type I-II (intermediate)",
    "II pec": "Type II peculiar",
    "II:": "Type II (uncertain)",
    "pec": "Peculiar reflection nebula",
}
VDB_SURF_BR = {
    "vBr": "very bright", "vB": "very bright",
    "Br": "bright", "B": "bright",
    "M": "moderate", "M:": "moderate (uncertain)",
    "F": "faint", "vF": "very faint",
}
VDB_COLOR = {
    "vB": "very blue", "B": "blue", "mB": "moderately blue", "mB:": "moderately blue (uncertain)",
    "I": "intermediate color", "I:": "intermediate color (uncertain)", "I-vB": "intermediate to very blue",
    "mR": "moderately red", "R": "red", "vR": "very red",
}
VDB_ABSORB = {
    "vStr": "very strong", "Str": "strong", "Str:": "strong (uncertain)",
    "Mod": "moderate", "Wk": "weak", "Abs": "absent", "Var": "variable",
}

RCW_BRIGHTNESS = {
    "vb": "Very bright H-alpha emission region",
    "b": "Bright H-alpha emission region",
    "m": "Moderate-brightness H-alpha emission region",
    "f": "Faint H-alpha emission region",
}

RCW_TYPO_FIXES = (
    ("Circuliar", "Circular"),
    ("emmission", "emission"),
    ("Boundries", "Boundaries"),
    ("abscuration", "obscuration"),
    ("formating", "formatting"),
    ("11h 26.5m.5", "11h 26.5m"),
    ("17 23m.9", "17h 23.9m"),
)


def _fmt_val(v):
    s = f"{round(v, 1):.1f}"
    return s[:-2] if s.endswith(".0") else s


def _fmt_arcmin_extent(vals):
    hi = max(vals)
    if round(hi * 60.0, 1) < 60.0:
        tokens = [f'{_fmt_val(v * 60.0)}"' for v in vals]
    elif round(hi / 60.0, 1) >= 6.0:
        tokens = [f"{_fmt_val(v / 60.0)}°" for v in vals]
    else:
        tokens = [_fmt_val(v) for v in vals]
    return tokens[0] if len(tokens) == 2 and tokens[0] == tokens[1] else "x".join(tokens)


def _load_vizier_tables(cache_dir, filename):
    path = os.path.join(cache_dir, filename)
    if not os.path.exists(path):
        os.makedirs(cache_dir, exist_ok=True)
        with urllib.request.urlopen(VIZIER_URLS[filename], timeout=30) as resp, open(path, "wb") as out_f:
            out_f.write(resp.read())
    with open(path, "r", encoding="utf-8") as f:
        lines = [line.rstrip("\n") for line in f if line.strip()]
    t_indices = [i for i, line in enumerate(lines) if line.startswith("#Table")]
    tables = []
    for idx, start in enumerate(t_indices):
        end = t_indices[idx + 1] if idx + 1 < len(t_indices) else len(lines)
        raw_rows = [line.split("\t") for line in lines[start:end] if not line.startswith("#")]
        header = [c.strip() for c in raw_rows[0]]
        dash_idx = next(i for i, r in enumerate(raw_rows) if r and r[0].strip().startswith("---"))
        records = [
            {header[i]: (row[i].strip() if i < len(row) else "") for i in range(len(header))}
            for row in raw_rows[dash_idx + 1 :]
        ]
        tables.append(records)
    return tables


def _build_constellation_finder(vi42_records):
    # Lieske (1979) equatorial precession from J2000.0 to B1875.0 (t = -1.2500273 Julian centuries).
    t = -1.2500273
    zeta = math.radians((2306.2181 * t + 0.30188 * t**2 + 0.017998 * t**3) / 3600.0)
    z_ang = math.radians((2306.2181 * t + 1.09468 * t**2 + 0.018203 * t**3) / 3600.0)
    theta = math.radians((2004.3109 * t - 0.42665 * t**2 - 0.041833 * t**3) / 3600.0)
    ct, st = math.cos(theta), math.sin(theta)
    bounds = [
        (float(r["RA_low"]), float(r["RA_up"]), float(r["DE_low"]), IAU_CONSTELLATIONS[r["const"]])
        for r in vi42_records
    ]

    def find_constellation(ra_deg, dec_deg):
        a = math.radians(ra_deg) + zeta
        d = math.radians(dec_deg)
        ca, sa = math.cos(a), math.sin(a)
        cd, sd = math.cos(d), math.sin(d)
        ra_h = (math.degrees(math.atan2(cd * sa, ct * cd * ca - st * sd) + z_ang) % 360.0) / 15.0
        dec_b = math.degrees(math.asin(max(-1.0, min(1.0, st * cd * ca + ct * sd))))
        for r_lo, r_up, d_lo, cname in bounds:
            if dec_b >= d_lo and r_lo <= ra_h < r_up:
                return cname
        raise ValueError(f"No IAU constellation matched ({ra_deg}, {dec_deg})")

    return find_constellation


def _expand_hcg_member_name(hcg_num, m_let, raw_names):
    if hcg_num == 5 and m_let == "b" and raw_names.startswith("N1905"):
        return "NGC 190S"
    if not raw_names:
        return f"HCG {hcg_num}{m_let}"
    first = raw_names.split()[0]
    m = re.match(r"^([NIU])(\d+[A-Za-z]*)$", first)
    if m:
        prefix = {"N": "NGC", "I": "IC", "U": "UGC"}[m.group(1)]
        return f"{prefix} {m.group(2)}"
    return first


def build_hcg(cache_dir, find_const):
    groups = _load_vizier_tables(cache_dir, "hcg_groups.tsv")[0]
    dynamics = {int(r["HCG"]): r for r in _load_vizier_tables(cache_dir, "hcg_dynamics.tsv")[0]}
    galaxies_by_hcg = {}
    for g in _load_vizier_tables(cache_dir, "hcg_galaxies.tsv")[0]:
        galaxies_by_hcg.setdefault(int(g["HCG"]), []).append(g)

    out = []
    for g in groups:
        num = int(g["HCG"])
        ra = round(float(g["_RAJ2000"]), 6)
        dec = round(float(g["_DEJ2000"]), 6)
        const = find_const(ra, dec)
        mag = round(float(g["Totmag"]), 2)
        size = _fmt_arcmin_extent([float(g["AngSize"])])
        dyn = dynamics.get(num)
        z_str = (dyn["z"] if dyn and dyn.get("z") else g.get("z", "")).strip()
        distance = f"{(299792.458 * float(z_str) / 70.0):.1f} Mpc" if z_str else ""

        gal_rows = galaxies_by_hcg.get(num, [])
        total_m = len(gal_rows) or int(g["MCount"])
        gtype = g["Type"]
        lead = "spiral-led" if gtype.startswith("S") else "elliptical/S0-led" if gtype.startswith("E") else gtype
        if dyn and dyn.get("n"):
            acc = int(dyn["n"])
            acc_note = f"{acc} of {total_m} velocity-accordant" if acc < total_m else f"all {total_m} velocity-accordant"
        else:
            acc_note = "no accordant group redshift"
        header = f"Compact group of {total_m} galaxies ({acc_note}; type {gtype}, {lead})."

        base_names = [_expand_hcg_member_name(num, m["m_HCG"], m["Names"]) for m in gal_rows]
        name_counts = {}
        for bn in base_names:
            name_counts[bn] = name_counts.get(bn, 0) + 1

        members = []
        for m, bname in zip(gal_rows, base_names):
            m_let = m["m_HCG"]
            if name_counts[bname] > 1:
                mname = f"NGC 6027{m_let}" if bname == "NGC 6027" else f"HCG {num}{m_let} [{bname}]"
            else:
                mname = bname
            mtype = m["MType"]
            bt = m["BTmag"]
            detail = ", ".join(p for p in (mtype, f"B mag {float(bt):.1f}" if bt else "") if p)
            members.append(f"{mname} ({detail})" if detail else mname)
        desc = f"{header}\nMembers: {', '.join(members)}" if members else header
        out.append({
            "entry": str(num),
            "ra": f"{ra:.6f}",
            "dec": f"{dec:.6f}",
            "constellation": const,
            "magnitude": f"{mag:.2f}",
            "angular_size": size,
            "distance": distance,
            "common_name": HCG_COMMON_NAMES.get(num, ""),
            "description": desc,
        })
    return out


def build_vdb(cache_dir, find_const):
    rows = _load_vizier_tables(cache_dir, "vdb_full.tsv")[0]
    out = []
    for r in rows:
        num = int(r["VdB"])
        ra = round(float(r["_RAJ2000"]), 6)
        dec = round(float(r["_DEJ2000"]), 6)
        const = find_const(ra, dec)
        radii = [float(r[c]) for c in ("BRadMax", "RRadMax") if r.get(c)]
        size = _fmt_arcmin_extent([2.0 * max(radii)]) if radii else ""

        traits = []
        if r.get("Type"):
            traits.append(VDB_TYPES.get(r["Type"], f"Type {r['Type']}"))
        sb = VDB_SURF_BR.get(r.get("SurfBr", ""))
        col = VDB_COLOR.get(r.get("Color", ""))
        if sb or col:
            traits.append(", ".join(p for p in (f"{sb} surface brightness" if sb else "", col or "") if p).capitalize())
        ab = VDB_ABSORB.get(r.get("Absorb", ""))
        if ab:
            traits.append(f"Nearby absorption: {ab}")

        hd = f"HD {r['HD']}{r['HD2']}" if r.get("HD") else re.sub(r"\s+", " ", r.get("DM") or "").strip()
        star_meta = ", ".join(p for p in (r.get("SpType", ""), f"V mag {float(r['Vmag']):.2f}" if r.get("Vmag") else "") if p)
        if hd or star_meta:
            star_str = f"{hd} ({star_meta})" if (hd and star_meta) else (hd or star_meta)
            traits.append(f"Illuminating star: {star_str}")

        out.append({
            "entry": str(num),
            "ra": f"{ra:.6f}",
            "dec": f"{dec:.6f}",
            "constellation": const,
            "magnitude": "",
            "angular_size": size,
            "distance": "",
            "common_name": VDB_COMMON_NAMES.get(num, ""),
            "description": "\n".join(traits),
        })
    return out


def _parse_gum_ids(text):
    """Extract canonical 'Gum <N>' designations from VizieR VII/216 IDs and overflow '*' notes."""
    results = []
    elem = r"(?:\d+[a-z]?(?:\.\.[a-z]|/[a-z])?(?![A-Za-z])|[a-z](?![A-Za-z]))"
    sep = r"\s*(?:,\s*(?:and\s+)?|\s+and\s+)\s*"
    for m in re.finditer(rf"(?<![A-Za-z])G(\d+[a-z]?(?:\.\.[a-z]|/[a-z])?(?![A-Za-z])(?:{sep}{elem})*)", text):
        raw_seq = m.group(1)
        tokens = [t.strip() for t in re.split(sep, raw_seq) if t.strip()]
        cur_num = ""
        for tok in tokens:
            if re.fullmatch(r"[a-z]", tok) and cur_num:
                results.append(f"Gum {cur_num}{tok}")
                continue
            tm = re.fullmatch(r"(\d+)([a-z])?(?:\.\.([a-z])|/([a-z]))?", tok)
            if not tm:
                continue
            digits, s1, range_end, slash_end = tm.groups()
            if cur_num and len(digits) < len(cur_num) and int(digits) > int(cur_num[-len(digits):]):
                digits = cur_num[:-len(digits)] + digits
            cur_num = digits
            if range_end and s1:
                for code in range(ord(s1), ord(range_end) + 1):
                    results.append(f"Gum {cur_num}{chr(code)}")
            elif slash_end and s1:
                results.append(f"Gum {cur_num}{s1}")
                results.append(f"Gum {cur_num}{slash_end}")
            else:
                results.append(f"Gum {cur_num}{s1 or ''}")
    dedup = []
    for item in results:
        if item not in dedup:
            dedup.append(item)
    return dedup


def _clean_rcw_note(lines):
    text = " ".join(lines).strip()
    for bad, good in RCW_TYPO_FIXES:
        text = text.replace(bad, good)
    # Tag embedded 1960 coordinates with (B1950) so J2000 observers aren't misled.
    text = re.sub(
        r"(\b\d{1,2}h\s*\d{1,2}\s*(?:m\.\d+|\.\d+m|m|')\s*(?:,\s*[+-]?|\s+[+-])\d{1,2}\s*deg\.?(?:\s*\d{1,2}'?)?)",
        r"\1 (B1950)",
        text,
    )
    return re.sub(r"\s{2,}", " ", text).strip()


def build_rcw(cache_dir, find_const):
    rcw_rows, note_rows = _load_vizier_tables(cache_dir, "rcw.tsv")
    prose_notes = {}
    star_notes = {}
    for nr in note_rows:
        num = int(nr["RCW"])
        txt = nr.get("Text", "").strip()
        if not txt:
            continue
        if nr.get("add") == "*":
            star_notes.setdefault(num, []).append(txt)
        else:
            prose_notes.setdefault(num, []).append(txt)

    out = []
    for r in rcw_rows:
        num = int(r["RCW"])
        ra = round(float(r["_RAJ2000"]), 6)
        dec = round(float(r["_DEJ2000"]), 6)
        const = find_const(ra, dec)
        size = _fmt_arcmin_extent([float(r["MajAxis"]), float(r["MinAxis"])])
        raw_ids = r.get("IDs", "").strip()
        overflow = " ".join(star_notes.get(num, ()))
        gums = _parse_gum_ids(f"{raw_ids}; {overflow}")

        name_parts = []
        if num in RCW_PROPER_NAMES:
            name_parts.append(RCW_PROPER_NAMES[num])
        name_parts.extend(gums)
        common_name = " / ".join(name_parts)

        desc_lines = [RCW_BRIGHTNESS.get(r.get("Br", ""), "H-alpha emission region")]
        if gums:
            desc_lines.append(f"Gum catalog: {', '.join(gums)}")
        if num in prose_notes:
            desc_lines.append(_clean_rcw_note(prose_notes[num]))

        out.append({
            "entry": str(num),
            "ra": f"{ra:.6f}",
            "dec": f"{dec:.6f}",
            "constellation": const,
            "magnitude": "",
            "angular_size": size,
            "distance": "",
            "common_name": common_name,
            "raw_ids": raw_ids,
            "description": "\n".join(desc_lines),
        })
    return out


def _write_tsv(path, fieldnames, rows):
    if parent := os.path.dirname(path):
        os.makedirs(parent, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=fieldnames, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        for row in rows:
            cleaned = {k: row[k].replace("\n", "\\n") for k in fieldnames}
            writer.writerow(cleaned)


def main():
    parser = argparse.ArgumentParser(description="Build catalog_sources/{hcg,vdb,rcw}.tsv from CDS VizieR.")
    parser.add_argument("--cache-dir", default=".vizier_cache", help="Directory for raw VizieR TSVs.")
    parser.add_argument("--out-dir", default="catalog_sources", help="Output directory for normalized TSVs.")
    args = parser.parse_args()

    vi42 = _load_vizier_tables(args.cache_dir, "vi42_const.tsv")[0]
    find_const = _build_constellation_finder(vi42)

    base_fields = ["entry", "ra", "dec", "constellation", "magnitude", "angular_size", "distance", "common_name", "description"]
    rcw_fields = ["entry", "ra", "dec", "constellation", "magnitude", "angular_size", "distance", "common_name", "raw_ids", "description"]

    hcg = build_hcg(args.cache_dir, find_const)
    vdb = build_vdb(args.cache_dir, find_const)
    rcw = build_rcw(args.cache_dir, find_const)

    _write_tsv(os.path.join(args.out_dir, "hcg.tsv"), base_fields, hcg)
    _write_tsv(os.path.join(args.out_dir, "vdb.tsv"), base_fields, vdb)
    _write_tsv(os.path.join(args.out_dir, "rcw.tsv"), rcw_fields, rcw)
    print(f"Wrote HCG={len(hcg)}, vdB={len(vdb)}, RCW={len(rcw)} to {args.out_dir}/")


if __name__ == "__main__":
    main()
