"""Resume semantic evaluation after an isolated local training process finishes.

Reads the frozen trainer/model; never promotes weights or executes POS actions.
Windows process handles keep a queued evaluation tied to the actual live trainer.
"""
import argparse
import ctypes
import hashlib
import importlib.metadata
import json
import os
from pathlib import Path
import sys
import time


def sha(path):
    with Path(path).open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def save(path, value):
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    temporary.replace(path)


def wait_for_trainer(pid, status):
    if os.name != "nt":
        raise ValueError("--wait-pid currently requires Windows")
    kernel = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel.OpenProcess.argtypes = [ctypes.c_uint32, ctypes.c_int, ctypes.c_uint32]
    kernel.OpenProcess.restype = ctypes.c_void_p
    kernel.WaitForSingleObject.argtypes = [ctypes.c_void_p, ctypes.c_uint32]
    kernel.WaitForSingleObject.restype = ctypes.c_uint32
    kernel.CloseHandle.argtypes = [ctypes.c_void_p]
    handle = kernel.OpenProcess(0x00100000, False, pid)
    if not handle:
        # A completed trainer is acceptable only if its merged model subsequently
        # passes the manifest gates. Other process-open errors must surface.
        if ctypes.get_last_error() != 87:
            raise ctypes.WinError(ctypes.get_last_error())
        return
    try:
        status("waiting_for_training", training_pid=pid, process_handle_acquired=True)
        while True:
            result = kernel.WaitForSingleObject(handle, 30000)
            if result == 0:
                return
            if result != 258:
                raise ctypes.WinError(ctypes.get_last_error())
            status("waiting_for_training", training_pid=pid, process_handle_acquired=True)
    finally:
        kernel.CloseHandle(handle)


