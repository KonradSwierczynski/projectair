/*
 * ProjectAIR - Android replacement for UxPlay's lib/dnssd.c.
 *
 * The TXT record contents mirror lib/dnssd.c of UxPlay v1.73.7 (LGPL-2.1+,
 * (C) 2012 Juho Vaha-Herttua, modified by fduncanh). The approach of building
 * the records natively and registering them from the Android side follows
 * jqssun/android-airplay-server (GPL-3.0).
 */

#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "dnssd_android.h"
#include "dnssdint.h"
#include "global.h"
#include "utils.h"

#define MAX_SERVNAME    256
#define TXT_MAX_ENTRIES 32
#define TXT_MAX_KEY     16
#define TXT_MAX_VALUE   160
/* wire format: one length byte + "key=value" per entry */
#define TXT_MAX_WIRE    (TXT_MAX_ENTRIES * (TXT_MAX_KEY + TXT_MAX_VALUE + 2))

typedef struct {
    char key[TXT_MAX_KEY];
    char value[TXT_MAX_VALUE];
} txt_entry_t;

typedef struct {
    txt_entry_t entries[TXT_MAX_ENTRIES];
    int count;
    unsigned char wire[TXT_MAX_WIRE];
    int wire_len;
} txt_record_t;

struct dnssd_s {
    txt_record_t raop_record;
    txt_record_t airplay_record;

    char *name;
    int name_len;

    char *hw_addr;
    int hw_addr_len;

    char *pk;

    uint32_t features1;
    uint32_t features2;

    unsigned char pin_pw;

    char raop_servname[MAX_SERVNAME];
};

static void
txt_reset(txt_record_t *record)
{
    record->count = 0;
    record->wire_len = 0;
}

/* Sets a key, replacing an existing entry with the same key. */
static void
txt_set(txt_record_t *record, const char *key, const char *value)
{
    txt_entry_t *entry = NULL;
    for (int i = 0; i < record->count; i++) {
        if (strcmp(record->entries[i].key, key) == 0) {
            entry = &record->entries[i];
            break;
        }
    }
    if (!entry) {
        if (record->count >= TXT_MAX_ENTRIES) {
            return;
        }
        entry = &record->entries[record->count++];
        snprintf(entry->key, sizeof(entry->key), "%s", key);
    }
    snprintf(entry->value, sizeof(entry->value), "%s", value);
}

/* Serialises the entries into DNS TXT wire format (used by the /info reply). */
static void
txt_build_wire(txt_record_t *record)
{
    int pos = 0;
    for (int i = 0; i < record->count; i++) {
        char item[TXT_MAX_KEY + TXT_MAX_VALUE + 2];
        int len = snprintf(item, sizeof(item), "%s=%s", record->entries[i].key, record->entries[i].value);
        if (len < 0 || len > 255 || pos + 1 + len > TXT_MAX_WIRE) {
            continue;
        }
        record->wire[pos++] = (unsigned char) len;
        memcpy(record->wire + pos, item, len);
        pos += len;
    }
    record->wire_len = pos;
}

dnssd_t *
dnssd_init(const char *name, int name_len, const char *hw_addr, int hw_addr_len, int *error, unsigned char pin_pw)
{
    if (error) *error = DNSSD_ERROR_NOERROR;

    if (!name || name_len <= 0 || !hw_addr || hw_addr_len <= 0 || hw_addr_len > MAX_HWADDR_LEN) {
        if (error) *error = DNSSD_ERROR_HWADDRLEN;
        return NULL;
    }

    dnssd_t *dnssd = (dnssd_t *) calloc(1, sizeof(dnssd_t));
    if (!dnssd) {
        if (error) *error = DNSSD_ERROR_OUTOFMEM;
        return NULL;
    }

    dnssd->pin_pw = pin_pw;
    dnssd->features1 = (uint32_t) strtoul(FEATURES_1, NULL, 16);
    dnssd->features2 = (uint32_t) strtoul(FEATURES_2, NULL, 16);

    dnssd->name = (char *) calloc(1, name_len + 1);
    dnssd->hw_addr = (char *) calloc(1, hw_addr_len);
    if (!dnssd->name || !dnssd->hw_addr) {
        dnssd_destroy(dnssd);
        if (error) *error = DNSSD_ERROR_OUTOFMEM;
        return NULL;
    }
    memcpy(dnssd->name, name, name_len);
    dnssd->name_len = name_len;
    memcpy(dnssd->hw_addr, hw_addr, hw_addr_len);
    dnssd->hw_addr_len = hw_addr_len;

    return dnssd;
}

void
dnssd_destroy(dnssd_t *dnssd)
{
    if (dnssd) {
        free(dnssd->name);
        free(dnssd->hw_addr);
        free(dnssd->pk);
        free(dnssd);
    }
}

