// An access request asks for phone review. Only the phone UI grants access.
#define COMMAND "shellcase-access"
#include "bridge.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-access status | request FEATURE\n"
                 "Show sharing status as JSON or ask for approval on the phone.\n"
                 "FEATURE: files usb bluetooth wifi cellular nfc gps sensors camera microphone\n"
                 "A notification is not a grant. Check status before using the feature.\n");
    exit(out == stdout ? 0 : 2);
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "-h") || !strcmp(argv[1], "--help"))) usage(stdout);
    char request[48] = "status\n";
    if (argc == 3 && !strcmp(argv[1], "request")) {
        const char *features[] = {"files", "usb", "bluetooth", "wifi", "cellular", "nfc", "gps",
                                  "sensors", "camera", "microphone", NULL};
        int i = 0;
        while (features[i] && strcmp(features[i], argv[2])) i++;
        if (!features[i]) usage(stderr);
        snprintf(request, sizeof(request), "request %s\n", features[i]);
    } else if (argc != 2 || strcmp(argv[1], "status")) usage(stderr);
    int sock = connect_host("SHELLCASE_ACCESS_SOCKET");
    write_all(sock, request, strlen(request));
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, REPLY);
    return 0;
}
