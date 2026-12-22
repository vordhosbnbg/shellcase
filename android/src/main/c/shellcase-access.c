// Read-only overview. Activation and revocation stay on the phone.
#define COMMAND "shellcase-access"
#include "bridge.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-access status\n"
                 "Show Android permissions and current Shellcase sharing as JSON.\n"
                 "Use shellcase-open access to request the dashboard on the phone.\n");
    exit(out == stdout ? 0 : 2);
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "-h") || !strcmp(argv[1], "--help"))) usage(stdout);
    if (argc != 2 || strcmp(argv[1], "status")) usage(stderr);
    int sock = connect_host("SHELLCASE_ACCESS_SOCKET");
    write_all(sock, "status\n", 7);
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    stream(sock, REPLY);
    return 0;
}