def generate(student, rows, prompt, parse, max_context):
    """Greedy HF output with explicit EOS evidence, not JSON parsing alone."""
    encoded = student.tok([prompt(student.tok, row) for row in rows], padding=True,
                          return_tensors="pt", add_special_tokens=False).to(student.dev)
    if encoded["input_ids"].shape[1] + 3072 > max_context:
        raise ValueError("Prompt plus full output budget exceeds the frozen context limit; no truncation allowed")
    eos = student.tok.convert_tokens_to_ids("<|im_end|>")
    with student.torch.inference_mode():
        generated = student.model.generate(**encoded, max_new_tokens=3072, do_sample=False,
                                            eos_token_id=eos, pad_token_id=student.tok.pad_token_id)
    predictions = []
    for tokens in generated[:, encoded["input_ids"].shape[1]:].tolist():
        complete = eos in tokens
        answer = tokens[:tokens.index(eos)] if complete else tokens
        raw = student.tok.decode(answer, skip_special_tokens=False)
        try:
            if not complete:
                raise ValueError("Response did not reach EOS within the unchanged 3072-token budget")
            output, error = parse(raw), None
        except Exception as exc:
            output, error = None, str(exc)
        predictions.append({"output": output, "raw": raw, "error": error,
                            "finished_eos": complete, "generated_tokens": len(answer)})
    return predictions


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--engine", type=Path, required=True)
    ap.add_argument("--output", type=Path, required=True)
    ap.add_argument("--wait-pid", type=int)
    ap.add_argument("--legacy-gold", type=Path)
    ap.add_argument("--context-gold", type=Path)
    args = ap.parse_args()
    engine, out = args.engine.resolve(), args.output.resolve()
    if out.is_relative_to(engine) or engine.is_relative_to(out):
        raise ValueError("Evaluation output must be separate from the frozen engine root")
    if args.wait_pid is not None and args.wait_pid <= 0:
        raise ValueError("Training PID must be positive")
    out.mkdir(parents=True, exist_ok=True)
    # Prevent a second worker from writing to the same resumable directory.
    import msvcrt
    with (out / "evaluation.lock").open("a+b") as lock:
        lock.seek(0)
        msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
        def status(state, **extra):
            save(out / "job.json", {"state": state, "pid": os.getpid(),
                                   "updated_at": time.strftime("%Y-%m-%dT%H:%M:%S%z"), **extra})
        try:
            request = {"engine": str(engine), "evaluator_sha256": sha(Path(__file__)),
                       "legacy_sha256": sha(args.legacy_gold) if args.legacy_gold else None,
                       "context_sha256": sha(args.context_gold) if args.context_gold else None}
            request_path = out / "request.json"
            if request_path.exists() and json.loads(request_path.read_text()) != request:
                raise ValueError("Queued evaluation inputs/code changed; choose a new output directory")
            save(request_path, request)
            for label, reference in [("legacy", args.legacy_gold), ("context", args.context_gold)]:
                if reference:
                    frozen = out / (label + "-gold.jsonl")
                    if not frozen.exists():
                        frozen.write_bytes(reference.read_bytes())
                    if sha(frozen) != request[label + "_sha256"]:
                        raise ValueError("Frozen reference changed: " + label)
            if args.wait_pid:
                wait_for_trainer(args.wait_pid, status)
            if sha(Path(__file__)) != request["evaluator_sha256"]:
                raise ValueError("Evaluator source changed while waiting")
            status("verifying_completed_model")
            sys.path.insert(0, str(engine))
            os.environ["HF_HUB_OFFLINE"] = "1"
            os.environ["TRANSFORMERS_OFFLINE"] = "1"
            from pipeline import Paths, RUN, check_manifest
            from common import fingerprint, read_jsonl
            from contract import parse, validate
            from formatting import prompt
            from evaluate import metrics
            paths = Paths(RUN)
            check_manifest(paths)
            cfg = json.loads((engine / "config.json").read_text())
            model = paths.models / "qwen_student_101"
            manifest = model / "training_manifest.json"
            if not manifest.exists() or json.loads(manifest.read_text()) != fingerprint(cfg, paths, 101):
                raise ValueError("No completed merged model with the exact frozen training identity")
            sets = {name: read_jsonl(paths.data / (name + ".jsonl"))
                    for name in ["test_challenge", "test_ood", "test_templates", "test_iid"]}
            sets["corrective_validation"] = [r for r in read_jsonl(paths.data / "validation.jsonl")
                                              if r["id"].startswith("corrective/")]
            if args.legacy_gold:
                sets["legacy_v4"] = read_jsonl(out / "legacy-gold.jsonl")
            if args.context_gold:
                sets["context_diagnostics"] = read_jsonl(out / "context-gold.jsonl")
            order = ["test_challenge", "legacy_v4", "context_diagnostics", "corrective_validation", "test_ood", "test_templates", "test_iid"]
            sets = {name: sets[name] for name in order if name in sets}
            for rows in sets.values():
                for row in rows:
                    validate(row["output"])
            inputs = {name: hashlib.sha256(json.dumps(rows, ensure_ascii=False, sort_keys=True,
                       separators=(",", ":")).encode()).hexdigest() for name, rows in sets.items()}
            weights = sorted(model.glob("*.safetensors"))
            if not weights:
                raise ValueError("Merged weights absent")
            identity = {"training_manifest": sha(manifest), "weights": {p.name: sha(p) for p in weights},
                        "model_json": {p.name: sha(p) for p in sorted(model.glob("*.json"))},
                        "input_sha256": inputs, "evaluator_sha256": sha(Path(__file__)),
                        "runtime": {n: importlib.metadata.version(n) for n in ["torch", "transformers", "tokenizers"]},
                        "engine_sources": {n: sha(engine / n) for n in
                            ["inference.py", "formatting.py", "contract.py", "evaluate.py", "runtime.py", "system_prompt.txt"]},
                        "max_new_tokens": 3072, "batch_size": 2, "greedy": True,
                        "scope": "Synthetic/agent-reviewed development evidence; no POS writes or production promotion"}
            marker = out / "identity.json"
            if marker.exists() and json.loads(marker.read_text()) != identity:
                raise ValueError("Existing evaluation identity differs; choose a new output directory")
            save(marker, identity)
            from inference import Student
            student = None
            summaries = {}
            for name, rows in sets.items():
                directory = out / name
                directory.mkdir(exist_ok=True)
                predictions = []
                for start in range(0, len(rows), 2):
                    batch = rows[start:start + 2]
                    checkpoint = directory / (f"{start:06d}.json")
                    if checkpoint.exists():
                        saved = json.loads(checkpoint.read_text(encoding="utf-8"))
                    else:
                        if student is None:
                            status("loading_model", model=str(model))
                            student = Student(model, max_new_tokens=3072)
                            if cfg["qwen"].get("require_gpu") and student.dev != "cuda":
                                raise RuntimeError("The frozen run requires CUDA, but evaluation cannot access it")
                        saved = [{"id": r["id"], **p} for r, p in
                                 zip(batch, generate(student, batch, prompt, parse, cfg["qwen"]["max_len"]))]
                        save(checkpoint, saved)
                    if [p["id"] for p in saved] != [r["id"] for r in batch]:
                        raise ValueError("Prediction checkpoint IDs disagree with input order")
                    predictions.extend(saved)
                    status("evaluating", split=name, rows_done=len(predictions), rows_total=len(rows), completed=summaries)
                result = metrics(rows, predictions)
                for counts in [result["counts"], *result["by_tool"].values(), *result["by_family"].values()]:
                    for key, value in counts.items():
                        if isinstance(value, bool):
                            counts[key] = int(value)
                result["unfinished"] = sum(not p["finished_eos"] for p in predictions)
                result["backend"] = "unconstrained_hf"
                save(out / (name + "_metrics.json"), result)
                save(out / (name + "_predictions.json"), predictions)
                summaries[name] = {k: result[k] for k in ["n", "exact_pct", "schema_valid_pct", "false_preview_rate_pct", "unfinished"]}
                print(name, json.dumps(summaries[name]), flush=True)
            status("complete_hf_evaluation", model=str(model), completed=summaries,
                   pending=["Quantized comparison", "5x speed verification", "Independent semantic review", "Real-shop validation"])
        except BaseException as exc:
            status("failed", error=repr(exc))
            raise


if __name__ == "__main__":
    main()
