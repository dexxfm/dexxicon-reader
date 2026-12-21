// issue #870 — Read Along (AI)'s listening model on Android: JNI for WhisperNative.kt over the
// shared C API (dx_whisper.h). Words come back as UTF-8 bytes (JNI's own strings are "modified
// UTF-8").

#include <jni.h>

#include <string>

#include "dx_whisper.h"

namespace {

dx_whisper *sessionOf(jlong handle) {
    return reinterpret_cast<dx_whisper *>(handle);
}

std::string stringOf(JNIEnv *env, jbyteArray bytes) {
    const jsize n = env->GetArrayLength(bytes);
    std::string out(static_cast<size_t>(n), '\0');
    env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte *>(out.data()));
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_net_dexxicon_reader_core_llama_WhisperNative_load(JNIEnv *env, jobject, jbyteArray pathBytes) {
    const std::string path = stringOf(env, pathBytes);
    return reinterpret_cast<jlong>(dx_whisper_load(path.c_str()));
}

JNIEXPORT jbyteArray JNICALL
Java_net_dexxicon_reader_core_llama_WhisperNative_transcribe(JNIEnv *env, jobject, jlong handle, jfloatArray pcm,
                                                             jbyteArray languageBytes, jint threads) {
    std::string language;
    if (languageBytes != nullptr) language = stringOf(env, languageBytes);
    const jsize n = env->GetArrayLength(pcm);
    jfloat *samples = env->GetFloatArrayElements(pcm, nullptr);
    if (samples == nullptr) return nullptr;
    size_t length = 0;
    char *text = dx_whisper_transcribe(sessionOf(handle), samples, n, languageBytes != nullptr ? language.c_str() : nullptr,
                                       threads, &length);
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    if (text == nullptr) return nullptr;
    jbyteArray out = env->NewByteArray(static_cast<jsize>(length));
    if (out != nullptr) env->SetByteArrayRegion(out, 0, static_cast<jsize>(length), reinterpret_cast<const jbyte *>(text));
    dx_whisper_free_text(text);
    return out;
}

JNIEXPORT jboolean JNICALL
Java_net_dexxicon_reader_core_llama_WhisperNative_knowsLanguage(JNIEnv *env, jobject, jbyteArray languageBytes) {
    const std::string language = stringOf(env, languageBytes);
    return dx_whisper_knows_language(language.c_str()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_WhisperNative_cancel(JNIEnv *, jobject, jlong handle) {
    dx_whisper_cancel(sessionOf(handle));
}

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_WhisperNative_free(JNIEnv *, jobject, jlong handle) {
    dx_whisper_free(sessionOf(handle));
}

}  // extern "C"
