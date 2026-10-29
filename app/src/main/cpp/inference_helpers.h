#pragma once

#include <algorithm>
#include <cstddef>
#include <vector>

namespace munshi {

inline size_t complete_batch_prefix(size_t token_count, size_t batch_size) {
    return batch_size == 0 ? 0 : (token_count / batch_size) * batch_size;
}

// Same first-maximum tie breaking as llama.cpp's greedy sampler. No vocabulary-sized
// token-data array is needed when neither stochastic sampling nor grammar is used.
inline int greedy_token(const float * logits, int count) {
    int best = 0;
    for (int i = 1; i < count; ++i) {
        if (logits[i] > logits[best]) best = i;
    }
    return best;
}

template <typename Token>
bool has_prefix(const std::vector<Token> & prompt, const std::vector<Token> & prefix) {
    // Always evaluate at least one token to obtain logits for this request.
    return !prefix.empty() && prefix.size() < prompt.size() &&
           std::equal(prefix.begin(), prefix.end(), prompt.begin());
}

} // namespace munshi
