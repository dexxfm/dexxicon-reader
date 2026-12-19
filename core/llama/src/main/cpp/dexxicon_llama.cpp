// issue #811, part 3 — X-Ray's downloaded AI model on Android: JNI for LlamaNative.kt over the
// shared C API (xray_llama.h). Text goes both ways as UTF-8 bytes (JNI's own strings are
// "modified UTF-8", which mangles emoji).

#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>

#include <algorithm>
#include <string>
#include <vector>

#include "ggml-backend.h"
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

/**
 * ggml finds its backends by listing a folder, but Android keeps an app's libraries inside the APK
 * (nothing is unpacked into nativeLibraryDir), so that finds none. The linker can still open them
 * by name, so this does ggml's pick by hand: of the libraries named "libggml-<kind>-*.so" or
 * "libggml-<kind>.so", the one whose ggml_backend_score is highest (0 = this phone can't run it).
 */
void loadBest(const std::vector<std::string> &names, const std::string &kind) {
    const std::string base = "libggml-" + kind + ".so";
    const std::string prefix = "libggml-" + kind + "-";
    std::string best;
    int bestScore = 0;
    for (const auto &name : names) {
        const bool variant = name.rfind(prefix, 0) == 0 && name.size() > 3 && name.compare(name.size() - 3, 3, ".so") == 0;
        if (name != base && !variant) continue;
        void *lib = dlopen(name.c_str(), RTLD_NOW | RTLD_LOCAL);
        if (lib == nullptr) continue;  // e.g. OpenCL's library on a phone without OpenCL
        using score_fn = int (*)();
        auto score = reinterpret_cast<score_fn>(dlsym(lib, "ggml_backend_score"));
        const int value = score != nullptr ? score() : 1;
        dlclose(lib);
        if (value > bestScore) {
            bestScore = value;
            best = name;
        }
    }
    if (!best.empty()) ggml_backend_load(best.c_str());
}

xray_llama *sessionOf(jlong handle) {
    return reinterpret_cast<xray_llama *>(handle);
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_net_dexxicon_reader_core_llama_LlamaNative_init(JNIEnv *env, jobject, jstring libraryDir, jobjectArray libraryNames) {
    const char *dir = env->GetStringUTFChars(libraryDir, nullptr);
    xray_llama_init(dir, logToAndroid);  // finds them when the libraries were unpacked
    env->ReleaseStringUTFChars(libraryDir, dir);
    if (ggml_backend_reg_by_name("CPU") != nullptr) return;
    std::vector<std::string> names;
    const jsize n = env->GetArrayLength(libraryNames);
    for (jsize i = 0; i < n; i++) {
        auto name = static_cast<jstring>(env->GetObjectArrayElement(libraryNames, i));
        const char *chars = env->GetStringUTFChars(name, nullptr);
        names.emplace_back(chars);
        env->ReleaseStringUTFChars(name, chars);
        env->DeleteLocalRef(name);
    }
    loadBest(names, "opencl");
    loadBest(names, "cpu");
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
