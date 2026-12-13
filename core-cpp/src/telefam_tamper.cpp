#include "telefam_core.h"

#include <cstdlib>
#include <cstring>
#include <fstream>
#include <string>
#include <sys/stat.h>

#if defined(__APPLE__)
#include <mach-o/dyld.h>
#include <sys/sysctl.h>
#include <unistd.h>
#endif

namespace {

bool fileExists(const char* path) {
    struct stat st {};
    return ::stat(path, &st) == 0;
}

bool containsCaseInsensitive(const std::string& haystack, const char* needle) {
    std::string h;
    h.reserve(haystack.size());
    for (char c : haystack) {
        h.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(c))));
    }
    std::string n;
    for (const char* p = needle; *p != '\0'; ++p) {
        n.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(*p))));
    }
    return h.find(n) != std::string::npos;
}

} // namespace

extern "C" uint32_t telefam_evaluate_tamper_risk(void) {
    uint32_t flags = TELEFAM_RISK_NONE;

#if defined(__linux__) || defined(__ANDROID__)
    // 1. Check TracerPid in /proc/self/status for active native/ptrace debugger
    {
        std::ifstream status("/proc/self/status");
        std::string line;
        while (std::getline(status, line)) {
            if (line.rfind("TracerPid:", 0) == 0) {
                const char* val = line.c_str() + 10;
                int pid = std::atoi(val);
                if (pid != 0) {
                    flags |= TELEFAM_RISK_DEBUGGER;
                }
                break;
            }
        }
    }

    // 2. Check /proc/self/maps for instrumentation/hooking libraries
    {
        std::ifstream maps("/proc/self/maps");
        std::string line;
        while (std::getline(maps, line)) {
            if (containsCaseInsensitive(line, "frida") ||
                containsCaseInsensitive(line, "xposed") ||
                containsCaseInsensitive(line, "lsposed") ||
                containsCaseInsensitive(line, "substrate") ||
                containsCaseInsensitive(line, "riru") ||
                containsCaseInsensitive(line, "zygisk")) {
                flags |= TELEFAM_RISK_HOOK_FRAMEWORK;
                break;
            }
        }
    }

    // 3. Check LD_PRELOAD injection
    if (const char* preload = std::getenv("LD_PRELOAD")) {
        if (preload[0] != '\0') {
            flags |= TELEFAM_RISK_ENV_INJECTION;
        }
    }

#if defined(__ANDROID__)
    // 4. Check common Android root binaries / su artifacts
    static const char* kRootPaths[] = {
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/system/app/Superuser.apk",
        "/data/local/su",
        "/data/local/bin/su",
        "/data/local/xbin/su",
        "/system/bin/.ext/.su",
        "/sbin/magisk"
    };
    for (const char* path : kRootPaths) {
        if (fileExists(path)) {
            flags |= TELEFAM_RISK_ROOT_OR_JAILBREAK;
            break;
        }
    }
#endif

#elif defined(__APPLE__)
    // 1. P_TRACED via sysctl
    int mib[4] = {CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid()};
    struct kinfo_proc info {};
    size_t size = sizeof(info);
    if (sysctl(mib, 4, &info, &size, nullptr, 0) == 0) {
        if ((info.kp_proc.p_flag & P_TRACED) != 0) {
            flags |= TELEFAM_RISK_DEBUGGER;
        }
    }

    // 2. Dyld injection / Frida / Substrate checks
    if (const char* dyld = std::getenv("DYLD_INSERT_LIBRARIES")) {
        if (dyld[0] != '\0') {
            flags |= TELEFAM_RISK_ENV_INJECTION;
        }
    }

    uint32_t img_count = _dyld_image_count();
    for (uint32_t i = 0; i < img_count; ++i) {
        const char* name = _dyld_get_image_name(i);
        if (name) {
            std::string s(name);
            if (containsCaseInsensitive(s, "frida") ||
                containsCaseInsensitive(s, "substrate") ||
                containsCaseInsensitive(s, "tweakinject") ||
                containsCaseInsensitive(s, "ellekit")) {
                flags |= TELEFAM_RISK_HOOK_FRAMEWORK;
                break;
            }
        }
    }

#if TARGET_OS_IPHONE
    static const char* kJailbreakPaths[] = {
        "/Applications/Cydia.app",
        "/Applications/Sileo.app",
        "/Library/MobileSubstrate/MobileSubstrate.dylib",
        "/bin/bash",
        "/usr/sbin/sshd",
        "/etc/apt",
        "/private/var/lib/apt/"
    };
    for (const char* path : kJailbreakPaths) {
        if (fileExists(path)) {
            flags |= TELEFAM_RISK_ROOT_OR_JAILBREAK;
            break;
        }
    }
#endif
#endif

    return flags;
}
