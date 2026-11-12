# v4 experimental model integration

## Emulator startup recheck (12 November 2026)

Installed the latest local debug APK with `adb install -r` on emulator-5554, preserving app data, after a renewed report of an AI-page startup crash. Cold-started MainActivity and opened AI from Home. Android loaded `lib/x86_64/libmunshi_llama.so`; the v4 model logged context 6144, batch 64 and six threads. The page progressed from Preparing the assistant to Assistant ready, with the same live process (PID 23578). The crash buffer was empty and dumpsys reported no ANR since boot. Initial prompt preparation took tens of seconds; no query or shop transaction was submitted. Existing assembleDebug/lintDebug build succeeded. The original ABI/SIGILL fix is already committed as 27db62a; this recheck required updating the installed APK, with no additional crash-related source change. Separate model-correction work remains uncommitted and is outside this startup verification.

## Emulator crash fix (11 November 2026)

- An emulator became available after the initial branch push. Its crash buffer showed repeated SIGILL in `ggml_cpu_init` during `llama_backend_init`: the x86-64 Android 17 emulator was translating the APK's ARM64-only native library. This was a native startup failure before inference.
- Read the complete app CMake configuration, native bridge declarations, engine and Gradle configuration before editing. Added `x86_64` alongside `arm64-v8a`; disabled build-host CPU tuning (`GGML_NATIVE`) and optional AVX/FMA/F16C/BMI2 extensions for the emulator target. ARM64 support remains bundled.
- Build and lint passed with no new tests: `assembleDebug lintDebug`, process-local IPv4 JVM option. Updated APK installed with `adb install -r`, preserving existing app data.
- Opened the AI page on emulator-5554: **Assistant ready** displayed with v4 enabled, the app process remained alive, and captured AndroidRuntime/libc logs contained no new crash. No query was submitted and no sale/payment was executed. This verifies startup, not inference accuracy or real-phone performance. Earlier no-device limitations below describe the initial validation only and are superseded for emulator startup by this check.
- Updated APK size, native ABIs and device verification are recorded in `v4-verification.json`. Fix stays on `feature/experimental-v4-model`; no merge.

## Request and read pass

User requested adapting this Android POS to the new model, retaining the existing GUI except for an Experimental tab in Settings, and documenting changes here. Before edits, read the complete files being changed and their direct dependencies: SettingsScreen/SettingsRepository, AiCommandScreen/AI formatter, CommandController/models/validator/adapter, AssistantPromptBuilder, SlmConfig/SlmEngine/PromptBuilder/ModelStore/native bridge, repository sale/payment/product/inventory models and implementations, database wrapper/helper/schema/triggers/views, navigation and Gradle/native build configuration. Inventoried 119 first-party text files (15,801 lines); unrelated analytics/screens are not represented as semantically reviewed line by line. Initial working tree was clean. No app build/run was performed before this read-and-design pass.

## Authoritative model contract

- Model: experimental v4 student 101, Qwen3.5-0.8B, two epochs completed; final validation loss 0.0240.
- Full schema/prompt: `D:/23k-0840/FYP PROJECT/TRAINING TEST/research_v3/full_run_4/response.schema.json` and `system_prompt.txt`.
- One compact JSON object: schema_version=4.0; preview / clarify / reject; calls / draft_calls / indexed issues. A preview is never itself an authorization to commit.
- 14 tools: make_sale, quote_sale, refund_sale, exchange_sale, void_sale, reverse_payment, record_payment, check_balance, check_stock, add_stock, add_product, set_price, sales_report, undo_last.
- Limits: 16 logical actions (exchange counts as two), 32 items per list, 64 item occurrences. PKR money, two-decimal external amounts, app-owned arithmetic/reference resolution.
- Quantization: Q4_K_M, 529,296,928 bytes; SHA-256 `d828c374b3bcc261ee5f8d61607646b2fec719d4a2407c68f1ef3c7c33f66772`. Converter/quantizer llama.cpp b11436, commit b9a5a00b86fd285a445916086a0b1dc35bee6d66. Used --no-mtp because training saved 24 text layers but retained an MTP config flag without MTP weights. CPU load and a schema-valid expected balance-query response verified. Desktop copy: `C:/Users/23K-0840/Desktop/MunshiAI-v4-student1-Q4_K_M.gguf`.

