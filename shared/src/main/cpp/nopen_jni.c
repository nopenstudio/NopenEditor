#include <jni.h>
#include <dlfcn.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "nopen_embed.h"
#include "nopen_os_api3.h"
#include "nopen_script_api1.h"
#include "nopen_script_api2.h"
#include "nopen_host_api2.h"

typedef struct {
    nopen_runtime_t *runtime;
    nopen_api_ctx_t *api;
    npa3_state *api3;
    struct { char *name; npa_buf app; } workers[16];
    size_t worker_count, worker_bytes;
    bool console;
    JNIEnv *env;
    jobject callbacks;
    jmethodID output;
    jmethodID input;
    jmethodID error;
} editor_session;

static void send_output(void *data, const uint8_t *bytes, size_t len) {
    editor_session *session = data;
    JNIEnv *env = session->env;
    if (len > INT_MAX || (*env)->ExceptionCheck(env)) return;
    jbyteArray value = (*env)->NewByteArray(env, (jsize)len);
    if (!value) return;
    if (len) (*env)->SetByteArrayRegion(env, value, 0, (jsize)len, (const jbyte *)bytes);
    if (!(*env)->ExceptionCheck(env)) {
        (*env)->CallVoidMethod(env, session->callbacks, session->output, value);
    }
    (*env)->DeleteLocalRef(env, value);
}

static void send_tut(void *data, uint32_t tag, const uint8_t *bytes, size_t len, uint64_t seq) {
    (void)tag;
    (void)seq;
    send_output(data, bytes, len);
}

static void send_error(void *data, int status, uint32_t func, uint32_t pc, const char *message) {
    editor_session *session = data;
    JNIEnv *env = session->env;
    if ((*env)->ExceptionCheck(env)) return;
    const char *text = message ? message : "Nopen Runtime error";
    size_t len = strlen(text);
    if (len > INT_MAX) return;
    jbyteArray value = (*env)->NewByteArray(env, (jsize)len);
    if (!value) return;
    if (len) (*env)->SetByteArrayRegion(env, value, 0, (jsize)len, (const jbyte *)text);
    if (!(*env)->ExceptionCheck(env)) {
        (*env)->CallVoidMethod(env, session->callbacks, session->error, (jint)status, (jint)func, (jint)pc, value);
    }
    (*env)->DeleteLocalRef(env, value);
}

static size_t stdin_line(void *data, uint8_t *buf, size_t cap) {
    editor_session *session = data;
    JNIEnv *env = session->env;
    if ((*env)->ExceptionCheck(env)) return 0;
    jbyteArray line = (*env)->CallObjectMethod(env, session->callbacks, session->input, (jint)cap);
    if (!line || (*env)->ExceptionCheck(env)) return 0;
    size_t size = (size_t)(*env)->GetArrayLength(env, line);
    if (size > cap) size = cap;
    if (size) (*env)->GetByteArrayRegion(env, line, 0, (jsize)size, (jbyte *)buf);
    (*env)->DeleteLocalRef(env, line);
    return (*env)->ExceptionCheck(env) ? 0 : size;
}

static npa_status api_authorize(void *data, npa_service service) {
    editor_session *s = data;
    return service == NPA_CONSOLE && s->console ? NPA_OK : NPA_DENIED;
}
static npa_status api_write(void *data, nopen_api_ctx_t *ctx, npa_span text) {
    if (npa_cancelled(ctx)) return NPA_CANCELLED;
    send_output(data, (const uint8_t *)text.data, text.len); return NPA_OK;
}
static npa_status api_read(void *data, nopen_api_ctx_t *ctx, size_t limit, npa_buf *out) {
    if (npa_cancelled(ctx)) return NPA_CANCELLED;
    out->data = malloc(limit ? limit : 1);
    if (!out->data) return NPA_NOMEM;
    out->len = stdin_line(data, (uint8_t *)out->data, limit);
    return npa_cancelled(ctx) ? NPA_CANCELLED : NPA_OK;
}
static npa_status resolve_worker(void *data, npa_span name, npa_buf *out) {
    editor_session *s = data;
    if (!name.data || !name.len || name.len > 255 || memchr(name.data, 0, name.len)) return NPA_INVALID;
    char key[260]; memcpy(key, name.data, name.len); size_t len = name.len;
    if (len > 3 && !memcmp(key + len - 3, ".ns", 3)) { memcpy(key + len - 3, ".app", 4); ++len; }
    key[len] = 0;
    for (size_t i = 0; i < s->worker_count; ++i) if (!strcmp(key, s->workers[i].name)) {
        out->len = s->workers[i].app.len; out->data = malloc(out->len);
        if (!out->data) return NPA_NOMEM;
        memcpy(out->data, s->workers[i].app.data, out->len); return NPA_OK;
    }
    return NPA_NOT_FOUND;
}

