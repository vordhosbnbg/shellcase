// Ubuntu client for the Android Bluetooth bridge.
#define COMMAND "shellcase-bt"
#include "bridge.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-bt status | paired | scan\n"
                 "       shellcase-bt serial ID [SERVICE_UUID]\n"
                 "       shellcase-bt services ID\n"
                 "       shellcase-bt read ID [SERVICE_UUID/]CHAR_UUID\n"
                 "       shellcase-bt subscribe ID [SERVICE_UUID/]CHAR_UUID\n"
                 "Enable access once in Access > Bluetooth for all paired and discovered devices.\n"
                 "Serial streams binary stdin/stdout over RFCOMM (default SPP).\n"
                 "BLE reads and notifications print one hexadecimal value per line.\n");
    exit(out == stdout ? 0 : 2);
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "--help") || !strcmp(argv[1], "-h"))) usage(stdout);
    if (argc < 2 || argc > 4) usage(stderr);
    const char *op = argv[1];
    enum stream_mode mode = REPLY;
    if (!strcmp(op, "status") || !strcmp(op, "paired") || !strcmp(op, "scan")) {
        if (argc != 2) usage(stderr);
    } else if (!strcmp(op, "serial")) {
        if (argc < 3) usage(stderr);
        mode = SERIAL;
    } else if (!strcmp(op, "services")) {
        if (argc != 3) usage(stderr);
    } else if (!strcmp(op, "read") || !strcmp(op, "subscribe")) {
        if (argc != 4) usage(stderr);
        if (!strcmp(op, "subscribe")) mode = SUBSCRIBE;
    } else usage(stderr);

    char request[128];
    int id = argc >= 3 ? number(argv[2], 1, INT_MAX) : 0;
    if (argc == 4) {
        size_t len = strlen(argv[3]);
        if (!len || len > 73 || strspn(argv[3], "0123456789abcdefABCDEF-/") != len) usage(stderr);
        snprintf(request, sizeof(request), "%s %d %s\n", op, id, argv[3]);
    } else if (argc == 3) snprintf(request, sizeof(request), "%s %d\n", op, id);
    else snprintf(request, sizeof(request), "%s\n", op);

    int sock = connect_host("SHELLCASE_BT_SOCKET");
    write_all(sock, request, strlen(request));
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, mode);
    return 0;
}