## Implementation plan

1. Persist independent experimental capability flags in AppSetting; off by default. Add General / Experimental settings selector using existing components.
2. Bundle v4 model separately, exact training prompt/schema and one-line grammar; retain legacy model/prompt when master feature is off. Reload the engine if model/config changes; match training's non-thinking ChatML and JSON user payload.
3. Strictly validate v4 envelopes against the bundled schema, including types/keys/conditional branches/precision/limits. Clarification/rejection never commit; report actionable indexed missing information.
4. Prepare complete batches through the repository inside a rolled-back transaction, producing exact previews; confirm against an unchanged data fingerprint, current flags and an app-generated idempotency token, then atomically re-run/commit. Preserve ordering.
5. Handle baskets, named cash/credit/mixed payments, sale-line prices, catalog prices, quotes, refunds, exchanges, voids, repayment reversals and eligible session-local undo. Preserve original records and immutable inventory/ledger audit trails. Add migration-backed return/reversal/allocation journals and adjust outstanding/collection reporting accordingly.
6. Reuse the current AI preview/result components; compile/test only after edits. Record actual verification results and limitations below.

## Accounting decisions

- Per-line selling/cost overrides belong to the sale snapshot, not the catalog. Explicit line totals can require an internally derived fractional unit rate; keep line totals exact to cents.
- A stated basket total below catalog subtotal is an explicit proposed basket discount shown in preview; an unexplained higher total requires clarification. Conflicting explicitly stated unit rates/line totals are rejected.
- Return pricing prorates the original recorded basket discount against original line gross values, uses remaining quantities/entitlements, and allocates rounding remainder deterministically. Current product prices are not historical return prices.
- Cash, debt reduction and customer credit are distinct settlement effects. No automatic mixed refund allocation without explicit amounts, except void/undo's deterministic reversal of the app-selected exact original transaction.
- Damaged/quarantined returns are recorded in the return journal and do not increase saleable stock.
- Undo eligibility is app-defined and session-local. Do not skip an ineligible most-recent write to undo an older unrelated transaction.

## Implemented files and behavior

- `experimental/ExperimentalFeatures.kt`: 10 persisted opt-in switches, including master v4, baskets/totals, several customers, mixed payments, prices, quotes, refunds, exchanges, reversals and undo. All default **off**. Exchanges require refunds; basket/price/mixed subfeatures are enforced for their nested replacement sale too.
- `experimental/V4Contract.kt`: strict one-line JSON reader (duplicate-key rejection, finite numbers, depth/size bounds) and interpreter of the bundled authoritative schema. Validates conditional arguments, required/extra fields, money precision, logical action/item limits, indexed clarification and undo-only previews.
- `experimental/ExperimentalRepository.kt`: all 14 tool handlers. Entire preview is executed inside a transaction that is deliberately rolled back. Confirmation rechecks feature flags, PKR, a data fingerprint, and an app-generated idempotency token before an atomic commit. Every customer's transaction and action order is preserved. No successful prefix remains when a later action fails.
- `experimental/V4Runtime.kt`, `slm/SlmEngine.kt`: separate content-versioned model name `munshiai-v4-d828c374.gguf`, exact non-thinking training ChatML suffix, 6,144-token context, 3,072 maximum answer tokens, generic one-line JSON grammar plus strict semantic validation. Model/config changes unload the previous engine; AI page acquisition happens off the main thread and leaving the page cancels in-flight inference. Standard mode retains original model/prompt/grammar.
- `SettingsScreen.kt`: General / Experimental selector using existing components, persisted through the existing Save changes action. Existing General settings and other screen layouts retained.
- `AiCommandScreen.kt`, command result models/formatter: v4 `{query,context}` input with escaped ChatML delimiters; structured clarification/rejection, original preview cards and confirmation; read-only queries/quotes do not require write confirmation. Session drafts and undo availability are app-owned. No GUI redesign.
- `experimental_schema.sql`, `DatabaseHelper.kt`: additive database version **2** migration. Retains existing transactions and immutable inventory/ledger rows; adds refund lines/settlement journals, sale voids, payment reversals and batch idempotency. No database wipe or destructive schema recreation.
- Sale/request models: explicit line selling/cost snapshots and exact line-total handling (12 eggs for Rs 500 does not become Rs 500.04). Catalog prices change only through the separate set_price tool. Cost/sell price conversions are checked; no silent sub-paisa catalog conversion.
- Ledger/history/reports: refunded debt is not collected again. Net revenue, cash refunds, reversed payments, discounts, money-only refunds and damaged/quarantined return costs feed existing summary/report views. Old immutable allocation rows are retained when reversing a payment; corresponding paid amounts are restored and reversal exclusions keep collection reporting consistent.
- `UnitConverter.kt`: explicit egg-count units (anda/ande/anday/انڈا/انڈے) map to pieces; existing conversion families retained.
- Assets: exact v4 prompt/schema, one-line object grammar and separately bundled verified Q4_K_M model. Original external checkpoints and exports were not modified. Two models increase APK size; GGUF files are stored without recompression. Model binaries remain ignored by Git and are not included in the branch push.
- This checkout actually lacked the standard-model asset despite the old SETUP.md description. Restored `munshiai.gguf` by converting the existing legacy full-precision student-101 checkpoint with --no-mtp and quantizing a separate copy. Its prior GGUF also had stale 25-layer/MTP metadata; changing only scalar fields was insufficient because the recurrent-layer array also had 25 entries. Full reconversion fixed all related metadata. The original legacy checkpoints/exports were not edited; the restored standard bundle independently passed a CPU load check.