JNIEXPORT jlong JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_create(JNIEnv *env, jobject target, jobject callbacks) {
    (void)target;
    editor_session *session = calloc(1, sizeof(*session));
    if (!session) return 0;
    session->env = env;
    jclass type = (*env)->GetObjectClass(env, callbacks);
    if (!type) goto fail;
    session->output = (*env)->GetMethodID(env, type, "output", "([B)V");
    if (!session->output) goto fail;
    session->input = (*env)->GetMethodID(env, type, "input", "(I)[B");
    if (!session->input) goto fail;
    session->error = (*env)->GetMethodID(env, type, "error", "(III[B)V");
    if (!session->error) goto fail;
    session->callbacks = (*env)->NewGlobalRef(env, callbacks);
    if (!session->callbacks) goto fail;
    const nopen_embed_callbacks_t hooks = { send_output, send_tut, send_error, stdin_line, session };
    session->runtime = nopen_embed_create(&hooks);
    if (!session->runtime) goto fail;
    npa_host host = {.user = session, .platform = "Android", .authorize = api_authorize,
                     .terminal_write = api_write, .terminal_read = api_read};
    session->api = npa_create(&host, 0, NULL, 42);
    npa3_policy policy = {.user = session, .max_workers = 8, .resolve = resolve_worker};
    session->api3 = session->api ? npa3_create(session->api, session->runtime, &policy) : NULL;
    if (!session->api3 || npa2_configure_system(session->api, false) != NPA_OK ||
        !npa_script_register(session->api, session->runtime) ||
        !npa2_script_register(session->api, session->runtime) || !npa3_script_register(session->api3)) goto fail;
    nopen_embed_set_limits(session->runtime, UINT64_MAX, 64u * 1024u * 1024u, 512);
    return (jlong)(intptr_t)session;

fail:
    npa3_destroy(session->api3);
    nopen_embed_destroy(session->runtime);
    npa_destroy(session->api);
    if (session->callbacks) (*env)->DeleteGlobalRef(env, session->callbacks);
    free(session);
    return 0;
}

static bool load_bytes(JNIEnv *env, editor_session *session, jbyteArray value, bool app) {
    if (!value) return false;
    jsize len = (*env)->GetArrayLength(env, value);
    jbyte *bytes = (*env)->GetByteArrayElements(env, value, NULL);
    if (!bytes) return false;
    bool success = app
        ? nopen_embed_load_app_bytes(session->runtime, (const uint8_t *)bytes, (size_t)len)
        : nopen_embed_add_lib_bytes(session->runtime, (const uint8_t *)bytes, (size_t)len);
    (*env)->ReleaseByteArrayElements(env, value, bytes, JNI_ABORT);
    return success && !(*env)->ExceptionCheck(env);
}

