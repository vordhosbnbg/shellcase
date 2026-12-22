// Request an allowlisted Shellcase screen. Never forward a URI or an Android intent.
#define COMMAND "shellcase-open"
#include "bridge.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-open [SCREEN] | --list\n"
                 "Open a Shellcase screen, or request a notification when the app is not in focus.\n"
                 "Defaults to Host. Opening a screen does not grant access or start sharing.\n");
    exit(out == stdout ? 0 : 2);
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "-h") || !strcmp(argv[1], "--help"))) usage(stdout);
    if (argc > 2) usage(stderr);
    const char *target = argc == 1 ? "host" : argv[1];
    if (!strcmp(target, "--list")) target = "list";
    if (!*target || strlen(target) > 24 || strspn(target, "abcdefghijklmnopqrstuvwxyz") != strlen(target))
        usage(stderr);
    int sock = connect_host("SHELLCASE_SCREEN_SOCKET");
    write_all(sock, target, strlen(target));
    write_all(sock, "\n", 1);
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, REPLY);
    return 0;
}