## Verification and use

- `:app:testDebugUnitTest :app:assembleDebug` succeeded; **28 tests passed** (16 repository/SQLite, 9 v4 contract, 3 existing tests). Contract regression test parses all 38 authoritative v4 example outputs. Final rebuild after moving engine acquisition off the UI thread and covering alias-remapping races is recorded in `v4-build-final.log`.
- Repository checks include preview rollback, atomic failure of later customer/exchange actions, idempotent confirmation, stale-preview/changed-feature refusal, named cash versus mixed credit, original-price partial/full refunds, damaged returns, money-only reporting, over-return prevention, payment reversal, refund debt allocation, sale-cost snapshots and exact session-local undo.
- Actual SQL scripts separately passed an in-memory existing-data migration/credit-return/stock/balance/net-revenue/integrity check.
- Fingerprints include product/customer aliases and business ID sequences, so remapping an alias after preview cannot redirect the confirmed action. AI log changes are deliberately excluded and do not disable otherwise eligible undo.
- Android ARM64 JNI/CMake build succeeded against the project's restored pinned llama.cpp submodule `d454a204ef2b63af357744809c05af897611a72e`; the pin was not silently upgraded.
- Desktop Q4_K_M inference loaded successfully and returned the expected schema-valid v4 check_balance call. Full quantized accuracy evaluation has not been performed.
- The exact bundled `v4.gbnf` also compiled and generated the expected schema-valid balance call with the quantized model in a desktop CPU smoke test.
- No Android device is connected (`adb devices` empty), so device installation, end-to-end phone inference, UI screenshots and device performance were **not** verified. Android-backed repository tests ran with Robolectric API 35 and an isolated in-memory database, not the user's shop database.

Enable under **Settings → Experimental → New v4 model**, turn on the desired individual capabilities, then **Save changes** and open the AI page. Every v4 write still uses the existing preview/Confirm step. Feature disable is rechecked at confirmation, even if the preview was prepared earlier. Standard assistant behavior is retained when the master switch is off.

APK: `app/build/outputs/apk/debug/app-debug.apk` (debug-signed, ARM64). Install via Android Studio or `adb install -r` on a connected compatible phone; no installation was performed automatically.

Final reproducible build command on this PC: `.\gradlew.bat -Djava.net.preferIPv4Stack=true :app:testDebugUnitTest :app:assembleDebug --console=plain`. A transient Gradle UDP file-lock socket bind error prevented one rebuild from starting; using the IPv4 JVM option resolved it without changing project/network settings. No tests were skipped to obtain a passing build.

## Deliberate limits

