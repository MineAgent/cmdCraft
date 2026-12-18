#!/usr/bin/env python3
"""Generate a version-specific vanilla recipe table.

The file is bundled with the mod so that `craft` can still find vanilla recipes when the
client recipe book has not unlocked them.  The output is checked in, so building the mod
does not need Python; rerun this script only when updating the Minecraft version or the
vanilla recipe data.

Usage:
    python3 tools/generate_vanilla_recipes.py <minecraft-client.jar> <minecraft-version> [output.json]

The Minecraft client jar (in a Loom workspace it can be found under
~/.gradle/caches/neoformruntime/artifacts/minecraft_<version>_client.jar) contains the
vanilla recipe JSONs under data/minecraft/recipe/.

Generate one table per supported Minecraft version, for example:

    python3 tools/generate_vanilla_recipes.py .../minecraft_26.2_client.jar 26.2
    python3 tools/generate_vanilla_recipes.py .../minecraft_26.3_client.jar 26.3

The mod selects the table matching the running game version and never combines the two.
"""
from __future__ import annotations

import json
import os
import pathlib
import sys
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
DEFAULT_OUTPUT_DIR = ROOT / "src" / "main" / "resources" / "assets" / "craftcmd"
PREFIX = "data/minecraft/recipe/"

KEEP_TYPES = {
    "minecraft:crafting_shaped": "shaped",
    "minecraft:crafting_shapeless": "shapeless",
}


def normalize_ingredient(value):
    if isinstance(value, str):
        return [value]
    if isinstance(value, list) and value and all(isinstance(item, str) for item in value):
        return list(value)
    return None


def convert(recipe: dict) -> dict | None:
    kind = KEEP_TYPES.get(recipe.get("type"))
    if kind is None:
        return None

    result = recipe.get("result")
    if not isinstance(result, dict):
        return None
    if "components" in result:
        # Component-carrying results (currently only suspicious stew) cannot be expressed
        # by a plain item id; leave them to the recipe book path.
        return None
    result_id = result.get("id")
    if not isinstance(result_id, str):
        return None
    count = result.get("count", 1)
    if not isinstance(count, int) or count < 1:
        return None

    entry = {"type": kind}

    if kind == "shaped":
        pattern = recipe.get("pattern")
        key = recipe.get("key")
        if not isinstance(pattern, list) or not pattern or not isinstance(key, dict):
            return None
        if not all(isinstance(row, str) for row in pattern):
            return None
        width = len(pattern[0])
        if width == 0 or any(len(row) != width for row in pattern):
            return None

        normalized_key = {}
        for symbol, value in key.items():
            if not isinstance(symbol, str) or len(symbol) != 1:
                return None
            ingredient = normalize_ingredient(value)
            if ingredient is None:
                return None
            normalized_key[symbol] = ingredient

        used = {char for row in pattern for char in row if char != " "}
        if not used.issubset(normalized_key):
            return None

        entry["pattern"] = pattern
        entry["key"] = normalized_key
    else:
        ingredients = recipe.get("ingredients")
        if not isinstance(ingredients, list) or not ingredients:
            return None
        normalized = []
        for value in ingredients:
            ingredient = normalize_ingredient(value)
            if ingredient is None:
                return None
            normalized.append(ingredient)
        entry["ingredients"] = normalized

    entry["result"] = result_id
    entry["count"] = count
    return entry


def main() -> int:
    if len(sys.argv) not in (3, 4):
        print(__doc__.strip(), file=sys.stderr)
        return 2

    jar_path = pathlib.Path(sys.argv[1])
    version = sys.argv[2]
    if not version or "/" in version or "\\" in version:
        print(f"invalid Minecraft version: {version!r}", file=sys.stderr)
        return 2
    output = (
        pathlib.Path(sys.argv[3])
        if len(sys.argv) == 4
        else DEFAULT_OUTPUT_DIR / f"vanilla_recipes-{version}.json"
    )

    recipes = []
    skipped = 0
    with zipfile.ZipFile(jar_path) as jar:
        for name in sorted(jar.namelist()):
            if not (name.startswith(PREFIX) and name.endswith(".json")):
                continue
            recipe_id = "minecraft:" + name[len(PREFIX):-len(".json")]
            recipe = json.loads(jar.read(name))
            entry = convert(recipe)
            if entry is None:
                skipped += 1
                continue
            entry = {"id": recipe_id, **entry}
            recipes.append(entry)

    if not recipes:
        print(f"no supported recipes found in {jar_path}", file=sys.stderr)
        return 1

    recipes.sort(key=lambda entry: entry["id"])
    lines = [
        "{",
        f'\t"minecraft": {json.dumps(version)},',
        '\t"recipes": [',
    ]
    for index, entry in enumerate(recipes):
        comma = "," if index + 1 < len(recipes) else ""
        lines.append("\t\t" + json.dumps(entry, ensure_ascii=False, separators=(",", ":")) + comma)
    lines.extend(["\t]", "}", ""])

    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text("\n".join(lines), encoding="utf-8")
    print(f"wrote {len(recipes)} recipes ({skipped} unsupported skipped) to {output}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
