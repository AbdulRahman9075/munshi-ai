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