- New features are opt-in and PKR-only, matching training. Currency is not silently converted.
- No-receipt refunds cannot invent an original sale; the model must clarify. Repeated original product lines require an exact line reference instead of choosing a line arbitrarily.
- Reversing a debt payment that funds an already-returned sale is refused until its refund is reconciled. Historical arbitrary corrections, supplier returns, standalone customer advances and noncontract operations remain unavailable.
- Undo is eligible for the last assistant sale, debt payment, stock addition, new product or price change, only while the business-data fingerprint is unchanged. Refunds, exchanges, voids and payment reversals clear eligibility; the app never skips them to undo an older customer's write. Undo creates compensating records, not destructive edits.
- Full refund after a prior money-only adjustment refunds remaining entitlement; its remaining item allocation is prorated, rounded to cents and the remainder assigned deterministically. Partial goods returns above remaining entitlement clarify rather than silently reducing the request.
- Independent native-speaker review and untouched natural-shop/quantized accuracy benchmarks remain outstanding. Persisted drafts are structured context; broad real-world multi-turn interpretation has not been established by these code tests. No production-readiness claim is made.

## Separate Git branch and latest verification scope

- Latest instruction: verify the edited app without model inference or creating further tests, push a separate branch using terminal Git, and never merge it.
- Branch: `feature/experimental-v4-model`, based on local `main` at `cf72071`. No main-branch commit or merge is part of this work.
- The regression tests described above were already created and run before that instruction; they are retained. No additional tests or inference runs were created afterward. Latest checks use Android lint, compilation/native build/APK assembly, staged-diff checks and streaming packaged-asset checksum verification.
- Final local debug APK is 1,084,899,863 bytes and contains both separately named models plus the ARM64 JNI library. Both packaged model hashes match their local assets, and the v4 asset matches the Desktop export. Details: `v4-verification.json`.
- GGUF files and APKs are excluded from Git by the existing ignore rules. The branch contains code, schema, prompt, grammar, prior regression tests and documentation. `SETUP.md` explains model provisioning for a fresh checkout.
- Latest code-only check passed: set process-local `JAVA_TOOL_OPTIONS=-Djava.net.preferIPv4Stack=true`, then run `.\gradlew.bat --no-daemon :app:lintDebug :app:assembleDebug --console=plain`. **BUILD SUCCESSFUL**, lint **0 errors / 26 warnings** (dependency versions, unused resources, ABI advisory, Compose state boxing, redundant label and version-catalog suggestions). Warnings remain documented rather than suppressed. Report: `app/build/reports/lint-results-debug.sarif`; console: `v4-code-check.log`. No model inference or new test execution was part of this check. No connected-device validation was possible.


## Ongoing speed and accuracy goal (12 November 2026)

The user requested 5x faster model inference, older-query support and an aim of 100% accuracy. This goal is **not achieved**. Latest evidence and artifact hashes are in `model-optimization-progress.json`; raw experimental outputs stay under ignored `build/manual-model-checks`. No shop transaction was confirmed during these manual checks.

- The original v4 prompt scored 29/38 exact matches on the synthetic development corpus, with one schema failure. A globally calibrated prompt also scored 29/38 but had two schema failures and changed a 3-egg refund to 3 dozen; it was rejected. A lexicon variant scored 30/38 but regressed an ambiguous multi-customer example and guessed cash in a manual query; it was also rejected. These are development results, not independent natural-shop accuracy estimates.
- Ran the 26 existing legacy-query inputs against v4; failures include quantity words, dropped follow-up actions, invented payment modes and false missing-field requests. Preserving old tool names alone does not establish compatibility. The standard model handled the original dozen basket better but misclassified the amount-only egg queries as debt payments.
- The F16 export also failed the original dozen query, so Q4 quantization alone does not explain its semantic errors. No model weights or dataset files were changed by these prompt experiments.
- A 64-token processing batch caches a finer invariant prefix while retaining the 6144-token context, 3072-token answer budget and all tool/action limits. On the emulator, the original query measured 23127/23520 ms versus 33892 ms initially; the balance query measured 11205/11638 ms versus 21687 ms initially. This is roughly 1.4x/1.9x, not 5x, and the initial baseline is too small for a broad latency claim.
- Native timing logs now report only token counts, cached tokens, prefill/generation milliseconds and finish code, without user text. SSE4.2 was explicitly enabled for the Android x86-64 ABI; it alone did not materially improve these timings. AVX remains disabled because the emulator does not expose it.
- Added candidate Q4_K/Q6_K SSE kernels outside the pinned submodule using linker wrappers, preserving eight independent accumulation lanes. A manual host numerical probe checked 10000 comparisons with seed 20261111 and zero bit differences. Android build/lint succeeded. End-to-end emulator timing and answer parity for these kernels are pending; arithmetic equivalence is not evidence of model accuracy.
- A bounded RAM prefix snapshot experiment was about 7% slower over 32 requests while retaining approximately 39 MB; that code was removed.
- No additional committed test suites were created. Temporary manual benchmark drivers and logs are under ignored build output. Existing tests from the earlier integration remain unchanged. Changes remain on `feature/experimental-v4-model`; no merge.

