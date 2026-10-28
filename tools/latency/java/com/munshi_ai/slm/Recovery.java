package com.munshi_ai.slm;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Exercises the actual JNI bridge, separately from timed runs. Requires the real model. */
public final class Recovery {
    static int checks;
    static int truncatedReferences;
    static byte[] grammar;
    static final class Result {
        final byte[] output;
        final long[] stats;
        Result(byte[] output, long[] stats) { this.output = output; this.stats = stats; }
    }
    static void require(boolean condition, String description) {
        if (!condition) throw new IllegalStateException(description);
        ++checks;
    }
    static Result generate(LlamaNative n, long h, String prompt, int maxTokens, NativeTokenCallback callback) {
        long[] stats = new long[6];
        byte[] output = n.nativeGenerate(h, Bench.bytes(prompt), maxTokens, 0f, 40, 0.95f, 1234,
            grammar, true, callback, stats);
        return new Result(output, stats);
    }
    static void same(Result actual, Result expected, String description) {
        require(actual.output != null && actual.stats[4] == expected.stats[4] &&
            (actual.stats[4] == 0 || actual.stats[4] == 1 || actual.stats[4] == 4), description + ": finish status differs from reference");
        require(Arrays.equals(actual.output, expected.output), description + ": output differs from fresh evaluation");
        require(actual.stats[0] == expected.stats[0] && actual.stats[1] == expected.stats[1], description + ": token counts differ");
    }
    static long load(LlamaNative n, String[] args) {
        long h = n.nativeLoad(Bench.bytes(Path.of(args[1]).toAbsolutePath().toString()),
            Integer.parseInt(args[5]), Integer.parseInt(args[6]), Integer.parseInt(args[4]), 0, true,
            args.length <= 10 || !args[10].equals("no-repack"));
        if (h == 0) throw new IllegalStateException(Bench.text(n.nativeLastError()));
        return h;
    }
    public static void main(String[] args) throws Exception {
        // library model inputs.tsv mode threads context batch maxTokens
        System.load(Path.of(args[0]).toAbsolutePath().toString());
        LlamaNative n = new LlamaNative();
        List<String> lines = Files.readAllLines(Path.of(args[2]), StandardCharsets.UTF_8);
        boolean cached = args[3].equals("cached");
        int maxTokens = Integer.parseInt(args[7]);
        grammar = args.length > 8 && !args[8].equals("-") ? Files.readAllBytes(Path.of(args[8])) : null;
        Path directory = Path.of(args[2]).toAbsolutePath().getParent();
        Path cache = Files.createTempFile(directory, "recovery-prefix-", ".state");
        String system = Bench.decode(lines.get(0).split("\t")[1]);
        List<String> prompts = new ArrayList<>();
        List<Result> expected = new ArrayList<>();
        String changedPrompt;
        Result changedExpected;
        final long h = load(n, args);
        try {
            if (args.length > 9 && args[9].equals("guard")) n.nativeSetGrammarGuard(h, true);
            // Every reference uses the original fresh-context path. No prefix configured.
            for (String line : lines) {
                String[] fields = line.split("\t");
                String prompt = Bench.format(n, h, Bench.decode(fields[1]), Bench.decode(fields[2]));
                Result reference = generate(n, h, prompt, maxTokens, null);
                require(reference.output != null && (reference.stats[4] == 0 || reference.stats[4] == 1 || reference.stats[4] == 4),
                    "Fresh reference failed for " + fields[0] + ": status " + reference.stats[4]);
                if (reference.stats[4] == 1) ++truncatedReferences;
                prompts.add(prompt);
                expected.add(reference);
            }
            String command = Bench.decode(lines.get(0).split("\t")[2]);
            changedPrompt = Bench.format(n, h, "Follow the rules below.\n" + system, command);
            require(!changedPrompt.equals(prompts.get(0)), "Chat template must preserve changed system instructions");
            changedExpected = generate(n, h, changedPrompt, maxTokens, null);
            require(changedExpected.output != null && (changedExpected.stats[4] == 0 || changedExpected.stats[4] == 4),
                "Changed-system reference must finish or be safely rejected");
            if (cached) Bench.configurePrefix(n, h, system, cache);

            // Catch recurrent-state contamination across all distinct commands.
            for (int i = 0; i < prompts.size(); ++i) {
                Result actual = generate(n, h, prompts.get(i), maxTokens, null);
                same(actual, expected.get(i), "Sequential request " + i);
                if (cached) require(actual.stats[5] > 0, "Expected prefix reuse for request " + i);
                else require(actual.stats[5] == 0, "Unexpected cache reuse");
            }
            if (cached) {
                require(Files.size(cache) > 0, "A prefix snapshot must have been written");
                Files.delete(cache);
                Result evicted = generate(n, h, prompts.get(0), maxTokens, null);
                same(evicted, expected.get(0), "Evicted snapshot fallback");
                require(evicted.stats[5] == 0 && Files.size(cache) > 0, "Evicted state must be recreated");
                Result restored = generate(n, h, prompts.get(0), maxTokens, null);
                same(restored, expected.get(0), "Reuse recreated snapshot");
                require(restored.stats[5] > 0, "Recreated snapshot must be reused");

                Files.write(cache, new byte[] {0, 1, 2, 3});
                Result corrupt = generate(n, h, prompts.get(0), maxTokens, null);
                same(corrupt, expected.get(0), "Corrupt snapshot fallback");
                require(corrupt.stats[5] == 0 && Files.size(cache) > 4, "Corrupt state must be replaced");
            }
            Result changed = generate(n, h, changedPrompt, maxTokens, null);
            same(changed, changedExpected, "Changed system prompt");
            require(changed.stats[5] == 0, "Changed system must not reuse a mismatched prefix");
            same(generate(n, h, prompts.get(0), maxTokens, null), expected.get(0), "Return to original system");

            if (grammar != null) {
                byte[] originalGrammar = grammar;
                grammar = Bench.bytes("this is not a grammar");
                Result invalidGrammar = generate(n, h, prompts.get(0), maxTokens, null);
                grammar = originalGrammar;
                require(invalidGrammar.output == null && invalidGrammar.stats[4] == -6,
                    "Invalid grammar must fail closed");
                same(generate(n, h, prompts.get(0), maxTokens, null), expected.get(0), "Retry after invalid grammar");
            }

            Result stopped = generate(n, h, prompts.get(0), maxTokens, chunk -> false);
            require(stopped.stats[4] == 3 && stopped.stats[1] > 0, "Listener must stop generation");
            same(generate(n, h, prompts.get(0), maxTokens, null), expected.get(0), "Retry after listener stop");
            Result cancelled = generate(n, h, prompts.get(0), maxTokens, chunk -> {
                n.nativeCancel(h);
                return true;
            });
            require(cancelled.stats[4] == 2, "Cancellation must be reported");
            same(generate(n, h, prompts.get(0), maxTokens, null), expected.get(0), "Retry after cancellation");

            Result truncated = generate(n, h, prompts.get(0), 1, null);
            require(truncated.stats[4] == 1 && truncated.stats[1] == 1, "One-token limit must be reported");
            same(generate(n, h, prompts.get(0), maxTokens, null), expected.get(0), "Retry after token limit");
            Result tooLong = generate(n, h, "unrelated input ".repeat(32768), maxTokens, null);
            require(tooLong.output == null && tooLong.stats[4] == -2, "Oversized prompt must be rejected");
            same(generate(n, h, prompts.get(0), maxTokens, null), expected.get(0), "Retry after oversized prompt");

            n.nativeConfigurePrefix(h, null, null, true);
            Result disabled = generate(n, h, prompts.get(0), maxTokens, null);
            same(disabled, expected.get(0), "Disable cache");
            require(disabled.stats[5] == 0, "Disabling must prevent cache reuse");
            if (cached) require(!Files.exists(cache), "Disabling must remove configured snapshot");
            if (cached) {
                // Nonexistent parent: cache write failure must preserve inference.
                Path absent = cache.resolve("absent-parent").resolve("state.bin");
                Bench.configurePrefix(n, h, system, absent);
                Result unwritable = generate(n, h, prompts.get(0), maxTokens, null);
                same(unwritable, expected.get(0), "Unwritable snapshot path");
                require(unwritable.stats[5] == 0, "Write failure must not report cache reuse");
            }
        } finally {
            n.nativeUnload(h);
            Files.deleteIfExists(cache);
        }
        final long reloaded = load(n, args);
        try {
            if (args.length > 9 && args[9].equals("guard")) n.nativeSetGrammarGuard(reloaded, true);
            if (cached) Bench.configurePrefix(n, reloaded, system, cache);
            Result first = generate(n, reloaded, prompts.get(0), maxTokens, null);
            same(first, expected.get(0), "Freshly reloaded model");
            if (cached) require(first.stats[5] > 0, "Reload must use its newly prepared prefix state");
            else require(first.stats[5] == 0, "Reload must not reuse a prefix state");
            if (cached) {
                same(generate(n, reloaded, prompts.get(0), maxTokens, null), expected.get(0), "Reuse after reload");
            }
        } finally {
            n.nativeUnload(reloaded);
            Files.deleteIfExists(cache);
        }
        System.out.println("{\"passed\":true,\"mode\":\"" + args[3] + "\",\"checks\":" + checks +
            ",\"truncatedReferences\":" + truncatedReferences + "}");
    }
}
