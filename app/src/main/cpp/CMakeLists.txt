# ProjectAIR native library: UxPlay's AirPlay protocol library + JNI bridge.
#
# The build recipe (OpenSSL through openssl-cmake, libplist and UxPlay compiled
# straight from their submodules) follows jqssun/android-airplay-server.

cmake_minimum_required(VERSION 3.22.1)
# C++ only for Apple's ALAC decoder; everything else is C.
project(projectair C CXX)

set(CMAKE_C_STANDARD 17)
set(CMAKE_CXX_STANDARD 17)

set(THIRD_PARTY ${CMAKE_CURRENT_SOURCE_DIR}/third_party)

# ---------- patched copies of third-party sources ----------
# The submodules stay untouched: a directory of one is copied into the build
# directory and the patches in patches/<name>/ are applied there, in file name
# order (they name files as a/<dir>/..., <dir> being the copied directory's
# name). CMake re-runs this step whenever a patch, the patch directory or a
# file of the copied directory changes (a submodule update included); files
# that come out the same keep their time stamps, so only what really changed is
# recompiled. Sets <out_var> to the patched copy.
find_program(PATCH_EXECUTABLE patch REQUIRED)
function(projectair_patched_copy name pristine out_var)
    set(patch_dir ${CMAKE_CURRENT_SOURCE_DIR}/patches/${name})
    set(staging ${CMAKE_CURRENT_BINARY_DIR}/${name}-staging)
    set(patched ${CMAKE_CURRENT_BINARY_DIR}/${name}-patched)
    get_filename_component(leaf ${pristine} NAME)

    file(GLOB patches ${patch_dir}/*.patch)
    list(SORT patches)
    file(GLOB_RECURSE pristine_files LIST_DIRECTORIES false RELATIVE ${pristine} ${pristine}/*)
    set(watched ${pristine} ${patches})
    if(EXISTS ${patch_dir})
        # a missing dependency would make every build configure again
        list(APPEND watched ${patch_dir})
    endif()
    foreach(rel ${pristine_files})
        list(APPEND watched ${pristine}/${rel})
    endforeach()
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${watched})

    file(REMOVE_RECURSE ${staging})
    file(MAKE_DIRECTORY ${staging})
    file(COPY ${pristine} DESTINATION ${staging})
    foreach(patch_file ${patches})
        execute_process(
            COMMAND ${PATCH_EXECUTABLE} -p1 --forward --batch -i ${patch_file}
            WORKING_DIRECTORY ${staging}
            RESULT_VARIABLE patch_result
            OUTPUT_VARIABLE patch_output
            ERROR_VARIABLE patch_output
        )
        if(NOT patch_result EQUAL 0)
            message(FATAL_ERROR "${name} patch ${patch_file} does not apply:\n${patch_output}")
        endif()
        message(STATUS "applied ${name} patch ${patch_file}")
    endforeach()
    file(GLOB_RECURSE staged_files LIST_DIRECTORIES false RELATIVE ${staging} ${staging}/*)
    foreach(rel ${staged_files})
        # leftovers of patch runs are not sources
        if(rel MATCHES "\\.(orig|rej)$")
            continue()
        endif()
        get_filename_component(rel_dir ${rel} DIRECTORY)
        file(MAKE_DIRECTORY ${patched}/${rel_dir})
        file(COPY_FILE ${staging}/${rel} ${patched}/${rel} ONLY_IF_DIFFERENT)
    endforeach()
    set(${out_var} ${patched}/${leaf} PARENT_SCOPE)
endfunction()

# ---------- UxPlay sources, patched ----------
projectair_patched_copy(uxplay ${THIRD_PARTY}/UxPlay/lib UXPLAY_LIB)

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
# Everything in lib/ (the patched copy) except dnssd.c, which dnssd_android.c replaces.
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

# ---------- Apple ALAC decoder (music streaming), patched ----------
# Only the decoder half of the codec directory; the encoder is not needed.
projectair_patched_copy(alac ${THIRD_PARTY}/alac/codec ALAC_SRC)
add_library(alac STATIC
    ${ALAC_SRC}/ALACBitUtilities.c
    ${ALAC_SRC}/ALACDecoder.cpp
    ${ALAC_SRC}/EndianPortable.c
    ${ALAC_SRC}/ag_dec.c
    ${ALAC_SRC}/dp_dec.c
    ${ALAC_SRC}/matrix_dec.c
)
target_include_directories(alac PUBLIC ${ALAC_SRC})
# EndianPortable.c only recognises x86 and Windows as little-endian (Apple's
# SDK defines the macro itself); on Android ARM it would misread the
# big-endian magic cookie. Every Android ABI is little-endian.
target_compile_definitions(alac PRIVATE TARGET_RT_LITTLE_ENDIAN=1)
target_compile_options(alac PRIVATE -w)

# ---------- JNI bridge ----------
add_library(projectair SHARED
    alac_jni.c
    alac_wrapper.cpp
    dnssd_android.c
    native_bridge.c
    raop_callbacks.c
)
target_compile_options(projectair PRIVATE -Wall -Wextra)
target_link_libraries(projectair PRIVATE airplay alac log)
