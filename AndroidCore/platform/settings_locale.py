"""Apply the Chinese settings catalogues to build copies of the pinned Java sources."""
import json
from pathlib import Path
import re


PLATFORM = Path(__file__).resolve().parent
PACKAGE = Path("dev/teton/somniel")
# Consume comments and character literals as whole tokens, even if they contain quotes.
JAVA_TOKENS = re.compile(r"""//[^\r\n]*|/\*.*?\*/|'(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*" """, re.DOTALL | re.VERBOSE)


def translate_file(source, name, entries):
    # This status is both a protocol value returned by CobaltInstaller and a
    # label. Only replace the display arm of the conditional.
    if name == "Sidebar.java":
        conditional = 'v.equals("installed") ? "installed"'
        if source.count(conditional) != 1:
            raise ValueError("Unsupported Cobalt status label in Sidebar.java")
        source = source.replace(conditional, 'v.equals("installed") ? "已安装"')

    literals = {json.dumps(key, ensure_ascii=False): json.dumps(value, ensure_ascii=False)
                for key, value in entries.items()}
    seen = set()

    def replace(match):
        token = match.group()
        if token in literals:
            seen.add(token)
            return literals[token]
        return token

    localized = JAVA_TOKENS.sub(replace, source)
    missing = sorted(literals.keys() - seen)
    if missing:
        raise ValueError(f"Unmatched settings strings in {name}: {', '.join(missing)}")
    return localized


def localize_settings_sources(source_root, output_root):
    sources = []
    for catalogue in ("sidebar_zh.json", "settings_helpers_zh.json"):
        translations = json.loads((PLATFORM / catalogue).read_text(encoding="utf-8"))
        for name, entries in translations.items():
            original = Path(source_root) / PACKAGE / name
            destination = Path(output_root) / PACKAGE / name
            localized = translate_file(original.read_text(encoding="utf-8"), name, entries)
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_text(localized, encoding="utf-8")
            sources.append(destination)
    return sources
