/*
 * ProjectAIR - forwards UxPlay's raop_callbacks_t to the Kotlin AirPlayEvents
 * interface through JNI.
 *
 * Every callback fires on one of UxPlay's own pthreads, so the thread is
 * attached to the JVM on first use and detached again by a pthread-key
 * destructor when it exits.
 *
 * The overall design follows jqssun/android-airplay-server (GPL-3.0).
 */

#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>

#include <android/log.h>

#include "raop_callbacks.h"

#define TAG "ProjectAIR"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static JavaVM *g_vm = NULL;
static pthread_key_t g_detach_key;
static pthread_once_t g_detach_once = PTHREAD_ONCE_INIT;

void
raop_callbacks_set_vm(JavaVM *vm)
{
    g_vm = vm;
}

static void
detach_current_thread(void *unused)
{
    (void) unused;
    if (g_vm) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
}

static void
create_detach_key(void)
{
    pthread_key_create(&g_detach_key, detach_current_thread);
}

/* Returns a JNIEnv for the calling thread, attaching it if necessary. */
static JNIEnv *
get_env(void)
{
    JNIEnv *env = NULL;
    if (!g_vm) {
        return NULL;
    }
    jint status = (*g_vm)->GetEnv(g_vm, (void **) &env, JNI_VERSION_1_6);
    if (status == JNI_EDETACHED) {
        if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != JNI_OK) {
            return NULL;
        }
        /* a non-NULL value makes the destructor run when this thread exits */
        pthread_once(&g_detach_once, create_detach_key);
        pthread_setspecific(g_detach_key, (void *) 1);
    } else if (status != JNI_OK) {
        return NULL;
    }
    return env;
}

/* A Kotlin exception must not stay pending on a native thread. */
static void
clear_exception(JNIEnv *env)
{
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
}

static jstring
new_string(JNIEnv *env, const char *str)
{
    return (*env)->NewStringUTF(env, str ? str : "");
}

/* String(byte[], Charset) and StandardCharsets.UTF_8, for text that comes from the network */
static jclass g_string_class = NULL;
static jmethodID g_string_from_bytes = NULL;
static jobject g_utf8 = NULL;

/* Longest client text (device ID, name, model) passed on; longer text is cut. */
#define MAX_CLIENT_TEXT 256

static int
init_client_text(JNIEnv *env)
{
    if (g_string_class) return 0;
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    jclass charsets = string_class ? (*env)->FindClass(env, "java/nio/charset/StandardCharsets") : NULL;
    jfieldID utf8_field = charsets ? (*env)->GetStaticFieldID(env, charsets, "UTF_8", "Ljava/nio/charset/Charset;") : NULL;
    jmethodID ctor = string_class ? (*env)->GetMethodID(env, string_class, "<init>", "([BLjava/nio/charset/Charset;)V") : NULL;
    jobject utf8 = utf8_field ? (*env)->GetStaticObjectField(env, charsets, utf8_field) : NULL;
    int ok = string_class && ctor && utf8;
    if (ok) {
        g_string_class = (*env)->NewGlobalRef(env, string_class);
        g_utf8 = (*env)->NewGlobalRef(env, utf8);
        g_string_from_bytes = ctor;
        ok = g_string_class && g_utf8;
    }
    (*env)->ExceptionClear(env);
    if (utf8) (*env)->DeleteLocalRef(env, utf8);
    if (charsets) (*env)->DeleteLocalRef(env, charsets);
    if (string_class) (*env)->DeleteLocalRef(env, string_class);
    return ok ? 0 : -1;
}

/*
 * Text a client chose (its name, model, device ID): it can be any bytes, and
 * NewStringUTF aborts the process on text that is not modified UTF-8. Decoded
 * as UTF-8 instead, which replaces what is not valid; cut to MAX_CLIENT_TEXT
 * bytes. Returns NULL only if the JVM is out of memory.
 */
static jstring
new_client_string(JNIEnv *env, const char *str)
{
    size_t len = str ? strnlen(str, MAX_CLIENT_TEXT) : 0;
    if (!g_string_class || len == 0) {
        return (*env)->NewStringUTF(env, "");
    }
    jbyteArray bytes = (*env)->NewByteArray(env, (jsize) len);
    if (!bytes) {
        clear_exception(env);
        return NULL;
    }
    (*env)->SetByteArrayRegion(env, bytes, 0, (jsize) len, (const jbyte *) str);
    jstring result = (jstring) (*env)->NewObject(env, g_string_class, g_string_from_bytes, bytes, g_utf8);
    if ((*env)->ExceptionCheck(env)) {
        clear_exception(env);
        result = NULL;
    }
    (*env)->DeleteLocalRef(env, bytes);
    return result;
}

