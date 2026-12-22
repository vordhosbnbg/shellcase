// Ubuntu client for the Android sensor bridge.
#define COMMAND "shellcase-sensors"
#include "bridge.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-sensors status | list | info SENSOR\n"
                 "       shellcase-sensors read SENSOR [--timeout SECONDS] [--format json|csv]\n"
                 "       shellcase-sensors monitor SENSOR... [--hz HZ] [--count N] [--duration SECONDS]\n"
                 "                                 [--timeout SECONDS] [--format ndjson|json|csv]\n"
                 "Start sharing on the phone in Access > Sensors. Use list for sensor IDs.\n"
                 "Monitor 1-8 sensors. Request 1-1000 Hz (default 50). Count is total events.\n"
                 "Duration: 1-86400 seconds. First-event timeout: 1-300 seconds (default 30).\n"
                 "Monitor defaults to NDJSON. CSV includes a header. Times are ns since boot.\n");
    exit(out == stdout ? 0 : 2);
}

static void check_id(const char *id) {
    size_t n = strlen(id);
    if (!n || n > 63 || *id == '-' || strspn(id, "abcdefghijklmnopqrstuvwxyz0123456789-") != n)
        usage(stderr);
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "-h") || !strcmp(argv[1], "--help"))) usage(stdout);
    if (argc < 2) usage(stderr);
    const char *op = argv[1];
    char request[576];
    if (!strcmp(op, "status") || !strcmp(op, "list")) {
        if (argc != 2) usage(stderr);
        snprintf(request, sizeof(request), "%s\n", op);
    } else if (!strcmp(op, "info")) {
        if (argc != 3) usage(stderr);
        check_id(argv[2]);
        snprintf(request, sizeof(request), "info %s\n", argv[2]);
    } else {
        int monitor = !strcmp(op, "monitor");
        if (!monitor && strcmp(op, "read")) usage(stderr);
        int hz = 0, count = 0, duration = 0, timeout = 0, n = 0;
        const char *format = NULL, *ids[8];
        for (int i = 2; i < argc; ++i) {
            const char *option = argv[i];
            if (*option != '-') {
                check_id(option);
                if (n >= (monitor ? 8 : 1)) usage(stderr);
                for (int j = 0; j < n; ++j) if (!strcmp(ids[j], option)) usage(stderr);
                ids[n++] = option;
                continue;
            }
            if (++i == argc) usage(stderr);
            if (!strcmp(option, "--timeout") && !timeout) timeout = number(argv[i], 1, 300);
            else if (!strcmp(option, "--hz") && monitor && !hz) hz = number(argv[i], 1, 1000);
            else if (!strcmp(option, "--count") && monitor && !count) count = number(argv[i], 1, 100000000);
            else if (!strcmp(option, "--duration") && monitor && !duration) duration = number(argv[i], 1, 86400);
            else if (!strcmp(option, "--format") && !format) {
                format = argv[i];
                if (strcmp(format, "csv") && strcmp(format, "json") && (!monitor || strcmp(format, "ndjson")))
                    usage(stderr);
            } else usage(stderr);
        }
        if (!n) usage(stderr);
        if (!format) format = monitor ? "ndjson" : "json";
        // At most eight 63-character IDs plus a fixed, range-checked header.
        snprintf(request, sizeof(request), "%s %d %d %d %d %s", op, hz ? hz : 50, monitor ? count : 1,
                 duration, timeout ? timeout : 30, format);
        for (int i = 0; i < n; ++i) {
            strcat(request, " ");
            strcat(request, ids[i]);
        }
        strcat(request, "\n");
    }
    int sock = connect_host("SHELLCASE_SENSORS_SOCKET");
    write_all(sock, request, strlen(request));
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, REPLY);
    return 0;
}
