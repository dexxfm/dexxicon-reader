# issue #811 — the JNI library calls these by name.
-keepclasseswithmembernames,includedescriptorclasses class net.dexxicon.reader.core.llama.LlamaNative {
    native <methods>;
}
# issue #870 — the same for Read Along (AI)'s listening model.
-keepclasseswithmembernames,includedescriptorclasses class net.dexxicon.reader.core.llama.WhisperNative {
    native <methods>;
}
