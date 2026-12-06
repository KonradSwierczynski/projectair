/*
 * ProjectAIR - JNI entry points for com.projectair.tv.core.NativeBridge.
 *
 * Owns one UxPlay server instance (raop_t + dnssd_t) per handle. Calls for a
 * handle must be serialised by the Kotlin side and must not be made from an
 * AirPlayEvents callback (UxPlay joins its own threads when stopping).
 *
 * The start-up sequence follows uxplay.cpp of UxPlay v1.73.7 and
 * jqssun/android-airplay-server (both GPL-3.0).
 */

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <android/log.h>
#include <jni.h>

#include "dnssd.h"
#include "dnssd_android.h"
#include "logger.h"
#include "raop.h"
#include "raop_callbacks.h"

#define TAG "ProjectAIR"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#define HW_ADDR_LEN 6
#define DEFAULT_PORT 7000

typedef struct {
    raop_t *raop;
    dnssd_t *dnssd;
    raop_callbacks_t callbacks;
    callback_ctx_t cb;
    unsigned short port;
} server_t;

static server_t *
from_handle(jlong handle)
{
    return (server_t *) (intptr_t) handle;
}

/*
 * UxPlay's log. Runs on whichever thread logs: UxPlay's own, or the Kotlin
 * controller thread while it is inside nativeCreate / nativeStop /
 * nativeDestroy. cls is the server's callback_ctx_t.
 */
static void
log_callback(void *cls, int level, const char *msg)
{
    int priority = ANDROID_LOG_DEBUG;
    if (level <= LOGGER_ERR) {
        priority = ANDROID_LOG_ERROR;
    } else if (level == LOGGER_WARNING) {
        priority = ANDROID_LOG_WARN;
    } else if (level <= LOGGER_INFO) {
        priority = ANDROID_LOG_INFO;
    }
    __android_log_print(priority, TAG, "[uxplay] %s", msg);
    /* the sender's heartbeat every two seconds would crowd out everything else */
    if (msg && strstr(msg, "feedback")) return;
    raop_callbacks_log((callback_ctx_t *) cls, level, msg);
}

static void
destroy_server(JNIEnv *env, server_t *server)
{
    if (!server) return;
    if (server->raop) {
        raop_destroy(server->raop);   /* stops the httpd and joins its threads */
        server->raop = NULL;
    }
    if (server->dnssd) {
        dnssd_destroy(server->dnssd);
        server->dnssd = NULL;
    }
    raop_callbacks_destroy(&server->cb, env);
    free(server);
}

JNIEXPORT jint JNICALL
JNI_OnLoad(JavaVM *vm, void *reserved)
{
    (void) reserved;
    raop_callbacks_set_vm(vm);
    return JNI_VERSION_1_6;
}

