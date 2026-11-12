# Corrective data preparation

This prepares a separate candidate corpus for the observed v4 quantity, money,
authorization and legacy multi-action errors. It does not train a model, change
the app prompt, or replace the original corpus or weights.

Run from the repository root with Python and `jsonschema` available:

```powershell
python tools/model-correction/prepare.py `
  --source 'D:\23k-0840\FYP PROJECT\TRAINING TEST\research_v3\full_run_4\data\research-v4-20261105' `
  --output build/model-correction/v4-candidate-20261112
```

The output must not exist. Original training and validation files are retained
byte-for-byte as prefixes, and new examples are appended. Every evaluation split
is copied unchanged. Supplementary queries matching any frozen source query are
excluded after Unicode, whitespace and case normalization. Supplemental train and
validation use different sentence forms and customer/product pools. This prevents
exact query duplication; it does not prove independence of linguistic templates
or prevent every kind of near-duplicate leakage.

The generator records hashes of the source files, schema, generator and outputs.
Supplemental outputs are checked against the app's authoritative v4 response
schema. Source fields distinguish dozens, fractional kilograms, per-unit selling
prices, line totals, mixed payment amounts, and requests that require payment mode
and recording confirmation. The legacy sale-followed-by-balance examples preserve
both ordered calls. Replay retains the original data for all other tools and
languages; this supplemental set focuses on Roman Urdu and English, not a replacement
multilingual corpus.

Undo examples use identical query words with four trusted contexts: available,
explicitly unavailable, missing, and stale. This prevents the query alone from
determining the label. Training and validation still use different query forms.

Additional cases contrast an imperative with missing payment mode against a
completed-event report, English restocking against sales, a negated sale against
a separately requested balance check, and greetings with and without a supported
action. They preserve explicit fields instead of inventing defaults.

Follow-up examples use the app's actual `context.pending_request` envelope. They
teach cash/credit completion and explicit recording confirmation while retaining
the pending items/customer. A mode-only reply to a completed-event draft still
requires recording authorization. No original source query or record is replaced.

These are authored synthetic labels requiring native-speaker review. Schema
validity and construction from explicit facts do not establish semantic accuracy.
Previously inspected evaluation sets are development evidence, not untouched
release gold. `correction-manifest.json` deliberately marks the output
`candidate_data_not_release_ready`. No 100% accuracy or training-readiness claim
is made.

Before a new isolated training run, finish the active controlled timing run,
review label semantics and ambiguous phrasing, check near-duplicates, freeze a
new training manifest, and tokenize with the exact training formatter without
truncation. Keep the original checkpoint available for paired comparison and
retain all existing context, output and action limits. Model promotion requires
measured improvement on both old queries and the expanded contract, including
false previews and incorrect arguments—not just JSON validity or validation loss.

Freeze a separate resumable training engine after preparing and reviewing the corpus:

```powershell
python tools/model-correction/prepare_run.py `
  --source-engine 'D:\23k-0840\FYP PROJECT\TRAINING TEST\research_v3\full_run_4' `
  --corpus build/model-correction/v4-candidate-20261112-r8 `
  --base-model 'D:\23k-0840\FYP PROJECT\TRAINING TEST\research_v3\full_run_4\models\research-v4-20261105\qwen_student_101' `
  --output build/model-correction/engine-corrective-20261112-r2
```

Use a fresh output directory. The package pins base-weight, data, code and prompt
hashes, retains both full epochs and the source training limits, and uses the
existing merged model as the starting point for continued LoRA training. Its
candidate prompt includes `prompt-supplement.txt`; the deployed app prompt is
unchanged. In the resulting engine directory, run `python pipeline.py preflight`,
inspect all six split counts and zero truncation, then run
`python train_verified.py`. Do not run `pipeline.py build`, which would generate
a different corpus. These commands use the existing local Python/CUDA environment.

The 12 November r8 candidate has 16,169 training and 8,043 validation records,
including 5,617 and 1,808 added examples respectively. All four original evaluation
splits are unchanged. Full preflight tokenized 32,710 records with zero truncation.
An agent review sampled one row per added family (23/7,425 supplementary rows,
seed 20261112) and found no label errors in that sample. This is a small review by
the authoring agent; independent semantic review and release evaluation remain
outstanding. Raw artifacts and run state stay in ignored build output.

`evaluate_candidate.py` can wait on the actual Windows trainer process handle,
then verify the completed merged model's frozen identity before loading CUDA:

```powershell
python tools/model-correction/evaluate_candidate.py `
  --engine build/model-correction/engine-corrective-20261112-r2 `
  --output build/manual-model-checks/corrective-hf-evaluation-r2 `
  --wait-pid 21660 `
  --legacy-gold build/manual-model-checks/fixed-android/legacy-v4-gold.jsonl `
  --context-gold build/manual-model-checks/fixed-android/context-diagnostics.jsonl
```

Replace the PID with the real live trainer's PID; omit `--wait-pid` when training
has finished. The optional legacy reference must contain v4 `output` envelopes
and family metadata, not the obsolete array labels. The evaluator freezes that
reference, preserves the full 3072-token generation budget and 6144-token context,
requires EOS, and checkpoints every two predictions. It evaluates all four frozen
test splits plus every added validation example, and the legacy reference when
provided (10,332 records before the optional context diagnostics). It reports exact matches, validity,
false previews, per-tool/family errors and unfinished responses. Resuming in the
same output directory requires unchanged evaluator/model/runtime/input hashes.
It never installs or promotes a model. Run it through a persistent terminal or
background process if it must outlive the current terminal.

The existing 26 older inputs have agent-reviewed v4 expectations under ignored
build output. Their original Q4 baseline scores 10/26 exact and 23/26 valid using
the full contract validator. Three query strings also appear in candidate training
(fraction, dozen, English report), so this is a compatibility regression set,
not an untouched accuracy estimate. Independent natural-query gold remains needed.

The optional context reference adds 263 diagnostics over 66 known queries,
including the user's original completed-sale query and its explicit-cash variant.
Each query is exercised with empty, current-unavailable, current-available and
stale session contexts; one duplicate effective input is omitted. Only explicit
undo requests change their expected outcome with availability. Other operations
must preserve their own stated facts. The new total is 10,595 evaluation records.
These intentionally related queries measure context sensitivity; their aggregate
score is not an independent accuracy estimate. This reference was added after an
interim checkpoint produced a correct completed-sale draft for empty context but
invented mixed payment amounts when undo_available=false was supplied. It does
not alter any frozen training or original evaluation split.
