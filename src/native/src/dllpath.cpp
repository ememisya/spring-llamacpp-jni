#include <windows.h>
#include <jni.h>

JNIEXPORT void JNICALL Java_com_ememisya_llamacpp_NativeLibraryLoader_setDllDirectory
        (JNIEnv* env, jclass cls, jstring path) {
    (void)cls;
    if (!env || !path) return;
    const jchar* chars = env->GetStringChars(path, nullptr);
    if (!chars) return;
    SetDllDirectoryW(reinterpret_cast<LPCWSTR>(chars));
    env->ReleaseStringChars(path, chars);
}
