"""Verify real cell integrity, references and a 15 km request plus a northward move."""
import argparse
import gzip
import hashlib
import json
import math
from pathlib import Path


def region(lat, lon, radius=15):
    dy = radius / 110
    dx = dy / math.cos(math.radians(abs(lat) + dy))
    return {f"{y}_{x}" for y in range(math.floor((lat-dy)*50), math.floor((lat+dy)*50)+1)
            for x in range(math.floor((lon-dx)*50), math.floor((lon+dx)*50)+1)}


def verify(directory):
    manifest = json.loads((directory / "manifest.json").read_bytes())
    first = region(12.87, 74.85)
    second = region(12.897, 74.85)
    cells = manifest["cells"]
    assert first | second <= cells.keys()
    edge_count = facility_count = 0
    sample = None
    network_bytes = 0
    for key in sorted(first | second):
        digest, size = cells[key]
        payload = (directory / (digest + ".bin")).read_bytes()
        assert len(payload) == size and hashlib.sha256(payload).hexdigest() == digest
        if key in first:
            network_bytes += size
        data = json.loads(gzip.decompress(payload))
        for a, b, way, kind, mask, name, bridge in data["e"]:
            assert str(a) in data["n"] and str(b) in data["n"] and 0 <= mask <= 15
            edge_count += 1
        for poi in data["p"]:
            _, lat, lon, *_ = poi
            assert f"{math.floor(lat*50)}_{math.floor(lon*50)}" == key
            facility_count += 1
            if sample is None and poi[4]:
                sample = poi[:5]
    assert edge_count and facility_count
    print("Source snapshot:", manifest["observed"])
    print("First region:", len(first), "cells;", network_bytes, "compressed bytes")
    print("3 km move:", len(second-first), "new cells;", len(first & second), "reused")
    print(edge_count, "cell-edge records;", facility_count, "point facilities; sample:", ascii(sample))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    verify(parser.parse_args().directory)