Latest 12 November checks: candidate SSE kernels completed the same 10000 bit-exact comparisons on Android x86-64 itself, with zero failures. The app produced two sale-query readings of 9971/10449 ms and balance-query readings of 5845/5746 ms. This is preliminary improvement, below the 5x target versus the earlier baseline. Restarting the app changed its generated session ID (and hence the model prompt); the sale answer also changed and remained incorrect. These observations must not be presented as controlled output parity or 100% accuracy. Next step is a fixed-context paired comparison. Source builds and lint pass; no model weights or production prompt revision has been accepted.


### Controlled comparison and kernel removal (12 November)

A direct Android app_process/JNI driver now uses byte-identical prompts and fixed session context, rather than screen automation. Four fixed smoke inputs completed for baseline 512-token chunks, custom-kernel 64-token chunks, stock 64-token chunks and stock 8-token chunks. Request totals were 85214, 46370, 26533 and 33575 ms respectively. Stock and custom kernels at the same 64-token batch produced identical outputs on all four inputs; custom kernels were slower on every input. Therefore the custom kernel source and linker wrapping were removed from the app. An integer-scale factoring prototype also passed 10000 Android bit-exact comparisons but was not shipped; numerical equivalence alone did not justify retaining the slower implementation.

The four-input comparison is a development smoke run with one observation per configuration, not a statistically strong 5x claim. Two outputs differed between 512 and 64 chunks; incorrect quantities/payment fields remain. Build and lint passed after removing the wrappers. The useful existing 64-token cache configuration remains; context and answer limits are unchanged.

Full-corpus continuation is running via `build/manual-model-checks/fixed-android/run_corpus.py`: all 38 v4 fixtures plus the 26 legacy inputs, baseline512 then stock candidate64. Input/library hashes, runner/adb/emulator PIDs, profile progress and affinity restoration data are in `corpus-job.json`. Native model calls only: no shop transactions are executed. The driver records preparation time, raw responses, finish codes, schema errors and v4 exact matches; legacy array references are deliberately not treated as v4 gold. The temporary affinity change applies only to this task's headless emulator and is restored in the driver's finally block. Source and logs stay under ignored build output. Re-poll the live tool session/process rather than restarting on an observation timeout.

The completed independent existing HF evaluation provides additional evidence: held-out templates 5336/6182 exact (86.32%), with 208 false previews among 2604 non-preview targets. Familiar-template IID score is 99.73%, which must not be generalized to natural queries. A complete join of all 6182 stored predictions produced `false-preview-analysis.json` for correction work; original training/evaluation data were not modified. Goal remains active and incomplete.

An additional exploratory undo-only prompt experiment is live on the local HF checkpoint: tool session 19487, Python PID 23152, status `fixed-android/undo-prompt-job.json`. It selects 8 rows without replacement from each of undo_missing_context, undo_stale and undo_eligible using seed 20261112. The model is loaded locally with no network access, greedy decoding and the full 3072-token output budget. The prompt is changed only in that separate process; original prompt/data/weights remain untouched. HF process affinity is limited to host efficiency cores to reduce interference with the emulator benchmark. Inspect its real process/tool status if the status JSON stops updating; a loading marker alone does not prove a live job. No accuracy improvement has yet been established, and any improvement on these 24 rows must subsequently be checked for other-tool regressions.

The undo prompt experiment is now terminal and rejected: 24/24 evaluated, baseline 1/24 exact versus candidate 0/24. Tool session 19487 completed with exit 0; `undo-prompt-job.json` records completion, so do not treat that prior loading/live note as current. Outputs included invented receipt IDs for recent-write reversal requests and an invalid customer argument for undo_last. The extra instruction was not deployed. Further prompt appending alone has not established safe broader accuracy improvement; next correction work needs isolated training-data/weight coverage, preserving the original model/corpus and keeping independent validation. Do not start GPU training while the controlled timing comparison is active.
