cmake_minimum_required(VERSION 3.22)
project(NopenEditorRuntime LANGUAGES C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_C_EXTENSIONS OFF)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(NOPEN_BUILD_CLI OFF CACHE BOOL "" FORCE)
set(NOPEN_TLS_BACKEND "android_jni" CACHE STRING "TLS backend for API 3.5 (android_jni or openssl)")
add_subdirectory(upstream native)

# Each JNI execution owns a fresh instance. Retain cancellation requested before
# nopen_embed_run starts so a Stop event cannot be lost at the start boundary.
set(upstream_embed "${CMAKE_CURRENT_SOURCE_DIR}/upstream/src/nopen_embed.c")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${upstream_embed}")
file(READ "${upstream_embed}" embed)
set(reset "    atomic_store_explicit(&rt->cancel_requested, false, memory_order_release);")
string(FIND "${embed}" "${reset}" reset_index)
if(reset_index EQUAL -1)
    message(FATAL_ERROR "The pinned Runtime cancellation contract changed")
endif()
string(REPLACE "${reset}" "    /* The Android embed instance is single-use. */" embed "${embed}")
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/nopen_embed_editor.c" "${embed}")
get_target_property(sources nopen_runtime SOURCES)
list(REMOVE_ITEM sources src/nopen_embed.c)
set_property(TARGET nopen_runtime PROPERTY SOURCES "${sources};${CMAKE_CURRENT_BINARY_DIR}/nopen_embed_editor.c")

set(api1 "${CMAKE_CURRENT_SOURCE_DIR}/nopenos/api/v1")
set(api2 "${CMAKE_CURRENT_SOURCE_DIR}/nopenos/api/v2")
set(api35 "${CMAKE_CURRENT_SOURCE_DIR}/nopenos/api/v35")
set(api4 "${CMAKE_CURRENT_SOURCE_DIR}/nopenos/api/v4")
set(nopenos_root "${CMAKE_CURRENT_SOURCE_DIR}/nopenos")
file(GLOB api_sources CONFIGURE_DEPENDS "${api1}/src/*.c" "${api2}/src/*.c")
set(api35_sources
    "${api35}/src/net_core.c"
    "${api35}/src/net_posix.c"
    "${api35}/src/http.c"
    "${api35}/src/ws.c"
    "${api35}/sdk/native.c"
)
if(NOPEN_TLS_BACKEND STREQUAL "openssl")
    list(APPEND api35_sources "${api35}/src/tls_openssl.c")
else()
    list(APPEND api35_sources "${CMAKE_CURRENT_SOURCE_DIR}/tls_android_jni.c")
endif()

# Adapt API 4 context.c for Android minSdk 26 (getrandom is API 28+, timespec_get is API 29+)
set(api4_context_src "${api4}/src/context.c")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${api4_context_src}")
if(ANDROID)
    file(READ "${api4_context_src}" api4_context_body)
    string(REPLACE "#include <sys/random.h>" "#include <stdlib.h>" api4_context_body "${api4_context_body}")
    string(REPLACE "getrandom(&shell->token,sizeof(shell->token),0)!=sizeof(shell->token)" "(arc4random_buf(&shell->token,sizeof(shell->token)), 0)" api4_context_body "${api4_context_body}")
    string(REPLACE "timespec_get(&now,TIME_UTC);" "clock_gettime(CLOCK_REALTIME,&now);" api4_context_body "${api4_context_body}")
    set(api4_context_effective "${CMAKE_CURRENT_BINARY_DIR}/api4_context_android.c")
    file(WRITE "${api4_context_effective}" "${api4_context_body}")
else()
    set(api4_context_effective "${api4_context_src}")
endif()