/* Returns a handle, or 0 on failure. */
JNIEXPORT jlong JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeCreate(JNIEnv *env, jobject thiz, jobject events,
                                                      jbyteArray hw_addr, jstring name, jstring key_file,
                                                      jboolean nohold, jboolean debug_log,
                                                      jboolean require_pin)
{
    (void) thiz;
    if (!events || !hw_addr || !name || !key_file ||
        (*env)->GetArrayLength(env, hw_addr) != HW_ADDR_LEN) {
        LOGE("nativeCreate: invalid arguments");
        return 0;
    }

    server_t *server = (server_t *) calloc(1, sizeof(server_t));
    if (!server) return 0;

    if (raop_callbacks_init(&server->cb, env, events) < 0) {
        free(server);
        return 0;
    }
    raop_callbacks_fill(&server->callbacks, &server->cb);

    char hw[HW_ADDR_LEN];
    (*env)->GetByteArrayRegion(env, hw_addr, 0, HW_ADDR_LEN, (jbyte *) hw);
    char device_id[3 * HW_ADDR_LEN];
    snprintf(device_id, sizeof(device_id), "%02X:%02X:%02X:%02X:%02X:%02X",
             (unsigned char) hw[0], (unsigned char) hw[1], (unsigned char) hw[2],
             (unsigned char) hw[3], (unsigned char) hw[4], (unsigned char) hw[5]);

    const char *name_c = (*env)->GetStringUTFChars(env, name, NULL);
    const char *key_file_c = (*env)->GetStringUTFChars(env, key_file, NULL);
    int ok = 0;

    if (name_c && key_file_c) {
        int dnssd_error = 0;
        /* pin_pw 1 = "onscreen PIN": the TXT records announce pw=true */
        server->dnssd = dnssd_init(name_c, (int) strlen(name_c), hw, HW_ADDR_LEN, &dnssd_error,
                                   require_pin ? 1 : 0);
        if (!server->dnssd) {
            LOGE("dnssd_init failed: %d", dnssd_error);
        } else if (!(server->raop = raop_init(&server->callbacks))) {
            LOGE("raop_init failed");
        } else {
            raop_set_log_callback(server->raop, log_callback, &server->cb);
            raop_set_log_level(server->raop, debug_log ? LOGGER_DEBUG : LOGGER_INFO);
            if (raop_init2(server->raop, nohold ? 1 : 0, device_id, key_file_c) != 0) {
                LOGE("raop_init2 failed");
                /* raop_init2 failed before the httpd existed: raop_destroy() would
                   dereference it, so only release the object itself */
                free(server->raop);
                server->raop = NULL;
            } else {
                /* also hands our public key to the TXT records */
                raop_set_dnssd(server->raop, server->dnssd);
                if (require_pin) {
                    /* as uxplay -pin: a value up to 9999 means a new random
                       PIN for every pairing (a fixed one would be 10000 + PIN) */
                    raop_set_plist(server->raop, "pin", 0);
                }
                ok = 1;
            }
        }
    }

    if (name_c) (*env)->ReleaseStringUTFChars(env, name, name_c);
    if (key_file_c) (*env)->ReleaseStringUTFChars(env, key_file, key_file_c);

    if (!ok) {
        destroy_server(env, server);
        return 0;
    }
    return (jlong) (intptr_t) server;
}

/* Display parameters announced to the client; call before nativeStart. */
JNIEXPORT void JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeSetDisplay(JNIEnv *env, jobject thiz, jlong handle,
                                                          jint width, jint height, jint refresh_rate,
                                                          jint max_fps)
{
    (void) env; (void) thiz;
    server_t *server = from_handle(handle);
    if (!server || !server->raop) return;
    if (width > 0) raop_set_plist(server->raop, "width", width);
    if (height > 0) raop_set_plist(server->raop, "height", height);
    if (refresh_rate > 0) raop_set_plist(server->raop, "refreshRate", refresh_rate);
    if (max_fps > 0) raop_set_plist(server->raop, "maxFPS", max_fps);
}

/* AirPlay feature bit (0..63) in the advertised features; call before nativeStart. */
JNIEXPORT void JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeSetFeature(JNIEnv *env, jobject thiz, jlong handle,
                                                          jint bit, jboolean enabled)
{
    (void) env; (void) thiz;
    server_t *server = from_handle(handle);
    if (!server || !server->dnssd) return;
    dnssd_set_airplay_features(server->dnssd, bit, enabled ? 1 : 0);
}

JNIEXPORT void JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeSetInitialVolume(JNIEnv *env, jobject thiz, jlong handle,
                                                                jfloat volume_db)
{
    (void) env; (void) thiz;
    server_t *server = from_handle(handle);
    if (!server) return;
    server->cb.initial_volume_db = (double) volume_db;
}

static int
start_httpd(server_t *server, unsigned short requested_port)
{
    unsigned short port = requested_port;
    int ret = raop_start_httpd(server->raop, &port);
    if (ret < 0 && requested_port != 0) {
        /* the preferred port is taken: let the system pick one */
        port = 0;
        ret = raop_start_httpd(server->raop, &port);
    }
    if (ret < 0) {
        return -1;
    }
    /* raop_start_httpd() does not record the bound port itself */
    raop_set_port(server->raop, port);
    server->port = port;
    return port;
}

