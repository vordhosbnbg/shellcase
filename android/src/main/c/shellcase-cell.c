// Ubuntu client for the Android cellular bridge.
#define COMMAND "shellcase-cell"
#include "monitor.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-cell capabilities | status | signal | sims | settings\n"
                 "       shellcase-cell cells [--cached]\n"
                 "       shellcase-cell monitor [--interval SECONDS] [--count SAMPLES]\n"
                 "       shellcase-cell test [cellular|wifi|both|status]\n"
                 "Enable access in Access > Cellular. JSON output, one sample per line.\n"
                 "Monitor samples cached measurements every 2 seconds (1-60) until stopped or count (1-3600).\n"
                 "Cells and SIMs have separate controls. Confirm settings and tests on the phone.\n"
                 "Test defaults to both networks. Read results with test status.\n");
    exit(out == stdout ? 0 : 2);
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "--help") || !strcmp(argv[1], "-h"))) usage(stdout);
    if (argc < 2) usage(stderr);
    const char *op = argv[1];
    char request[128];
    if (!strcmp(op, "monitor")) {
        monitor_request(argc, argv, request, sizeof(request));
    } else if (!strcmp(op, "test")) {
        const char *target = argc == 2 ? "both" : argv[2];
        if (argc > 3 || (strcmp(target, "wifi") && strcmp(target, "cellular") &&
                         strcmp(target, "both") && strcmp(target, "status"))) usage(stderr);
        snprintf(request, sizeof(request), "test %s\n", target);
    } else if (argc == 3 && !strcmp(op, "cells") && !strcmp(argv[2], "--cached")) {
        strcpy(request, "cells cached\n");
    } else if (argc == 2 && (!strcmp(op, "status") || !strcmp(op, "capabilities") ||
               !strcmp(op, "cells") || !strcmp(op, "signal") || !strcmp(op, "sims") ||
               !strcmp(op, "settings"))) {
        snprintf(request, sizeof(request), "%s\n", op);
    } else usage(stderr);

    int sock = connect_host("SHELLCASE_CELL_SOCKET");
    write_all(sock, request, strlen(request));
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, REPLY);
    return 0;
}