/*
 * Whether str is short printable ASCII. Header values come from the network
 * as they are, and NewStringUTF aborts the process on text that is not
 * modified UTF-8; the DACP ID (hex) and Active-Remote (a number) are ASCII.
 */
static bool
is_plain_ascii(const char *str)
{
    if (!str || !*str) return false;
    size_t len = 0;
    for (const unsigned char *p = (const unsigned char *) str; *p; p++, len++) {
        if (*p < 0x20 || *p > 0x7e || len >= 64) return false;
    }
    return true;
}

static jbyteArray
new_bytes(JNIEnv *env, const void *data, int len)
{
    jbyteArray array = (*env)->NewByteArray(env, len);
    if (array) {
        (*env)->SetByteArrayRegion(env, array, 0, len, (const jbyte *) data);
    }
    return array;
}

static void
call_void(callback_ctx_t *ctx, jmethodID method)
{
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    (*env)->CallVoidMethod(env, ctx->events, method);
    clear_exception(env);
}

static void
call_bytes(callback_ctx_t *ctx, jmethodID method, const void *data, int len)
{
    JNIEnv *env = get_env();
    if (!env || !ctx->events || !data || len <= 0) return;
    jbyteArray array = new_bytes(env, data, len);
    if (!array) {
        clear_exception(env);
        return;
    }
    (*env)->CallVoidMethod(env, ctx->events, method, array);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, array);
}

int
raop_callbacks_init(callback_ctx_t *ctx, JNIEnv *env, jobject events)
{
    memset(ctx, 0, sizeof(*ctx));

    /* here, on a Java thread: FindClass from UxPlay's threads would only see system classes */
    if (init_client_text(env) < 0) {
        LOGE("could not set up decoding of client text");
        return -1;
    }

    jclass cls = (*env)->GetObjectClass(env, events);
#define METHOD(field, name, sig)                                         \
    ctx->field = (*env)->GetMethodID(env, cls, name, sig);               \
    if (!ctx->field) {                                                   \
        LOGE("AirPlayEvents is missing %s%s", name, sig);                \
        (*env)->ExceptionClear(env);                                     \
        (*env)->DeleteLocalRef(env, cls);                                \
        return -1;                                                       \
    }
    METHOD(on_connection_init, "onConnectionInit", "()V")
    METHOD(on_connection_destroy, "onConnectionDestroy", "()V")
    METHOD(on_connection_reset, "onConnectionReset", "(I)V")
    METHOD(on_connection_feedback, "onConnectionFeedback", "()V")
    METHOD(on_client_request, "onClientRequest", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z")
    METHOD(on_display_pin, "onDisplayPin", "(Ljava/lang/String;)V")
    METHOD(on_register_client, "onRegisterClient", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V")
    METHOD(on_check_register, "onCheckRegister", "(Ljava/lang/String;)Z")
    METHOD(on_mirror_running, "onMirrorRunning", "(Z)V")
    METHOD(on_video_codec, "onVideoCodec", "(Z)Z")
    METHOD(on_video_size, "onVideoSize", "(FFFF)V")
    METHOD(on_video_data, "onVideoData", "([BJZ)V")
    METHOD(on_video_reset, "onVideoReset", "(I)V")
    METHOD(on_video_pause, "onVideoPause", "()V")
    METHOD(on_video_resume, "onVideoResume", "()V")
    METHOD(on_video_flush, "onVideoFlush", "()V")
    METHOD(on_audio_format, "onAudioFormat", "(IIZZ)V")
    METHOD(on_audio_data, "onAudioData", "([BIJI)V")
    METHOD(on_audio_flush, "onAudioFlush", "()V")
    METHOD(on_audio_volume, "onAudioVolume", "(F)V")
    METHOD(on_audio_stop, "onAudioStop", "()V")
    METHOD(on_metadata, "onMetadata", "([B)V")
    METHOD(on_cover_art, "onCoverArt", "([B)V")
    METHOD(on_progress, "onProgress", "(JJJ)V")
    METHOD(on_remote_control_id, "onRemoteControlId", "(Ljava/lang/String;Ljava/lang/String;)V")
    METHOD(on_log, "onLog", "(I[B)V")
#undef METHOD
    (*env)->DeleteLocalRef(env, cls);

    ctx->events = (*env)->NewGlobalRef(env, events);
    ctx->initial_volume_db = 0.0;
    return ctx->events ? 0 : -1;
}

void
raop_callbacks_destroy(callback_ctx_t *ctx, JNIEnv *env)
{
    if (ctx->events) {
        (*env)->DeleteGlobalRef(env, ctx->events);
        ctx->events = NULL;
    }
}

/* --- log --- */

/* Longer lines (hex dumps of parameter sets) are cut; the ring buffer cuts them anyway. */
#define MAX_LOG_LINE 4096

void
raop_callbacks_log(callback_ctx_t *ctx, int level, const char *msg)
{
    if (!ctx || !ctx->events || !ctx->on_log || !msg) return;
    JNIEnv *env = get_env();
    if (!env) return;
    /* On a Java thread that is inside a JNI call an exception may be pending;
       calling into Java then is not allowed, and it is not ours to clear. */
    if ((*env)->ExceptionCheck(env)) return;
    size_t len = strlen(msg);
    if (len == 0) return;
    if (len > MAX_LOG_LINE) len = MAX_LOG_LINE;
    /* bytes rather than a jstring: NewStringUTF aborts on text that is not
       modified UTF-8, and log lines can contain anything */
    jbyteArray array = new_bytes(env, msg, (int) len);
    if (!array) {
        clear_exception(env);
        return;
    }
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_log, (jint) level, array);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, array);
}

