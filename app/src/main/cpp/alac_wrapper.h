/*
 * ProjectAIR - a C interface to Apple's ALAC decoder (third_party/alac,
 * Apache-2.0), which is written in C++.
 */

#ifndef ALAC_WRAPPER_H
#define ALAC_WRAPPER_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct alac_wrapper_s alac_wrapper_t;

/*
 * Creates a decoder from an ALAC magic cookie (an ALACSpecificConfig, with
 * or without the 'alac' atom header in front). Returns NULL if the cookie is
 * not valid or memory runs out.
 */
alac_wrapper_t *alac_wrapper_create(const uint8_t *cookie, uint32_t cookie_len);

/* Samples per channel in one frame, as the cookie says. */
uint32_t alac_wrapper_frame_length(const alac_wrapper_t *decoder);

uint32_t alac_wrapper_channels(const alac_wrapper_t *decoder);

/*
 * Decodes one ALAC frame into interleaved 16-bit samples in host byte order.
 * out_capacity is the size of out in bytes; it must hold frame_length *
 * channels samples. Returns the number of bytes written, or a negative
 * value if the frame could not be decoded.
 */
int alac_wrapper_decode(alac_wrapper_t *decoder, const uint8_t *in, uint32_t in_len,
                        uint8_t *out, uint32_t out_capacity);

void alac_wrapper_destroy(alac_wrapper_t *decoder);

#ifdef __cplusplus
}
#endif

#endif
