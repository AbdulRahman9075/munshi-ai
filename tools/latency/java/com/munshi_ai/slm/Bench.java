package com.munshi_ai.slm;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class Bench {
    static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    static String text(byte[] value) { return value == null ? "" : new String(value, StandardCharsets.UTF_8); }
    static String b64(byte[] value) { return Base64.getEncoder().encodeToString(value == null ? new byte[0] : value); }
    static String decode(String value) { return text(Base64.getDecoder().decode(value)); }
    static String format(LlamaNative n, long h, String system, String user) {
        byte[] result = n.nativeApplyChatTemplate(h, bytes(system), bytes(user));
        // Matches PromptBuilder's current fallback, including its lack of a system prompt.
        return result == null ? user : text(result);
    }
    static void configurePrefix(LlamaNative n, long h, String system, Path cache) {
        String a = format(n, h, system, "A_MUNSHI_PREFIX_PROBE");
        String b = format(n, h, system, "B_MUNSHI_PREFIX_PROBE");
        int i = 0;
        while (i < Math.min(a.length(), b.length()) && a.charAt(i) == b.charAt(i)) ++i;
        n.nativeConfigurePrefix(h, bytes(a.substring(0, i)), bytes(cache.toString()), true);
    }
    public static void main(String[] args) throws Exception {
        // library model input.tsv mode threads rounds context batch maxTokens
        System.load(Path.of(args[0]).toAbsolutePath().toString());
        LlamaNative n = new LlamaNative();
        List<String> inputs = Files.readAllLines(Path.of(args[2]), StandardCharsets.UTF_8);
        int rounds = Integer.parseInt(args[5]);
        byte[] grammar = args.length > 9 && !args[9].equals("-") ? Files.readAllBytes(Path.of(args[9])) : null;
        boolean extraBufferTypes = args.length <= 11 || !args[11].equals("no-repack");
        long h = n.nativeLoad(bytes(Path.of(args[1]).toAbsolutePath().toString()),
            Integer.parseInt(args[6]), Integer.parseInt(args[7]), Integer.parseInt(args[4]), 0, true, extraBufferTypes);
        if (h == 0) throw new IllegalStateException(text(n.nativeLastError()));
        if (args.length > 10 && args[10].equals("guard")) n.nativeSetGrammarGuard(h, true);
        Path cache = Files.createTempFile(Path.of(args[2]).toAbsolutePath().getParent(), "prefix-", ".state");
        try {
            String system = decode(inputs.get(0).split("\t")[1]);
            long prefixPreparationMs = 0;
            if (args[3].equals("cached")) {
                long prepareStarted = System.nanoTime();
                configurePrefix(n, h, system, cache);
                prefixPreparationMs = (System.nanoTime() - prepareStarted) / 1_000_000;
            }
            System.out.println("{\"type\":\"info\",\"modelBase64\":\"" + b64(n.nativeModelDesc(h)) +
                "\",\"systemBase64\":\"" + b64(n.nativeSystemInfo()) +
                "\",\"prefixPreparationMs\":" + prefixPreparationMs + "}");
            for (int round = 0; round < rounds; ++round) {
                for (String line : inputs) {
                    String[] fields = line.split("\t");
                    long start = System.nanoTime();
                    String prompt = format(n, h, decode(fields[1]), decode(fields[2]));
                    long[] stats = new long[6];
                    byte[] result = n.nativeGenerate(h, bytes(prompt), Integer.parseInt(args[8]),
                        0f, 40, 0.95f, 1234, grammar, true, null, stats);
                    double wallMs = (System.nanoTime() - start) / 1e6;
                    System.out.println("{\"type\":\"sample\",\"id\":\"" + fields[0] + "\",\"round\":" + round +
                        ",\"wallMs\":" + wallMs + ",\"stats\":" + Arrays.toString(stats) +
                        ",\"outputBase64\":\"" + b64(result) + "\"}");
                }
            }
            long[] memory = n.nativeMemoryStats();
            System.out.println("{\"type\":\"memory\",\"peakRssBytes\":" + memory[0] +
                ",\"peakPrivateBytes\":" + memory[1] + ",\"snapshotBytes\":" + Files.size(cache) + "}");
        } finally {
            n.nativeUnload(h);
            Files.deleteIfExists(cache);
        }
    }
}