/* --- connection --- */

static void
cb_conn_init(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_void(ctx, ctx->on_connection_init);
}

static void
cb_conn_destroy(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_void(ctx, ctx->on_connection_destroy);
}

static void
cb_conn_reset(void *cls, int reason)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_connection_reset, (jint) reason);
    clear_exception(env);
}

static void
cb_conn_feedback(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_void(ctx, ctx->on_connection_feedback);
}

static void
cb_report_client_request(void *cls, char *deviceid, char *model, char *name, const char *pk_str, bool *admit)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    /* whatever goes wrong here refuses the client */
    *admit = false;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) {
        return;
    }
    jstring jdevice = new_client_string(env, deviceid);
    jstring jmodel = new_client_string(env, model);
    jstring jname = new_client_string(env, name);
    /* base64, so plain ASCII; null when no pin is required */
    jstring jpk = pk_str ? new_string(env, pk_str) : NULL;
    jboolean result = JNI_FALSE;
    if (jdevice && jmodel && jname && (jpk || !pk_str)) {
        result = (*env)->CallBooleanMethod(env, ctx->events, ctx->on_client_request, jdevice, jmodel, jname, jpk);
        if ((*env)->ExceptionCheck(env)) {
            clear_exception(env);
            result = JNI_FALSE;
        }
    }
    if (jdevice) (*env)->DeleteLocalRef(env, jdevice);
    if (jmodel) (*env)->DeleteLocalRef(env, jmodel);
    if (jname) (*env)->DeleteLocalRef(env, jname);
    if (jpk) (*env)->DeleteLocalRef(env, jpk);
    *admit = (result == JNI_TRUE);
}

static void
cb_display_pin(void *cls, char *pin)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    jstring jpin = new_string(env, pin);
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_display_pin, jpin);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, jpin);
}

/*
 * A client finished PIN pairing on this connection: remember its public key
 * so that check_register lets it in next time without a PIN. Only called
 * when the session paired with a PIN, at the session SETUP and before
 * report_client_request (patches/uxplay/0003-enforce-pin-pairing.patch).
 */
static void
cb_register_client(void *cls, const char *device_id, const char *pk_str, const char *name)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events || !device_id || !pk_str) return;
    jstring jdevice = new_client_string(env, device_id);
    jstring jpk = new_string(env, pk_str);   /* base64 that UxPlay made: ASCII */
    jstring jname = new_client_string(env, name);
    if (jdevice && jpk && jname) {
        (*env)->CallVoidMethod(env, ctx->events, ctx->on_register_client, jdevice, jpk, jname);
    }
    clear_exception(env);
    if (jdevice) (*env)->DeleteLocalRef(env, jdevice);
    if (jpk) (*env)->DeleteLocalRef(env, jpk);
    if (jname) (*env)->DeleteLocalRef(env, jname);
}

/*
 * PIN mode only: whether a client with this public key paired before. false
 * makes UxPlay ask the client to pair, which shows a new PIN.
 */
static bool
cb_check_register(void *cls, const char *pk_str)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events || !pk_str) return false;
    jstring jpk = new_string(env, pk_str);
    jboolean result = (*env)->CallBooleanMethod(env, ctx->events, ctx->on_check_register, jpk);
    if ((*env)->ExceptionCheck(env)) {
        clear_exception(env);
        result = JNI_FALSE;
    }
    (*env)->DeleteLocalRef(env, jpk);
    return result == JNI_TRUE;
}

