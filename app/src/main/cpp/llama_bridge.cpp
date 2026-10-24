// JNI bridge between Kotlin (com.munshi_ai.slm.LlamaNative) and llama.cpp.
//
// Methods are registered by name in JNI_OnLoad, so the package name can contain underscores.
// If you rename the Kotlin package, change the two class-path strings below.
//
// Written against the current llama.cpp C API (llama_model_load_from_file, llama_init_from_model,
// llama_get_memory/llama_memory_clear, llama_vocab_*). Use a llama.cpp checkout from 2025 or later.

#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <string>
#include <vector>

#include "llama.h"

static const char * kNativeClass = "com/munshi_ai/slm/LlamaNative";
static const char * kCallbackSig = "Lcom/munshi_ai/slm/NativeTokenCallback;";

#define TAG "MunshiSLM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct Engine {
    llama_model *        model = nullptr;
    llama_context *      ctx   = nullptr;
    const llama_vocab *  vocab = nullptr;
    int                  n_ctx   = 0;
    int                  n_batch = 0;
    std::atomic<bool>    cancel{false};
};

std::string g_last_error;

void log_to_android(enum ggml_log_level level, const char * text, void *) {
    int prio = ANDROID_LOG_INFO;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  prio = ANDROID_LOG_WARN;  break;
        case GGML_LOG_LEVEL_DEBUG: return;   // too noisy
        default: break;
    }
    __android_log_write(prio, TAG, text);
}

void ensure_backend() {
    static bool done = false;
    if (!done) {
        llama_log_set(log_to_android, nullptr);
        llama_backend_init();
        done = true;
    }
}

// ----------------------------------------------------------------- JNI helpers
// Text crosses JNI as UTF-8 byte arrays (not jstring) so Urdu and emoji are never mangled.

std::string bytes_to_string(JNIEnv * env, jbyteArray arr) {
    if (arr == nullptr) return std::string();
    const jsize n = env->GetArrayLength(arr);
    std::string s((size_t) n, '\0');
    if (n > 0) env->GetByteArrayRegion(arr, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

jbyteArray string_to_bytes(JNIEnv * env, const std::string & s) {
    jbyteArray arr = env->NewByteArray((jsize) s.size());
    if (arr != nullptr && !s.empty()) {
        env->SetByteArrayRegion(arr, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    }
    return arr;
}

// Length of the longest prefix of s that does not end in the middle of a UTF-8 character.
size_t valid_utf8_prefix_len(const std::string & s) {
    const size_t n = s.size();
    size_t i = n;
    for (int back = 0; i > 0 && back < 4; back++) {
        const unsigned char c = (unsigned char) s[i - 1];
        if ((c & 0xC0) == 0x80) { i--; continue; }            // continuation byte, keep looking back
        size_t need = 1;
        if      ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        const size_t have = n - (i - 1);
        return have < need ? (i - 1) : n;                     // incomplete character: hold it back
    }
    return n;
}

// ------------------------------------------------------------ llama.cpp helpers

bool tokenize(const llama_vocab * vocab, const std::string & text, bool add_special, std::vector<llama_token> & out) {
    int n = llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), nullptr, 0, add_special, true);
    if (n < 0) n = -n;
    if (n == 0) return false;
    out.resize((size_t) n);
    const int r = llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), out.data(), (int32_t) out.size(), add_special, true);
    if (r < 0) return false;
    out.resize((size_t) r);
    return true;
}

std::string token_to_piece(const llama_vocab * vocab, llama_token tok) {
    std::string piece(32, '\0');
    int n = llama_token_to_piece(vocab, tok, &piece[0], (int32_t) piece.size(), 0, true);
    if (n < 0) {
        piece.resize((size_t) -n);
        n = llama_token_to_piece(vocab, tok, &piece[0], (int32_t) piece.size(), 0, true);
    }
    piece.resize(n > 0 ? (size_t) n : 0);
    return piece;
}

