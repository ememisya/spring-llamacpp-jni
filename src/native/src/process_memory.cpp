#include <jni.h>

#if defined(_WIN32)
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <psapi.h>
#elif defined(__APPLE__)
#include <mach/mach.h>
#elif defined(__linux__)
#include <fstream>
#include <sstream>
#include <string>
#endif

extern "C" JNIEXPORT jlong JNICALL Java_com_ememisya_llamacpp_jni_LlamaCpp_getResidentMemoryBytes(
        JNIEnv*, jclass) {
#if defined(_WIN32)
    PROCESS_MEMORY_COUNTERS memory{};
    memory.cb = sizeof(memory);
    if (GetProcessMemoryInfo(GetCurrentProcess(), &memory, memory.cb)) {
        return static_cast<jlong>(memory.WorkingSetSize);
    }
#elif defined(__APPLE__)
    mach_task_basic_info_data_t memory{};
    mach_msg_type_number_t count = MACH_TASK_BASIC_INFO_COUNT;
    if (task_info(mach_task_self(), MACH_TASK_BASIC_INFO, reinterpret_cast<task_info_t>(&memory), &count)
            == KERN_SUCCESS) {
        return static_cast<jlong>(memory.resident_size);
    }
#elif defined(__linux__)
    std::ifstream status("/proc/self/status");
    for (std::string line; std::getline(status, line);) {
        if (line.compare(0, 6, "VmRSS:") == 0) {
            jlong kibibytes = 0;
            if (std::istringstream(line.substr(6)) >> kibibytes && kibibytes > 0) {
                return kibibytes * 1024;
            }
            break;
        }
    }
#endif
    return -1;
}