/* No password protection: len = 0 means "no password". */
static const char *
cb_passwd(void *cls, int *len)
{
    (void) cls;
    *len = 0;
    return NULL;
}

/*
 * The first request of a connection that carries an Active-Remote header
 * (raop.c). Forwarded like audio_remote_control_id: that one only arrives
 * if the audio SETUP carries the headers, this one with whichever request
 * comes first. Note the argument order, the reverse of the other one.
 */
static void
cb_export_dacp(void *cls, const char *active_remote, const char *dacp_id)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    if (!is_plain_ascii(active_remote) || !is_plain_ascii(dacp_id)) return;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    jstring jdacp = new_string(env, dacp_id);
    jstring jremote = new_string(env, active_remote);
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_remote_control_id, jdacp, jremote);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, jdacp);
    (*env)->DeleteLocalRef(env, jremote);
}

/* --- mirroring video --- */

static void
cb_mirror_video_running(void *cls, bool is_running)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_mirror_running, (jboolean) is_running);
    clear_exception(env);
}

static int
cb_video_set_codec(void *cls, video_codec_t codec)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return -1;
    jboolean ok = (*env)->CallBooleanMethod(env, ctx->events, ctx->on_video_codec,
                                            (jboolean) (codec == VIDEO_CODEC_H265));
    if ((*env)->ExceptionCheck(env)) {
        clear_exception(env);
        return -1;
    }
    return ok ? 0 : -1;
}

static void
cb_video_report_size(void *cls, float *width_source, float *height_source, float *width, float *height)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_video_size,
                           (jfloat) *width_source, (jfloat) *height_source,
                           (jfloat) *width, (jfloat) *height);
    clear_exception(env);
}

static void
cb_video_process(void *cls, raop_ntp_t *ntp, video_decode_struct *data)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    (void) ntp;
    if (!data || !data->data || data->data_len <= 0) return;
    /* raop_rtp_mirror flags a packet it could not decrypt by making the
       first byte of the NAL start code non-zero */
    if (data->data[0]) {
        LOGW("dropping undecryptable video packet (%d bytes)", data->data_len);
        return;
    }
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    jbyteArray array = new_bytes(env, data->data, data->data_len);
    if (!array) {
        clear_exception(env);
        return;
    }
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_video_data, array,
                           (jlong) data->ntp_time_local, (jboolean) data->is_h265);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, array);
}

static void
cb_video_reset(void *cls, reset_type_t reset_type)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_video_reset, (jint) reset_type);
    clear_exception(env);
}

static void
cb_video_pause(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_void(ctx, ctx->on_video_pause);
}

static void
cb_video_resume(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_void(ctx, ctx->on_video_resume);
}

static void
cb_video_flush(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_void(ctx, ctx->on_video_flush);
}

/* --- audio --- */

static void
cb_audio_get_format(void *cls, unsigned char *ct, unsigned short *spf, bool *using_screen,
                    bool *is_media, uint64_t *audio_format)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    (void) audio_format;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_audio_format, (jint) *ct, (jint) *spf,
                           (jboolean) *using_screen, (jboolean) *is_media);
    clear_exception(env);
}

static void
cb_audio_process(void *cls, raop_ntp_t *ntp, audio_decode_struct *data)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    (void) ntp;
    if (!data || !data->data || data->data_len <= 0) return;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    jbyteArray array = new_bytes(env, data->data, data->data_len);
    if (!array) {
        clear_exception(env);
        return;
    }
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_audio_data, array, (jint) data->ct,
                           (jlong) data->ntp_time_local, (jint) data->seqnum);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, array);
}

static void
cb_audio_flush(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_void(ctx, ctx->on_audio_flush);
}

static double
cb_audio_set_client_volume(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    return ctx->initial_volume_db;
}

static void
cb_audio_set_volume(void *cls, float volume)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_audio_volume, (jfloat) volume);
    clear_exception(env);
}

static void
cb_audio_set_metadata(void *cls, const void *buffer, int buflen)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_bytes(ctx, ctx->on_metadata, buffer, buflen);
}

static void
cb_audio_set_coverart(void *cls, const void *buffer, int buflen)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_bytes(ctx, ctx->on_cover_art, buffer, buflen);
}

/* UxPlay calls this when the audio stream is torn down. */
static void
cb_audio_stop_coverart_rendering(void *cls)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    call_void(ctx, ctx->on_audio_stop);
}

