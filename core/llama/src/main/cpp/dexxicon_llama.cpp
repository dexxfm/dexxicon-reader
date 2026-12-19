// issue #811, part 3 — X-Ray's downloaded AI model on Android: a thin JNI wrapper around
// llama.cpp's C API (LlamaNative.kt). One model and context at a time; every call but cancel()
// is made from one background thread. Text goes both ways as UTF-8 bytes (JNI's own strings are
// "modified UTF-8", which mangles emoji).

#include <jni.h>
#include <android/log.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "llama.h"

namespace {

constexpr const char *TAG = "XRayLlama";

// The same codes as XRayLlamaError in Kotlin.
constexpr int ERR_NONE = 0;
constexpr int ERR_TOO_LONG = 1;
constexpr int ERR_CANCELLED = 2;
constexpr int ERR_FAILED = 3;
constexpr int ERR_NOT_LOADED = 4;

struct Session {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    llama_batch_ext *batch = nullptr;
    int n_ctx = 0;
    std::atomic<bool> cancelled{false};
    int error = ERR_NONE;
};

bool abortRequested(void *data) {
    return static_cast<Session *>(data)->cancelled.load();
}

void logToAndroid(ggml_log_level level, const char *text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text);
}

std::string stringOf(JNIEnv *env, jbyteArray bytes) {
    if (bytes == nullptr) return {};
    const jsize n = env->GetArrayLength(bytes);
    std::string out(static_cast<size_t>(n), '\0');
    env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte *>(out.data()));
    return out;
}

jbyteArray bytesOf(JNIEnv *env, const std::string &text) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(text.size()));
    if (out != nullptr) env->SetByteArrayRegion(out, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte *>(text.data()));
    return out;
}

void freeSession(Session *s) {
    if (s == nullptr) return;
    if (s->batch) llama_batch_ext_free(s->batch);
    if (s->ctx) llama_free(s->ctx);
    if (s->model) llama_model_free(s->model);
    delete s;
}

/** Puts [tokens] in the batch from position [pos0]; logits only for the last. */
void fillBatch(llama_batch_ext *batch, const llama_token *tokens, int n, llama_pos pos0) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < n; i++) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos pos = pos0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
    }
    llama_batch_ext_set_output_logits(batch, n - 1, true);
}

/** The phone's processor count less two (for the screen and the app), between 2 and 4: as llama.cpp's own Android example. */
int threadCount() {
    const long cpus = sysconf(_SC_NPROCESSORS_ONLN);
    return static_cast<int>(std::max(2L, std::min(4L, cpus - 2)));
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_init(JNIEnv *env, jobject, jstring libraryDir) {
    llama_log_set(logToAndroid, nullptr);
    const char *dir = env->GetStringUTFChars(libraryDir, nullptr);
    // The CPU variant for this processor (and the GPU's library, once there is one).
    ggml_backend_load_all_from_path(dir);
    env->ReleaseStringUTFChars(libraryDir, dir);
    llama_backend_init();
}

JNIEXPORT jboolean JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_hasGpu(JNIEnv *, jobject) {
    for (size_t i = 0; i < ggml_backend_dev_count(); i++) {
        const auto type = ggml_backend_dev_type(ggml_backend_dev_get(i));
        if (type == GGML_BACKEND_DEVICE_TYPE_GPU || type == GGML_BACKEND_DEVICE_TYPE_IGPU) return JNI_TRUE;
    }
    return JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_load(JNIEnv *env, jobject, jbyteArray pathBytes, jint nCtx, jboolean gpu) {
    const std::string path = stringOf(env, pathBytes);
    auto *s = new Session();

    llama_model_params mp = llama_model_default_params();
    static ggml_backend_dev_t noDevices[] = {nullptr};
    if (gpu) {
        mp.n_gpu_layers = -1;
    } else {
        // The processor only: no device to offload to.
        mp.n_gpu_layers = 0;
        mp.devices = noDevices;
    }
    s->model = llama_model_load_from_file(path.c_str(), mp);
    if (s->model == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "Couldn't load the model (gpu %d)", gpu);
        freeSession(s);
        return 0;
    }
    s->vocab = llama_model_get_vocab(s->model);

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(nCtx);
    // The whole prompt goes in one batch.
    cp.n_batch = static_cast<uint32_t>(nCtx);
    cp.n_ubatch = 512;
    cp.n_seq_max = 1;
    cp.n_threads = threadCount();
    cp.n_threads_batch = threadCount();
    cp.offload_kqv = gpu;
    cp.op_offload = gpu;
    cp.no_perf = true;
    cp.abort_callback = abortRequested;
    cp.abort_callback_data = s;
    s->ctx = llama_init_from_model(s->model, cp);
    if (s->ctx == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "Couldn't make a context of %d tokens", nCtx);
        freeSession(s);
        return 0;
    }
    s->n_ctx = static_cast<int>(llama_n_ctx(s->ctx));
    s->batch = llama_batch_ext_init(s->ctx);
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT jbyteArray JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_generate(JNIEnv *env, jobject, jlong handle, jbyteArray promptBytes,
                                                         jbyteArray grammarBytes, jint maxTokens, jfloat temperature) {
    auto *s = reinterpret_cast<Session *>(handle);
    if (s == nullptr) return nullptr;
    s->cancelled = false;
    s->error = ERR_NONE;

    const std::string prompt = stringOf(env, promptBytes);
    const int needed = -llama_tokenize(s->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    if (needed <= 0 || needed + maxTokens > s->n_ctx) {
        s->error = needed <= 0 ? ERR_FAILED : ERR_TOO_LONG;
        return nullptr;
    }
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    if (llama_tokenize(s->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(), needed, true, true) < 0) {
        s->error = ERR_FAILED;
        return nullptr;
    }

    llama_sampler *chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (grammarBytes != nullptr) {
        const std::string grammar = stringOf(env, grammarBytes);
        llama_sampler *g = llama_sampler_init_grammar(s->vocab, grammar.c_str(), "root");
        if (g == nullptr) {
            __android_log_print(ANDROID_LOG_WARN, TAG, "The grammar didn't parse");
            llama_sampler_free(chain);
            s->error = ERR_FAILED;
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
    for (int produced = 0; produced < maxTokens; produced++) {
        const int32_t rc = llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, s->batch);
        if (rc != 0) {
            s->error = s->cancelled ? ERR_CANCELLED : (rc == 1 ? ERR_TOO_LONG : ERR_FAILED);
            break;
        }
        pos += n;
        if (s->cancelled) {
            s->error = ERR_CANCELLED;
            break;
        }
        llama_token next = llama_sampler_sample(chain, s->ctx, -1);
        if (llama_vocab_is_eog(s->vocab, next)) break;
        char piece[256];
        const int len = llama_token_to_piece(s->vocab, next, piece, sizeof(piece), 0, false);
        if (len > 0) out.append(piece, static_cast<size_t>(len));
        fillBatch(s->batch, &next, 1, pos);
        n = 1;
    }
    llama_sampler_free(chain);
    if (s->error != ERR_NONE) return nullptr;
    return bytesOf(env, out);
}

JNIEXPORT jint JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_lastError(JNIEnv *, jobject, jlong handle) {
    auto *s = reinterpret_cast<Session *>(handle);
    return s == nullptr ? ERR_NOT_LOADED : s->error;
}

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_cancel(JNIEnv *, jobject, jlong handle) {
    auto *s = reinterpret_cast<Session *>(handle);
    if (s != nullptr) s->cancelled = true;
}

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_free(JNIEnv *, jobject, jlong handle) {
    freeSession(reinterpret_cast<Session *>(handle));
}

}  // extern "C"
