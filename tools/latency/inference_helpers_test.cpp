#include "inference_helpers.h"
#include <cmath>
#include <iostream>
#include <limits>
#include <random>
#include <stdexcept>

void require(bool condition, const char * message) {
    if (!condition) throw std::runtime_error(message);
}

int main() {
    using V = std::vector<int>;
    require(munshi::complete_batch_prefix(658, 512) == 512, "partial batch is not cached");
    require(munshi::complete_batch_prefix(512, 512) == 512, "full batch is cached");
    require(munshi::complete_batch_prefix(511, 512) == 0, "short prefix falls back");
    require(munshi::complete_batch_prefix(1025, 512) == 1024, "multiple complete batches");
    require(munshi::complete_batch_prefix(100, 0) == 0, "zero batch falls back");
    require(!munshi::has_prefix(V{1, 2}, V{}), "empty prefix");
    require(!munshi::has_prefix(V{1, 2}, V{1, 2}), "must reevaluate final token for logits");
    require(!munshi::has_prefix(V{1}, V{1, 2}), "shorter request");
    require(!munshi::has_prefix(V{1, 3, 4}, V{1, 2}), "changed system/tokenization");
    require(munshi::has_prefix(V{1, 2, 3}, V{1, 2}), "matching prefix");
    require(!munshi::has_prefix(V{}, V{1}), "empty request");

    // Known maxima, including ties and negative-only logits, at the real model's
    // vocabulary size. Checks remain active in Release builds (no assert/NDEBUG).
    std::mt19937 rng(1234);
    std::vector<float> logits(248320);
    for (int round = 0; round < 64; ++round) {
        for (auto & value : logits) value = -100.0f - float(rng() % 10000);
        const int winner = int(rng() % logits.size());
        logits[winner] = -0.5f;
        require(munshi::greedy_token(logits.data(), (int) logits.size()) == winner, "known maximum");
    }
    logits.assign(logits.size(), -std::numeric_limits<float>::infinity());
    require(munshi::greedy_token(logits.data(), (int) logits.size()) == 0, "all -inf tie");
    logits[100] = logits[200] = 1.0f;
    require(munshi::greedy_token(logits.data(), (int) logits.size()) == 100, "first maximum wins tie");
    logits.back() = std::numeric_limits<float>::infinity();
    require(munshi::greedy_token(logits.data(), (int) logits.size()) == (int) logits.size() - 1, "positive infinity");
    const float single[] = {-9.0f};
    require(munshi::greedy_token(single, 1) == 0, "one token");
    std::cout << "PASS: prefix boundaries and greedy selection (248320-token vocabulary)\n";
}
