"""Rebuild the two CC BY-SA 4.0 data tables. Requires only Python 3.9+."""
import csv
import gzip
import hashlib
import io
import math
from pathlib import Path
import struct
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
CACHE = ROOT / ".build-inputs"
OUT = ROOT / "shared/src/main/resources/catalog"
STAR_URL = ("astronexus/HYG-Database/c7f7f883fe678cc7680169a50ccd7dcc49b060ce/"
            "hyg/CURRENT/hygdata_v40.csv.gz")
DEEP_URL = ("mattiaverga/OpenNGC/d839b002484f4de9b3c3ead060df2bf12bc1e072/"
            "database_files/NGC.csv")


def load(name, url, checksum):
    path = CACHE / name
    if not path.exists():
        with urllib.request.urlopen("https://raw.githubusercontent.com/" + url, timeout=90) as response:
            data = response.read()
    else:
        data = path.read_bytes()
    if hashlib.sha256(data).hexdigest() != checksum:
        raise ValueError(f"Unexpected data for {name}")
    if not path.exists():
        path.write_bytes(data)
    return data


def angle(value):
    d, m, s = map(float, value.split(":"))
    return math.copysign(abs(d) + m / 60 + s / 3600, d)


def stars():
    content = load("hyg.csv.gz", STAR_URL, "8e3ff9e67445e558a759b117910850cff1b1d4d492f45f715c2ee2db3d869bac")
    with gzip.open(io.BytesIO(content), "rt", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            mag = float(row["mag"])
            if row["id"] != "0" and mag <= 12:
                yield struct.pack(">fff", 15 * float(row["ra"]), float(row["dec"]), mag)


def extended():
    content = load("NGC.csv", DEEP_URL, "e78523ee0cf278d6e6baa74ea967b2e128f5a4567912d7be56620f860b93f63c")
    accepted = {"G", "GCl", "PN", "HII", "Cl+N", "Neb", "RfN", "SNR", "EmN"}
    for row in csv.DictReader(io.StringIO(content.decode()), delimiter=";"):
        mag = row["V-Mag"] or row["B-Mag"]
        if row["Type"] not in accepted or not mag or not row["MajAx"]:
            continue
        major = float(row["MajAx"]) / 60
        minor = float(row["MinAx"] or row["MajAx"]) / 60
        if not (0 < minor <= major <= 10):
            continue
        yield struct.pack(">4sffffff", row["Type"].encode("ascii"),
                          angle(row["RA"]) * 15, angle(row["Dec"]), float(mag),
                          major, minor, math.radians(float(row["PosAng"] or 0)))


def write(filename, records):
    rows = list(records)
    # APK and JAR packagers both compress raw assets. Android strips .gz suffixes.
    with (OUT / filename).open("wb") as stream:
        stream.write(struct.pack(">I", len(rows)))
        stream.writelines(rows)
    print(filename, len(rows))


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True, parents=True)
    CACHE.mkdir(exist_ok=True)
    write("hyg.bin", stars())
    write("openngc.bin", extended())
