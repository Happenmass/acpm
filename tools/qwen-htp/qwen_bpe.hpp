#pragma once
#include <algorithm>
#include <cstdint>
#include <stdexcept>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace qwen {
class ByteBpe {
    const std::vector<int32_t>& offsets_;
    const std::vector<char>& bytes_;
    std::unordered_map<std::string_view, int32_t> ranks_;

    static unsigned hexDigit(char value) {
        if (value >= '0' && value <= '9') return value - '0';
        if (value >= 'a' && value <= 'f') return value - 'a' + 10;
        throw std::runtime_error("Invalid Qwen hint frame");
    }

    void encode(std::string_view hex, std::vector<int32_t>& output) const {
        if (hex.empty() || hex.size() % 2 != 0) throw std::runtime_error("Invalid Qwen hint chunk");
        std::string bytes;
        for (size_t i = 0; i < hex.size(); i += 2) {
            bytes += static_cast<char>(hexDigit(hex[i]) * 16 + hexDigit(hex[i+1]));
        }

        std::vector<size_t> starts;
        for (size_t i = 0; i <= bytes.size(); ++i) starts.push_back(i);
        const std::string_view text(bytes);
        while (starts.size() > 2) {
            int32_t best = INT32_MAX;
            size_t merge = 0;
            for (size_t i = 0; i + 2 < starts.size(); ++i) {
                const auto candidate = ranks_.find(text.substr(starts[i], starts[i+2]-starts[i]));
                if (candidate != ranks_.end() && candidate->second < best) {
                    best = candidate->second;
                    merge = i + 1;
                }
            }
            if (!merge) break;
            starts.erase(starts.begin() + merge);
        }
        for (size_t i = 0; i + 1 < starts.size(); ++i) {
            output.push_back(ranks_.at(text.substr(starts[i], starts[i+1]-starts[i])));
        }
    }

public:
    // In the pinned Qwen vocabulary, the merge rank order is the regular token ID order.
    ByteBpe(const std::vector<int32_t>& offsets, const std::vector<char>& bytes) : offsets_(offsets), bytes_(bytes) {
        constexpr int32_t regularTokens = 151643;
        ranks_.reserve(regularTokens);
        for (int32_t id = 0; id < regularTokens; ++id) {
            const auto size = offsets[id+1] - offsets[id];
            if (size > 0) ranks_.emplace(std::string_view(bytes.data() + offsets[id], size), id);
        }
    }

    std::vector<int32_t> hints(std::string_view framed, size_t tokenLimit) const {
        const auto first = framed.find('|');
        const auto second = first == std::string_view::npos ? first : framed.find('|', first + 1);
        if (second == std::string_view::npos) throw std::runtime_error("Invalid Qwen hints");
        auto words = framed.substr(0, first);
        auto before = entry(framed.substr(first + 1, second - first - 1));
        auto after = entry(framed.substr(second + 1));

        // Leave room for some of each available cursor side before admitting ranked hotwords.
        const size_t contextLimit = std::min<size_t>(48, tokenLimit / 4);
        const size_t wordLimit = tokenLimit - std::min(contextLimit, before.size()) - std::min(contextLimit, after.size());
        std::vector<int32_t> result;
        while (!words.empty()) {
            const auto delimiter = words.find(';');
            const auto tokens = entry(words.substr(0, delimiter));
            if (tokens.size() > wordLimit - result.size()) break;
            result.insert(result.end(), tokens.begin(), tokens.end());
            if (delimiter == std::string_view::npos) break;
            words.remove_prefix(delimiter + 1);
        }

        // Labels use the same pinned vocabulary and don't include user data.
        const auto leftLabel = entry("4265666f7265,20637572736f72,3a,20");
        const auto rightLabel = entry("4166746572,20637572736f72,3a,20");
        const auto newline = entry("0a")[0];
        const size_t leftOverhead = before.empty() ? 0 : leftLabel.size() + 1;
        const size_t rightOverhead = after.empty() ? 0 : rightLabel.size() + 1;
        if (tokenLimit - result.size() <= leftOverhead + rightOverhead) return result;
        const size_t available = tokenLimit - result.size() - leftOverhead - rightOverhead;
        const size_t left = std::min(before.size(), std::max(available / 2, available - std::min(available, after.size())));
        const size_t right = std::min(after.size(), available - left);
        appendContext(result, before, leftLabel, before.size() - left, before.size(), newline);
        appendContext(result, after, rightLabel, 0, right, newline);
        return result;
    }

private:
    std::vector<int32_t> entry(std::string_view text) const {
        std::vector<int32_t> tokens;
        while (!text.empty()) {
            const auto comma = text.find(',');
            encode(text.substr(0, comma), tokens);
            if (comma == std::string_view::npos) break;
            text.remove_prefix(comma + 1);
        }
        return tokens;
    }

    bool continuation(int32_t token) const {
        return (static_cast<unsigned char>(bytes_[offsets_[token]]) & 0xc0) == 0x80;
    }

    void appendContext(std::vector<int32_t>& output, const std::vector<int32_t>& tokens,
                       const std::vector<int32_t>& label, size_t start, size_t end, int32_t newline) const {
        while (start < end && continuation(tokens[start])) ++start;
        while (start < end && end < tokens.size() && continuation(tokens[end])) --end;
        if (start == end) return;
        output.insert(output.end(), label.begin(), label.end());
        output.insert(output.end(), tokens.begin() + start, tokens.begin() + end);
        output.push_back(newline);
    }
};
}
