"""Create content-addressed WGS84 vector/graph cells from the Geofabrik Southern Zone extract."""
import argparse
import gzip
import hashlib
import json
import math
import os
from pathlib import Path

import osmium


SCALE = 50  # 0.02 degrees per side
# Half-open pilot bounds, deliberately inside the provider's extract.
ROWS = range(634, 667)
COLS = range(3725, 3770)
WALK_ONLY = {"steps", "footway", "path", "pedestrian"}
STREETS = {"primary", "secondary", "tertiary", "residential", "living_street",
           "service", "unclassified", "track", "trunk", "motorway"}
FACILITIES = {"hospital", "clinic", "police", "fire_station", "pharmacy"}


def cell(lat, lon):
    return math.floor(lat * SCALE), math.floor(lon * SCALE)


def permissions(tags):
    kind = tags.get("highway", "")
    base = kind.removesuffix("_link")
    allowed = {"yes", "designated", "permissive", "official"}
    access = tags.get("access", "yes")
    walk = base in STREETS | WALK_ONLY and base not in {"motorway", "trunk"}
    drive = base in STREETS
    walk &= tags.get("foot", access) in allowed
    drive &= tags.get("motorcar", tags.get("motor_vehicle", tags.get("vehicle", access))) in allowed
    # Without a vehicle envelope, do not promise passage through dimension-limited ways.
    if any(k in tags for k in ("maxheight", "maxwidth", "maxlength", "maxweight")):
        drive = False
    if any("conditional" in k for k in tags) or tags.get("area") == "yes":
        return 0
    implicit = "yes" if tags.get("junction") == "roundabout" or base == "motorway" else "no"
    one = tags.get("oneway:motorcar", tags.get("oneway:motor_vehicle", tags.get("oneway", implicit)))
    foot = tags.get("oneway:foot", "no")
    def direction(modes, side):
        return all(tags.get(f"{mode}:{side}", "yes") in allowed for mode in modes)

    walking = ("access", "foot")
    driving = ("access", "vehicle", "motor_vehicle", "motorcar")
    return (int(walk and foot in ("no", "yes") and direction(walking, "forward")) |
            (int(walk and foot in ("no", "-1") and direction(walking, "backward")) << 1) |
            (int(drive and one in ("no", "0", "false", "yes", "1", "true") and direction(driving, "forward")) << 2) |
            (int(drive and one in ("no", "0", "false", "-1") and direction(driving, "backward")) << 3))


class Extract(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.nodes = {}
        self.barriers = set()
        self.cells = {}
        self.restricted = set()

    def bucket(self, key):
        return self.cells.setdefault(key, {"n": {}, "e": [], "p": []})

    def node(self, n):
        lat, lon = n.location.lat, n.location.lon
        row, col = cell(lat, lon)
        if row not in ROWS or col not in COLS:
            return
        self.nodes[n.id] = [lat, lon]
        if n.tags.get("barrier") or n.tags.get("access") in ("no", "private"):
            self.barriers.add(n.id)
        category = n.tags.get("amenity")
        if category in FACILITIES:
            self.bucket((row, col))["p"].append([n.id, lat, lon, category, n.tags.get("name", ""), n.tags.get("phone", ""), str(n.timestamp)])

    def way(self, w):
        kind = w.tags.get("highway") or w.tags.get("waterway")
        if not kind:
            return
        refs = [n.ref for n in w.nodes]
        mask = permissions(dict(w.tags))
        for a, b in zip(refs, refs[1:]):
            if a == b or a not in self.nodes or b not in self.nodes:
                continue
            ca, cb = cell(*self.nodes[a]), cell(*self.nodes[b])
            # Reject long jumps rather than drawing through uncached intermediate cells.
            if max(abs(ca[i] - cb[i]) for i in (0, 1)) > 1:
                continue
            entry = [a, b, w.id, kind, 0 if a in self.barriers or b in self.barriers else mask,
                     w.tags.get("name", ""), w.tags.get("bridge", "")]
            for key in {ca, cb}:
                bucket = self.bucket(key)
                bucket["n"].update({a: self.nodes[a], b: self.nodes[b]})
                bucket["e"].append(entry)

    def relation(self, r):
        if r.tags.get("type", "").startswith("restriction"):
            self.restricted.update(m.ref for m in r.members if m.type == "w")


def generate(pbf, dest):
    header = osmium.io.Reader(str(pbf)).header()
    observed = header.get("osmosis_replication_timestamp")
    if not observed:
        raise ValueError("Provider replication timestamp required")
    data = Extract()
    data.apply_file(str(pbf))
    if not data.cells:
        raise ValueError("No pilot features in input")
    dest.mkdir(parents=True, exist_ok=True)
    manifest = {"version": 1, "crs": "EPSG:4326", "source": "OpenStreetMap / Geofabrik Southern Zone",
                "license": "ODbL-1.0", "observed": observed, "cells": {}}
    for row in ROWS:
        for col in COLS:
            key = f"{row}_{col}"
            bucket = data.bucket((row, col))
            for edge in bucket["e"]:
                if edge[2] in data.restricted:
                    edge[4] = 0  # conservative until turn-state routing is supported
            raw = json.dumps(bucket, separators=(",", ":"), ensure_ascii=False).encode()
            blob = gzip.compress(raw, mtime=0)
            digest = hashlib.sha256(blob).hexdigest()
            # `.bin` deliberately, not `.gz`: Android build tools decompress `.gz`
            # assets at build time, which breaks content-addressed integrity checks.
            path = dest / (digest + ".bin")
            if not path.exists():
                path.write_bytes(blob)
            manifest["cells"][key] = [digest, len(blob)]
    tmp = dest / "manifest.tmp"
    tmp.write_text(json.dumps(manifest, separators=(",", ":")), encoding="utf-8")
    os.replace(tmp, dest / "manifest.json")
    print(observed, len(data.nodes), "pilot nodes;", len(manifest["cells"]), "cells")


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("pbf", type=Path)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    generate(args.pbf, args.output)
