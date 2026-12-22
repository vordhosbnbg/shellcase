// Ubuntu client for the Android GNSS receiver.
#define COMMAND "shellcase-gps"
#include "bridge.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-gps capabilities | status | settings\n"
                 "       shellcase-gps fix | satellites [--timeout SECONDS]\n"
                 "       shellcase-gps monitor [--interval SECONDS] [--count N] [--timeout SECONDS]\n"
                 "       shellcase-gps nmea | raw | navigation [--count N] [--timeout SECONDS]\n"
                 "Start sharing on the phone in Access > GPS. Only the phone can enable GPS access.\n"
                 "Timeout for the first sample: 1-300 seconds (default 60). Monitor interval: 1-60 seconds.\n"
                 "Streams run until stopped or count (1-3600). JSON lines except for plain NMEA sentences.\n");
    exit(out == stdout ? 0 : 2);
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "--help") || !strcmp(argv[1], "-h"))) usage(stdout);
    if (argc < 2) usage(stderr);
    const char *op = argv[1];
    char request[128];
    if (!strcmp(op, "status") || !strcmp(op, "capabilities") || !strcmp(op, "settings")) {
        if (argc != 2) usage(stderr);
        snprintf(request, sizeof(request), "%s\n", op);
    } else {
        int monitor = !strcmp(op, "monitor");
        int once = !strcmp(op, "fix") || !strcmp(op, "satellites");
        if (!once && !monitor && strcmp(op, "nmea") && strcmp(op, "raw") && strcmp(op, "navigation"))
            usage(stderr);
        int timeout = 0, count = 0, interval = 0;
        for (int i = 2; i < argc; i += 2) {
            if (i + 1 == argc) usage(stderr);
            if (!strcmp(argv[i], "--timeout") && !timeout) timeout = number(argv[i+1], 1, 300);
            else if (!strcmp(argv[i], "--count") && !once && !count) count = number(argv[i+1], 1, 3600);
            else if (!strcmp(argv[i], "--interval") && monitor && !interval) interval = number(argv[i+1], 1, 60);
            else usage(stderr);
        }
        snprintf(request, sizeof(request), "%s %d %d %d\n", op, timeout ? timeout : 60,
                 once ? 1 : count, interval ? interval : 1);
    }
    int sock = connect_host("SHELLCASE_GPS_SOCKET");
    write_all(sock, request, strlen(request));
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, REPLY);
    return 0;
}
