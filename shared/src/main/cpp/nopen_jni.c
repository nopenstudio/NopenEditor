#include <jni.h>
#include <dlfcn.h>
#include <limits.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "nopen_embed.h"
#ifdef __ANDROID__
#include "android_script_host.h"
#endif
#include "napp_native.h"
#include "nopen_host_api1.h"
#include "nopen_host_api2.h"
#include "nopen_net_api35.h"
#include "nopen_shell_api4.h"
#include "nopen_script_api1.h"
#include "nopen_script_api2.h"
#include "nopen_script_api35.h"

extern const struct np_module_v1 *npa4_script_module(const char *provider);

#ifndef NOPEN_TLS_OPENSSL
extern bool npa_tls_android_jni_init(JavaVM *vm, JNIEnv *env);
#endif

typedef struct {
    nopen_runtime_t *runtime;
    nopen_api_ctx_t *api;
    npa_system_host *system;
    npa_host os;
    bool allow_network;
    JNIEnv *env;
    jobject callbacks;
    jmethodID output;
    jmethodID outputRaw;
    jmethodID input;
    jmethodID error;
    jmethodID clear;
#ifdef __ANDROID__
    android_script_host android_host;
#endif
} editor_session;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK || !env) {
        return JNI_ERR;
    }
#ifndef NOPEN_TLS_OPENSSL
    if (!npa_tls_android_jni_init(vm, env)) {
        return JNI_ERR;
    }
#endif
    return JNI_VERSION_1_6;
}

static void send_output_via(editor_session *session, jmethodID method, const uint8_t *bytes, size_t len) {
    JNIEnv *env = session->env;
    if (len > INT_MAX || (*env)->ExceptionCheck(env)) return;
    jbyteArray value = (*env)->NewByteArray(env, (jsize)len);
    if (!value) return;
    if (len) (*env)->SetByteArrayRegion(env, value, 0, (jsize)len, (const jbyte *)bytes);
    if (!(*env)->ExceptionCheck(env)) {
        (*env)->CallVoidMethod(env, session->callbacks, method, value);
    }
    (*env)->DeleteLocalRef(env, value);
}

static void send_output(void *data, const uint8_t *bytes, size_t len) {
    editor_session *session = data;
    send_output_via(session, session->output, bytes, len);
}

