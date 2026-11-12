// JNI bridge between Kotlin (com.munshi_ai.slm.LlamaNative) and llama.cpp.
//
// Methods are registered by name in JNI_OnLoad, so the package name can contain underscores.
// If you rename the Kotlin package, change the two class-path strings below.
//
// Written against the current llama.cpp C API (llama_model_load_from_file, llama_init_from_model,
// llama_get_memory/llama_memory_clear, llama_vocab_*). Use a llama.cpp checkout from 2025 or later.

#include <jni.h>
#include <cstdio>
#ifdef __ANDROID__
#include <android/log.h>
#endif

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <string>
#include <vector>

#include "llama.h"
#include "inference_helpers.h"

#ifdef MUNSHI_DESKTOP_BENCH
#ifdef _WIN32
#define NOMINMAX
#include <windows.h>
#include <psapi.h>
#else
#include <sys/resource.h>
#endif
#endif

static const char * kNativeClass = "com/munshi_ai/slm/LlamaNative";
static const char * kCallbackSig = "Lcom/munshi_ai/slm/NativeTokenCallback;";

#define TAG "MunshiSLM"
#ifdef __ANDROID__
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#else
#define LOGI(...) ((void) 0)
#define LOGE(...) std::fprintf(stderr, __VA_ARGS__)
#endif

namespace {

struct Engine {
    llama_model *        model = nullptr;
    llama_context *      ctx   = nullptr;
    const llama_vocab *  vocab = nullptr;
    int                  n_ctx   = 0;
    int                  n_batch = 0;
    std::atomic<bool>    cancel{false};
    // File-backed state is required for recurrent/hybrid models: truncating a KV
    // sequence alone cannot restore their recurrent state. No second context or
    // in-memory state snapshot is retained.
    std::vector<llama_token> prefix_tokens;
    std::string prefix_path;
    bool prefix_ready = false;
    bool grammar_guard = false;
};

std::string g_last_error;

void log_to_android(enum ggml_log_level level, const char * text, void *) {
#ifdef __ANDROID__
    int prio = ANDROID_LOG_INFO;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  prio = ANDROID_LOG_WARN;  break;
        case GGML_LOG_LEVEL_DEBUG: return;   // too noisy
        default: break;
    }
    __android_log_write(prio, TAG, text);
#else
    if (level == GGML_LOG_LEVEL_WARN || level == GGML_LOG_LEVEL_ERROR) std::fputs(text, stderr);
#endif
}

// Support the pinned llama.cpp API as well as older checkouts which used a bool.
template <typename Params>
auto set_mmap(Params & params, bool enabled, int) -> decltype(params.use_mmap = enabled, void()) {
    params.use_mmap = enabled;
}
template <typename Params>
auto set_mmap(Params & params, bool enabled, long) -> decltype(params.load_mode, void()) {
    // llama_load_mode: NONE=0, MMAP=1.
    params.load_mode = static_cast<decltype(params.load_mode)>(enabled ? 1 : 0);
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
                  jint n_threads, jint n_gpu_layers, jboolean use_mmap, jboolean use_extra_bufts) {
    ensure_backend();
    g_last_error.clear();
    const std::string path = bytes_to_string(env, jpath);


    llama_model_params mp = llama_model_default_params();
    //GPU line
    mp.n_gpu_layers = n_gpu_layers;
    set_mmap(mp, use_mmap == JNI_TRUE, 0);
    mp.use_extra_bufts = use_extra_bufts == JNI_TRUE;
#ifdef MUNSHI_NO_EXTRA_BUFTS
    mp.use_extra_bufts = false;
#endif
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
#ifndef MUNSHI_BASELINE_SAMPLER
    // Every decode below requests logits for only the final token. Reserving
    // n_batch output rows wastes memory with this model's 248k-token vocabulary.
    cp.n_outputs_max = 1;
    cp.n_outputs_max_per_seq = 1;
#endif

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
    if (!e->prefix_path.empty()) std::remove(e->prefix_path.c_str());
    if (e->ctx)   llama_free(e->ctx);
    if (e->model) llama_model_free(e->model);
    delete e;
}

