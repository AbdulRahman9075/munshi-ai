// SSE4.1/SSSE3 kernels for Android x86-64 systems without AVX (including WHPX).
// Layout and eight-lane accumulation match the pinned llama.cpp generic kernels.
// No weights, quantization, precision, or context/output budgets are changed.
#include <smmintrin.h>
#include <cstring>
#include "ggml-quants.h"
#include "ggml-cpu/ggml-cpu-impl.h"
#include "ggml-cpu/simd-mappings.h"

extern "C" {
void __real_ggml_vec_dot_q4_K_q8_K(int, float *, size_t, const void *, size_t, const void *, size_t, int);
void __real_ggml_vec_dot_q6_K_q8_K(int, float *, size_t, const void *, size_t, const void *, size_t, int);
}

namespace {
// Keep independent integer lanes until each block's scale is applied. Reducing
// them earlier would change floating-point summation order and model answers.
inline void accumulate8(__m128i values, __m128i weights, __m128i scale,
                        __m128i & lo, __m128i & hi) {
    const __m128i products = _mm_mullo_epi16(values, weights);
    lo = _mm_add_epi32(lo, _mm_mullo_epi32(_mm_cvtepi16_epi32(products), scale));
    hi = _mm_add_epi32(hi, _mm_mullo_epi32(_mm_cvtepi16_epi32(_mm_srli_si128(products, 8)), scale));
}

inline void scaled_sum(__m128i lo, __m128i hi, float d, float (&sums)[8]) {
    alignas(16) int32_t lanes[8];
    _mm_store_si128(reinterpret_cast<__m128i *>(lanes), lo);
    _mm_store_si128(reinterpret_cast<__m128i *>(lanes + 4), hi);
    for (int lane = 0; lane < 8; ++lane) sums[lane] += d * lanes[lane];
}
}

extern "C" void __wrap_ggml_vec_dot_q4_K_q8_K(
        int n, float * result, size_t bs, const void * vx, size_t bx,
        const void * vy, size_t by, int nrc) {
    if (nrc != 1 || n % QK_K != 0) {
        __real_ggml_vec_dot_q4_K_q8_K(n, result, bs, vx, bx, vy, by, nrc);
        return;
    }
    const auto * x = static_cast<const block_q4_K *>(vx);
    const auto * y = static_cast<const block_q8_K *>(vy);
    const __m128i mask = _mm_set1_epi8(15);
    float sums[8] = {};
    float sumf = 0;
    for (int block = 0; block < n / QK_K; ++block) {
        uint32_t packed[4];
        std::memcpy(packed, x[block].scales, 12);
        packed[3] = ((packed[2] >> 4) & 0x0f0f0f0f) | (((packed[1] >> 6) & 0x03030303) << 4);
        const uint32_t old = packed[1] & 0x3f3f3f3f;
        packed[1] = (packed[2] & 0x0f0f0f0f) | (((packed[0] >> 6) & 0x03030303) << 4);
        packed[2] = old;
        packed[0] &= 0x3f3f3f3f;
        const auto * scales = reinterpret_cast<const uint8_t *>(packed);
        const auto * mins = scales + 8;
        int minimum = 0;
        for (int j = 0; j < QK_K / 16; ++j) minimum += y[block].bsums[j] * mins[j / 2];
        __m128i lo = _mm_setzero_si128(), hi = lo;
        for (int group = 0; group < 8; ++group) {
            const __m128i scale = _mm_set1_epi32(scales[group]);
            for (int chunk = 0; chunk < 4; ++chunk) {
                __m128i q4 = _mm_loadl_epi64(reinterpret_cast<const __m128i *>(x[block].qs + (group / 2) * 32 + chunk * 8));
                if (group & 1) q4 = _mm_srli_epi16(q4, 4);
                q4 = _mm_cvtepu8_epi16(_mm_and_si128(q4, mask));
                const __m128i q8 = _mm_cvtepi8_epi16(_mm_loadl_epi64(
                    reinterpret_cast<const __m128i *>(y[block].qs + group * 32 + chunk * 8)));
                accumulate8(q4, q8, scale, lo, hi);
            }
        }
        scaled_sum(lo, hi, GGML_CPU_FP16_TO_FP32(x[block].d) * y[block].d, sums);
        sumf -= (GGML_CPU_FP16_TO_FP32(x[block].dmin) * y[block].d) * minimum;
    }
    for (int lane = 0; lane < 8; ++lane) sumf += sums[lane];
    *result = sumf;
}

extern "C" void __wrap_ggml_vec_dot_q6_K_q8_K(
        int n, float * result, size_t bs, const void * vx, size_t bx,
        const void * vy, size_t by, int nrc) {
    if (nrc != 1 || n % QK_K != 0) {
        __real_ggml_vec_dot_q6_K_q8_K(n, result, bs, vx, bx, vy, by, nrc);
        return;
    }
    const auto * x = static_cast<const block_q6_K *>(vx);
    const auto * y = static_cast<const block_q8_K *>(vy);
    const __m128i low_mask = _mm_set1_epi8(15);
    const __m128i high_mask = _mm_set1_epi8(3);
    const __m128i offset = _mm_set1_epi8(32);
    float sums[8] = {};
    for (int block = 0; block < n / QK_K; ++block) {
        __m128i lo = _mm_setzero_si128(), hi = lo;
        for (int group = 0; group < 16; ++group) {
            const int part = group % 8;
            const int half = group / 8;
            __m128i low = _mm_loadu_si128(reinterpret_cast<const __m128i *>(x[block].ql + half * 64 + (part % 4) * 16));
            __m128i high = _mm_loadu_si128(reinterpret_cast<const __m128i *>(x[block].qh + half * 32 + (part % 2) * 16));
            if (part >= 4) low = _mm_srli_epi16(low, 4);
            // Variable logical shifts operate on 16-bit lanes; the byte masks
            // below remove bits crossing byte boundaries.
            high = _mm_srl_epi16(high, _mm_cvtsi32_si128((part / 2) * 2));
            high = _mm_slli_epi16(_mm_and_si128(high, high_mask), 4);
            const __m128i values = _mm_sub_epi8(_mm_or_si128(_mm_and_si128(low, low_mask), high), offset);
            const __m128i weights = _mm_loadu_si128(reinterpret_cast<const __m128i *>(y[block].qs + group * 16));
            const __m128i scale = _mm_set1_epi32(x[block].scales[group]);
            accumulate8(_mm_cvtepi8_epi16(values), _mm_cvtepi8_epi16(weights), scale, lo, hi);
            accumulate8(_mm_cvtepi8_epi16(_mm_srli_si128(values, 8)),
                        _mm_cvtepi8_epi16(_mm_srli_si128(weights, 8)), scale, lo, hi);
        }
        scaled_sum(lo, hi, GGML_CPU_FP16_TO_FP32(x[block].d) * y[block].d, sums);
    }
    float sum = 0;
    for (int lane = 0; lane < 8; ++lane) sum += sums[lane];
    *result = sum;
}
