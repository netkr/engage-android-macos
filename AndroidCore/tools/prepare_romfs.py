"""Build an Android host's Horizon RomFS from the local PC port's flat archive."""
import argparse
from array import array
from contextlib import nullcontext
import hashlib
import json
from pathlib import Path
import struct
import tempfile
import os

NONE = 0xffffffff


def align(n, a):
    return (n + a - 1) & -a


def buckets(n):
    if n < 19:
        return max(3, n | 1)
    while any(n % x == 0 for x in (2, 3, 5, 7, 11, 13, 17)):
        n += 1
    return n


def name_hash(parent, name):
    h = parent ^ 123456789
    for b in name:
        h = (((h >> 5) | (h << 27)) & 0xffffffff) ^ b
    return h


def serialize(index, source, output):
    entries = sorted(index["files"], key=lambda e: (e["offset"], e["size"]))
    dirs = bytearray(24)
    files = bytearray()
    # Each directory remembers the heads of its two sibling lists.
    paths = {"": (0, b"", 0)}
    children = {0: [NONE, NONE]}
    file_keys = []
    copies = []
    source_pos = image_pos = 0
    names = set()
    for e in entries:
        path, length = e["path"], e["size"]
        if path in names or path.startswith("/") or "\\" in path or any(x in ("", ".", "..") for x in path.split("/")):
            raise ValueError(f"Invalid or duplicate archive entry: {path}")
        names.add(path)
        if length < 0 or e["offset"] != source_pos:
            raise ValueError(f"Non-contiguous PC source archive at {path}")
        source_pos += length
        parts = path.split("/")
        parent_path, parent = "", 0
        for part in parts[:-1]:
            parent_path += "/" + part
            if parent_path not in paths:
                name = part.encode("utf-8")
                new = len(dirs)
                paths[parent_path] = (new, name, parent)
                dirs.extend(struct.pack("<6I", parent, children[parent][0], NONE, NONE, NONE, len(name)))
                dirs.extend(name.ljust(align(len(name), 4), b"\0"))
                children[parent][0] = new
                children[new] = [NONE, NONE]
            parent = paths[parent_path][0]
        name = parts[-1].encode("utf-8")
        new = len(files)
        next_data = align(image_pos, 16)
        files.extend(struct.pack("<IIQQII", parent, children[parent][1], next_data, length, NONE, len(name)))
        files.extend(name.ljust(align(len(name), 4), b"\0"))
        children[parent][1] = new
        file_keys.append((new, name, parent))
        copies.append((next_data - image_pos, length))
        image_pos = next_data + length
    if source_pos != index["romfs_size"] or source_pos != source.stat().st_size:
        raise ValueError("Game archive size differs from its file index")
    for off, (sub, firstfile) in children.items():
        struct.pack_into("<II", dirs, off+8, sub, firstfile)
    for pos, val in ((0, 0), (4, NONE)):
        struct.pack_into("<I", dirs, pos, val)

    def table(keys, meta, link):
        chain = array("I", [NONE]) * buckets(len(keys))
        for offset, name, parent in keys:
            k = name_hash(parent, name) % len(chain)
            struct.pack_into("<I", meta, offset + link, chain[k])
            chain[k] = offset
        if struct.pack("=I", 1) != struct.pack("<I", 1):
            chain.byteswap()
        return chain.tobytes()

    dh, fh = table(paths.values(), dirs, 16), table(file_keys, files, 24)
    pos = 80
    hdr = [pos]
    for blob in (dh, dirs, fh, files):
        hdr += [pos, len(blob)]
        pos += len(blob)
    data = align(pos, 4096)
    digest = hashlib.sha256()
    # A caller writing a larger container can stream the image into its open output.
    target = nullcontext(output) if hasattr(output, "write") else output.open("wb", buffering=4 << 20)
    with source.open("rb", buffering=4 << 20) as src, target as dst:
        dst.write(struct.pack("<10Q", *hdr, data))
        for part in (dh, dirs, fh, files):
            dst.write(part)
        dst.write(bytes(data-pos))
        for padding, remaining in copies:
            dst.write(bytes(padding))
            while remaining:
                block = src.read(min(remaining, 4 << 20))
                if not block:
                    raise EOFError("Incomplete PC game archive")
                digest.update(block)
                dst.write(block)
                remaining -= len(block)
    if digest.hexdigest() != index["romfs_sha256"]:
        raise ValueError("Source archive SHA-256 differs from the PC installation index")
    return len(entries), len(paths)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pc_romfs", type=Path)
    parser.add_argument("output", type=Path)
    a = parser.parse_args()
    if a.output.exists():
        parser.error("Destination exists; use a new filename")
    a.output.parent.mkdir(exist_ok=True, parents=True)
    with tempfile.NamedTemporaryFile(dir=a.output.parent, suffix=".part", delete=False) as temp:
        pending = Path(temp.name)
    try:
        count, folders = serialize(json.loads((a.pc_romfs / "index.json").read_bytes()), a.pc_romfs / "romfs.bin", pending)
        os.rename(pending, a.output)
        print(f"{count} files, {folders} directories, {a.output.stat().st_size} bytes; PC source SHA-256 verified.")
    finally:
        pending.unlink(missing_ok=True)
