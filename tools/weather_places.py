"""Rebuild the offline name index from the GeoNames cities5000.zip public dump (CC BY 4.0)."""
from pathlib import Path
import struct
import sys
import zipfile

output = Path(__file__).resolve().parents[1] / "app/src/main/assets/weather-places.bin"
output.parent.mkdir(parents=True, exist_ok=True)
places = []
with zipfile.ZipFile(sys.argv[1]) as archive:
    for row in archive.open("cities5000.txt"):
        fields = row.decode("utf-8").split("\t")
        # Exclude districts of cities, historical/abandoned settlements and parts of places.
        if fields[6] != "P" or fields[7] not in {"PPL", "PPLA", "PPLA2", "PPLA3", "PPLA4", "PPLC", "PPLG"}:
            continue
        name = " ".join(fields[1].split()).encode()
        if 0 < len(name) < 256:
            places.append((round(float(fields[4]) * 100), round(float(fields[5]) * 100), name))

assert 20000 < len(places) < 150000
with output.open("wb") as stream:
    stream.write(struct.pack(">I", len(places)))
    for lat, lon, name in sorted(places):
        stream.write(struct.pack(">hhB", lat, lon, len(name)))
        stream.write(name)
print(len(places), "places")
