// issue #811, part 3 — X-Ray's downloaded AI model: a small C API around llama.cpp, the same on
// both phones. Android calls it through JNI (dexxicon_llama.cpp), the iPhone through Swift
// (XRayLlama.swift, by this folder's module map). One model and context per session; every call
// but xray_llama_cancel is made from one background thread.
#ifndef XRAY_LLAMA_H
#define XRAY_LLAMA_H

#include <stdbool.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

// The same codes as XRayLlamaError in Kotlin.
enum {
    XRAY_LLAMA_OK = 0,
    XRAY_LLAMA_TOO_LONG = 1,
    XRAY_LLAMA_CANCELLED = 2,
    XRAY_LLAMA_FAILED = 3,
    XRAY_LLAMA_NOT_LOADED = 4,
};

typedef struct xray_llama xray_llama;

/** Where llama.cpp's messages go (warnings and errors only); NULL leaves them on stderr. */
typedef void (*xray_llama_log_fn)(const char *text);

/** Starts llama.cpp once. backend_dir: where its backend libraries are (Android), or NULL when they're built in (iPhone). */
void xray_llama_init(const char *backend_dir, xray_llama_log_fn log);

/** Whether llama.cpp has a GPU here. */
bool xray_llama_has_gpu(void);

/** Loads the model at path, with room for n_ctx tokens, on the GPU or not; NULL when it can't. */
xray_llama *xray_llama_load(const char *path, int n_ctx, bool gpu, int threads);

/**
 * The model's answer to prompt (already in the model's chat form; UTF-8), up to max_tokens, held to
 * grammar (GBNF, rule "root") unless it's NULL. A malloc'd UTF-8 string of *out_len bytes, ended by
 * a zero; free it with xray_llama_free_text. NULL when it failed: xray_llama_last_error says why.
 */
char *xray_llama_generate(xray_llama *s, const char *prompt, size_t prompt_len, const char *grammar,
                          int max_tokens, float temperature, size_t *out_len);

void xray_llama_free_text(char *text);

/** Why the last generate gave nothing: one of the codes above. */
int xray_llama_last_error(const xray_llama *s);

/** Stops the generate under way, from any thread. */
void xray_llama_cancel(xray_llama *s);

/** Frees the session (the book closed). */
void xray_llama_free(xray_llama *s);

#ifdef __cplusplus
}
#endif

#endif  // XRAY_LLAMA_H