static void send_output_raw(void *data, const uint8_t *bytes, size_t len) {
    editor_session *session = data;
    send_output_via(session, session->outputRaw ? session->outputRaw : session->output, bytes, len);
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

static npa_status authorize(void *data, npa_service service) {
    editor_session *session = data;
    if (service == NPA_NETWORK) {
        return session->allow_network ? NPA_OK : NPA_DENIED;
    }
    return session->os.authorize(session->os.user, service);
}

static npa_status terminal_write(void *data, nopen_api_ctx_t *ctx, npa_span bytes) {
    if (npa_cancelled(ctx)) return NPA_CANCELLED;
    editor_session *session = data;
    send_output(data, (const uint8_t *)bytes.data, bytes.len);
    return (*session->env)->ExceptionCheck(session->env) ? NPA_IO : NPA_OK;
}

static npa_status terminal_read(void *data, nopen_api_ctx_t *ctx, size_t limit, npa_buf *out) {
    editor_session *session = data;
    JNIEnv *env = session->env;
    if (npa_cancelled(ctx)) return NPA_CANCELLED;
    if ((*env)->ExceptionCheck(env)) return NPA_IO;
    if (limit > INT_MAX) return NPA_LIMIT;
    jbyteArray value = (*env)->CallObjectMethod(env, session->callbacks, session->input, (jint)limit);
    npa_status status = NPA_IO;
    if (npa_cancelled(ctx)) {
        status = NPA_CANCELLED;
    } else if (value && !(*env)->ExceptionCheck(env)) {
        jsize length = (*env)->GetArrayLength(env, value);
        if ((size_t)length <= limit) {
            char *line = calloc((size_t)length + 1u, 1u);
            status = NPA_NOMEM;
            if (line) {
                if (length) (*env)->GetByteArrayRegion(env, value, 0, length, (jbyte *)line);
                if ((*env)->ExceptionCheck(env)) {
                    free(line);
                    status = NPA_IO;
                } else {
                    *out = (npa_buf){line, (size_t)length};
                    status = NPA_OK;
                }
            }
        }
    }
    if (value) (*env)->DeleteLocalRef(env, value);
    return status;
}

static npa_status terminal_clear(void *data, nopen_api_ctx_t *ctx) {
    if (npa_cancelled(ctx)) return NPA_CANCELLED;
    editor_session *session = data;
    JNIEnv *env = session->env;
    (*env)->CallVoidMethod(env, session->callbacks, session->clear);
    return (*env)->ExceptionCheck(env) ? NPA_IO : NPA_OK;
}

static npa_status monotonic(void *data, uint64_t *out) {
    editor_session *session = data;
    return session->os.monotonic_us(session->os.user, out);
}

static npa_status utc(void *data, int64_t *out) {
    editor_session *session = data;
    return session->os.unix_us(session->os.user, out);
}

static npa_status sleep_slice(void *data, nopen_api_ctx_t *ctx, uint32_t us) {
    editor_session *session = data;
    return session->os.sleep_us(session->os.user, ctx, us);
}

static npa_status file_op(void *data, nopen_api_ctx_t *ctx, npa_service service, npa_file_op op,
                          npa_span path, npa_span input, npa_buf *buffer, npa_value *value) {
    editor_session *session = data;
    return session->os.file(session->os.user, ctx, service, op, path, input, buffer, value);
}

static bool configure_session(editor_session *session, const char *assets, const char *save,
                              bool console, bool random, bool allow_network,
                              const npa_net_allow_rule *rules, size_t rule_count,
                              npa_span ca_pem) {
    if (session->api || session->system) return false;
    if (npa_system_host_create(assets, save, console, &session->system, &session->os) != NPA_OK)
        return false;
    session->allow_network = allow_network;
    const npa_host host = {
        .user = session, .platform = session->os.platform, .authorize = authorize,
        .terminal_write = terminal_write, .terminal_read = terminal_read, .terminal_clear = terminal_clear,
        .monotonic_us = monotonic, .unix_us = utc, .sleep_us = sleep_slice, .file = file_op
    };
    uint64_t seed = 0;
    monotonic(session, &seed);
    session->api = npa_create(&host, 0, NULL, seed);
    if (!session->api) return false;
    if (npa2_configure_system(session->api, random) != NPA_OK) return false;

    /* Always configure API 3.5 network state (0 rules = default deny even if granted). */
    npa_net_config net_cfg = {0};
    if (allow_network && rule_count > 0) {
        net_cfg.rules = rules;
        net_cfg.rule_count = rule_count;
    }
    if (ca_pem.data && ca_pem.len > 0) {
        net_cfg.ca_pem = ca_pem;
    }
    if (npa_net_configure(session->api, &net_cfg) != NPA_OK) return false;

    /* Always configure API 4 shell/system state (grants = 0 => default deny). */
    npa4_config shell_cfg = { .grants = 0, .input_fd = -1, .output_fd = -1 };
    if (npa4_configure(session->api, &shell_cfg) != NPA_OK) return false;

    return npa_script_register(session->api, session->runtime) &&
           npa2_script_register(session->api, session->runtime) &&
           npa35_script_register(session->api, session->runtime) &&
           npa4_script_register(session->api, session->runtime) &&
           (!console || (nopen_embed_allow_policy(session->runtime, "sys", "konsol", 7) &&
                         nopen_embed_allow_policy(session->runtime, "os", "konsol", 3))) &&
           (!assets || nopen_embed_allow_policy(session->runtime, "os", "assets", 3)) &&
           (!save || nopen_embed_allow_policy(session->runtime, "os", "save", 3)) &&
           (!random || nopen_embed_allow_policy(session->runtime, "os", "kripto", 3)) &&
           (!allow_network || nopen_embed_allow_policy(session->runtime, "os", "ag", 3));
}

static char *path_from_java(JNIEnv *env, jbyteArray path) {
    if (!path) return NULL;
    jsize size = (*env)->GetArrayLength(env, path);
    if (size <= 0 || size > 4096) return NULL;
    char *result = calloc((size_t)size + 1u, 1u);
    if (!result) return NULL;
    (*env)->GetByteArrayRegion(env, path, 0, size, (jbyte *)result);
    if ((*env)->ExceptionCheck(env) || result[0] != '/' || memchr(result, '\0', (size_t)size)) {
        free(result);
        return NULL;
    }
    return result;
}

static char *utf8_from_java(JNIEnv *env, jbyteArray bytes, size_t max_len, size_t *out_len) {
    if (!bytes) return NULL;
    jsize size = (*env)->GetArrayLength(env, bytes);
    if (size <= 0 || (size_t)size > max_len) return NULL;
    char *result = calloc((size_t)size + 1u, 1u);
    if (!result) return NULL;
    (*env)->GetByteArrayRegion(env, bytes, 0, size, (jbyte *)result);
    if ((*env)->ExceptionCheck(env) || memchr(result, '\0', (size_t)size)) {
        free(result);
        return NULL;
    }
    if (out_len) *out_len = (size_t)size;
    return result;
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
    session->outputRaw = (*env)->GetMethodID(env, type, "outputRaw", "([B)V");
    if (!session->outputRaw) goto fail;
    session->input = (*env)->GetMethodID(env, type, "input", "(I)[B");
    if (!session->input) goto fail;
    session->error = (*env)->GetMethodID(env, type, "error", "(III[B)V");
    if (!session->error) goto fail;
    session->clear = (*env)->GetMethodID(env, type, "clear", "()V");
    if (!session->clear) goto fail;
    session->callbacks = (*env)->NewGlobalRef(env, callbacks);
    if (!session->callbacks) goto fail;
    const nopen_embed_callbacks_t hooks = { send_output, send_tut, send_error, stdin_line, session };
    session->runtime = nopen_embed_create(&hooks);
    if (!session->runtime) goto fail;
#ifdef __ANDROID__
    if (!android_script_register(session->runtime, &session->android_host, env, session->callbacks)) goto fail;
#endif
    nopen_embed_set_stdout_raw_callback(session->runtime, send_output_raw);
    nopen_embed_set_limits(session->runtime, UINT64_MAX, 64u * 1024u * 1024u, 512);
    return (jlong)(intptr_t)session;

fail:
    nopen_embed_destroy(session->runtime);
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
    if ((!session->api && !configure_session(session, NULL, NULL, false, false, false, NULL, 0, (npa_span){NULL, 0})) ||
        !nopen_embed_register_builtin_std_native(session->runtime) || !load_bytes(env, session, app, true)) {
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
Java_studio_nopen_editor_runtime_NativeCalls_configure(JNIEnv *env, jobject target, jlong handle,
                                                       jbyteArray assets, jbyteArray save,
                                                       jboolean console, jboolean allow_network,
                                                       jobjectArray net_hosts, jintArray net_ports,
                                                       jbyteArray ca_pem, jboolean allow_background,
                                                       jboolean allow_notifications) {
    (void)target;
    editor_session *session = (editor_session *)(intptr_t)handle;
    char *assets_path = path_from_java(env, assets);
    char *save_path = path_from_java(env, save);
    size_t pem_len = 0;
    char *pem_buf = ca_pem ? utf8_from_java(env, ca_pem, 256u * 1024u, &pem_len) : NULL;

    bool ok = (!assets || assets_path) && (!save || save_path) && (!ca_pem || pem_buf);
    jsize host_count = net_hosts ? (*env)->GetArrayLength(env, net_hosts) : 0;
    jsize port_count = net_ports ? (*env)->GetArrayLength(env, net_ports) : 0;
    if (host_count < 0 || host_count > 128 || port_count != host_count * 2) {
        ok = false;
    }

    npa_net_allow_rule *rules = NULL;
    char **host_strs = NULL;
    jint *ports = NULL;
    if (ok && host_count > 0) {
        rules = calloc((size_t)host_count, sizeof(*rules));
        host_strs = calloc((size_t)host_count, sizeof(*host_strs));
        ports = (*env)->GetIntArrayElements(env, net_ports, NULL);
        if (!rules || !host_strs || !ports) {
            ok = false;
        } else {
            for (jsize i = 0; i < host_count; ++i) {
                jbyteArray hbytes = (*env)->GetObjectArrayElement(env, net_hosts, i);
                size_t hlen = 0;
                host_strs[i] = utf8_from_java(env, hbytes, 255u, &hlen);
                if (hbytes) (*env)->DeleteLocalRef(env, hbytes);
                jint pmin = ports[i * 2];
                jint pmax = ports[i * 2 + 1];
                if (!host_strs[i] || pmin <= 0 || pmin > 65535 || pmax < pmin || pmax > 65535) {
                    ok = false;
                    break;
                }
                rules[i] = (npa_net_allow_rule){
                    .host_pattern = {host_strs[i], hlen},
                    .port_min = (uint16_t)pmin,
                    .port_max = (uint16_t)pmax,
                    .protocols = NPA_NET_PROTO_ALL
                };
            }
        }
    }

    if (ok) {
        ok = configure_session(session, assets_path, save_path, console == JNI_TRUE, true,
                               allow_network == JNI_TRUE, rules, (size_t)host_count,
                               (npa_span){pem_buf, pem_len});
        if (ok && allow_background == JNI_TRUE)
            ok = nopen_embed_allow_policy(session->runtime, "android", "arkaplan", 1);
        if (ok && allow_notifications == JNI_TRUE)
            ok = nopen_embed_allow_policy(session->runtime, "android", "bildirim", 1);
    }

    if (ports && net_ports) (*env)->ReleaseIntArrayElements(env, net_ports, ports, JNI_ABORT);
    if (host_strs) {
        for (jsize i = 0; i < host_count; ++i) free(host_strs[i]);
        free(host_strs);
    }
    free(rules);
    free(pem_buf);
    free(assets_path);
    free(save_path);
    return ok ? JNI_TRUE : JNI_FALSE;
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
    if (session->api) npa_cancel(session->api);
}

JNIEXPORT void JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_destroy(JNIEnv *env, jobject target, jlong handle) {
    (void)target;
    editor_session *session = (editor_session *)(intptr_t)handle;
    nopen_embed_destroy(session->runtime);
    npa_destroy(session->api);
    npa_system_host_destroy(session->system);
    (*env)->DeleteGlobalRef(env, session->callbacks);
    free(session);
}

JNIEXPORT jstring JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_tlsBackendName(JNIEnv *env, jobject target) {
    (void)target;
    const char *name = npa_net_tls_backend();
    return (*env)->NewStringUTF(env, name ? name : "unknown");
}

JNIEXPORT jintArray JNICALL
Java_studio_nopen_editor_runtime_NativeCalls_sdkCounts(JNIEnv *env, jobject target) {
    (void)target;
    static const char *const api1_providers[] = {
        "os.dosya", "os.json", "os.kodlama", "os.koleksiyon", "os.konsol",
        "os.matematik", "os.metin", "os.sistem", "os.zaman"
    };
    static const char *const api2_providers[] = {
        "os.bayt", "os.depo", "os.desen", "os.gunluk", "os.kripto", "os.sikistirma"
    };
    static const char *const api35_providers[] = {
        "os.ag"
    };
    static const char *const api4_providers[] = {
        "os.dosya.sistem", "os.surec", "os.ucbirim", "os.us"
    };
    jint counts[2] = {0, 0};
    for (size_t i = 0; i < sizeof(api1_providers) / sizeof(*api1_providers); ++i) {
        const struct np_module_v1 *m = npa_script_module(api1_providers[i]);
        if (m) {
            counts[0] += 1;
            counts[1] += (jint)m->export_count;
        }
    }
    for (size_t i = 0; i < sizeof(api2_providers) / sizeof(*api2_providers); ++i) {
        const struct np_module_v1 *m = npa2_script_module(api2_providers[i]);
        if (m) {
            counts[0] += 1;
            counts[1] += (jint)m->export_count;
        }
    }
    for (size_t i = 0; i < sizeof(api35_providers) / sizeof(*api35_providers); ++i) {
        const struct np_module_v1 *m = npa35_script_module(api35_providers[i]);
        if (m) {
            counts[0] += 1;
            counts[1] += (jint)m->export_count;
        }
    }
    for (size_t i = 0; i < sizeof(api4_providers) / sizeof(*api4_providers); ++i) {
        const struct np_module_v1 *m = npa4_script_module(api4_providers[i]);
        if (m) {
            counts[0] += 1;
            counts[1] += (jint)m->export_count;
        }
    }
    jintArray out = (*env)->NewIntArray(env, 2);
    if (out) (*env)->SetIntArrayRegion(env, out, 0, 2, counts);
    return out;
}

static jint call_compiler(JNIEnv *env, jbyteArray directory, const char *symbol) {
    void *library = dlopen("libnopen_compiler.so", RTLD_NOW | RTLD_NOLOAD);
    if (!library) return -1;
    int (*compile)(const char *) = (int (*)(const char *))dlsym(library, symbol);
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


JNIEXPORT jint JNICALL
Java_studio_nopen_editor_compiler_CanonicalCompilerCalls_compile(JNIEnv *env, jobject target, jbyteArray directory) {
    (void)target;
    return call_compiler(env, directory, "nopen_android_compile");
}

JNIEXPORT jint JNICALL
Java_studio_nopen_editor_compiler_CanonicalCompilerCalls_inspectLibrary(JNIEnv *env, jobject target, jbyteArray directory) {
    (void)target;
    return call_compiler(env, directory, "nopen_android_inspect_library");
}
