"""Locate the toolchain and game installation outside the source checkout."""
import os
from pathlib import Path


def dependency_root():
    project = Path(__file__).resolve().parents[2]
    setting = os.environ.get("ENGAGE_LOCAL_WORKSPACE")
    local = project / ".local-workspace"
    if not setting and local.is_file():
        setting = local.read_text(encoding="utf-8-sig").strip()
    return (project / setting).resolve() if setting else project
