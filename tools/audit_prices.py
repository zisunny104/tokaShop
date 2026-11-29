"""Audit or cap shop payouts against a specific Nukkit JAR, with tax set to zero.

The integer potential bounds the value of every reachable inventory. Buying
cannot increase it beyond the money spent, recipes cannot increase it, and
selling cannot pay more than it. Using per-piece bounds covers partial packs.
"""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
from zipfile import ZipFile

SCALE = 1_000_000
ENDINGS = (0, 3, 7, 9)
STATIONS = {"crafting_table", "stonecutter", "furnace", "blast_furnace",
            "smoker", "campfire", "soul_campfire", "smithing_table", "cartography_table"}


def name(identifier):
    return identifier.removeprefix("minecraft:")


def rules_for(jar):
    with ZipFile(jar) as archive:
        data = json.loads(archive.read("recipes.json"))
        tags = json.loads(archive.read("item_tags.json"))
        known = {name(entry["name"]) for entry in json.loads(archive.read("runtime_item_states.json"))}
        known.update(name(entry["id"]) for entry in json.loads(archive.read("creative_items.json"))["items"])

    tags.setdefault("minecraft:mushrooms_for_stew", ["minecraft:brown_mushroom", "minecraft:red_mushroom"])

    def ingredient(entry):
        if entry["type"] == "item_tag":
            return tuple(name(i) for i in tags[entry["itemTag"]])
        if entry["type"] != "default":
            raise ValueError(f"Unsupported ingredient: {entry}")
        return (name(entry["id"]),)

    for recipe in data["recipes"]:
        kind = recipe["type"]
        if kind in (4, 9) or recipe.get("block") == "deprecated":
            continue  # Special recipes and trims need separate rules.
        if kind not in (0, 1, 5, 8) or recipe.get("block") not in STATIONS:
            raise ValueError(f"Unsupported recipe: {recipe}")
        entries = (recipe["input"][symbol] for row in recipe["shape"] for symbol in row if symbol != " ") if kind == 1 else (
            recipe["input"].values() if kind == 8 else recipe["input"])
        inputs = [(ingredient(entry), entry.get("count", 1)) for entry in entries]
        outputs = recipe["output"]
        if isinstance(outputs, dict):
            outputs = [outputs]
        yield recipe.get("id", recipe["block"]), inputs, outputs_of(outputs)

    for mix in data["potionMixes"] + data["containerMixes"]:
        yield "brewing", [((name(mix["inputId"]),), 1), ((name(mix["reagentId"]),), 1)], {name(mix["outputId"]): 1}

    for item in sorted(known):
        if item.endswith("_concrete_powder"):
            yield "concrete hardening", [((item,), 1)], {item.removesuffix("_powder"): 1}
        if item.startswith("stripped_") and item.removeprefix("stripped_") in known:
            yield "strip wood", [((item.removeprefix("stripped_"),), 1)], {item: 1}
        if item.startswith("waxed_") and item.removeprefix("waxed_") in known:
            yield "remove wax", [((item,), 1)], {item.removeprefix("waxed_"): 1}
        for before, after in (("", "exposed_"), ("exposed_", "weathered_"), ("weathered_", "oxidized_")):
            if item.startswith(after) and (base := before + item.removeprefix(after)) in known:
                yield "copper oxidation", [((base,), 1)], {item: 1}
                yield "scrape copper", [((item,), 1)], {base: 1}
    for item, result, count in (("bookshelf", "book", 3), ("clay", "clay_ball", 4),
                                ("glowstone", "glowstone_dust", 4), ("snow_block", "snowball", 4),
                                ("melon_block", "melon_slice", 9), ("gravel", "flint", 1),
                                ("pumpkin", "pumpkin_seeds", 4)):
        yield "break or shear", [((item,), 1)], {result: count}


def outputs_of(entries):
    counts = Counter()
    for entry in entries:
        counts[name(entry["id"])] += entry.get("count", 1)
    return counts


def alias_rules(probe):
    identities = defaultdict(set)
    for line in probe.read_text(encoding="utf-8").splitlines():
        if line.startswith("SHOP_ITEM\t"):
            _, identifier, _, identity, _ = line.split("\t")
            identities[identity].add(name(identifier))
    for aliases in identities.values():
        canonical, *others = sorted(aliases)
        for alias in others:
            yield "core item alias", [((canonical,), 1)], {alias: 1}
            yield "core item alias", [((alias,), 1)], {canonical: 1}


def allowed(inputs, values):
    total = 0
    for choices, count in inputs:
        costs = [values[item] for item in choices if item in values]
        if not costs:
            return None
        total += min(costs) * count
    return total


def audit(items, rules, cap):
    values = {}
    reason = {}
    for item in items:
        if item["buy"] > 0:
            identifier = item["id"]
            cost = item["buy"] * SCALE // item["pack"]
            if identifier not in values or cost < values[identifier]:
                values[identifier] = cost
                reason[identifier] = "shop purchase"

    for _ in range(512):
        changed = False
        for label, inputs, outputs in rules:
            cost = allowed(inputs, values)
            if cost is None:
                continue
            known_value = sum(values.get(item, 0) * count for item, count in outputs.items())
            missing = [item for item in outputs if item not in values]
            if known_value > cost:
                for item in outputs.keys() - set(missing):
                    values[item] = values[item] * cost // known_value
                    reason[item] = label
                changed = True
            if missing:
                remaining = cost - sum(values.get(item, 0) * count for item, count in outputs.items())
                value = remaining // sum(outputs[item] for item in missing)
                for item in missing:
                    values[item] = value
                    reason[item] = label
                changed = True
        if not changed:
            break
    else:
        raise ValueError("Recipe value constraints did not converge")

    checked = 0
    for label, inputs, outputs in rules:
        cost = allowed(inputs, values)
        if cost is not None:
            checked += 1
            assert sum(values[item] * count for item, count in outputs.items()) <= cost, label

    changes = []
    for item in items:
        identifier = item["id"]
        if item["sell"] <= 0 or identifier not in values:
            continue
        limit = values[identifier] * item["pack"] // SCALE
        if item["sell"] > limit:
            safe = limit
            while safe > 0 and safe % 10 not in ENDINGS:
                safe -= 1
            safe = safe or -1
            changes.append((item["key"], identifier, item["sell"], safe, reason[identifier]))
            if cap:
                item["sell"] = safe
    return checked, changes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("core", type=Path)
    parser.add_argument("catalogue", type=Path)
    parser.add_argument("--probe", type=Path, help="Item identity report from ShopProbe")
    parser.add_argument("--cap", action="store_true", help="Apply the safe payout caps to the catalogue")
    args = parser.parse_args()
    catalogue = json.loads(args.catalogue.read_text(encoding="utf-8"))
    rules = list(rules_for(args.core))
    if args.probe:
        rules.extend(alias_rules(args.probe))
    checked, changes = audit(catalogue["items"], rules, args.cap)
    for code, item, old, new, reason in changes:
        print(f"{code} {item} {old} -> {new} ({reason})")
    print(f"rules={len(rules)}, reachable={checked}, payouts_above_bound={len(changes)}")
    if args.cap:
        args.catalogue.write_text(json.dumps(catalogue, ensure_ascii=False, indent=0) + "\n", encoding="utf-8")
        assert not audit(catalogue["items"], rules, False)[1]
    return int(bool(changes) and not args.cap)


if __name__ == "__main__":
    raise SystemExit(main())
