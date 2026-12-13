#include "telefam_core.h"

#include <jni.h>
#include <string>

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_telefam_company_android_core_NativeCoreBridge_nativeValidateAndFormatPhone(
    JNIEnv* env,
    jobject /* thiz */,
    jstring isoCountry,
    jstring dialCode,
    jstring rawNumber
) {
    if (!isoCountry || !dialCode || !rawNumber) {
        return nullptr;
    }
    const char* iso = env->GetStringUTFChars(isoCountry, nullptr);
    const char* dial = env->GetStringUTFChars(dialCode, nullptr);
    const char* raw = env->GetStringUTFChars(rawNumber, nullptr);

    char out[32] = {0};
    int valid = telefam_validate_and_format_phone(iso, dial, raw, out, sizeof(out));

    env->ReleaseStringUTFChars(isoCountry, iso);
    env->ReleaseStringUTFChars(dialCode, dial);
    env->ReleaseStringUTFChars(rawNumber, raw);

    if (!valid) {
        return nullptr;
    }
    return env->NewStringUTF(out);
}

JNIEXPORT jstring JNICALL
Java_com_telefam_company_android_core_NativeCoreBridge_nativeHmacSha256Hex(
    JNIEnv* env,
    jobject /* thiz */,
    jbyteArray keyBytes,
    jbyteArray messageBytes
) {
    if (!keyBytes || !messageBytes) {
        return nullptr;
    }
    jsize keyLen = env->GetArrayLength(keyBytes);
    jsize msgLen = env->GetArrayLength(messageBytes);
    jbyte* keyPtr = env->GetByteArrayElements(keyBytes, nullptr);
    jbyte* msgPtr = env->GetByteArrayElements(messageBytes, nullptr);

    char hex[65] = {0};
    int ok = telefam_hmac_sha256_hex(
        reinterpret_cast<const uint8_t*>(keyPtr),
        static_cast<size_t>(keyLen),
        reinterpret_cast<const uint8_t*>(msgPtr),
        static_cast<size_t>(msgLen),
        hex,
        sizeof(hex)
    );

    env->ReleaseByteArrayElements(keyBytes, keyPtr, JNI_ABORT);
    env->ReleaseByteArrayElements(messageBytes, msgPtr, JNI_ABORT);

    if (!ok) {
        return nullptr;
    }
    return env->NewStringUTF(hex);
}

JNIEXPORT jint JNICALL
Java_com_telefam_company_android_core_NativeCoreBridge_nativeEvaluateTamperRisk(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    return static_cast<jint>(telefam_evaluate_tamper_risk());
}

} // extern "C"