# Adapt API 4 process.c for Android minSdk 26 (fexecve is API 28+, SYS_execveat works on API 26+)
set(api4_process_src "${api4}/src/process.c")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${api4_process_src}")
if(ANDROID)
    file(READ "${api4_process_src}" api4_process_body)
    string(REPLACE "fexecve(exec,argv,env);" "syscall(SYS_execveat,exec,\"\",argv,env,AT_EMPTY_PATH);" api4_process_body "${api4_process_body}")
    set(api4_process_effective "${CMAKE_CURRENT_BINARY_DIR}/api4_process_android.c")
    file(WRITE "${api4_process_effective}" "${api4_process_body}")
else()
    set(api4_process_effective "${api4_process_src}")
endif()

# Adapt magma/sandbox.c and nopenium/protocol.c for Android minSdk 26 (AF_XDP missing, memfd_create is API 30+).
set(api4_sandbox_src "${nopenos_root}/magma/sandbox.c")
set(api4_protocol_src "${nopenos_root}/nopenium/protocol.c")
set(api4_orbit_src "${nopenos_root}/magma/orbit_admin.c")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${api4_sandbox_src}" "${api4_protocol_src}" "${api4_orbit_src}")
if(ANDROID)
    file(READ "${api4_sandbox_src}" api4_sandbox_body)
    set(api4_sandbox_effective "${CMAKE_CURRENT_BINARY_DIR}/api4_sandbox_android.c")
    file(WRITE "${api4_sandbox_effective}" "#include <sys/socket.h>\n#ifndef AF_XDP\n#define AF_XDP 44\n#endif\n${api4_sandbox_body}")
    file(READ "${api4_protocol_src}" api4_protocol_body)
    set(api4_protocol_effective "${CMAKE_CURRENT_BINARY_DIR}/api4_protocol_android.c")
    set(api4_memfd_shim "#include <sys/syscall.h>\n#include <unistd.h>\n#include <linux/memfd.h>\n#if __ANDROID_API__ < 30\nstatic inline int memfd_create(const char *name, unsigned int flags) { return (int)syscall(__NR_memfd_create, name, flags); }\n#endif\n")
    file(WRITE "${api4_protocol_effective}" "${api4_memfd_shim}${api4_protocol_body}")
    file(READ "${api4_orbit_src}" api4_orbit_body)
    set(api4_orbit_effective "${CMAKE_CURRENT_BINARY_DIR}/api4_orbit_android.c")
    file(WRITE "${api4_orbit_effective}" "${api4_memfd_shim}${api4_orbit_body}")
else()
    set(api4_sandbox_effective "${api4_sandbox_src}")
    set(api4_protocol_effective "${api4_protocol_src}")
    set(api4_orbit_effective "${api4_orbit_src}")
endif()

# Expose npa4_script_module alongside npa4_script_register so JNI sdkCounts verifies all 20 providers / 273 verbs.
set(api4_native_src "${api4}/sdk/native.c")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${api4_native_src}")
file(READ "${api4_native_src}" api4_native_body)
string(APPEND api4_native_body "\nconst struct np_module_v1 *npa4_script_module(const char *provider) {\n    if (!provider) return NULL;\n    for (size_t i = 0; i < sizeof(modules) / sizeof(*modules); ++i)\n        if (strcmp(modules[i].provider, provider) == 0) return modules[i].module;\n    return NULL;\n}\n")
set(api4_native_effective "${CMAKE_CURRENT_BINARY_DIR}/api4_native_editor.c")
file(WRITE "${api4_native_effective}" "${api4_native_body}")

set(api4_sources
    "${api4_context_effective}"
    "${api4}/src/files.c"
    "${api4_process_effective}"
    "${api4}/src/terminal.c"
    "${api4}/src/admin.c"
    "${api4_orbit_effective}"
    "${api4_sandbox_effective}"
    "${api4_protocol_effective}"
    "${api4_native_effective}"
)

target_sources(nopen_runtime PRIVATE ${api_sources} ${api35_sources} ${api4_sources}
    "${api1}/host/posix.c" "${api1}/sdk/native.c" "${api2}/host/system.c" "${api2}/sdk/native.c")
