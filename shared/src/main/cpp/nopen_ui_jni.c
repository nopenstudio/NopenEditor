#include <android/native_window_jni.h>
#include <jni.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include "nopenui/android.h"
#include "nopenui/modern.h"
#include "android_script_host.h"

typedef struct {
    nui_document *document;
    nui_android *renderer;
    android_script_host script;
    jobject callbacks;
    JNIEnv *env;
} android_document;

static android_document *from_handle(jlong handle)
{
    return (android_document *)(intptr_t)handle;
}

static void close_document(JNIEnv *env, android_document *host)
{
    if (!host) return;
    nui_android_destroy(host->renderer);
    nui_document_close(host->document);
    if (host->callbacks) (*env)->DeleteGlobalRef(env, host->callbacks);
    free(host);
}

static bool configure_document(nopen_runtime_t *runtime, void *context)
{
    android_document *host = context;
    if (!host->callbacks) return true;
    return nopen_embed_allow_policy(runtime, "android", "bildirim", 1) &&
        android_script_register(runtime, &host->script, host->env, host->callbacks);
}

static nui_document_package copy_package(JNIEnv *env, jbyteArray value)
{
    if (!value) return (nui_document_package){0};
    jsize length = (*env)->GetArrayLength(env, value);
    if (length <= 0) return (nui_document_package){0};
    uint8_t *bytes = malloc((size_t)length);
    if (!bytes) return (nui_document_package){0};
    (*env)->GetByteArrayRegion(env, value, 0, length, (jbyte *)bytes);
    return (nui_document_package){bytes, (size_t)length};
}

JNIEXPORT jlong JNICALL
Java_studio_nopen_editor_ui_NativeDocument_open(JNIEnv *env, jobject target, jbyteArray app,
                                               jobjectArray libraries, jobject callbacks)
{
    (void)target;
    jsize count = (*env)->GetArrayLength(env, libraries);
    if (count < 1 || count > 64) return 0;
    nui_document_package main = copy_package(env, app);
    nui_document_package dependencies[64] = {{0}};
    for (jsize i = 0; i < count && !(*env)->ExceptionCheck(env); i++) {
        jbyteArray lib = (*env)->GetObjectArrayElement(env, libraries, i);
        dependencies[i] = copy_package(env, lib);
        if (lib) (*env)->DeleteLocalRef(env, lib);
    }
    android_document *host = NULL;
    if (!(*env)->ExceptionCheck(env)) host = calloc(1, sizeof(*host));
    if (host) {
        host->env = env;
        if (callbacks) host->callbacks = (*env)->NewGlobalRef(env, callbacks);
    }
    bool ready = host && (!callbacks || host->callbacks) &&
        nui_document_open_hosted(main, dependencies, (size_t)count, configure_document, host,
                                 &host->document, NULL, 0) == NUI_OK;
    for (jsize i = 0; i < count; i++) free((void *)dependencies[i].bytes);
    free((void *)main.bytes);
    if (ready) {
        ready = nui_android_create(host->document, "/system/fonts/Roboto-Regular.ttf", &host->renderer) == VK_SUCCESS ||
            nui_android_create(host->document, "/system/fonts/Roboto-Regular.otf", &host->renderer) == VK_SUCCESS;
    }
    if (ready) return (jlong)(intptr_t)host;
    close_document(env, host);
    return 0;
}

JNIEXPORT jint JNICALL
Java_studio_nopen_editor_ui_NativeDocument_surface(JNIEnv *env, jobject target, jlong handle, jobject surface,
                                                    jint width, jint height, jfloat density)
{
    (void)target;
    ANativeWindow *window = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
    if (surface && !window) return VK_ERROR_SURFACE_LOST_KHR;
    VkResult result = nui_android_surface(from_handle(handle)->renderer, window, (uint32_t)width, (uint32_t)height, density);
    if (window) ANativeWindow_release(window);
    return result;
}

JNIEXPORT jlong JNICALL
Java_studio_nopen_editor_ui_NativeDocument_frame(JNIEnv *env, jobject target, jlong handle, jlong time)
{
    (void)env;
    (void)target;
    uint32_t delay;
    VkResult result = nui_android_frame(from_handle(handle)->renderer, (uint64_t)time, &delay);
    return result == VK_SUCCESS ? (jlong)delay : (jlong)result;
}

JNIEXPORT jint JNICALL
Java_studio_nopen_editor_ui_NativeDocument_input(JNIEnv *env, jobject target, jlong handle, jint action,
                                                  jfloat x, jfloat y, jint key, jbyteArray text)
{
    (void)target;
    android_document *host = from_handle(handle);
    jsize length = text ? (*env)->GetArrayLength(env, text) : 0;
    if (length > (jsize)NUI_TEXT_LIMIT) return -1;
    char data[NUI_TEXT_LIMIT];
    if (length) (*env)->GetByteArrayRegion(env, text, 0, length, (jbyte *)data);
    if ((*env)->ExceptionCheck(env)) return -1;
    const nui_input input = {
        .action = (nui_action)action, .x = x, .y = y, .key = (uint32_t)key,
        .text = text ? data : NULL, .text_bytes = (uint32_t)length
    };
    if (nui_document_input(host->document, &input) != NUI_OK) return -1;
    nui_context *ui = nui_document_ui(host->document);
    nui_kind kind;
    nui_handle focus = nui_focused(ui);
    return focus && nui_get_kind(ui, focus, &kind) == NUI_OK && kind == NUI_TEXTBOX;
}

JNIEXPORT void JNICALL
Java_studio_nopen_editor_ui_NativeDocument_scroll(JNIEnv *env, jobject target, jlong handle,
                                                   jfloat x, jfloat y, jfloat delta)
{
    (void)env;
    (void)target;
    nui_scroll(nui_document_ui(from_handle(handle)->document), x, y, delta);
}

JNIEXPORT void JNICALL
Java_studio_nopen_editor_ui_NativeDocument_close(JNIEnv *env, jobject target, jlong handle)
{
    (void)target;
    close_document(env, from_handle(handle));
}
