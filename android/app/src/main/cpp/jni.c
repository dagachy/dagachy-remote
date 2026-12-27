#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "PasswordAuth.h"
#include "tailrtc.h"

#define JNI(ret, name) JNIEXPORT ret JNICALL Java_com_dagachy_tailremote_Native_##name

static JavaVM *vm;
static pthread_key_t detach_key;
static jmethodID on_event, on_message;

typedef struct {
    tailrtc_t *rtc;
    jobject listener;
} peer_t;

static void detach(void *unused) {
    (void)unused;
    (*vm)->DetachCurrentThread(vm);
}

JNIEXPORT jint JNI_OnLoad(JavaVM *v, void *reserved) {
    (void)reserved;
    vm = v;
    pthread_key_create(&detach_key, detach);
    return JNI_VERSION_1_6;
}

static JNIEnv *env_for_thread(void) {
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) == JNI_OK) return env;
    if ((*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK) return NULL;
    pthread_setspecific(detach_key, env);
    return env;
}

static void emit(void *ud, int what, uint32_t value) {
    JNIEnv *env = env_for_thread();
    if (!env) return;
    (*env)->CallVoidMethod(env, ((peer_t *)ud)->listener, on_event, (jint)what, (jint)value);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

static void connected(void *ud) { emit(ud, 1, 0); }
static void disconnected(void *ud) { emit(ud, 2, 0); }
static void keyframe(void *ud) { emit(ud, 3, 0); }
static void bitrate(void *ud, uint32_t bps) { emit(ud, 4, bps); }

static void message(void *ud, const uint8_t *data, size_t len) {
    JNIEnv *env = env_for_thread();
    if (!env) return;
    jbyteArray bytes = (*env)->NewByteArray(env, (jsize)len);
    if (!bytes) return;
    (*env)->SetByteArrayRegion(env, bytes, 0, (jsize)len, (const jbyte *)data);
    (*env)->CallVoidMethod(env, ((peer_t *)ud)->listener, on_message, bytes);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    (*env)->DeleteLocalRef(env, bytes);
}

JNI(jlong, create)(JNIEnv *env, jclass cls, jobject listener, jint max_bps) {
    (void)cls;
    jclass type = (*env)->GetObjectClass(env, listener);
    on_event = (*env)->GetMethodID(env, type, "onEvent", "(II)V");
    on_message = (*env)->GetMethodID(env, type, "onMessage", "([B)V");
    peer_t *p = calloc(1, sizeof(*p));
    if (!p) return 0;
    p->listener = (*env)->NewGlobalRef(env, listener);
    tailrtc_config_t cfg = {0};
    cfg.user_data = p;
    cfg.on_connected = connected;
    cfg.on_disconnected = disconnected;
    cfg.on_request_keyframe = keyframe;
    cfg.on_target_bitrate = bitrate;
    cfg.on_datachannel_message = message;
    cfg.min_bitrate_bps = 300000;
    cfg.max_bitrate_bps = (uint32_t)max_bps;
    cfg.mtu = 1200;
    cfg.tailscale_only = 1;
    p->rtc = tailrtc_create(&cfg);
    if (!p->rtc) {
        (*env)->DeleteGlobalRef(env, p->listener);
        free(p);
        return 0;
    }
    return (jlong)(intptr_t)p;
}

JNI(jstring, offer)(JNIEnv *env, jclass cls, jlong handle, jstring offer, jstring host_ip, jboolean tailscale_only) {
    (void)cls;
    peer_t *p = (peer_t *)(intptr_t)handle;
    const char *sdp = (*env)->GetStringUTFChars(env, offer, NULL);
    const char *ip = (*env)->GetStringUTFChars(env, host_ip, NULL);
    static const size_t cap = 65536;
    char *answer = calloc(1, cap);
    jstring result = NULL;
    if (sdp && ip && answer) {
        tailrtc_set_preferred_codec(p->rtc, "H264");
        tailrtc_set_tailscale_only(p->rtc, tailscale_only ? 1 : 0);
        const char *ips[] = {ip};
        if (tailrtc_handle_offer(p->rtc, sdp, ips, 1, answer, cap) == 0)
            result = (*env)->NewStringUTF(env, answer);
    }
    free(answer);
    if (ip) (*env)->ReleaseStringUTFChars(env, host_ip, ip);
    if (sdp) (*env)->ReleaseStringUTFChars(env, offer, sdp);
    return result;
}

JNI(jint, port)(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    return tailrtc_local_port(((peer_t *)(intptr_t)handle)->rtc);
}

JNI(void, startClock)(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    tailrtc_set_media_clock(((peer_t *)(intptr_t)handle)->rtc,
                            (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec);
}

JNI(void, sendVideo)(JNIEnv *env, jclass cls, jlong handle, jbyteArray data, jlong pts_us, jboolean key) {
    (void)cls;
    jsize len = (*env)->GetArrayLength(env, data);
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return;
    tailrtc_video_frame_t frame = {0};
    frame.codec = TAILRTC_CODEC_H264;
    frame.data = (const uint8_t *)bytes;
    frame.len = (size_t)len;
    frame.rtp_timestamp_90khz = (uint32_t)((uint64_t)pts_us * 9 / 100);
    frame.is_keyframe = key ? 1 : 0;
    tailrtc_send_video_frame_ex(((peer_t *)(intptr_t)handle)->rtc, &frame);
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
}

JNI(void, sendText)(JNIEnv *env, jclass cls, jlong handle, jstring text) {
    (void)cls;
    const char *s = (*env)->GetStringUTFChars(env, text, NULL);
    if (!s) return;
    tailrtc_send_datachannel(((peer_t *)(intptr_t)handle)->rtc, s, strlen(s));
    (*env)->ReleaseStringUTFChars(env, text, s);
}

JNI(void, destroy)(JNIEnv *env, jclass cls, jlong handle) {
    (void)cls;
    peer_t *p = (peer_t *)(intptr_t)handle;
    tailrtc_destroy(p->rtc); /* joins the I/O thread, so no callback can follow */
    (*env)->DeleteGlobalRef(env, p->listener);
    free(p);
}

/* Returns the Argon2id verifier, or null when the password is out of range. */
JNI(jstring, hashPassword)(JNIEnv *env, jclass cls, jbyteArray password) {
    (void)cls;
    jsize len = (*env)->GetArrayLength(env, password);
    jbyte *bytes = (*env)->GetByteArrayElements(env, password, NULL);
    if (!bytes) return NULL;
    char record[TR_AUTH_RECORD_CAP];
    bool ok = tr_password_hash((const char *)bytes, (size_t)len, record);
    (*env)->ReleaseByteArrayElements(env, password, bytes, JNI_ABORT);
    return ok ? (*env)->NewStringUTF(env, record) : NULL;
}

JNI(jlong, authCreate)(JNIEnv *env, jclass cls, jstring record) {
    (void)cls;
    const char *r = (*env)->GetStringUTFChars(env, record, NULL);
    tr_auth *auth = r ? tr_auth_create(r) : NULL;
    if (r) (*env)->ReleaseStringUTFChars(env, record, r);
    return (jlong)(intptr_t)auth;
}

JNI(void, authFree)(JNIEnv *env, jclass cls, jlong auth) {
    (void)env; (void)cls;
    tr_auth_free((tr_auth *)(intptr_t)auth);
}

JNI(jboolean, authLive)(JNIEnv *env, jclass cls, jlong auth, jlong id) {
    (void)env; (void)cls;
    return tr_auth_live((tr_auth *)(intptr_t)auth, (uint64_t)id);
}

/* {status, grant id, retry-after, json}; status 0 means the request may proceed. */
JNI(jobjectArray, authRoute)(JNIEnv *env, jclass cls, jlong auth, jstring peer, jstring method,
                             jstring path, jstring session, jbyteArray body) {
    (void)cls;
    const char *pe = (*env)->GetStringUTFChars(env, peer, NULL);
    const char *me = (*env)->GetStringUTFChars(env, method, NULL);
    const char *pa = (*env)->GetStringUTFChars(env, path, NULL);
    const char *se = (*env)->GetStringUTFChars(env, session, NULL);
    jsize len = (*env)->GetArrayLength(env, body);
    jbyte *bytes = (*env)->GetByteArrayElements(env, body, NULL);
    tr_auth_reply out;
    int status = tr_auth_route((tr_auth *)(intptr_t)auth, pe, me, pa, se, "",
                               (const char *)bytes, (size_t)len, &out);
    (*env)->ReleaseByteArrayElements(env, body, bytes, JNI_ABORT);
    (*env)->ReleaseStringUTFChars(env, session, se);
    (*env)->ReleaseStringUTFChars(env, path, pa);
    (*env)->ReleaseStringUTFChars(env, method, me);
    (*env)->ReleaseStringUTFChars(env, peer, pe);
    char number[32];
    jobjectArray result = (*env)->NewObjectArray(env, 4, (*env)->FindClass(env, "java/lang/String"), NULL);
    snprintf(number, sizeof(number), "%d", status);
    (*env)->SetObjectArrayElement(env, result, 0, (*env)->NewStringUTF(env, number));
    snprintf(number, sizeof(number), "%llu", (unsigned long long)out.id);
    (*env)->SetObjectArrayElement(env, result, 1, (*env)->NewStringUTF(env, number));
    snprintf(number, sizeof(number), "%d", out.retry_after);
    (*env)->SetObjectArrayElement(env, result, 2, (*env)->NewStringUTF(env, number));
    (*env)->SetObjectArrayElement(env, result, 3, (*env)->NewStringUTF(env, out.json));
    return result;
}