struct SamplerHolder {
    llama_sampler * chain   = nullptr;
    llama_sampler * grammar = nullptr;
    ~SamplerHolder() {
        if (chain)   llama_sampler_free(chain);
        if (grammar) llama_sampler_free(grammar);
    }
};

// ===================================================================== natives

jlong native_load(JNIEnv * env, jobject, jbyteArray jpath, jint n_ctx, jint n_batch,
                  jint n_threads, jint n_gpu_layers, jboolean use_mmap) {
    ensure_backend();
    g_last_error.clear();
    const std::string path = bytes_to_string(env, jpath);


    llama_model_params mp = llama_model_default_params();
    //GPU line
    mp.n_gpu_layers = n_gpu_layers;
    //CPU line
    //mp.n_gpu_layers = 0;

    llama_model * model = llama_model_load_from_file(path.c_str(), mp);
    if (model == nullptr) {
        g_last_error = "llama.cpp could not load the model file (wrong format, corrupted, or not enough memory): " + path;
        return 0;
    }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx           = (uint32_t) n_ctx;
    cp.n_batch         = (uint32_t) n_batch;
    cp.n_threads       = n_threads;
    cp.n_threads_batch = n_threads;

    llama_context * ctx = llama_init_from_model(model, cp);
    if (ctx == nullptr) {
        llama_model_free(model);
        g_last_error = "llama.cpp could not create a context (try a smaller context size)";
        return 0;
    }

    Engine * e = new Engine();
    e->model   = model;
    e->ctx     = ctx;
    e->vocab   = llama_model_get_vocab(model);
    e->n_ctx   = (int) llama_n_ctx(ctx);
    e->n_batch = (int) llama_n_batch(ctx);
    LOGI("model loaded: n_ctx=%d n_batch=%d threads=%d", e->n_ctx, e->n_batch, (int) n_threads);
    return reinterpret_cast<jlong>(e);
}

void native_unload(JNIEnv *, jobject, jlong handle) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    if (e == nullptr) return;
    if (e->ctx)   llama_free(e->ctx);
    if (e->model) llama_model_free(e->model);
    delete e;
}

void native_cancel(JNIEnv *, jobject, jlong handle) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    if (e != nullptr) e->cancel.store(true);
}

jbyteArray native_last_error(JNIEnv * env, jobject) {
    return string_to_bytes(env, g_last_error);
}

jbyteArray native_system_info(JNIEnv * env, jobject) {
    const char * info = llama_print_system_info();
    return string_to_bytes(env, info ? info : "");
}

jbyteArray native_model_desc(JNIEnv * env, jobject, jlong handle) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    if (e == nullptr) return nullptr;
    char buf[256] = {0};
    llama_model_desc(e->model, buf, sizeof(buf));
    return string_to_bytes(env, buf);
}

// Formats system + user text with the chat template stored inside the GGUF file.
// Returns null if the model has no template (Kotlin then falls back to ChatML).
jbyteArray native_apply_chat_template(JNIEnv * env, jobject, jlong handle, jbyteArray jsystem, jbyteArray juser) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    if (e == nullptr) return nullptr;
    const char * tmpl = llama_model_chat_template(e->model, nullptr);
    if (tmpl == nullptr) return nullptr;

    const std::string system = bytes_to_string(env, jsystem);
    const std::string user   = bytes_to_string(env, juser);

    std::vector<llama_chat_message> msgs;
    if (!system.empty()) msgs.push_back({"system", system.c_str()});
    msgs.push_back({"user", user.c_str()});

    const int32_t need = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, nullptr, 0);
    if (need < 0) return nullptr;
    std::string out((size_t) need, '\0');
    const int32_t got = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, &out[0], (int32_t) out.size());
    if (got < 0) return nullptr;
    out.resize((size_t) got);
    return string_to_bytes(env, out);
}

