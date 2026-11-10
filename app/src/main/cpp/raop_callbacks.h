/*
 * ProjectAIR - forwards UxPlay's raop_callbacks_t to the Kotlin AirPlayEvents
 * interface through JNI.
 */

#ifndef RAOP_CALLBACKS_H
#define RAOP_CALLBACKS_H

#include <jni.h>

#include "raop.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    jobject events;            /* global ref to the Kotlin AirPlayEvents object */
    double initial_volume_db;  /* volume reported to a connecting client; 0 = full, -30 = min, -144 = mute */

    jmethodID on_connection_init;
    jmethodID on_connection_destroy;
    jmethodID on_connection_reset;
    jmethodID on_connection_feedback;
    jmethodID on_client_request;
    jmethodID on_display_pin;
    jmethodID on_register_client;
    jmethodID on_check_register;
    jmethodID on_mirror_running;
    jmethodID on_video_codec;
    jmethodID on_video_size;
    jmethodID on_video_data;
    jmethodID on_video_reset;
    jmethodID on_video_pause;
    jmethodID on_video_resume;
    jmethodID on_video_flush;
    jmethodID on_audio_format;
    jmethodID on_audio_data;
    jmethodID on_audio_flush;
    jmethodID on_audio_volume;
    jmethodID on_audio_stop;
    jmethodID on_metadata;
    jmethodID on_cover_art;
    jmethodID on_progress;
    jmethodID on_remote_control_id;
    jmethodID on_log;
} callback_ctx_t;

/* Must be called once (from JNI_OnLoad) before any callback can fire. */
void raop_callbacks_set_vm(JavaVM *vm);

/* Resolves the Kotlin methods; returns 0 on success, -1 if one is missing. */
int raop_callbacks_init(callback_ctx_t *ctx, JNIEnv *env, jobject events);
void raop_callbacks_destroy(callback_ctx_t *ctx, JNIEnv *env);

/*
 * Forwards one line of UxPlay's log to AirPlayEvents.onLog. Safe on any
 * thread, including a Java thread that is inside a JNI call.
 */
void raop_callbacks_log(callback_ctx_t *ctx, int level, const char *msg);

/* Fills every slot of the callback table, with ctx as the callback argument. */
void raop_callbacks_fill(raop_callbacks_t *callbacks, callback_ctx_t *ctx);

#ifdef __cplusplus
}
#endif

#endif