static void
cb_audio_remote_control_id(void *cls, const char *dacp_id, const char *active_remote_header)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    if (!is_plain_ascii(dacp_id) || !is_plain_ascii(active_remote_header)) return;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    jstring jdacp = new_string(env, dacp_id);
    jstring jremote = new_string(env, active_remote_header);
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_remote_control_id, jdacp, jremote);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, jdacp);
    (*env)->DeleteLocalRef(env, jremote);
}

static void
cb_audio_set_progress(void *cls, uint32_t *start, uint32_t *curr, uint32_t *end)
{
    callback_ctx_t *ctx = (callback_ctx_t *) cls;
    if (!start || !curr || !end) return;
    JNIEnv *env = get_env();
    if (!env || !ctx->events) return;
    (*env)->CallVoidMethod(env, ctx->events, ctx->on_progress,
                           (jlong) *start, (jlong) *curr, (jlong) *end);
    clear_exception(env);
}

/* --- AirPlay video (HLS) is not advertised, so these are never expected --- */

static void
cb_on_video_play(void *cls, const char *location, const float start_position)
{
    (void) cls; (void) start_position;
    LOGW("ignoring AirPlay video request for %s", location ? location : "(null)");
}

static void
cb_on_video_scrub(void *cls, const float position)
{
    (void) cls; (void) position;
}

static void
cb_on_video_rate(void *cls, const float rate)
{
    (void) cls; (void) rate;
}

static void
cb_on_video_stop(void *cls)
{
    (void) cls;
}

static void
cb_on_video_acquire_playback_info(void *cls, playback_info_t *playback_info)
{
    (void) cls;
    if (!playback_info) return;
    playback_info->duration = -1.0;
    playback_info->position = -1.0;
    playback_info->rate = 0.0f;
    playback_info->ready_to_play = false;
    playback_info->playback_buffer_empty = true;
    playback_info->playback_buffer_full = false;
    playback_info->playback_likely_to_keep_up = false;
    playback_info->num_loaded_time_ranges = 0;
    playback_info->num_seekable_time_ranges = 0;
}

static float
cb_on_video_playlist_remove(void *cls)
{
    (void) cls;
    return 0.0f;
}

void
raop_callbacks_fill(raop_callbacks_t *callbacks, callback_ctx_t *ctx)
{
    memset(callbacks, 0, sizeof(*callbacks));
    callbacks->cls = ctx;

    callbacks->conn_init = cb_conn_init;
    callbacks->conn_destroy = cb_conn_destroy;
    callbacks->conn_reset = cb_conn_reset;
    callbacks->conn_feedback = cb_conn_feedback;
    callbacks->report_client_request = cb_report_client_request;
    callbacks->display_pin = cb_display_pin;
    callbacks->register_client = cb_register_client;
    callbacks->check_register = cb_check_register;
    callbacks->passwd = cb_passwd;
    callbacks->export_dacp = cb_export_dacp;

    callbacks->mirror_video_running = cb_mirror_video_running;
    callbacks->video_set_codec = cb_video_set_codec;
    callbacks->video_report_size = cb_video_report_size;
    callbacks->video_process = cb_video_process;
    callbacks->video_reset = cb_video_reset;
    callbacks->video_pause = cb_video_pause;
    callbacks->video_resume = cb_video_resume;
    callbacks->video_flush = cb_video_flush;

    callbacks->audio_get_format = cb_audio_get_format;
    callbacks->audio_process = cb_audio_process;
    callbacks->audio_flush = cb_audio_flush;
    callbacks->audio_set_client_volume = cb_audio_set_client_volume;
    callbacks->audio_set_volume = cb_audio_set_volume;
    callbacks->audio_set_metadata = cb_audio_set_metadata;
    callbacks->audio_set_coverart = cb_audio_set_coverart;
    callbacks->audio_stop_coverart_rendering = cb_audio_stop_coverart_rendering;
    callbacks->audio_remote_control_id = cb_audio_remote_control_id;
    callbacks->audio_set_progress = cb_audio_set_progress;

    callbacks->on_video_play = cb_on_video_play;
    callbacks->on_video_scrub = cb_on_video_scrub;
    callbacks->on_video_rate = cb_on_video_rate;
    callbacks->on_video_stop = cb_on_video_stop;
    callbacks->on_video_acquire_playback_info = cb_on_video_acquire_playback_info;
    callbacks->on_video_playlist_remove = cb_on_video_playlist_remove;
}