// stats[0]=prompt tokens, [1]=generated tokens, [2]=prompt eval ms, [3]=generation ms, [4]=status
// status: 0 end of text, 1 max tokens reached, 2 cancelled, 3 stopped by listener,
//         -1 tokenize failed, -2 prompt too long, -3 prompt decode failed, -4 generation failed, -5 not loaded
jbyteArray native_generate(JNIEnv * env, jobject, jlong handle, jbyteArray jprompt, jint max_tokens,
                           jfloat temperature, jint top_k, jfloat top_p, jint seed, jbyteArray jgrammar,
                           jboolean add_special, jobject callback, jlongArray jstats) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    jlong stats[5] = {0, 0, 0, 0, 0};
    auto finish = [&](int status) {
        stats[4] = status;
        if (jstats != nullptr) env->SetLongArrayRegion(jstats, 0, 5, stats);
    };

    if (e == nullptr) { finish(-5); return nullptr; }
    e->cancel.store(false);

    const std::string prompt      = bytes_to_string(env, jprompt);
    const std::string grammar_str = bytes_to_string(env, jgrammar);

    std::vector<llama_token> tokens;
    if (!tokenize(e->vocab, prompt, add_special == JNI_TRUE, tokens)) { finish(-1); return nullptr; }
    const int n_prompt = (int) tokens.size();
    stats[0] = n_prompt;
    if (n_prompt >= e->n_ctx - 1) { finish(-2); return nullptr; }
    const int max_new = std::min((int) max_tokens, e->n_ctx - n_prompt);

    // Fresh start for every command: forget the previous prompt.
    llama_memory_clear(llama_get_memory(e->ctx), true);

    // ---- optional streaming callback
    jmethodID on_token = nullptr;
    if (callback != nullptr) {
        jclass cls = env->GetObjectClass(callback);
        on_token = env->GetMethodID(cls, "onToken", "([B)Z");
        env->DeleteLocalRef(cls);
    }
    auto emit = [&](const std::string & chunk) -> bool {   // false = listener asked to stop
        if (callback == nullptr || on_token == nullptr || chunk.empty()) return true;
        jbyteArray arr = string_to_bytes(env, chunk);
        const jboolean keep_going = env->CallBooleanMethod(callback, on_token, arr);
        env->DeleteLocalRef(arr);
        if (env->ExceptionCheck()) { env->ExceptionClear(); return false; }
        return keep_going == JNI_TRUE;
    };

    // ---- read the prompt
    const auto t0 = std::chrono::steady_clock::now();
    for (int i = 0; i < n_prompt; i += e->n_batch) {
        const int n = std::min(e->n_batch, n_prompt - i);
        if (llama_decode(e->ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) { finish(-3); return nullptr; }
    }
    const auto t1 = std::chrono::steady_clock::now();
    stats[2] = std::chrono::duration_cast<std::chrono::milliseconds>(t1 - t0).count();

    // ---- samplers: temperature 0 = greedy (best for extraction); otherwise top-k / top-p / temperature
    SamplerHolder samplers;
    samplers.chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(samplers.chain, llama_sampler_init_greedy());
    } else {
        if (top_k > 0) llama_sampler_chain_add(samplers.chain, llama_sampler_init_top_k(top_k));
        if (top_p > 0.0f && top_p < 1.0f) llama_sampler_chain_add(samplers.chain, llama_sampler_init_top_p(top_p, 1));
        llama_sampler_chain_add(samplers.chain, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(samplers.chain, llama_sampler_init_dist((uint32_t) seed));
    }
    if (!grammar_str.empty()) {
        samplers.grammar = llama_sampler_init_grammar(e->vocab, grammar_str.c_str(), "root");
        if (samplers.grammar == nullptr) LOGE("grammar could not be parsed; generating without it");
    }

    const int n_vocab = llama_vocab_n_tokens(e->vocab);
    std::vector<llama_token_data> cands((size_t) n_vocab);
    auto fill_candidates = [&]() -> llama_token_data_array {
        const float * logits = llama_get_logits_ith(e->ctx, -1);
        for (int i = 0; i < n_vocab; i++) cands[(size_t) i] = llama_token_data{(llama_token) i, logits[i], 0.0f};
        return llama_token_data_array{cands.data(), cands.size(), -1, false};
    };

    // Pick the model's favourite token first and only consult the grammar to double-check it.
    // Applying the grammar to the whole vocabulary on every token is far too slow on a phone.
    auto sample = [&]() -> llama_token {
        llama_token_data_array arr = fill_candidates();
        llama_sampler_apply(samplers.chain, &arr);
        llama_token tok = arr.data[arr.selected].id;

        if (samplers.grammar != nullptr) {
            llama_token_data single = {tok, 1.0f, 0.0f};
            llama_token_data_array single_arr = {&single, 1, -1, false};
            llama_sampler_apply(samplers.grammar, &single_arr);
            if (single_arr.data[0].logit == -INFINITY) {          // grammar rejects it: choose again under the grammar
                arr = fill_candidates();
                llama_sampler_apply(samplers.grammar, &arr);
                llama_sampler_apply(samplers.chain, &arr);
                tok = arr.data[arr.selected].id;
            }
            llama_sampler_accept(samplers.grammar, tok);
        }
        llama_sampler_accept(samplers.chain, tok);
        return tok;
    };

    // ---- generate
    std::string result, pending;
    int n_gen  = 0;
    int status = 1;                                                // 1 = ran out of max tokens unless we stop earlier
    const auto t2 = std::chrono::steady_clock::now();
    for (int i = 0; i < max_new; i++) {
        if (e->cancel.load()) { status = 2; break; }

        llama_token tok = sample();
        if (llama_vocab_is_eog(e->vocab, tok)) { status = 0; break; }

        const std::string piece = token_to_piece(e->vocab, tok);
        result  += piece;
        pending += piece;
        n_gen++;

        // Hand over only complete UTF-8 characters (Urdu letters can be split across tokens).
        const size_t ok = valid_utf8_prefix_len(pending);
        if (ok > 0) {
            const std::string chunk = pending.substr(0, ok);
            pending.erase(0, ok);
            if (!emit(chunk)) { status = 3; break; }
        }

        if (llama_decode(e->ctx, llama_batch_get_one(&tok, 1)) != 0) { status = -4; break; }
    }
    const auto t3 = std::chrono::steady_clock::now();
    stats[1] = n_gen;
    stats[3] = std::chrono::duration_cast<std::chrono::milliseconds>(t3 - t2).count();

    finish(status);
    if (status < 0) return nullptr;
    return string_to_bytes(env, result);
}

