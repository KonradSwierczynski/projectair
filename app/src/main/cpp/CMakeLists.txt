# ProjectAIR native library: UxPlay's AirPlay protocol library + JNI bridge.
#
# The build recipe (OpenSSL through openssl-cmake, libplist and UxPlay compiled
# straight from their submodules) follows jqssun/android-airplay-server.

cmake_minimum_required(VERSION 3.22.1)
project(projectair C)

set(CMAKE_C_STANDARD 17)

set(THIRD_PARTY ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
set(UXPLAY_LIB ${THIRD_PARTY}/UxPlay/lib)

# ---------- OpenSSL (libcrypto, built from source, linked statically) ----------
# openssl-cmake runs a Python helper script. CMake 3.22's FindPython gives up on
# hosts whose first python3 is newer than the releases it knows about (pyenv,
# recent Homebrew), so hand it the system interpreter unless one was passed in.
if(NOT Python_EXECUTABLE)
    find_program(PROJECTAIR_PYTHON NAMES python3 PATHS /usr/bin /usr/local/bin NO_DEFAULT_PATH)
    if(NOT PROJECTAIR_PYTHON)
        find_program(PROJECTAIR_PYTHON NAMES python3 python)
    endif()
    if(PROJECTAIR_PYTHON)
        set(Python_EXECUTABLE "${PROJECTAIR_PYTHON}" CACHE FILEPATH "" FORCE)
    endif()
endif()
set(BUILD_OPENSSL ON CACHE BOOL "" FORCE)
set(OPENSSL_BUILD_VERSION "3.4.4" CACHE STRING "" FORCE)
# sha256 of openssl-3.4.4.tar.gz as published on github.com/openssl/openssl/releases
set(OPENSSL_BUILD_HASH "7bdf55ac20f2779e99e5eca306f824fad2b37dee5a06cc35ed5a8b85a6060010" CACHE STRING "" FORCE)
set(OPENSSL_USE_STATIC_LIBS ON CACHE STRING "" FORCE)
set(CROSS_ANDROID ON CACHE BOOL "" FORCE)
string(REGEX MATCH "[0-9]+" PROJECTAIR_ANDROID_API "${ANDROID_PLATFORM}")
set(OPENSSL_PARAMS "-D__ANDROID_API__=${PROJECTAIR_ANDROID_API}" CACHE STRING "" FORCE)
# OpenSSL's Configure looks for the NDK through this environment variable
set(FORWARD_ANDROID_NDK_ROOT "${ANDROID_NDK}" CACHE STRING "" FORCE)
add_subdirectory(${THIRD_PARTY}/openssl-cmake openssl-cmake)

# ---------- libplist ----------
set(PLIST_SRC ${THIRD_PARTY}/libplist/src)
set(PLIST_CNARY ${THIRD_PARTY}/libplist/libcnary)

add_library(plist STATIC
    ${PLIST_SRC}/base64.c
    ${PLIST_SRC}/bplist.c
    ${PLIST_SRC}/bytearray.c
    ${PLIST_SRC}/hashtable.c
    ${PLIST_SRC}/jplist.c
    ${PLIST_SRC}/jsmn.c
    ${PLIST_SRC}/oplist.c
    ${PLIST_SRC}/out-default.c
    ${PLIST_SRC}/out-limd.c
    ${PLIST_SRC}/out-plutil.c
    ${PLIST_SRC}/plist.c
    ${PLIST_SRC}/ptrarray.c
    ${PLIST_SRC}/time64.c
    ${PLIST_SRC}/xplist.c
    ${PLIST_CNARY}/cnary.c
    ${PLIST_CNARY}/node.c
    ${PLIST_CNARY}/node_list.c
)
target_include_directories(plist
    PUBLIC ${THIRD_PARTY}/libplist/include
    PRIVATE ${PLIST_SRC} ${PLIST_CNARY}/include
)
target_compile_definitions(plist PRIVATE
    _GNU_SOURCE
    HAVE_STRNDUP
    PACKAGE_VERSION="2.6.0"
)
target_compile_options(plist PRIVATE -w)

# ---------- llhttp and playfair (bundled with UxPlay) ----------
add_library(llhttp STATIC
    ${UXPLAY_LIB}/llhttp/api.c
    ${UXPLAY_LIB}/llhttp/http.c
    ${UXPLAY_LIB}/llhttp/llhttp.c
)
target_include_directories(llhttp PUBLIC ${UXPLAY_LIB}/llhttp)
target_compile_options(llhttp PRIVATE -w)

add_library(playfair STATIC
    ${UXPLAY_LIB}/playfair/hand_garble.c
    ${UXPLAY_LIB}/playfair/modified_md5.c
    ${UXPLAY_LIB}/playfair/omg_hax.c
    ${UXPLAY_LIB}/playfair/playfair.c
    ${UXPLAY_LIB}/playfair/sap_hash.c
)
target_include_directories(playfair PUBLIC ${UXPLAY_LIB}/playfair)
target_compile_options(playfair PRIVATE -w)

# ---------- UxPlay protocol library ----------
# Everything in lib/ except dnssd.c, which dnssd_android.c replaces.
add_library(airplay STATIC
    ${UXPLAY_LIB}/airplay_video.c
    ${UXPLAY_LIB}/byteutils.c
    ${UXPLAY_LIB}/compat.c
    ${UXPLAY_LIB}/crypto.c
    ${UXPLAY_LIB}/fairplay_playfair.c
    ${UXPLAY_LIB}/http_request.c
    ${UXPLAY_LIB}/http_response.c
    ${UXPLAY_LIB}/httpd.c
    ${UXPLAY_LIB}/logger.c
    ${UXPLAY_LIB}/mirror_buffer.c
    ${UXPLAY_LIB}/netutils.c
    ${UXPLAY_LIB}/pairing.c
    ${UXPLAY_LIB}/raop.c
    ${UXPLAY_LIB}/raop_buffer.c
    ${UXPLAY_LIB}/raop_ntp.c
    ${UXPLAY_LIB}/raop_rtp.c
    ${UXPLAY_LIB}/raop_rtp_mirror.c
    ${UXPLAY_LIB}/srp.c
    ${UXPLAY_LIB}/utils.c
)
target_include_directories(airplay PUBLIC ${UXPLAY_LIB})
target_compile_definitions(airplay PUBLIC
    __STDC_CONSTANT_MACROS
    __STDC_LIMIT_MACROS
    _REENTRANT
    PLIST_210
    PLIST_230
)
target_compile_options(airplay PRIVATE -w)
target_link_libraries(airplay PUBLIC llhttp playfair plist crypto)

# ---------- JNI bridge ----------
add_library(projectair SHARED
    dnssd_android.c
    native_bridge.c
    raop_callbacks.c
)
target_compile_options(projectair PRIVATE -Wall -Wextra)
target_link_libraries(projectair PRIVATE airplay log)
