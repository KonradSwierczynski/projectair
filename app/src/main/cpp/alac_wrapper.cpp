/*
 * ProjectAIR - C wrapper around Apple's ALAC decoder (third_party/alac/codec,
 * Apache-2.0). Android has no ALAC decoder it guarantees, and AirPlay sends
 * music (not mirroring sound) as ALAC.
 */

#include "alac_wrapper.h"

#include <new>
#include <stdlib.h>
#include <string.h>

#include "ALACBitUtilities.h"
#include "ALACDecoder.h"

/*
 * The decoder reads ahead of the bit it is at and checks for the end of its
 * input only now and then, so each frame is copied into a buffer with zero
 * bytes behind it, as many as it can read past the end:
 * - dyn_decomp() (ag_dec.c) stops at "the input length" counted from where
 *   it starts, not from the start of the input; a stereo pair runs it twice,
 *   so up to twice the input length, plus a few bytes per read;
 * - escaped (uncompressed) samples and the shift buffer are read without a
 *   check: at most 33 + 32 bits per sample of a stereo frame;
 * - element headers and predictor coefficients: a few hundred bytes.
 */
static uint32_t
input_padding(uint32_t in_len, uint32_t frame_length)
{
    return 2 * in_len + 9 * frame_length + 1024;
}

/* ALAC frames are at most a little larger than the PCM they encode. */
static const uint32_t MAX_FRAME_LENGTH = 16384;

/*
 * The predictor (unpc_block() in dp_dec.c) writes up to 31 samples whatever
 * the frame's length, into buffers of frameLength samples. AirPlay uses 352.
 */
static const uint32_t MIN_FRAME_LENGTH = 32;

/* One AirPlay audio packet holds one frame; refuse what cannot be one. */
static const uint32_t MAX_INPUT_LENGTH = 64 * 1024;

struct alac_wrapper_s {
    ALACDecoder decoder;
    uint8_t *input;
    uint32_t input_capacity;
};

static bool
ensure_input(alac_wrapper_t *w, uint32_t needed)
{
    if (needed <= w->input_capacity) return true;
    uint8_t *grown = (uint8_t *) realloc(w->input, needed);
    if (!grown) return false;
    w->input = grown;
    w->input_capacity = needed;
    return true;
}

extern "C" alac_wrapper_t *
alac_wrapper_create(const uint8_t *cookie, uint32_t cookie_len)
{
    if (!cookie || cookie_len < 8 + sizeof(ALACSpecificConfig)) return NULL;
    alac_wrapper_t *w = new (std::nothrow) alac_wrapper_s();
    if (!w) return NULL;
    w->input = NULL;
    w->input_capacity = 0;
    /* Init reads the config through a cast; give it an aligned copy */
    void *aligned = malloc(cookie_len);
    if (!aligned) {
        delete w;
        return NULL;
    }
    memcpy(aligned, cookie, cookie_len);
    int32_t status = w->decoder.Init(aligned, cookie_len);
    free(aligned);
    const ALACSpecificConfig &config = w->decoder.mConfig;
    if (status != 0 || config.frameLength < MIN_FRAME_LENGTH || config.frameLength > MAX_FRAME_LENGTH
        || config.numChannels == 0 || config.numChannels > kALACMaxChannels || config.bitDepth != 16) {
        /* only 16-bit output is wanted; AirPlay sends 16-bit ALAC */
        delete w;
        return NULL;
    }
    return w;
}

extern "C" uint32_t
alac_wrapper_frame_length(const alac_wrapper_t *w)
{
    return w ? w->decoder.mConfig.frameLength : 0;
}

extern "C" uint32_t
alac_wrapper_channels(const alac_wrapper_t *w)
{
    return w ? w->decoder.mConfig.numChannels : 0;
}

extern "C" int
alac_wrapper_decode(alac_wrapper_t *w, const uint8_t *in, uint32_t in_len, uint8_t *out, uint32_t out_capacity)
{
    if (!w || !in || in_len == 0 || in_len > MAX_INPUT_LENGTH || !out) return -1;
    const ALACSpecificConfig &config = w->decoder.mConfig;
    uint32_t channels = config.numChannels;
    uint32_t frame_bytes = config.frameLength * channels * 2;
    if (out_capacity < frame_bytes) return -1;
    uint32_t padding = input_padding(in_len, config.frameLength);
    if (!ensure_input(w, in_len + padding)) return -1;
    memcpy(w->input, in, in_len);
    memset(w->input + in_len, 0, padding);

    BitBuffer bits;
    BitBufferInit(&bits, w->input, in_len);
    uint32_t samples = 0;
    int32_t status = w->decoder.Decode(&bits, out, config.frameLength, channels, &samples);
    if (status != 0 || samples > config.frameLength) return -1;
    return (int) (samples * channels * 2);
}

extern "C" void
alac_wrapper_destroy(alac_wrapper_t *w)
{
    if (!w) return;
    free(w->input);
    delete w;
}
