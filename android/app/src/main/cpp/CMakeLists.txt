cmake_minimum_required(VERSION 3.22)
project(tailremote_jni C)
set(CMAKE_C_STANDARD 11)

set(REPO ${CMAKE_CURRENT_SOURCE_DIR}/../../../../..)

# Same Mbed TLS release, hash and config as tailrtc/scripts/build_mbedtls_min.sh.
include(FetchContent)
set(MBEDTLS_CONFIG_FILE ${REPO}/tailrtc/third_party/mbedtls_tailrtc_config.h CACHE FILEPATH "" FORCE)
set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
set(MBEDTLS_FATAL_WARNINGS OFF CACHE BOOL "" FORCE)
FetchContent_Declare(mbedtls
    URL https://github.com/Mbed-TLS/mbedtls/releases/download/mbedtls-3.6.4/mbedtls-3.6.4.tar.bz2
    URL_HASH SHA256=ec35b18a6c593cf98c3e30db8b98ff93e8940a8c4e690e66b41dfc011d678110)
add_compile_definitions(MBEDTLS_CONFIG_FILE="${MBEDTLS_CONFIG_FILE}")
FetchContent_MakeAvailable(mbedtls)

set(T ${REPO}/tailrtc/src)
add_library(tailremote SHARED
    jni.c
    ${T}/slab.c ${T}/sdp.c ${T}/sdp_answer.c ${T}/ice_stun.c ${T}/srtp_wrap.c ${T}/rtp_rtcp.c
    ${T}/bwe.c ${T}/sctp.c ${T}/sctp_data.c ${T}/tailrtc.c ${T}/tailrtc_crypto.c
    ${T}/tailrtc_send.c ${T}/tailrtc_transport.c ${T}/tailrtc_media.c ${T}/dtls.c)
target_include_directories(tailremote PRIVATE ${REPO}/tailrtc/include ${T})
target_compile_definitions(tailremote PRIVATE _GNU_SOURCE)

add_subdirectory(${REPO}/shared/auth ${CMAKE_BINARY_DIR}/auth)
set_target_properties(password_auth PROPERTIES POSITION_INDEPENDENT_CODE ON)
target_compile_definitions(password_auth PRIVATE _GNU_SOURCE)
target_link_libraries(tailremote PRIVATE password_auth mbedtls mbedx509 mbedcrypto log)