target_include_directories(nopen_runtime
    PUBLIC "${api1}/include" "${api2}/include" "${api35}/include" "${api4}/include"
    PRIVATE "${api1}/src" "${api2}/src" "${api35}/src" "${api4}/src" "${nopenos_root}/include" "${nopenos_root}/sdk")
target_compile_definitions(nopen_runtime PRIVATE _GNU_SOURCE)

if(NOPEN_TLS_BACKEND STREQUAL "openssl")
    find_package(OpenSSL REQUIRED)
    target_link_libraries(nopen_runtime PRIVATE OpenSSL::SSL OpenSSL::Crypto)
endif()

if(NOT ANDROID)
    find_package(Threads REQUIRED)
    target_link_libraries(nopen_runtime PRIVATE Threads::Threads)
    find_package(JNI QUIET)
    if(JNI_INCLUDE_DIRS)
        set(NOPEN_JNI_INCLUDES ${JNI_INCLUDE_DIRS})
    elseif(DEFINED ENV{JAVA_HOME} AND EXISTS "$ENV{JAVA_HOME}/include/jni.h")
        set(NOPEN_JNI_INCLUDES "$ENV{JAVA_HOME}/include" "$ENV{JAVA_HOME}/include/linux")
    else()
        find_package(JNI REQUIRED)
        set(NOPEN_JNI_INCLUDES ${JNI_INCLUDE_DIRS})
    endif()
    if(NOT NOPEN_TLS_BACKEND STREQUAL "openssl")
        target_include_directories(nopen_runtime PRIVATE ${NOPEN_JNI_INCLUDES})
    endif()
endif()

add_library(nopen_jni SHARED nopen_jni.c)
target_compile_options(nopen_jni PRIVATE -Wall -Wextra -Werror)
target_include_directories(nopen_jni PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/upstream/src")
target_link_libraries(nopen_jni PRIVATE nopen_runtime ${CMAKE_DL_LIBS})
if(NOPEN_TLS_BACKEND STREQUAL "openssl")
    target_compile_definitions(nopen_jni PRIVATE NOPEN_TLS_OPENSSL=1)
endif()

if(ANDROID)
    get_filename_component(android_ui "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.android-ui" ABSOLUTE)
    set(FT_DISABLE_ZLIB ON CACHE BOOL "" FORCE)
    set(FT_DISABLE_BZIP2 ON CACHE BOOL "" FORCE)
    set(FT_DISABLE_PNG ON CACHE BOOL "" FORCE)
    set(FT_DISABLE_HARFBUZZ ON CACHE BOOL "" FORCE)
    set(FT_DISABLE_BROTLI ON CACHE BOOL "" FORCE)
    set(CMAKE_POSITION_INDEPENDENT_CODE ON)
    add_subdirectory("${android_ui}/freetype" freetype)
    add_subdirectory("${android_ui}/engine/android" nopenui)
    find_package(Python3 REQUIRED COMPONENTS Interpreter)
    set(android_manifest_dir "${CMAKE_CURRENT_BINARY_DIR}/android-host")
    set(android_manifest_script "${CMAKE_CURRENT_SOURCE_DIR}/../../../../scripts/android-host-manifest.py")
    add_custom_command(OUTPUT "${android_manifest_dir}/android_host_manifest.h"
        COMMAND Python3::Interpreter "${android_manifest_script}" "${android_manifest_dir}"
        DEPENDS "${android_manifest_script}" VERBATIM)
    target_sources(nopen_jni PRIVATE nopen_ui_jni.c android_script_host.c
        "${android_manifest_dir}/android_host_manifest.h")
    target_include_directories(nopen_jni PRIVATE "${android_manifest_dir}")
    target_link_libraries(nopen_jni PRIVATE nopenui_android)
    target_link_options(nopen_runtime PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_options(nopen_jni PRIVATE "-Wl,-z,max-page-size=16384")
else()
    target_include_directories(nopen_jni PRIVATE ${NOPEN_JNI_INCLUDES})
endif()