void native_configure_prefix(JNIEnv * env, jobject, jlong handle, jbyteArray jprefix,
                             jbyteArray jpath, jboolean add_special) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    if (e == nullptr) return;
    if (!e->prefix_path.empty()) std::remove(e->prefix_path.c_str());
    e->prefix_tokens.clear();
    e->prefix_ready = false;
    e->prefix_path = bytes_to_string(env, jpath);
    const std::string prefix = bytes_to_string(env, jprefix);
    if (prefix.empty() || e->prefix_path.empty()) return;
    if (!tokenize(e->vocab, prefix, add_special == JNI_TRUE, e->prefix_tokens)) return;
    // The last token can merge with the first user token under BPE. Matching the
    // remaining token IDs below is mandatory even with this conservative boundary.
    if (!e->prefix_tokens.empty()) e->prefix_tokens.pop_back();
    // A cache boundary in the middle of a decode batch changes floating-point
    // evaluation order on recurrent models. Save only whole baseline batches.
    e->prefix_tokens.resize(munshi::complete_batch_prefix(e->prefix_tokens.size(), (size_t) e->n_batch));
    if (e->prefix_tokens.empty()) return;

    // Prepare and persist the invariant prompt while the model is loading so
    // the user's first command pays only for its command-specific suffix.
    llama_memory_clear(llama_get_memory(e->ctx), true);
    bool decoded = true;
    for (size_t i = 0; i < e->prefix_tokens.size();) {
        const size_t n = std::min((size_t) e->n_batch, e->prefix_tokens.size() - i);
        if (llama_decode(e->ctx, llama_batch_get_one(e->prefix_tokens.data() + i, (int) n)) != 0) {
            decoded = false;
            break;
        }
        i += n;
    }
    if (decoded) {
        e->prefix_ready = llama_state_seq_save_file(e->ctx, e->prefix_path.c_str(), 0,
                                                   e->prefix_tokens.data(), e->prefix_tokens.size()) > 0;
    }
    if (!e->prefix_ready) {
        llama_memory_clear(llama_get_memory(e->ctx), true);
        std::remove(e->prefix_path.c_str());
    }
}

void native_cancel(JNIEnv *, jobject, jlong handle) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    if (e != nullptr) e->cancel.store(true);
}

void native_set_grammar_guard(JNIEnv *, jobject, jlong handle, jboolean enabled) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    if (e != nullptr) e->grammar_guard = enabled == JNI_TRUE;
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

