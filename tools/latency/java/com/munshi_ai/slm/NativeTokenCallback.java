package com.munshi_ai.slm;

public interface NativeTokenCallback {
    boolean onToken(byte[] bytes);
}
