"""Compact an already packaged pilot for repeatable *same-snapshot* access-rule rebuilds."""
import argparse
import gzip
import json
from pathlib import Path
import osmium


def compact(pbf, packages, output):
    manifest = json.loads((packages / "manifest.json").read_bytes())
    nodes, ways = set(), set()
    for digest in {entry[0] for entry in manifest["cells"].values()}:
        cell = json.loads(gzip.decompress((packages / (digest + ".bin")).read_bytes()))
        nodes.update(map(int, cell["n"]))
        nodes.update(p[0] for p in cell["p"])
        ways.update(e[2] for e in cell["e"])
    with osmium.io.Reader(str(pbf)) as reader:
        header = reader.header()
    if header.get("osmosis_replication_timestamp") != manifest["observed"]:
        raise ValueError("Package and extract must come from the same snapshot")
    with osmium.SimpleWriter(str(output), header=header) as writer:
        # libosmium filters before crossing into Python. Keep the original source IDs and tags.
        for entity_type, ids in [(osmium.osm.NODE, nodes), (osmium.osm.WAY, ways)]:
            for obj in osmium.FileProcessor(str(pbf), entity_type).with_filter(osmium.filter.IdFilter(ids)):
                writer.add(obj)
        for rel in osmium.FileProcessor(str(pbf), osmium.osm.RELATION):
            if rel.tags.get("type", "").startswith("restriction") and any(m.type == "w" and m.ref in ways for m in rel.members):
                writer.add_relation(rel)
    print("Compacted source features:", len(nodes), "nodes and", len(ways), "ways")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    for arg in ["pbf", "packages", "output"]:
        p.add_argument(arg,type=Path)
    args = p.parse_args()
    compact(args.pbf,args.packages,args.output)
