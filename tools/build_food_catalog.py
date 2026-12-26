#!/usr/bin/env python3
"""Generate the bundled Chinese reference catalog from USDA SR28 ABBREV.txt."""

import sys
import zipfile
from decimal import Decimal, ROUND_HALF_UP
from pathlib import Path


def main(archive):
    root = Path(__file__).resolve().parent.parent
    with zipfile.ZipFile(archive) as source:
        records = source.read("ABBREV.txt").decode("latin1").splitlines()
    energy = {}
    for record in records:
        number, _, _, kcal, *_ = record.split("^")
        if kcal:
            energy[number.strip("~")] = Decimal(kcal)

    selected = root / "tools/food-selection.tsv"
    output = root / "app/src/main/assets/foods.tsv"
    rows = []
    for selection in selected.read_text(encoding="utf-8").splitlines():
        if not selection or selection.startswith("#"):
            continue
        name, group, aliases, portion, grams, source = selection.split("|")
        if ";" in source:
            yield_grams, ingredients = source.split(";")
            kcal = sum(energy[number] * Decimal(weight)
                       for number, weight in (item.split(":") for item in ingredients.split(",")))
            kcal /= Decimal(yield_grams)
        else:
            kcal = energy[source]
        rounded = str(kcal.quantize(Decimal("1"), rounding=ROUND_HALF_UP))
        rows.append("\t".join((name, group, aliases, portion, grams, rounded, source)))
    output.write_text("\n".join(rows) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(sys.argv[1])
