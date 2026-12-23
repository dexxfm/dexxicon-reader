// issue #870 — Read Along (AI)'s listening model on both phones (dx_whisper.h): whisper.cpp v1.9.6,
// greedy, with nothing carried over between windows (whisper-cli's -mc 0; it kept the quantized
// model from looping on a line in the speed test), and word times from DTW (flash attention off,
// as DTW needs). Words are put together from whisper's tokens: a token that starts with a space
// starts a word.

#include "dx_whisper.h"

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>

#include "whisper.h"

#ifdef __ANDROID__
#include <android/log.h>
#endif

struct dx_whisper {
    whisper_context *ctx = nullptr;
    std::atomic<bool> cancelled{false};
};

namespace {

bool aborted(void *data) {
    auto *w = static_cast<dx_whisper *>(data);
    return w->cancelled.load();
}

bool keepEncoding(whisper_context *, whisper_state *, void *data) {
    return !aborted(data);
}

void quiet(ggml_log_level level, const char *text, void *) {
    // whisper.cpp's chatter about every window isn't wanted; its warnings and errors are.
    if (level == GGML_LOG_LEVEL_WARN || level == GGML_LOG_LEVEL_ERROR) {
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_WARN, "ReadAlongAi", "%s", text);
#else
        fputs(text, stderr);
#endif
    }
}

void appendWord(std::string &out, const std::string &word, int64_t startMs, int64_t endMs) {
    size_t from = 0;
    while (from < word.size() && word[from] == ' ') from++;
    if (from >= word.size()) return;
    out += std::to_string(startMs);
    out += '\t';
    out += std::to_string(endMs < startMs ? startMs : endMs);
    out += '\t';
    for (size_t i = from; i < word.size(); i++) {
        const char c = word[i];
        out += (c == '\t' || c == '\n') ? ' ' : c;
    }
    out += '\n';
}

// issue #898 — whether [word] can end where it does although no space follows: it's whole UTF-8 (a
// token can hold part of a character) and its last character is of a script written without spaces
// (Chinese, Japanese, Thai, Lao, Khmer, Burmese). Without this a whole Chinese line was one word,
// with one time for all of it.
bool endsUnspaced(const std::string &word) {
    size_t at = word.size();
    int trailing = 0;
    while (at > 0 && (static_cast<unsigned char>(word[at - 1]) & 0xC0) == 0x80 && trailing < 3) {
        at--;
        trailing++;
    }
    if (at == 0 || trailing != 2) return false;
    const auto lead = static_cast<unsigned char>(word[at - 1]);
    if ((lead & 0xF0) != 0xE0) return false;
    const uint32_t c = (static_cast<uint32_t>(lead & 0x0F) << 12) |
                       (static_cast<uint32_t>(static_cast<unsigned char>(word[at]) & 0x3F) << 6) |
                       static_cast<uint32_t>(static_cast<unsigned char>(word[at + 1]) & 0x3F);
    return (c >= 0x0E00 && c <= 0x0EFF) || (c >= 0x1000 && c <= 0x109F) || (c >= 0x1780 && c <= 0x17FF) ||
           (c >= 0x3001 && c <= 0x30FF) || (c >= 0x3400 && c <= 0x4DBF) || (c >= 0x4E00 && c <= 0x9FFF) ||
           (c >= 0xF900 && c <= 0xFAFF) || (c >= 0xFF01 && c <= 0xFF1F);
}

}  // namespace

extern "C" {

dx_whisper *dx_whisper_load(const char *path) {
    whisper_log_set(quiet, nullptr);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = false;
    params.dtw_token_timestamps = true;
    params.dtw_aheads_preset = WHISPER_AHEADS_BASE;
    whisper_context *ctx = whisper_init_from_file_with_params(path, params);
    if (ctx == nullptr) return nullptr;
    auto *w = new dx_whisper();
    w->ctx = ctx;
    return w;
}

bool dx_whisper_knows_language(const char *language) {
    return language != nullptr && whisper_lang_id(language) >= 0;
}

char *dx_whisper_transcribe(dx_whisper *w, const float *pcm, int n_samples, const char *language, int threads, size_t *out_len) {
    if (w == nullptr || w->ctx == nullptr || pcm == nullptr || n_samples <= 0) return nullptr;
    w->cancelled.store(false);
    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads > 0 ? threads : 4;
    params.n_max_text_ctx = 0;
    params.no_context = true;
    params.token_timestamps = true;
    params.translate = false;
    params.print_special = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    const bool known = dx_whisper_knows_language(language);
    params.language = known ? language : "auto";
    params.detect_language = false;
    params.abort_callback = aborted;
    params.abort_callback_user_data = w;
    params.encoder_begin_callback = keepEncoding;
    params.encoder_begin_callback_user_data = w;
    if (whisper_full(w->ctx, params, pcm, n_samples) != 0 || w->cancelled.load()) return nullptr;

    std::string out;
    const whisper_token eot = whisper_token_eot(w->ctx);
    std::string word;
    int64_t wordStart = -1;
    int64_t wordEnd = -1;
    const int segments = whisper_full_n_segments(w->ctx);
    for (int s = 0; s < segments; s++) {
        const int tokens = whisper_full_n_tokens(w->ctx, s);
        for (int t = 0; t < tokens; t++) {
            if (whisper_full_get_token_id(w->ctx, s, t) >= eot) continue;  // timestamps, start/end marks
            const char *text = whisper_full_get_token_text(w->ctx, s, t);
            if (text == nullptr || *text == '\0') continue;
            const whisper_token_data data = whisper_full_get_token_data(w->ctx, s, t);
            // Centiseconds. DTW's moment is the better start; plain times when it has none.
            const int64_t start = (data.t_dtw >= 0 ? data.t_dtw : data.t0) * 10;
            const int64_t end = data.t1 * 10;
            if (!word.empty() && (text[0] == ' ' || endsUnspaced(word))) {
                appendWord(out, word, wordStart, wordEnd);
                word.clear();
            }
            if (word.empty()) wordStart = start;
            word += text;
            wordEnd = end;
        }
        // A segment ends a word, whatever its next token begins with.
        if (!word.empty()) {
            appendWord(out, word, wordStart, wordEnd);
            word.clear();
        }
    }
    char *result = static_cast<char *>(malloc(out.size() + 1));
    if (result == nullptr) return nullptr;
    memcpy(result, out.data(), out.size());
    result[out.size()] = '\0';
    if (out_len != nullptr) *out_len = out.size();
    return result;
}

void dx_whisper_free_text(char *text) {
    free(text);
}

void dx_whisper_cancel(dx_whisper *w) {
    if (w != nullptr) w->cancelled.store(true);
}

void dx_whisper_free(dx_whisper *w) {
    if (w == nullptr) return;
    if (w->ctx != nullptr) whisper_free(w->ctx);
    delete w;
}

}  // extern "C"
