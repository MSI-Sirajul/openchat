#include <jni.h>
#include <string>
#include <cstring>

/**
 * OpenChat C++ Credential Manager JNI Bridge.
 *
 * Runtime API credentials are NOT hardcoded or fabricated in source code.
 * Release/CI builds may inject obfuscated credential bytes via compiler defines
 * (e.g., -DOPENCHAT_GEMINI_CRED_HEX="..." / -DOPENCHAT_OPENROUTER_CRED_HEX="...")
 * or return empty when unconfigured so the app reports a clean configuration state.
 *
 * SECURITY NOTE:
 * Native C++ libraries and symbol obfuscation do NOT provide strong secret protection
 * against static/dynamic reverse engineering of client APKs. Production deployments
 * with shared API keys should route requests through a backend proxy service.
 */

namespace {

std::string decodeInjectedHex(const char* hexLiteral) {
    if (hexLiteral == nullptr) return "";
    size_t len = std::strlen(hexLiteral);
    if (len == 0 || (len % 2) != 0) return "";
    std::string out;
    out.reserve(len / 2);
    auto hexVal = [](char c) -> int {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    };
    for (size_t i = 0; i < len; i += 2) {
        int hi = hexVal(hexLiteral[i]);
        int lo = hexVal(hexLiteral[i + 1]);
        if (hi < 0 || lo < 0) return "";
        char decoded = static_cast<char>(((hi << 4) | lo) ^ 0x5A);
        out.push_back(decoded);
    }
    return out;
}

std::string resolveProviderCredential(const char* providerId) {
    if (providerId == nullptr) return "";
    if (std::strcmp(providerId, "gemini") == 0) {
#ifdef OPENCHAT_GEMINI_CRED_HEX
        return decodeInjectedHex(OPENCHAT_GEMINI_CRED_HEX);
#else
        return "";
#endif
    }
    if (std::strcmp(providerId, "openrouter") == 0) {
#ifdef OPENCHAT_OPENROUTER_CRED_HEX
        return decodeInjectedHex(OPENCHAT_OPENROUTER_CRED_HEX);
#else
        return "";
#endif
    }
    return "";
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_msi_openchat_core_ai_security_NativeCredentialManager_nativeIsAvailable(
        JNIEnv* /* env */,
        jclass /* clazz */) {
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_msi_openchat_core_ai_security_NativeCredentialManager_nativeHasCredential(
        JNIEnv* env,
        jclass /* clazz */,
        jstring providerId) {
    if (providerId == nullptr) return JNI_FALSE;
    const char* raw = env->GetStringUTFChars(providerId, nullptr);
    std::string resolved = resolveProviderCredential(raw);
    env->ReleaseStringUTFChars(providerId, raw);
    bool present = !resolved.empty();
    if (!resolved.empty()) {
        std::fill(resolved.begin(), resolved.end(), '\0');
    }
    return present ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jcharArray JNICALL
Java_com_msi_openchat_core_ai_security_NativeCredentialManager_nativeGetCredentialChars(
        JNIEnv* env,
        jclass /* clazz */,
        jstring providerId) {
    if (providerId == nullptr) return nullptr;
    const char* raw = env->GetStringUTFChars(providerId, nullptr);
    std::string resolved = resolveProviderCredential(raw);
    env->ReleaseStringUTFChars(providerId, raw);
    if (resolved.empty()) {
        return nullptr;
    }
    jcharArray result = env->NewCharArray(static_cast<jsize>(resolved.size()));
    if (result != nullptr) {
        jchar* buf = new jchar[resolved.size()];
        for (size_t i = 0; i < resolved.size(); ++i) {
            buf[i] = static_cast<jchar>(static_cast<unsigned char>(resolved[i]));
        }
        env->SetCharArrayRegion(result, 0, static_cast<jsize>(resolved.size()), buf);
        std::memset(buf, 0, resolved.size() * sizeof(jchar));
        delete[] buf;
    }
    std::fill(resolved.begin(), resolved.end(), '\0');
    return result;
}
