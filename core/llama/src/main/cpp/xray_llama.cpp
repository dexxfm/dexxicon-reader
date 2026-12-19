// issue #811, part 3 — see xray_llama.h. llama.cpp v1.2.0's C API: batches through
// llama_batch_ext and llama_process (llama_decode and llama_batch_get_one are deprecated there).

#include "xray_llama.h"

#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "llama.h"

struct xray_llama {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    llama_batch_ext *batch = nullptr;
    int n_ctx = 0;
    std::atomic<bool> cancelled{false};
    int error = XRAY_LLAMA_OK;
};

namespace {

xray_llama_log_fn logTo = nullptr;

void say(const char *text) {
    if (logTo != nullptr) logTo(text);
    else std::fprintf(stderr, "XRayLlama: %s\n", text);
}

void fromLlama(ggml_log_level level, const char *text, void *) {
    // Warnings and errors; not the CONT lines (the progress dots while a model loads).
    if (level >= GGML_LOG_LEVEL_WARN && level != GGML_LOG_LEVEL_CONT) say(text);
}

bool abortRequested(void *data) {
    return static_cast<xray_llama *>(data)->cancelled.load();
}

/** Puts tokens in the batch from position pos0; logits only for the last. */
void fillBatch(llama_batch_ext *batch, const llama_token *tokens, int n, llama_pos pos0) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < n; i++) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos pos = pos0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
    }
    llama_batch_ext_set_output_logits(batch, n - 1, true);
}

}  // namespace

extern "C" {

void xray_llama_init(const char *backend_dir, xray_llama_log_fn log) {
    logTo = log;
    if (log != nullptr) llama_log_set(fromLlama, nullptr);
    // Android: the CPU variant for this processor (and a GPU's library, when there is one).
    if (backend_dir != nullptr) ggml_backend_load_all_from_path(backend_dir);
    llama_backend_init();
}

bool xray_llama_has_gpu(void) {
    for (size_t i = 0; i < ggml_backend_dev_count(); i++) {
        const auto type = ggml_backend_dev_type(ggml_backend_dev_get(i));
        if (type == GGML_BACKEND_DEVICE_TYPE_GPU || type == GGML_BACKEND_DEVICE_TYPE_IGPU) return true;
    }
    return false;
}

xray_llama *xray_llama_load(const char *path, int n_ctx, bool gpu, int threads) {
    auto *s = new xray_llama();

    llama_model_params mp = llama_model_default_params();
    static ggml_backend_dev_t noDevices[] = {nullptr};
    if (gpu) {
        mp.n_gpu_layers = -1;
    } else {
        // The processor only: no device to offload to.
        mp.n_gpu_layers = 0;
        mp.devices = noDevices;
    }
    s->model = llama_model_load_from_file(path, mp);
    if (s->model == nullptr) {
        say(gpu ? "Couldn't load the model on the GPU" : "Couldn't load the model");
        xray_llama_free(s);
        return nullptr;
    }
    s->vocab = llama_model_get_vocab(s->model);

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(n_ctx);
    // The whole prompt goes in one batch.
    cp.n_batch = static_cast<uint32_t>(n_ctx);
    cp.n_ubatch = 512;
    // Only the last token's logits are ever read (fillBatch), so room for one output: otherwise
    // llama.cpp reserves logits for a whole ubatch, 512 x 248k vocab x 4 bytes = ~500 MB.
    cp.n_outputs_max = 1;
    cp.n_seq_max = 1;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    cp.offload_kqv = gpu;
    cp.op_offload = gpu;
    cp.no_perf = true;
    cp.abort_callback = abortRequested;
    cp.abort_callback_data = s;
    s->ctx = llama_init_from_model(s->model, cp);
    if (s->ctx == nullptr) {
        say("Couldn't make the model's context");
        xray_llama_free(s);
        return nullptr;
    }
    s->n_ctx = static_cast<int>(llama_n_ctx(s->ctx));
    s->batch = llama_batch_ext_init(s->ctx);
    return s;
}

char *xray_llama_generate(xray_llama *s, const char *prompt, size_t prompt_len, const char *grammar,
                          int max_tokens, float temperature, size_t *out_len) {
    if (s == nullptr) return nullptr;
    s->cancelled = false;
    s->error = XRAY_LLAMA_OK;

    const auto len = static_cast<int32_t>(prompt_len);
    const int needed = -llama_tokenize(s->vocab, prompt, len, nullptr, 0, true, true);
    if (needed <= 0 || needed + max_tokens > s->n_ctx) {
        s->error = needed <= 0 ? XRAY_LLAMA_FAILED : XRAY_LLAMA_TOO_LONG;
        return nullptr;
    }
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    if (llama_tokenize(s->vocab, prompt, len, tokens.data(), needed, true, true) < 0) {
        s->error = XRAY_LLAMA_FAILED;
        return nullptr;
    }

    llama_sampler *chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (grammar != nullptr) {
        llama_sampler *g = llama_sampler_init_grammar(s->vocab, grammar, "root");
        if (g == nullptr) {
            say("The grammar didn't parse");
            llama_sampler_free(chain);
            s->error = XRAY_LLAMA_FAILED;
            return nullptr;
        }
        llama_sampler_chain_add(chain, g);
    }
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(chain, llama_sampler_init_top_k(20));
        llama_sampler_chain_add(chain, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(chain, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(chain, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    // Each call starts afresh: Qwen3.5's linear-attention layers can't drop part of what they hold.
    llama_memory_clear(llama_get_memory(s->ctx), true);

    std::string out;
    fillBatch(s->batch, tokens.data(), needed, 0);
    llama_pos pos = 0;
    int n = needed;
    for (int produced = 0; produced < max_tokens; produced++) {
        const int32_t rc = llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, s->batch);
        if (rc != 0) {
            s->error = s->cancelled ? XRAY_LLAMA_CANCELLED : (rc == 1 ? XRAY_LLAMA_TOO_LONG : XRAY_LLAMA_FAILED);
            break;
        }
        pos += n;
        if (s->cancelled) {
            s->error = XRAY_LLAMA_CANCELLED;
            break;
        }
        llama_token next = llama_sampler_sample(chain, s->ctx, -1);
        if (llama_vocab_is_eog(s->vocab, next)) break;
        char piece[256];
        const int got = llama_token_to_piece(s->vocab, next, piece, sizeof(piece), 0, false);
        if (got > 0) out.append(piece, static_cast<size_t>(got));
        fillBatch(s->batch, &next, 1, pos);
        n = 1;
    }
    llama_sampler_free(chain);
    if (s->error != XRAY_LLAMA_OK) return nullptr;

    auto *text = static_cast<char *>(std::malloc(out.size() + 1));
    if (text == nullptr) {
        s->error = XRAY_LLAMA_FAILED;
        return nullptr;
    }
    std::memcpy(text, out.data(), out.size());
    text[out.size()] = '\0';
    if (out_len != nullptr) *out_len = out.size();
    return text;
}

void xray_llama_free_text(char *text) {
    std::free(text);
}

int xray_llama_last_error(const xray_llama *s) {
    return s == nullptr ? XRAY_LLAMA_NOT_LOADED : s->error;
}

void xray_llama_cancel(xray_llama *s) {
    if (s != nullptr) s->cancelled = true;
}

void xray_llama_free(xray_llama *s) {
    if (s == nullptr) return;
    if (s->batch) llama_batch_ext_free(s->batch);
    if (s->ctx) llama_free(s->ctx);
    if (s->model) llama_model_free(s->model);
    delete s;
}

}  // extern "C"