int
dnssd_register_raop(dnssd_t *dnssd, unsigned short port)
{
    char features[22] = {0};
    (void) port;

    assert(dnssd);

    snprintf(features, sizeof(features), "0x%X,0x%X", dnssd->features1, dnssd->features2);

    txt_record_t *record = &dnssd->raop_record;
    txt_reset(record);
    txt_set(record, "ch", RAOP_CH);
    txt_set(record, "cn", RAOP_CN);
    txt_set(record, "da", RAOP_DA);
    txt_set(record, "et", RAOP_ET);
    txt_set(record, "vv", RAOP_VV);
    txt_set(record, "ft", features);
    txt_set(record, "am", GLOBAL_MODEL);
    txt_set(record, "md", RAOP_MD);
    txt_set(record, "rhd", RAOP_RHD);
    txt_set(record, "pw", dnssd->pin_pw ? "true" : "false");
    txt_set(record, "sr", RAOP_SR);
    txt_set(record, "ss", RAOP_SS);
    txt_set(record, "sv", RAOP_SV);
    txt_set(record, "tp", RAOP_TP);
    txt_set(record, "txtvers", RAOP_TXTVERS);
    /* UxPlay ends up advertising RAOP_SF for every pin_pw mode */
    txt_set(record, "sf", RAOP_SF);
    txt_set(record, "vs", RAOP_VS);
    txt_set(record, "vn", RAOP_VN);
    if (dnssd->pk) {
        txt_set(record, "pk", dnssd->pk);
    }
    txt_build_wire(record);

    /* service instance name: "<HWADDR>@<name>" */
    if (utils_hwaddr_raop(dnssd->raop_servname, sizeof(dnssd->raop_servname),
                          dnssd->hw_addr, dnssd->hw_addr_len) < 0) {
        return -1;
    }
    if (sizeof(dnssd->raop_servname) < strlen(dnssd->raop_servname) + 1 + dnssd->name_len + 1) {
        return -2;
    }
    strncat(dnssd->raop_servname, "@", sizeof(dnssd->raop_servname) - strlen(dnssd->raop_servname) - 1);
    strncat(dnssd->raop_servname, dnssd->name, sizeof(dnssd->raop_servname) - strlen(dnssd->raop_servname) - 1);

    return 0;
}

int
dnssd_register_airplay(dnssd_t *dnssd, unsigned short port)
{
    char device_id[3 * MAX_HWADDR_LEN];
    char features[22] = {0};
    (void) port;

    assert(dnssd);

    snprintf(features, sizeof(features), "0x%X,0x%X", dnssd->features1, dnssd->features2);

    if (utils_hwaddr_airplay(device_id, sizeof(device_id), dnssd->hw_addr, dnssd->hw_addr_len) < 0) {
        return -1;
    }

    txt_record_t *record = &dnssd->airplay_record;
    txt_reset(record);
    txt_set(record, "deviceid", device_id);
    txt_set(record, "features", features);
    txt_set(record, "pw", dnssd->pin_pw ? "true" : "false");
    txt_set(record, "flags", "0x4");
    txt_set(record, "model", GLOBAL_MODEL);
    if (dnssd->pk) {
        txt_set(record, "pk", dnssd->pk);
    }
    txt_set(record, "pi", AIRPLAY_PI);
    txt_set(record, "srcvers", AIRPLAY_SRCVERS);
    txt_set(record, "vv", AIRPLAY_VV);
    txt_build_wire(record);

    return 0;
}

/* The actual (un)registration happens in Kotlin through NsdManager. */
void
dnssd_unregister_raop(dnssd_t *dnssd)
{
    (void) dnssd;
}

void
dnssd_unregister_airplay(dnssd_t *dnssd)
{
    (void) dnssd;
}

const char *
dnssd_get_raop_txt(dnssd_t *dnssd, int *length)
{
    *length = dnssd->raop_record.wire_len;
    return (const char *) dnssd->raop_record.wire;
}

const char *
dnssd_get_airplay_txt(dnssd_t *dnssd, int *length)
{
    *length = dnssd->airplay_record.wire_len;
    return (const char *) dnssd->airplay_record.wire;
}

const char *
dnssd_get_name(dnssd_t *dnssd, int *length)
{
    *length = dnssd->name_len;
    return dnssd->name;
}

const char *
dnssd_get_hw_addr(dnssd_t *dnssd, int *length)
{
    *length = dnssd->hw_addr_len;
    return dnssd->hw_addr;
}

void
dnssd_set_airplay_features(dnssd_t *dnssd, int bit, int val)
{
    if (bit < 0 || bit > 63 || val < 0 || val > 1) {
        return;
    }
    uint32_t *features = (bit < 32) ? &dnssd->features1 : &dnssd->features2;
    uint32_t mask = ((uint32_t) 1) << (bit % 32);
    if (val) {
        *features |= mask;
    } else {
        *features &= ~mask;
    }
}

uint64_t
dnssd_get_airplay_features(dnssd_t *dnssd)
{
    return (((uint64_t) dnssd->features2) << 32) | (uint64_t) dnssd->features1;
}

void
dnssd_set_pk(dnssd_t *dnssd, char *pk_str)
{
    /* keep our own copy: the caller's string belongs to the raop object */
    free(dnssd->pk);
    dnssd->pk = pk_str ? strdup(pk_str) : NULL;
}

/* --- accessors for the JNI layer --- */

static txt_record_t *
record_for(dnssd_t *dnssd, int service)
{
    return (service == DNSSD_ANDROID_RAOP) ? &dnssd->raop_record : &dnssd->airplay_record;
}

int
dnssd_android_txt_count(dnssd_t *dnssd, int service)
{
    return record_for(dnssd, service)->count;
}

const char *
dnssd_android_txt_key(dnssd_t *dnssd, int service, int index)
{
    txt_record_t *record = record_for(dnssd, service);
    if (index < 0 || index >= record->count) {
        return NULL;
    }
    return record->entries[index].key;
}

const char *
dnssd_android_txt_value(dnssd_t *dnssd, int service, int index)
{
    txt_record_t *record = record_for(dnssd, service);
    if (index < 0 || index >= record->count) {
        return NULL;
    }
    return record->entries[index].value;
}

const char *
dnssd_android_raop_service_name(dnssd_t *dnssd)
{
    return dnssd->raop_servname;
}