const JNINativeMethod kMethods[] = {
    {"nativeLoad",              "([BIIIIZ)J",                                                (void *) native_load},
    {"nativeUnload",            "(J)V",                                                      (void *) native_unload},
    {"nativeCancel",            "(J)V",                                                      (void *) native_cancel},
    {"nativeLastError",         "()[B",                                                      (void *) native_last_error},
    {"nativeSystemInfo",        "()[B",                                                      (void *) native_system_info},
    {"nativeModelDesc",         "(J)[B",                                                     (void *) native_model_desc},
    {"nativeApplyChatTemplate", "(J[B[B)[B",                                                 (void *) native_apply_chat_template},
    {"nativeGenerate",          "(J[BIFIFI[BZLcom/munshi_ai/slm/NativeTokenCallback;[J)[B",  (void *) native_generate},
};

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM * vm, void *) {
    JNIEnv * env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass cls = env->FindClass(kNativeClass);
    if (cls == nullptr) {
        LOGE("class %s not found; check the Kotlin package name", kNativeClass);
        return JNI_ERR;
    }
    if (env->RegisterNatives(cls, kMethods, (jint) (sizeof(kMethods) / sizeof(kMethods[0]))) != JNI_OK) {
        LOGE("RegisterNatives failed; the native signatures do not match LlamaNative.kt");
        return JNI_ERR;
    }
    (void) kCallbackSig;
    return JNI_VERSION_1_6;
}
