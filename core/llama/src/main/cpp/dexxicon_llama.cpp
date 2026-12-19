// issue #811, part 3 — X-Ray's downloaded AI model on Android: JNI for LlamaNative.kt over the
// shared C API (xray_llama.h). Text goes both ways as UTF-8 bytes (JNI's own strings are
// "modified UTF-8", which mangles emoji).

#include <jni.h>
#include <android/log.h>
#include <unistd.h>

#include <algorithm>
#include <string>

#include "xray_llama.h"

namespace {

void logToAndroid(const char *text) {
    __android_log_print(ANDROID_LOG_WARN, "XRayLlama", "%s", text);
}

std::string stringOf(JNIEnv *env, jbyteArray bytes) {
    const jsize n = env->GetArrayLength(bytes);
    std::string out(static_cast<size_t>(n), '\0');
    env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte *>(out.data()));
    return out;
}

/** The phone's processor count less two (for the screen and the app), between 2 and 4: as llama.cpp's own Android example. */
int threadCount() {
    const long cpus = sysconf(_SC_NPROCESSORS_ONLN);
    return static_cast<int>(std::max(2L, std::min(4L, cpus - 2)));
}

xray_llama *sessionOf(jlong handle) {
    return reinterpret_cast<xray_llama *>(handle);
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_init(JNIEnv *env, jobject, jstring libraryDir) {
    const char *dir = env->GetStringUTFChars(libraryDir, nullptr);
    xray_llama_init(dir, logToAndroid);
    env->ReleaseStringUTFChars(libraryDir, dir);
}

JNIEXPORT jboolean JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_hasGpu(JNIEnv *, jobject) {
    return xray_llama_has_gpu() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_load(JNIEnv *env, jobject, jbyteArray pathBytes, jint nCtx, jboolean gpu) {
    const std::string path = stringOf(env, pathBytes);
    return reinterpret_cast<jlong>(xray_llama_load(path.c_str(), nCtx, gpu == JNI_TRUE, threadCount()));
}

JNIEXPORT jbyteArray JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_generate(JNIEnv *env, jobject, jlong handle, jbyteArray promptBytes,
                                                         jbyteArray grammarBytes, jint maxTokens, jfloat temperature) {
    const std::string prompt = stringOf(env, promptBytes);
    std::string grammar;
    if (grammarBytes != nullptr) grammar = stringOf(env, grammarBytes);
    size_t length = 0;
    char *text = xray_llama_generate(sessionOf(handle), prompt.data(), prompt.size(),
                                     grammarBytes != nullptr ? grammar.c_str() : nullptr, maxTokens, temperature, &length);
    if (text == nullptr) return nullptr;
    jbyteArray out = env->NewByteArray(static_cast<jsize>(length));
    if (out != nullptr) env->SetByteArrayRegion(out, 0, static_cast<jsize>(length), reinterpret_cast<const jbyte *>(text));
    xray_llama_free_text(text);
    return out;
}

JNIEXPORT jint JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_lastError(JNIEnv *, jobject, jlong handle) {
    return xray_llama_last_error(sessionOf(handle));
}

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_cancel(JNIEnv *, jobject, jlong handle) {
    xray_llama_cancel(sessionOf(handle));
}

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_free(JNIEnv *, jobject, jlong handle) {
    xray_llama_free(sessionOf(handle));
}

}  // extern "C"
