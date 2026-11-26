/* The touch panel only reads snapshots and queues edits. Game access stays
 * on the game thread, including resolution of the requested roster member. */
#include <jni.h>
#include <inttypes.h>
#include <stdio.h>
#include "trainer_cheats.h"
#include "trainer_data.h"
#include "trainer_sites.h"
#include "utf16.h"

JNIEXPORT jlongArray JNICALL
Java_dev_teton_somniel_TrainerPanel_nativeState(JNIEnv *env, jclass cls) {
    int values[5] = {0};
    uint64_t token = 0;
    int supported = engage_trainer_supported();
    if (supported) trainer_snapshot(values, &token);
    jlong state[] = {supported, (jlong)token, values[0], values[1], values[2], values[3], values[4],
                     engage_trainer_factor(0), engage_trainer_factor(1), trainer_status(), trainer_sp_status()};
    jsize count = (jsize)(sizeof state / sizeof *state);
    jlongArray result = (*env)->NewLongArray(env, count);
    if (result) (*env)->SetLongArrayRegion(env, result, 0, count, state);
    return result;
}

static int put_string(JNIEnv *env, jobjectArray result, jsize index, jstring value) {
    if (!value) return 0;
    (*env)->SetObjectArrayElement(env, result, index, value);
    (*env)->DeleteLocalRef(env, value);
    return !(*env)->ExceptionCheck(env);
}

static int put_number(JNIEnv *env, jobjectArray result, jsize index, int64_t value) {
    char number[24];
    snprintf(number, sizeof number, "%" PRId64, value);
    return put_string(env, result, index, (*env)->NewStringUTF(env, number));
}

JNIEXPORT jobjectArray JNICALL
Java_dev_teton_somniel_TrainerPanel_nativeRoster(JNIEnv *env, jclass cls) {
    TrainerSpRow rows[TRAINER_SP_CAPACITY];
    uint64_t token = 0;
    int count = engage_trainer_supported() ? trainer_sp_roster(rows, TRAINER_SP_CAPACITY, &token) : 0;
    jclass strings = (*env)->FindClass(env, "java/lang/String");
    if (!strings) return NULL;
    jobjectArray result = (*env)->NewObjectArray(env, 1 + 3 * count, strings, NULL);
    if (!result || !put_number(env, result, 0, (int64_t)token)) return NULL;
    for (int i = 0; i < count; ++i) {
        jchar name[sizeof rows[i].name];
        jsize length = (jsize)utf8_to_utf16(rows[i].name, name, sizeof name / sizeof *name);
        jsize index = 1 + 3 * i;
        if (!put_number(env, result, index, (int64_t)rows[i].id) ||
            !put_string(env, result, index + 1, (*env)->NewString(env, name, length)) ||
            !put_number(env, result, index + 2, rows[i].sp)) return NULL;
    }
    return result;
}

JNIEXPORT jboolean JNICALL
Java_dev_teton_somniel_TrainerPanel_nativeApply(JNIEnv *env, jclass cls, jboolean character,
                                                jlong token, jlong key, jint target) {
    if (!engage_trainer_supported() || !token) return JNI_FALSE;
    if (character) return trainer_sp_apply((uint64_t)token, (uint64_t)key, target) != 0;
    return key >= 0 && key < 5 && trainer_apply((int)key, target, (uint64_t)token);
}

JNIEXPORT void JNICALL
Java_dev_teton_somniel_TrainerPanel_nativeFactor(JNIEnv *env, jclass cls, jboolean sp, jint factor) {
    if (engage_trainer_supported()) engage_trainer_factor_set(sp != JNI_FALSE, factor);
}

JNIEXPORT jintArray JNICALL
Java_dev_teton_somniel_TrainerPanel_nativeCheatValues(JNIEnv *env, jclass cls) {
    if (!engage_cheats_ready()) return NULL;
    jint values[CHEAT_COUNT];
    for (int slot = 0; slot < CHEAT_COUNT; slot++)
        values[slot] = engage_cheat_value(slot);
    if (!engage_cheats_ready()) return NULL;
    jintArray result = (*env)->NewIntArray(env, CHEAT_COUNT);
    if (result) (*env)->SetIntArrayRegion(env, result, 0, CHEAT_COUNT, values);
    return result;
}

JNIEXPORT jboolean JNICALL
Java_dev_teton_somniel_TrainerPanel_nativeSetCheat(JNIEnv *env, jclass cls, jint slot, jint value) {
    return engage_cheat_set(slot, value) ? JNI_TRUE : JNI_FALSE;
}
