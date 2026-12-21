// Ubuntu client for the Android Wi-Fi bridge.
#define COMMAND "shellcase-wifi"
#include "bridge.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-wifi status | capabilities\n"
                 "       shellcase-wifi monitor [--interval SECONDS] [--count SAMPLES]\n"
                 "       shellcase-wifi scan [--cached] | channels\n"
                 "       shellcase-wifi connect | hotspot [start|status|stop]\n"
                 "Enable access in Tools > Wi-Fi. JSON output, one sample per line.\n"
                 "Monitor samples the link every 2 seconds (1-60), until interrupted or count (1-3600).\n"
                 "Network names and scans require sharing network details. Channels uses cached scans.\n"
                 "Confirm changes on the phone. Connect opens Android's network picker.\n"
                 "Hotspots are local only. Never pass passwords to this command.\n");
    exit(out == stdout ? 0 : 2);
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "--help") || !strcmp(argv[1], "-h"))) usage(stdout);
    if (argc < 2) usage(stderr);
    const char *op = argv[1];
    char request[128];
    if (!strcmp(op, "monitor")) {
        int interval = 0, count = 0;
        for (int i = 2; i < argc; i += 2) {
            if (i + 1 == argc) usage(stderr);
            if (!strcmp(argv[i], "--interval") && !interval) interval = number(argv[i+1], 1, 60);
            else if (!strcmp(argv[i], "--count") && !count) count = number(argv[i+1], 1, 3600);
            else usage(stderr);
        }
        snprintf(request, sizeof(request), "monitor %d %d\n", interval ? interval : 2, count);
    } else if (!strcmp(op, "hotspot")) {
        const char *action = argc == 2 ? "status" : argv[2];
        if (argc > 3 || (strcmp(action, "status") && strcmp(action, "start") && strcmp(action, "stop")))
            usage(stderr);
        snprintf(request, sizeof(request), "hotspot %s\n", action);
    } else if (argc == 3 && !strcmp(op, "scan") && !strcmp(argv[2], "--cached")) {
        strcpy(request, "scan cached\n");
    } else if (argc == 2 && (!strcmp(op, "status") || !strcmp(op, "capabilities") ||
               !strcmp(op, "scan") || !strcmp(op, "channels") || !strcmp(op, "connect"))) {
        snprintf(request, sizeof(request), "%s\n", op);
    } else usage(stderr);

    int sock = connect_host("SHELLCASE_WIFI_SOCKET");
    write_all(sock, request, strlen(request));
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, REPLY);
    return 0;
}