JNIEXPORT jboolean JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_load(JNIEnv *env, jobject target, jlong handle,
                                                jbyteArray app, jobjectArray libraries) {
    (void)target;
    editor_session *session = (editor_session *)(intptr_t)handle;
    if (!nopen_embed_register_builtin_std_native(session->runtime) || !load_bytes(env, session, app, true)) {
        return JNI_FALSE;
    }
    for (jsize i = 0; i < (*env)->GetArrayLength(env, libraries); ++i) {
        jbyteArray bytes = (*env)->GetObjectArrayElement(env, libraries, i);
        bool success = load_bytes(env, session, bytes, false);
        if (bytes) (*env)->DeleteLocalRef(env, bytes);
        if (!success) return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_allowConsole(JNIEnv *env, jobject target, jlong handle) {
    (void)env;
    (void)target;
    editor_session *session = (editor_session *)(intptr_t)handle;
    session->console = true;
    return nopen_embed_allow_policy(session->runtime, "sys", "konsol", 7) &&
           nopen_embed_allow_policy(session->runtime, "os", "konsol", 3) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_execute(JNIEnv *env, jobject target, jlong handle) {
    (void)env;
    (void)target;
    editor_session *session = (editor_session *)(intptr_t)handle;
    return nopen_embed_run_pending(session->runtime, NULL) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_cancel(JNIEnv *env, jobject target, jlong handle) {
    (void)env;
    (void)target;
    editor_session *session = (editor_session *)(intptr_t)handle;
    nopen_embed_request_cancel(session->runtime);
}

JNIEXPORT void JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_destroy(JNIEnv *env, jobject target, jlong handle) {
    (void)target;
    editor_session *session = (editor_session *)(intptr_t)handle;
    npa3_destroy(session->api3);
    nopen_embed_destroy(session->runtime);
    npa_destroy(session->api);
    for (size_t i = 0; i < session->worker_count; ++i) {
        free(session->workers[i].name); npa_buf_free(&session->workers[i].app);
    }
    (*env)->DeleteGlobalRef(env, session->callbacks);
    free(session);
}

JNIEXPORT jint JNICALL
Java_studio_nopen_editor_compiler_CanonicalCompilerCalls_compile(JNIEnv *env, jobject target, jbyteArray directory) {
    (void)target;
    void *library = dlopen("libnopen_compiler.so", RTLD_NOW | RTLD_NOLOAD);
    if (!library) return -1;
    int (*compile)(const char *) = (int (*)(const char *))dlsym(library, "nopen_android_compile");
    jsize size = (*env)->GetArrayLength(env, directory);
    char *path = calloc((size_t)size + 1, 1);
    jint result = -1;
    if (compile && path) {
        (*env)->GetByteArrayRegion(env, directory, 0, size, (jbyte *)path);
        if (!(*env)->ExceptionCheck(env)) result = compile(path);
    }
    free(path);
    dlclose(library);
    return result;
}

JNIEXPORT jboolean JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_addWorker(JNIEnv *env, jobject target, jlong handle,
                                                       jstring name, jbyteArray app) {
    (void)target;
    editor_session *s = (editor_session *)(intptr_t)handle;
    if (!s || !name || !app || s->worker_count >= 16) return JNI_FALSE;
    jsize size = (*env)->GetArrayLength(env, app);
    if (size <= 0 || size > 8 * 1024 * 1024 || (size_t)size > 32u * 1024u * 1024u - s->worker_bytes) return JNI_FALSE;
    const char *key = (*env)->GetStringUTFChars(env, name, NULL);
    if (!key) return JNI_FALSE;
    size_t len = strlen(key);
    bool valid = len > 4 && len <= 255 && !strchr(key, '/') && !strchr(key, '\\') &&
                 !strcmp(key + len - 4, ".app");
    for (size_t i = 0; valid && i < s->worker_count; ++i) if (!strcmp(key, s->workers[i].name)) valid = false;
    char *copy = valid ? malloc(len + 1) : NULL;
    if (copy) memcpy(copy, key, len + 1);
    (*env)->ReleaseStringUTFChars(env, name, key);
    char *bytes = copy ? malloc((size_t)size) : NULL;
    if (!bytes) { free(copy); return JNI_FALSE; }
    (*env)->GetByteArrayRegion(env, app, 0, size, (jbyte *)bytes);
    if ((*env)->ExceptionCheck(env)) { free(copy); free(bytes); return JNI_FALSE; }
    s->workers[s->worker_count].name = copy;
    s->workers[s->worker_count++].app = (npa_buf){bytes, (size_t)size};
    s->worker_bytes += (size_t)size;
    return JNI_TRUE;
}
