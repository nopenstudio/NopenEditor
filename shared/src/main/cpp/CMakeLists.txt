cmake_minimum_required(VERSION 3.22)
project(NopenEditorRuntime LANGUAGES C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_C_EXTENSIONS OFF)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(NOPEN_BUILD_CLI OFF CACHE BOOL "" FORCE)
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
file(GLOB api_sources CONFIGURE_DEPENDS "${api1}/src/*.c" "${api2}/src/*.c")
target_sources(nopen_runtime PRIVATE ${api_sources}
    "${api1}/host/posix.c" "${api1}/sdk/native.c" "${api2}/host/system.c" "${api2}/sdk/native.c")
target_include_directories(nopen_runtime PUBLIC "${api1}/include" "${api2}/include"
    PRIVATE "${api1}/src" "${api2}/src" "${CMAKE_CURRENT_SOURCE_DIR}/nopenos/sdk")

add_library(nopen_jni SHARED nopen_jni.c)
target_compile_options(nopen_jni PRIVATE -Wall -Wextra -Werror)
target_link_libraries(nopen_jni PRIVATE nopen_runtime ${CMAKE_DL_LIBS})
if(ANDROID)
    target_link_options(nopen_runtime PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_options(nopen_jni PRIVATE "-Wl,-z,max-page-size=16384")
else()
    find_package(JNI REQUIRED)
    target_include_directories(nopen_jni PRIVATE ${JNI_INCLUDE_DIRS})
endif()
