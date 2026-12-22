#include <jni.h>
#include <dlfcn.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "nopen_embed.h"

typedef struct {
    nopen_runtime_t *runtime;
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
    nopen_embed_set_limits(session->runtime, UINT64_MAX, 64u * 1024u * 1024u, 512);
    return (jlong)(intptr_t)session;

fail:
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
    return nopen_embed_allow_policy(session->runtime, "sys", "konsol", 7) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_execute(JNIEnv *env, jobject target, jlong handle) {
    (void)env;
    (void)target;
    editor_session *session = (editor_session *)(intptr_t)handle;
    return nopen_embed_run(session->runtime, NULL) ? JNI_TRUE : JNI_FALSE;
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
    nopen_embed_destroy(session->runtime);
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
