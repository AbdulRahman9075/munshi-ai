# Desktop latency checks

Goal: at least 50% lower request latency, no accuracy regression, and no increase
in peak process memory using the supplied model and the app's exact system prompt.
Mobile measurements are unavailable. A desktop pass does not establish phone
latency, thermals, or RAM use.

## Current evidence (2026-10-28)

- Supplied file: `../model 4 bit quantized/qwen_student_101-q4_k_m.gguf`
  (529,297,024 bytes). Its metadata says `general.architecture=qwen35`,
  752M parameters, 25 blocks, recurrent layers, and 248,320 vocabulary entries.
- Direct greedy selection avoids the full `llama_token_data` candidate buffer
  during default, unconstrained greedy generation (about 2.84 MiB for this vocab).
  This does not change the prompt, weights, quantization, or output budget.
- The optimized context reserves one output row: this bridge requests logits
  only for the last token in each batch. The original context reserves up to 512
  rows. This reduces peak private memory for this model without shrinking its
  context window or changing weight/cache precision.
- Prefix reuse saves and restores a **sequence state file**, including
  recurrent state. At model preparation, it evaluates and saves the invariant
  system-prompt prefix in the same full 512-token decode batch used by ordinary
  inference. The app begins this preparation when the AI screen opens, so the
  user can enter a command while the model is loading. The generic `SlmConfig`
  leaves caching and grammar guarding off; the AI screen opts into both and
  disables weight repacking.
- Release helper checks passed with MSVC 19.44. Java benchmark sources compiled
  for Java 11. Node benchmark syntax and `git diff --check` passed.
- The pinned llama.cpp commit was restored from its existing local object store,
  and all four Release desktop JNI variants build successfully.
- The current implementation caches only complete original decode batches
  (512 prompt tokens for this setup) to preserve evaluation order. It passed
  helper checks and a Kotlin-to-JNI integration run using the real model and
  grammar. That run verified first-call and cached outputs, grammar rejection
  before command execution, recovery after a missing snapshot, and cleanup on
  unload. The native recovery runner also passed 188 lifecycle and recovery
  checks, including corrupt/missing cache files, cancellation, limits, reload,
  and invalid-grammar retry.
- A repeated ABBA comparison used four fresh processes and two full corpus
  rounds per process (104 measured requests on each side). Baseline answers were
  stable. Both baseline and candidate scored 60/104 correct, with no accuracy
  regressions or unsafe behavior changes; four malformed baseline cases were
  safely rejected. After system-prefix preparation, candidate request latency
  fell 71.1% in total, 63.6% at the median, and 82.1% at p95. The first request
  in each candidate process took 1.95/2.07 seconds versus 5.11/4.84 seconds for
  baseline. Prefix preparation took 3.23/3.31 seconds per candidate process and
  is included in model load time, not request timing. Peak RSS and private commit
  were lower in both pairs: 930.9/1447.2 MB versus 744.4/744.2 MB, and
  957.9/1447.6 MB versus 738.7/744.5 MB. The largest state file was 26.5 MB.
- Separate host-side Kotlin checks compiled the
  inference and command-controller sources with Android dependencies stubbed;
  they confirmed that a grammar-rejected response cannot execute even if its
  prefix looks like valid JSON, and that a missing grammar fails closed. These
  checks do not establish that the Android app builds or runs.
- The baseline itself returned malformed JSON for the provided multi-intent
  reference command. The grammar guard now rejects that output safely before
  execution, but this optimization does not fix the model's underlying accuracy.
- The aggregate desktop latency, evaluated-accuracy, safe-action, and peak-memory
  gates pass for these 26 labeled cases. The model still scores only 15/26
  correct; this work preserves its baseline accuracy rather than fixing it.
  The Android Kotlin build remains unverified: `compileDebugKotlin` fails while
  Gradle compiles generated dependency accessors, with `AccessDeniedException`
  on a Gradle library JAR. This reproduces with workspace-local Gradle 9.6 under
  both JDK 21 and JDK 25. No Android SDK is installed, and Compose artifacts are
  not available in the offline dependency cache. The host checks do not
  establish mobile latency, thermals, memory use, or an Android build.

