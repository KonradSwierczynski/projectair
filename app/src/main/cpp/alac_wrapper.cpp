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
 * The decoder reads whole bytes ahead of the bit it is at and only checks
 * for the end of its input between elements, so each frame is copied into a
 * buffer with this many zero bytes behind it.
 */
static const uint32_t INPUT_PADDING = 16;

/* ALAC frames are at most a little larger than the PCM they encode. */
static const uint32_t MAX_FRAME_LENGTH = 16384;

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
    if (status != 0 || config.frameLength == 0 || config.frameLength > MAX_FRAME_LENGTH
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
    if (!w || !in || in_len == 0 || !out) return -1;
    const ALACSpecificConfig &config = w->decoder.mConfig;
    uint32_t channels = config.numChannels;
    uint32_t frame_bytes = config.frameLength * channels * 2;
    if (out_capacity < frame_bytes) return -1;
    if (!ensure_input(w, in_len + INPUT_PADDING)) return -1;
    memcpy(w->input, in, in_len);
    memset(w->input + in_len, 0, INPUT_PADDING);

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
