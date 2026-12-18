"""Offline municipal boundaries. Obra derivada de BDLJE CC-BY 4.0 ign.es.

Python 3 + Shapely 2. Run with a separate download directory outside the repo.
Pass --download to retrieve the nationwide dataset from the IGN in GeoJSON pages.
"""
import argparse
import json
from pathlib import Path
import struct
from urllib.request import urlopen
from shapely.geometry import shape

API = "https://api-features.ign.es/collections/administrativeunit/items"
output = Path(__file__).resolve().parents[1] / "app/src/main/assets/weather-municipalities.bin"


def pages(folder, download):
    offset = 0
    while True:
        path = folder / f"{offset:05}.json"
        if download and not path.exists():
            folder.mkdir(parents=True, exist_ok=True)
            with urlopen(f"{API}?nationallevelname=Municipio&limit=100&offset={offset}&f=json", timeout=60) as response:
                page = response.read()
            json.loads(page)
            path.write_bytes(page)
        data = json.loads(path.read_bytes())
        assert data["numberReturned"] == len(data["features"]) > 0
        yield from data["features"]
        offset += data["numberReturned"]
        if offset == data["numberMatched"]:
            return


def encode(polygon, name):
    # Store only outlines and names. Each vertex is relative to the bounding box.
    rings = [[(round(x * 10000), round(y * 10000)) for x, y, *_ in ring.coords]
             for ring in [polygon.exterior, *polygon.interiors]]
    west, south = map(min, zip(*rings[0]))
    east, north = map(max, zip(*rings[0]))
    body = bytearray(struct.pack(">B", len(name)) + name + struct.pack(">H", len(rings)))
    for ring in rings:
        body.extend(struct.pack(">I", len(ring)))
        for x, y in ring:
            body.extend(struct.pack(">HH", x - west, y - south))
    return struct.pack(">iiiiI", south, north, west, east, len(body)) + body


def build(features):
    records = []
    seen = set()
    for feature in features:
        props = feature["properties"]
        assert props["country"] == "ES" and props["nationallevelname"] == "Municipio"
        assert feature["id"] not in seen
        seen.add(feature["id"])
        name = " ".join(props["nameunit"].split()).encode()
        geom = shape(feature["geometry"]).simplify(0.00025, preserve_topology=True)
        for part in geom.geoms if geom.geom_type == "MultiPolygon" else [geom]:
            assert part.geom_type == "Polygon" and not part.is_empty and 0 < len(name) < 256
            records.append(encode(part, name))
    assert 8000 < len(seen) < 9000
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("wb") as stream:
        stream.write(struct.pack(">I", len(records)))
        for record in sorted(records):
            stream.write(record)
    print(len(seen), "units,", len(records), "polygons,", output.stat().st_size, "bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("--download", action="store_true")
    args = parser.parse_args()
    build(pages(args.folder, args.download))