The llama.cpp [memory API](https://github.com/ggml-org/llama.cpp/blob/d454a204ef2b63af357744809c05af897611a72e/include/llama.h)
allows partial sequence removal to fail. A hybrid/recurrent model needs its
recurrent state restored as well as its attention cache, so ordinary KV truncation
must not be assumed sufficient.

## Build and measure

Prerequisites: Node.js, a JDK (11 or later), CMake 3.22+, and a C++17 toolchain.
Run from the repository root in PowerShell; set `JAVA_HOME` to your installed JDK.
CMake/JDK executables may need their full paths if absent from `PATH`.

```powershell
git submodule update --init --recursive
cmake -S tools/latency -B build/latency -DCMAKE_BUILD_TYPE=Release
cmake --build build/latency --config Release
ctest --test-dir build/latency -C Release --output-on-failure
node tools/latency/benchmark.mjs --candidate cached --grammar app/src/main/assets/slm/intent.gbnf --grammar-guard true --extra-buffer-types false --model '../model 4 bit quantized/qwen_student_101-q4_k_m.gguf' --threads 4 --rounds 3
```

The runner compiles Java automatically and tests the **same `llama_bridge.cpp`**
used by Android. The baseline library uses the original vocabulary candidate
sampler; the candidate library uses direct greedy selection. A third mode enables
file-backed prefix reuse. All runs use CPU, FP16/default cache types, the same
model, app chat formatter, prompt, greedy sampling, and generation limits.

By default runs are ordered baseline / cached / greedy / greedy / cached /
baseline. `--candidate cached` selects baseline / cached / cached / baseline
without changing the cases, rounds, or acceptance gates. The
26 labeled commands cover every intent, multiple calls, missing information,
English, Roman Urdu, decimal values, and within-command references. The existing
reference example is included. These labels are a development evaluation set,
not a production accuracy guarantee; extend it with representative real commands.

Outputs are written under `build/latency/results/`, including raw JSONL samples,
stderr logs, model/prompt hashes, system information, and `report.json`. Each sample
records total wall time (including formatting, tokenization, sampling and cache I/O),
prefill/generation times, finish status, output, and reused token count. Model load
time is excluded from request latency. First-request latency is reported separately;
the first request also pays snapshot creation cost in cached mode.

The runner exits 2 unless a candidate passes all desktop gates:

- Completed outputs or explicit safe rejection, with no losses on previously
  correct labeled cases. A previously rejected answer cannot become an incorrect
  executable command; an existing incorrect executable command cannot silently
  change into another incorrect action. Baseline outputs must remain stable.
- Native lifecycle/recovery checks, including exact output and token-count
  comparisons against fresh evaluation. Fault tests run in separate processes,
  outside the timed/peak-memory measurements.
- At least 50% lower total, median, and p95 request latency, including first calls.
- No increase in either peak resident memory or peak private commit in either
  corresponding baseline/candidate pair on Windows.

Output comparison accepts the two argument representations the system prompt
permits (object or array of single-pair objects). It preserves call order and
value types. A grammar-guard rejection is always treated as a rejected command,
even if its generated prefix is valid JSON. Truncated candidate generations
cannot pass the gate. Baseline errors remain visible in the correctness counts;
report counts and case IDs must be reviewed before using the model.

Peak memory covers the entire Java/native process, not OS filesystem page cache.
On non-Windows platforms, private commit is unavailable and the strict memory gate
cannot pass. Snapshot file size is reported separately. Inspect individual runs
for variance before enabling any candidate. Lifecycle results and any native
failure logs are saved as `recovery-<mode>.*.log`. A crash, assertion, unfinished
reference, or different restored output makes the corresponding candidate fail.

Optional configuration overrides are `--context`, `--batch`, `--max-tokens`,
`--java-home`, `--candidate`, `--grammar`, `--grammar-guard`,
`--extra-buffer-types`, and `--build`.
Defaults match the app (1024/512/384); increasing
context to make evaluation pass would change the memory comparison and must be
reported explicitly. Test different CPU thread counts as separate experiments.

To run only the C++ helper checks while llama.cpp is unavailable:

```powershell
cmake -S tools/latency -B build/latency-checks -DMUNSHI_TESTS_ONLY=ON
cmake --build build/latency-checks --config Release
ctest --test-dir build/latency-checks -C Release --output-on-failure
```
