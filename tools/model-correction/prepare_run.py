"""Freeze an isolated candidate training package without starting training.

Copies the existing resumable trainer, preserves all replay/evaluation records,
and pins the exact existing merged weights. Original files are read-only inputs.
"""
import argparse
import hashlib
import json
from pathlib import Path


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--source-engine", type=Path, required=True)
    ap.add_argument("--corpus", type=Path, required=True)
    ap.add_argument("--base-model", type=Path, required=True)
    ap.add_argument("--output", type=Path, required=True)
    ap.add_argument("--run", default="research-v4-corrective-20261112")
    args = ap.parse_args()
    if Path(args.run).name != args.run or args.run in (".", ".."):
        raise ValueError("Run must be one directory name")
    output = args.output.resolve()
    staging = output.with_name(output.name + ".staging")
    if output.exists() or staging.exists():
        raise ValueError("Output/staging already exists; refusing overwrite")
    for source in (args.source_engine, args.corpus, args.base_model):
        if output.is_relative_to(source.resolve()):
            raise ValueError("Output must be outside every original input directory")
    corpus_manifest = json.loads((args.corpus / "correction-manifest.json").read_text())
    for name, expected in corpus_manifest["files"].items():
        if sha(args.corpus / name) != expected:
            raise ValueError("Candidate corpus changed: " + name)
    required = ["contract.py", "formatting.py", "common.py", "train.py", "runtime.py", "pipeline.py",
                "dataset.py", "evaluate.py", "inference.py", "numerals.py", "train_verified.py",
                "response.schema.json", "tools.json", "examples.jsonl"]
    source_bytes = {name: (args.source_engine / name).read_bytes() for name in required}
    weights = args.base_model / "model.safetensors"
    expected_weights = sha(weights)
    cfg = json.loads((args.source_engine / "config.json").read_text())
    cfg.update(run_name=args.run, seed=20261112)
    cfg["qwen"].update(base_model=str(args.base_model.resolve()), revision=None,
                        expected_base_weights_sha256=expected_weights, lr=0.00003)
    # Keep the full two epochs, rank, batches and 6144-token limit of the source run.
    if cfg["qwen"]["epochs"] != 2 or cfg["qwen"]["max_len"] != 6144:
        raise ValueError("Source training limits differ; review before preparing a run")
    common = source_bytes["common.py"].decode("utf-8").replace("\r\n", "\n")
    needle = "    revision=cfg['qwen'].get('revision')\n"
    if common.count(needle) != 1:
        raise ValueError("Unrecognized fingerprint implementation")
    common = common.replace(needle, needle + """    expected_weights=cfg['qwen'].get('expected_base_weights_sha256')
    if expected_weights:
        weight_path=Path(model)/'model.safetensors'
        actual_weights=file_hash(weight_path)
        if actual_weights!=expected_weights:raise ValueError('Base model weights changed')
        model_sources['model.safetensors']={'sha256':actual_weights,'snapshot':weight_path.parent.name}
""")
    pipeline = source_bytes["pipeline.py"].decode("utf-8").replace("\r\n", "\n")
    needle = "RUN='research-v4-20261105'"
    if pipeline.count(needle) != 1:
        raise ValueError("Unrecognized run selector")
    pipeline = pipeline.replace(needle, "RUN=" + repr(args.run))
    supplement = Path(__file__).with_name("prompt-supplement.txt").read_text(encoding="utf-8").strip()
    prompt = (args.source_engine / "system_prompt.txt").read_text(encoding="utf-8").strip() + "\n" + supplement + "\n"
    staging.mkdir(parents=True)
    for name, content in source_bytes.items():
        (staging / name).write_bytes(content)
    (staging / "common.py").write_text(common, encoding="utf-8")
    (staging / "pipeline.py").write_text(pipeline, encoding="utf-8")
    (staging / "system_prompt.txt").write_text(prompt, encoding="utf-8")
    (staging / "config.json").write_text(json.dumps(cfg, indent=2) + "\n", encoding="utf-8")
    data = staging / "data" / args.run
    data.mkdir(parents=True)
    for name in corpus_manifest["files"]:
        (data / name).write_bytes((args.corpus / name).read_bytes())
    (data / "correction-manifest.json").write_bytes((args.corpus / "correction-manifest.json").read_bytes())
    # Preserve source provenance in the frozen package; these snapshots are not entrypoints.
    for name in ["prepare.py", "prepare_run.py", "prompt-supplement.txt"]:
        (staging / ("provenance-" + name)).write_bytes(Path(__file__).with_name(name).read_bytes())
    files = {p.name: sha(p) for p in data.iterdir() if p.is_file()}
    sources = {p.name: sha(p) for p in staging.iterdir() if p.is_file()}
    manifest = {"version": "4.0-corrective", "review_status": "candidate_requires_semantic_review",
                "files": files, "sources": sources, "base_weights_sha256": expected_weights,
                "original_engine": str(args.source_engine.resolve()), "corpus": str(args.corpus.resolve()),
                "data_retention": "All original records retained; frozen evaluation splits unchanged"}
    (data / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    (staging / "CANDIDATE.md").write_text(
        "Candidate experiment only. No production prompt or weights have been replaced.\n"
        "Run python pipeline.py preflight, then python train_verified.py only after reviewing the preflight.\n"
        "Do not run pipeline.py build: the corrective corpus is already frozen.\n"
        "Original evaluation sets are development evidence; independent release validation remains required.\n",
        encoding="utf-8")
    staging.rename(output)
    print(json.dumps({"package": str(output), "run": args.run, "base_weights_sha256": expected_weights,
                      "epochs": cfg["qwen"]["epochs"], "max_len": cfg["qwen"]["max_len"],
                      "training_started": False}, indent=2))


if __name__ == "__main__":
    main()
