// issue #870 — Read Along (AI)'s listening model: a small C API around whisper.cpp, the same on
// both phones. Android calls it through JNI (dexxicon_whisper.cpp), the iPhone through Swift.
// whisper.cpp is built on the ggml llama.cpp brings for X-Ray (one copy of ggml in the app).
// Every call but dx_whisper_cancel is made from one background thread.
#ifndef DX_WHISPER_H
#define DX_WHISPER_H

#include <stdbool.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct dx_whisper dx_whisper;

/** Loads the model at path (a ggml whisper model) for the processor, with word times (DTW); NULL when it can't. */
dx_whisper *dx_whisper_load(const char *path);

/**
 * What's said in pcm (n_samples of 16 kHz mono audio, -1..1), word by word: one line per word,
 * "start_ms\tend_ms\tword\n", times from the start of pcm. language is a whisper code ("en"), or
 * NULL to let it tell. A malloc'd UTF-8 string of *out_len bytes, ended by a zero; free it with
 * dx_whisper_free_text. NULL when it failed or was cancelled.
 */
char *dx_whisper_transcribe(dx_whisper *w, const float *pcm, int n_samples, const char *language, int threads, size_t *out_len);

void dx_whisper_free_text(char *text);

/** Whether whisper knows the language code ("en", "de"). */
bool dx_whisper_knows_language(const char *language);

/** Stops the transcribe under way, from any thread. */
void dx_whisper_cancel(dx_whisper *w);

void dx_whisper_free(dx_whisper *w);

#ifdef __cplusplus
}
#endif

#endif  // DX_WHISPER_H