/* Starts listening and builds the TXT records. Returns the bound port, or -1. */
JNIEXPORT jint JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeStart(JNIEnv *env, jobject thiz, jlong handle, jint port)
{
    (void) env; (void) thiz;
    server_t *server = from_handle(handle);
    if (!server || !server->raop || !server->dnssd) return -1;

    /* 0 lets the system pick a free port; a negative value means "the usual one" */
    int bound = start_httpd(server, (unsigned short) (port >= 0 ? port : DEFAULT_PORT));
    if (bound < 0) {
        LOGE("could not start the AirPlay listener");
        return -1;
    }

    if (dnssd_register_raop(server->dnssd, (unsigned short) bound) != 0 ||
        dnssd_register_airplay(server->dnssd, (unsigned short) bound) != 0) {
        LOGE("could not build the service records");
        raop_stop_httpd(server->raop);
        return -1;
    }

    LOGI("AirPlay listener started on port %d", bound);
    return bound;
}

/*
 * Drops every client connection and reopens the listener on the same port.
 * Used after a client was lost (onConnectionReset), as uxplay.cpp does.
 * Returns the bound port, or -1.
 */
JNIEXPORT jint JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeResetConnections(JNIEnv *env, jobject thiz, jlong handle)
{
    (void) env; (void) thiz;
    server_t *server = from_handle(handle);
    if (!server || !server->raop) return -1;

    raop_stop_httpd(server->raop);
    raop_remove_known_connections(server->raop);
    return start_httpd(server, server->port);
}

JNIEXPORT void JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeCancelPin(JNIEnv *env, jobject thiz, jlong handle)
{
    (void) env; (void) thiz;
    server_t *server = from_handle(handle);
    if (!server || !server->raop) return;
    raop_cancel_pin(server->raop);
}

JNIEXPORT void JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeStop(JNIEnv *env, jobject thiz, jlong handle)
{
    (void) env; (void) thiz;
    server_t *server = from_handle(handle);
    if (!server || !server->raop) return;
    raop_stop_httpd(server->raop);
    LOGI("AirPlay listener stopped");
}

JNIEXPORT void JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeDestroy(JNIEnv *env, jobject thiz, jlong handle)
{
    (void) thiz;
    destroy_server(env, from_handle(handle));
}

/*
 * TXT record of a service (0 = _raop._tcp, 1 = _airplay._tcp) as a flat
 * [key0, value0, key1, value1, ...] array. Valid after nativeStart.
 */
JNIEXPORT jobjectArray JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeGetTxtRecord(JNIEnv *env, jobject thiz, jlong handle,
                                                            jint service)
{
    (void) thiz;
    server_t *server = from_handle(handle);
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    if (!string_class) return NULL;

    int count = (server && server->dnssd) ? dnssd_android_txt_count(server->dnssd, service) : 0;
    jobjectArray result = (*env)->NewObjectArray(env, count * 2, string_class, NULL);
    if (!result) return NULL;

    for (int i = 0; i < count; i++) {
        jstring key = (*env)->NewStringUTF(env, dnssd_android_txt_key(server->dnssd, service, i));
        jstring value = (*env)->NewStringUTF(env, dnssd_android_txt_value(server->dnssd, service, i));
        (*env)->SetObjectArrayElement(env, result, i * 2, key);
        (*env)->SetObjectArrayElement(env, result, i * 2 + 1, value);
        (*env)->DeleteLocalRef(env, key);
        (*env)->DeleteLocalRef(env, value);
    }
    return result;
}

/* Instance name of the _raop._tcp service ("<HWADDR>@<name>"). Valid after nativeStart. */
JNIEXPORT jstring JNICALL
Java_com_projectair_tv_core_NativeBridge_nativeGetRaopServiceName(JNIEnv *env, jobject thiz, jlong handle)
{
    (void) thiz;
    server_t *server = from_handle(handle);
    if (!server || !server->dnssd) return NULL;
    return (*env)->NewStringUTF(env, dnssd_android_raop_service_name(server->dnssd));
}