// stats[0..4] as before; [5]=cached prompt tokens. Prompt time includes state I/O.
// status: 0 end of text, 1 max tokens reached, 2 cancelled, 3 stopped by listener, 4 grammar rejected output,
//         -1 tokenize failed, -2 prompt too long, -3 prompt decode failed, -4 generation failed,
//         -5 not loaded, -6 grammar invalid
jbyteArray native_generate(JNIEnv * env, jobject, jlong handle, jbyteArray jprompt, jint max_tokens,
                           jfloat temperature, jint top_k, jfloat top_p, jint seed, jbyteArray jgrammar,
                           jboolean add_special, jobject callback, jlongArray jstats) {
    Engine * e = reinterpret_cast<Engine *>(handle);
    jlong stats[6] = {0, 0, 0, 0, 0, 0};
    auto finish = [&](int status) {
        stats[4] = status;
        if (jstats != nullptr) env->SetLongArrayRegion(jstats, 0, std::min<jsize>(6, env->GetArrayLength(jstats)), stats);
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
    llama_memory_clear(llama_get_memory(e->ctx), true);
    const bool cacheable = munshi::has_prefix(tokens, e->prefix_tokens) && !e->prefix_path.empty();
    int start = 0;
    if (cacheable && e->prefix_ready) {
        std::vector<llama_token> restored(e->prefix_tokens.size());
        size_t count = 0;
        const size_t loaded = llama_state_seq_load_file(e->ctx, e->prefix_path.c_str(), 0,
                                                       restored.data(), restored.size(), &count);
        if (loaded > 0 && count == restored.size() && restored == e->prefix_tokens) {
            start = (int) restored.size();
            stats[5] = start;
        } else {
            // A missing/corrupt/incompatible file must never affect a command.
            e->prefix_ready = false;
            llama_memory_clear(llama_get_memory(e->ctx), true);
        }
    }
    for (int i = start; i < n_prompt;) {
        if (e->cancel.load()) { finish(2); return string_to_bytes(env, ""); }
        int n = std::min(e->n_batch, n_prompt - i);
        const int boundary = cacheable ? (int) e->prefix_tokens.size() : 0;
        if (i < boundary) n = std::min(n, boundary - i);
        if (llama_decode(e->ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) { finish(-3); return nullptr; }
        i += n;
        if (cacheable && !e->prefix_ready && i == boundary) {
            e->prefix_ready = llama_state_seq_save_file(e->ctx, e->prefix_path.c_str(), 0,
                                                       e->prefix_tokens.data(), e->prefix_tokens.size()) > 0;
            if (!e->prefix_ready) std::remove(e->prefix_path.c_str());
        }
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
        if (samplers.grammar == nullptr) {
            LOGE("grammar could not be parsed");
            finish(-6);
            return nullptr;
        }
    }

    const int n_vocab = llama_vocab_n_tokens(e->vocab);
#ifdef MUNSHI_BASELINE_SAMPLER
    const bool direct_greedy = false;
#else
    const bool direct_greedy = temperature <= 0.0f && (samplers.grammar == nullptr || e->grammar_guard);
#endif
    std::vector<llama_token_data> cands(direct_greedy ? 0 : (size_t) n_vocab);
    auto fill_candidates = [&]() -> llama_token_data_array {
        const float * logits = llama_get_logits_ith(e->ctx, -1);
        for (int i = 0; i < n_vocab; i++) cands[(size_t) i] = llama_token_data{(llama_token) i, logits[i], 0.0f};
        return llama_token_data_array{cands.data(), cands.size(), -1, false};
    };

    // Pick the model's favourite token first and only consult the grammar to double-check it.
    // Applying the grammar to the whole vocabulary on every token is far too slow on a phone.
    bool grammar_rejected = false;
    auto sample = [&]() -> llama_token {
        llama_token_data_array arr{};
        llama_token tok;
        if (direct_greedy) {
            tok = (llama_token) munshi::greedy_token(llama_get_logits_ith(e->ctx, -1), n_vocab);
        } else {
            arr = fill_candidates();
            llama_sampler_apply(samplers.chain, &arr);
            tok = arr.data[arr.selected].id;
        }

        if (samplers.grammar != nullptr) {
            llama_token_data single = {tok, 1.0f, 0.0f};
            llama_token_data_array single_arr = {&single, 1, -1, false};
            llama_sampler_apply(samplers.grammar, &single_arr);
            if (single_arr.data[0].logit == -INFINITY) {          // grammar rejects it: choose again under the grammar
                if (e->grammar_guard) {
                    grammar_rejected = true;
                    return LLAMA_TOKEN_NULL;
                }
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
        if (grammar_rejected) { status = 4; break; }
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
    LOGI("request timings: prompt_tokens=%d cached_tokens=%lld prompt_ms=%lld output_tokens=%d generation_ms=%lld finish=%d",
         n_prompt, (long long) stats[5], (long long) stats[2], n_gen, (long long) stats[3], status);

    finish(status);
    if (status < 0) return nullptr;
    return string_to_bytes(env, result);
}

#ifdef MUNSHI_DESKTOP_BENCH
jlongArray native_memory_stats(JNIEnv * env, jobject) {
    jlong values[2] = {-1, -1};
#ifdef _WIN32
    PROCESS_MEMORY_COUNTERS_EX counters{};
    counters.cb = sizeof(counters);
    if (GetProcessMemoryInfo(GetCurrentProcess(), reinterpret_cast<PROCESS_MEMORY_COUNTERS *>(&counters), sizeof(counters))) {
        values[0] = (jlong) counters.PeakWorkingSetSize;
        values[1] = (jlong) counters.PeakPagefileUsage;
    }
#else
    struct rusage usage{};
    if (getrusage(RUSAGE_SELF, &usage) == 0) {
#ifdef __APPLE__
        values[0] = usage.ru_maxrss;
#else
        values[0] = usage.ru_maxrss * 1024LL;
#endif
    }
#endif
    jlongArray result = env->NewLongArray(2);
    if (result) env->SetLongArrayRegion(result, 0, 2, values);
    return result;
}
#endif

const JNINativeMethod kMethods[] = {
#ifdef MUNSHI_DESKTOP_BENCH
    {"nativeMemoryStats",       "()[J",                                                      (void *) native_memory_stats},
#endif
    {"nativeLoad",              "([BIIIIZZ)J",                                               (void *) native_load},
    {"nativeUnload",            "(J)V",                                                      (void *) native_unload},
    {"nativeConfigurePrefix",   "(J[B[BZ)V",                                                 (void *) native_configure_prefix},
    {"nativeCancel",            "(J)V",                                                      (void *) native_cancel},
    {"nativeSetGrammarGuard",   "(JZ)V",                                                     (void *) native_set_grammar_guard},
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
