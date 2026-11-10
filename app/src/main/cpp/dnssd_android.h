/*
 * ProjectAIR - Android replacement for UxPlay's lib/dnssd.c.
 *
 * UxPlay registers its services through Apple's dns_sd API (Bonjour/Avahi).
 * On Android the registration is done from Kotlin with NsdManager, so this
 * implementation only builds the TXT records and service names and exposes
 * them to the JNI layer.
 */

#ifndef DNSSD_ANDROID_H
#define DNSSD_ANDROID_H

#include "dnssd.h"

#ifdef __cplusplus
extern "C" {
#endif

#define DNSSD_ANDROID_RAOP    0
#define DNSSD_ANDROID_AIRPLAY 1

/* Key/value view of the TXT record built by the last dnssd_register_*() call. */
int dnssd_android_txt_count(dnssd_t *dnssd, int service);
const char *dnssd_android_txt_key(dnssd_t *dnssd, int service, int index);
const char *dnssd_android_txt_value(dnssd_t *dnssd, int service, int index);

/* "<HWADDR>@<name>", the instance name of the _raop._tcp service. */
const char *dnssd_android_raop_service_name(dnssd_t *dnssd);

#ifdef __cplusplus
}
#endif

#endif
