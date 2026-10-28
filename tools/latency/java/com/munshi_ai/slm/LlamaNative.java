package com.munshi_ai.slm;

// Same registered JNI interface as the Android class; no Android emulator needed.
public final class LlamaNative {
    public native long nativeLoad(byte[] path, int context, int batch, int threads, int gpuLayers, boolean mmap, boolean extraBufferTypes);
    public native void nativeUnload(long engine);
    public native void nativeConfigurePrefix(long engine, byte[] prefix, byte[] path, boolean addSpecial);
    public native void nativeCancel(long engine);
    public native void nativeSetGrammarGuard(long engine, boolean enabled);
    public native byte[] nativeLastError();
    public native byte[] nativeSystemInfo();
    public native byte[] nativeModelDesc(long engine);
    public native byte[] nativeApplyChatTemplate(long engine, byte[] system, byte[] user);
    public native byte[] nativeGenerate(long engine, byte[] prompt, int maxTokens, float temperature,
        int topK, float topP, int seed, byte[] grammar, boolean addSpecial, NativeTokenCallback callback, long[] stats);
    public native long[] nativeMemoryStats();
}
