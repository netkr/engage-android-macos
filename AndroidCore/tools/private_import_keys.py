"""Select only the import keys used by the local Engage NSP reader."""
import re


def import_key_assets(prod_file, title_file=None):
    if prod_file is None:
        if title_file is not None:
            raise ValueError("请同时指定 prod.keys。")
        return {}

    product = {}
    titles = {}
    for path in (prod_file, title_file):
        if path is None:
            continue
        if path.stat().st_size > 2 << 20:
            raise ValueError("所选密钥文件过大。")
        for line in path.read_text(encoding="utf-8-sig").splitlines():
            name, sep, value = line.partition("=")
            if not sep:
                continue
            name, value = name.strip().lower(), value.strip().lower()
            if path == prod_file and (name == "header_key" or re.fullmatch(
                    r"(?:titlekek|key_area_key_(?:application|ocean|system))_[0-9a-f]{2}", name)):
                keys = product
            elif re.fullmatch(r"0100a6301214e(?:000|800)[0-9a-f]{16}", name):
                keys = titles
            else:
                continue
            length = 64 if name == "header_key" else 32
            if len(value) != length or not re.fullmatch("[0-9a-f]+", value):
                raise ValueError("密钥文件中的导入项格式有误。")
            if name in keys and keys[name] != value:
                raise ValueError("密钥文件存在互相冲突的导入项。")
            keys[name] = value
    if "header_key" not in product or not any(k.startswith(("key_area_key_", "titlekek_")) for k in product):
        raise ValueError("prod.keys 缺少读取 NSP 所需的密钥项。")

    def serialize(entries):
        return "".join(f"{name} = {entries[name]}\n" for name in sorted(entries)).encode("ascii")

    assets = {"assets/private-import/prod.keys": serialize(product)}
    if titles:
        assets["assets/private-import/title.keys"] = serialize(titles)
    return assets
