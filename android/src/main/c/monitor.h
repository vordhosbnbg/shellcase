// Both radio clients use the same bounded sampling protocol.
#pragma once
#include "bridge.h"

static void monitor_request(int argc, char **argv, char *request, size_t size) {
    int interval = 0, count = 0;
    for (int i = 2; i < argc; i += 2) {
        if (i + 1 == argc) usage(stderr);
        if (!strcmp(argv[i], "--interval") && !interval) interval = number(argv[i+1], 1, 60);
        else if (!strcmp(argv[i], "--count") && !count) count = number(argv[i+1], 1, 3600);
        else usage(stderr);
    }
    snprintf(request, size, "monitor %d %d\n", interval ? interval : 2, count);
}
