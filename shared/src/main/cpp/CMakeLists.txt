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

target_sources(nopen_runtime PRIVATE ${api_sources} ${api35_sources}
    "${api1}/host/posix.c" "${api1}/sdk/native.c" "${api2}/host/system.c" "${api2}/sdk/native.c")
target_include_directories(nopen_runtime
    PUBLIC "${api1}/include" "${api2}/include" "${api35}/include"
    PRIVATE "${api1}/src" "${api2}/src" "${api35}/src" "${CMAKE_CURRENT_SOURCE_DIR}/nopenos/sdk")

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
    target_link_options(nopen_runtime PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_options(nopen_jni PRIVATE "-Wl,-z,max-page-size=16384")
else()
    target_include_directories(nopen_jni PRIVATE ${NOPEN_JNI_INCLUDES})
endif()
