// Ubuntu client for the foreground Android NFC reader.
#define COMMAND "shellcase-nfc"
#include "bridge.h"

#define MAX_PAYLOAD 4096

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-nfc capabilities | status | settings\n"
                 "       shellcase-nfc scan | read [--timeout SECONDS]\n"
                 "       shellcase-nfc monitor [--count TAPS]\n"
                 "       shellcase-nfc write text|uri [VALUE] [--tag HANDLE]\n"
                 "       shellcase-nfc transceive isodep|nfca|nfcb|nfcf|nfcv HEX [--tag HANDLE]\n"
                 "Start the reader in Access > NFC and keep it open. JSON output, one line per tap.\n"
                 "Scan/read wait for a new tap (1-120 seconds, default 30). Monitor until stopped\n"
                 "or count (1-3600). Write accepts UTF-8 text or an HTTP(S) URL (stdin if omitted).\n"
                 "Writes and protocol commands need confirmation on the phone within 60 seconds.\n"
                 "Tap a new tag or reuse the latest handle while holding the tag in place.\n");
    exit(out == stdout ? 0 : 2);
}

static int nibble(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    usage(stderr);
    return 0;
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "--help") || !strcmp(argv[1], "-h"))) usage(stdout);
    if (argc < 2) usage(stderr);
    const char *op = argv[1];
    char request[128];
    unsigned char payload[MAX_PAYLOAD + 1];
    size_t size = 0;
    if (!strcmp(op, "scan") || !strcmp(op, "read") || !strcmp(op, "monitor")) {
        int monitor = !strcmp(op, "monitor");
        int limit = monitor ? 0 : 30;
        if (argc == 4 && !strcmp(argv[2], monitor ? "--count" : "--timeout"))
            limit = number(argv[3], 1, monitor ? 3600 : 120);
        else if (argc != 2) usage(stderr);
        snprintf(request, sizeof(request), "%s %d\n", op, limit);
    } else if (!strcmp(op, "write") || !strcmp(op, "transceive")) {
        int handle = 0;
        if (argc >= 5 && !strcmp(argv[argc-2], "--tag")) {
            handle = number(argv[argc-1], 1, INT_MAX);
            argc -= 2;
        }
        if (argc != 3 && argc != 4) usage(stderr);
        const char *type = argv[2];
        if (!strcmp(op, "write")) {
            if (strcmp(type, "text") && strcmp(type, "uri")) usage(stderr);
            if (argc == 4) {
                size = strlen(argv[3]);
                if (size > MAX_PAYLOAD) usage(stderr);
                memcpy(payload, argv[3], size);
            } else {
                if (isatty(STDIN_FILENO)) usage(stderr);
                size = fread(payload, 1, sizeof(payload), stdin);
                if (ferror(stdin)) die("stdin");
            }
        } else {
            if (argc != 4 || (strcmp(type, "isodep") && strcmp(type, "nfca") &&
                strcmp(type, "nfcb") && strcmp(type, "nfcf") && strcmp(type, "nfcv"))) usage(stderr);
            size_t len = strlen(argv[3]);
            if (len % 2 || len > MAX_PAYLOAD * 2) usage(stderr);
            for (size_t i = 0; i < len; i += 2)
                payload[size++] = (nibble(argv[3][i]) << 4) | nibble(argv[3][i+1]);
        }
        if (!size || size > MAX_PAYLOAD) usage(stderr);
        snprintf(request, sizeof(request), "%s %s %d %zu\n", op, type, handle, size);
    } else if (argc == 2 && (!strcmp(op, "capabilities") || !strcmp(op, "status") ||
               !strcmp(op, "settings"))) {
        snprintf(request, sizeof(request), "%s\n", op);
    } else usage(stderr);

    int sock = connect_host("SHELLCASE_NFC_SOCKET");
    write_all(sock, request, strlen(request));
    if (size) write_all(sock, payload, size);
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, REPLY);
    return 0;
}
