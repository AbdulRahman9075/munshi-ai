"""Prepare candidate corrective data; never train, replace weights, or edit source data.

Authored synthetic labels require native-speaker review before a release claim.
All original training/validation records are retained byte-for-byte as prefixes.
"""
import argparse
import hashlib
import json
import random
import re
import unicodedata
from collections import Counter
from pathlib import Path

import jsonschema


def dump(value):
    return json.dumps(value, ensure_ascii=False, allow_nan=False, separators=(",", ":"))


def read(path):
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def query_key(query):
    return re.sub(r"\s+", " ", unicodedata.normalize("NFKC", query)).strip().casefold()


def call(name, **arguments):
    return {"name": name, "arguments": arguments}


def envelope(calls=None, drafts=None, issues=None):
    return {"schema_version": "4.0", "status": "clarify" if drafts else "preview",
            "calls": calls or [], "draft_calls": drafts or [], "issues": issues or [],
            "reason": "needs_clarification" if drafts else "none"}


def rejection(reason):
    return {"schema_version": "4.0", "status": "reject", "calls": [],
            "draft_calls": [], "issues": [], "reason": reason}


def candidates(split, seed):
    rng = random.Random(seed)
    names = ["Kamran", "Nadia", "Faisal", "Saima", "Uzma", "Waseem"] if split == "train" else ["Yasir", "Humaira", "Areeba", "Arshad"]
    products = ["cheeni", "chawal", "atta", "daal masoor"] if split == "train" else ["namak", "daal chana"]
    eggs = ["ande", "andey", "anday"]
    words = {1: "aik", 2: "do", 3: "teen", 4: "chaar", 5: "paanch", 6: "chhe", 7: "saat", 8: "aath", 9: "nau", 10: "das", 11: "gyarah", 12: "barah"}
    # Different sentence forms and names across supplementary train/validation.
    sale_end = "cash sale record karo" if split == "train" else "cash wali sale ledger mein darj karo"
    for _ in range(768 if split == "train" else 192):
        customer, product, egg = rng.choice(names), rng.choice(products), rng.choice(eggs)
        quantity = rng.randint(1, 12)
        number = rng.choice([str(quantity), words[quantity]])
        fraction, fraction_text = rng.choice([(0.5, "adha"), (2.5, "dhai")])
        rate, amount = rng.choice([25, 35, 40, 55, 70]), rng.choice([300, 450, 500, 650, 800])
        items = [{"product": egg, "quantity": quantity, "unit": "darjan"},
                 {"product": product, "quantity": fraction, "unit": "kilo"}]
        basket = call("make_sale", customer=customer, items=items, payment={"mode": "cash"})
        query = (f"{customer} ko {number} darjan {egg} aur {fraction_text} kilo {product}; {sale_end}" if split == "train"
                 else f"{number} darjan {egg}, {fraction_text} kilo {product}, customer {customer}; {sale_end}")
        yield "basket_quantity", query, {}, envelope(calls=[basket])

        # Explicit amount is a source fact, never inferred quantity or unit rate.
        count_item = {"product": egg, "quantity": quantity, "unit": egg}
        query = (f"{number} {egg} {rate} rupay fi anda cash sale record karo" if split == "train"
                 else f"cash sale darj karo: {number} {egg}, har anda {rate} rupay")
        yield "unit_selling_rate", query, {}, envelope(calls=[call("make_sale", items=[{**count_item, "sellPrice": rate}], payment={"mode": "cash"})])
        query = (f"{number} {egg} line total {amount} rupay cash sale record karo" if split == "train"
                 else f"{number} {egg} ki cash sale likho, poori line {amount} rupay ki")
        yield "line_amount", query, {}, envelope(calls=[call("make_sale", items=[{**count_item, "line_total": amount}], payment={"mode": "cash"})])

        paid = rng.choice([100, 150, 200])
        credit = amount - paid
        query = (f"{customer} ko {number} darjan {egg} total {amount}, {paid} cash aur {credit} udhaar, sale record karo" if split == "train"
                 else f"{customer} ki sale likho: {number} darjan {egg}; kul {amount} rupay, abhi {paid} cash, baqi {credit} udhaar")
        yield "mixed_payment", query, {}, envelope(calls=[call("make_sale", customer=customer, items=[items[0]], total_amount=amount, payment={"mode": "mixed", "paid_amount": paid, "credit_amount": credit})])

        # Completed event is not recording authorization. No guessed cash mode.
        query = (f"{number} darjan {egg} aur {fraction_text} kilo {product} bechi" if split == "train"
                 else f"{number} darjan {egg} ke saath {fraction_text} kilo {product} bhi becha tha")
        issues = [{"call_index": 0, "path": "/arguments/payment/mode", "reason": "missing"},
                  {"call_index": 0, "path": "/arguments", "reason": "confirmation_required"}]
        yield "missing_payment_and_authorization", query, {}, envelope(drafts=[call("make_sale", items=items)], issues=issues)

        query = (f"{customer} ko {number} kilo {product} udhaar do aur uska balance batao" if split == "train"
                 else f"{customer} ko {number} kilo {product} credit par de do, phir isi customer ka balance dikhao")
        yield "legacy_sale_then_balance", query, {}, envelope(calls=[call("make_sale", customer=customer, items=[{"product": product, "quantity": quantity, "unit": "kilo"}], payment={"mode": "credit"}), call("check_balance", customer=customer)])
        query = (f"{number} kilo {product} stock mein add karo" if split == "train"
                 else f"inventory mein {product} ka stock {number} kilo barhao")
        yield "stock_quantity", query, {}, envelope(calls=[call("add_stock", product=product, quantity=quantity, unit="kilo")])

        missing_mode = [{"call_index": 0, "path": "/arguments/payment/mode", "reason": "missing"}]
        query = (f"{customer} ko {number} kilo {product} do" if split == "train"
                 else f"{customer} ke liye {number} kilo {product} ki sale likho")
        draft = call("make_sale", customer=customer, items=[{"product": product, "quantity": quantity, "unit": "kilo"}])
        yield "imperative_missing_payment", query, {}, envelope(drafts=[draft], issues=missing_mode)
        query = (f"Sell {quantity} kg {product} to {customer}" if split == "train"
                 else f"Record a sale to {customer} for {quantity} kg of {product}")
        draft = call("make_sale", customer=customer, items=[{"product": product, "quantity": quantity, "unit": "kg"}])
        yield "english_missing_payment", query, {}, envelope(drafts=[draft], issues=missing_mode)
        query = (f"{number} darjan {egg} becho" if split == "train"
                 else f"{number} darjan {egg} ki sale darj karo")
        yield "dozen_missing_payment", query, {}, envelope(drafts=[call("make_sale", items=[items[0]])], issues=missing_mode)
        query = (f"{fraction_text} kilo {product} do" if split == "train"
                 else f"please {fraction_text} kilo {product} ki sale likho")
        yield "fraction_missing_payment", query, {}, envelope(drafts=[call("make_sale", items=[{"product": product, "quantity": fraction, "unit": "kilo"}])], issues=missing_mode)
        query = (f"Restock {quantity} kg {product}" if split == "train"
                 else f"Increase inventory of {product} by {quantity} kg")
        yield "english_stock_quantity", query, {}, envelope(calls=[call("add_stock", product=product, quantity=quantity, unit="kg")])

        other = names[(names.index(customer) + 1) % len(names)]
        query = (f"{customer} ko {number} kilo {product} cash sale record mat karo, sirf {other} ka balance batao" if split == "train"
                 else f"{customer} ki {number} kilo {product} wali cash sale nahi likhni; {other} ka khata dikhao")
        yield "negated_sale_positive_balance", query, {}, envelope(calls=[call("check_balance", customer=other)])
        query = (f"Salam, {product} ka stock batao" if split == "train"
                 else f"Hello, please show remaining stock of {product}")
        yield "greeting_with_action", query, {}, envelope(calls=[call("check_stock", product=product)])

        # Match the app's actual structured clarification context. The original
        # corpus had no pending_request examples, so bare follow-ups were ungrounded.
        pending_sale = call("make_sale", customer=customer,
                            items=[{"product": product, "quantity": quantity, "unit": "kilo"}])
        pending = envelope(drafts=[pending_sale], issues=missing_mode)
        context = {"session_id": "current", "undo_available": False, "pending_request": pending}
        query = "cash likh lo" if split == "train" else "please record this pending bill as cash"
        yield "followup_cash", query, context, envelope(calls=[call("make_sale", **pending_sale["arguments"], payment={"mode": "cash"})])
        query = "udhaar par likh do" if split == "train" else "put that pending sale on credit"
        yield "followup_credit", query, context, envelope(calls=[call("make_sale", **pending_sale["arguments"], payment={"mode": "credit"})])
        confirmation = [{"call_index": 0, "path": "/arguments", "reason": "confirmation_required"}]
        context = {"session_id": "current", "undo_available": False,
                   "pending_request": envelope(drafts=[basket], issues=confirmation)}
        query = "haan sale record karo" if split == "train" else "yes, record the sale from that draft"
        yield "followup_confirmation", query, context, envelope(calls=[basket])
        context = {"session_id": "current", "undo_available": False,
                   "pending_request": envelope(drafts=[call("make_sale", items=items)],
                                               issues=missing_mode + confirmation)}
        query = "cash" if split == "train" else "payment cash hai"
        yield "followup_mode_without_authorization", query, context, envelope(
            drafts=[call("make_sale", items=items, payment={"mode": "cash"})], issues=confirmation)

    undo_phrases = (["Undo the last change from this assistant session",
                     "Roll back my most recent assistant action",
                     "Isi assistant session ka aakhri kaam undo karo",
                     "Jo change abhi assistant ne kiya tha use palat do",
                     "Reverse only the latest eligible write in this session",
                     "Cancel the last eligible change made through this assistant"] if split == "train" else
                    ["Please undo the most recent change made here in the assistant",
                     "Is session mein assistant ka sab se aakhri change palat dein",
                     "Restore the state before the latest eligible assistant write"])
    for query in undo_phrases:
        # The same words have different outcomes depending on trusted context.
        # No synthetic receipt IDs or customer arguments are ever invented.
        for state, context in [
            ("available", {"session_id": "current", "undo_available": True}),
            ("unavailable", {"session_id": "current", "undo_available": False}),
            ("missing_context", {}),
            ("stale", {"session_id": "old", "current_session_id": "current", "undo_available": True}),
        ]:
            proposed = call("undo_last")
            output = (envelope(calls=[proposed]) if state == "available" else
                      envelope(drafts=[proposed], issues=[{"call_index": 0, "path": "/arguments", "reason": "unavailable_context"}]))
            yield "undo_" + state, query, context, output

    greetings = (["Assalam o alaikum, munshi bhai", "Hello munshi", "Salam, kaise hain aap?",
                  "Good morning, shop assistant"] if split == "train" else
                 ["AoA munshi sahib", "Hi there assistant", "Salam dost, sab theek hai?"])
    for query in greetings:
        yield "greeting_without_action", query, {}, rejection("out_of_domain")


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--source", type=Path, required=True, help="Frozen v4 run data directory")
    ap.add_argument("--output", type=Path, required=True, help="New empty directory only")
    ap.add_argument("--seed", type=int, default=20261112)
    args = ap.parse_args()
    root = Path(__file__).resolve().parents[2]
    if args.output.exists():
        raise ValueError("Output already exists; original or previous data will not be overwritten")
    schema_path = root / "app/src/main/assets/slm/v4.schema.json"
    validator = jsonschema.Draft202012Validator(json.loads(schema_path.read_text(encoding="utf-8")))
    frozen = {name: read(args.source / (name + ".jsonl")) for name in ["train", "validation", "test_iid", "test_ood", "test_templates", "test_challenge"]}
    original_hashes = {name: sha(args.source / (name + ".jsonl")) for name in frozen}
    forbidden = {query_key(row["query"]) for rows in frozen.values() for row in rows}
    additions, counts = {}, {}
    for split in ["train", "validation"]:
        seen, records, families = set(), [], Counter()
        for family, query, context, output in candidates(split, args.seed + (split == "validation")):
            normalized_query = query_key(query)
            key = (normalized_query, json.dumps(context, sort_keys=True, ensure_ascii=False))
            if normalized_query in forbidden or key in seen:
                continue
            validator.validate(output)
            seen.add(key)
            ident = hashlib.sha256(dump([query, context, output]).encode()).hexdigest()[:20]
            records.append({"id": "corrective/" + ident, "query": query, "context": context, "output": output,
                            "metadata": {"family": "corrective_" + family,
                                         "template_id": "corrective/" + family + "/" + split + "/v1",
                                         "language": "unverified_roman_urdu_or_english", "provenance": "authored_synthetic",
                                         "review_status": "requires_native_speaker_review", "split": split}})
            families[family] += 1
        forbidden.update(query for query, _context in seen)
        additions[split], counts[split] = records, dict(families)
    if any(not rows for rows in additions.values()):
        raise ValueError("Empty corrective split")
    args.output.mkdir(parents=True)
    for split, records in additions.items():
        original = (args.source / (split + ".jsonl")).read_bytes()
        if original and not original.endswith(b"\n"):
            raise ValueError("Frozen source is missing its final newline")
        suffix = "".join(dump(r) + "\n" for r in records).encode("utf-8")
        (args.output / (split + ".jsonl")).write_bytes(original + suffix)
        if not (args.output / (split + ".jsonl")).read_bytes().startswith(original):
            raise ValueError("Original records were not retained exactly: " + split)
    # Preserve every frozen evaluation split exactly; none becomes training data.
    for split in ["test_iid", "test_ood", "test_templates", "test_challenge"]:
        (args.output / (split + ".jsonl")).write_bytes((args.source / (split + ".jsonl")).read_bytes())
    if original_hashes != {name: sha(args.source / (name + ".jsonl")) for name in frozen}:
        raise ValueError("Frozen source changed during preparation")
    manifest = {"status": "candidate_data_not_release_ready", "seed": args.seed,
                "source": str(args.source.resolve()), "original_sha256": original_hashes,
                "schema_sha256": sha(schema_path), "generator_sha256": sha(Path(__file__)),
                "original_rows": {name: len(rows) for name, rows in frozen.items()},
                "added_rows": {name: len(rows) for name, rows in additions.items()}, "added_families": counts,
                "files": {p.name: sha(p) for p in args.output.glob("*.jsonl")},
                "limitations": ["Schema validation is not independent semantic verification.",
                                "Synthetic labels require native-speaker review.",
                                "Inspected old evaluation sets are development evidence, not untouched release gold.",
                                "No training was launched and no model weights changed."]}
    (args.output / "correction-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
