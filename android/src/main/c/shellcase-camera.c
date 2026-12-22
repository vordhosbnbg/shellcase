// Camera2 stills from the camera shared on the phone.
#define COMMAND "shellcase-camera"
#include "bridge.h"
#include <arpa/inet.h>

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-camera list | status | info CAMERA\n"
                 "       shellcase-camera capture CAMERA [--format jpeg|dng] [--size WIDTHxHEIGHT]\n"
                 "           [--zoom RATIO] [--iso ISO --exposure-ms MS] [--focus DIOPTERS]\n"
                 "           [--wb auto|daylight|cloudy|shade|incandescent|fluorescent]\n"
                 "Choose a camera and start sharing in Access > Camera. Use shellcase-open camera to request it.\n"
                 "Redirect binary output to a file or pipe. The phone sets the default format and size.\n");
    exit(out == stdout ? 0 : 2);
}

static int decimal(const char *s, int fraction) {
    if (!*s || *s == '.' || s[strlen(s)-1] == '.') return 0;
    for (; *s; ++s) {
        if (*s == '.' && fraction) fraction = 0;
        else if (*s < '0' || *s > '9') return 0;
    }
    return 1;
}

// Exact byte count makes interrupted images fail even when the bridge closes cleanly.
static void photo(int sock) {
    uint32_t size;
    if (recv(sock, &size, sizeof(size), MSG_WAITALL) != sizeof(size) || !size)
        fail("No photo received.");
    size = ntohl(size);
    char buf[32768];
    while (size) {
        ssize_t n = read(sock, buf, size < sizeof(buf) ? size : sizeof(buf));
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) fail("Incomplete photo. Discard partial output.");
        write_all(STDOUT_FILENO, buf, n);
        size -= (uint32_t)n;
    }
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "-h") || !strcmp(argv[1], "--help"))) usage(stdout);
    if (argc < 2) usage(stderr);
    const char *op = argv[1];
    int capture = !strcmp(op, "capture");
    char request[256];
    if (!strcmp(op, "list") || !strcmp(op, "status")) {
        if (argc != 2) usage(stderr);
        snprintf(request, sizeof(request), "%s\n", op);
    } else {
        if (!capture && (strcmp(op, "info") || argc != 3)) usage(stderr);
        if (argc < 3 || !*argv[2] || strlen(argv[2]) > 32 ||
            strspn(argv[2], "abcdefghijklmnopqrstuvwxyz0123456789-") != strlen(argv[2])) usage(stderr);
        const char *keys[] = {"--format", "--size", "--zoom", "--iso", "--exposure-ms", "--focus", "--wb"};
        const char *args[7] = {0};
        for (int i = 3; i < argc; i += 2) {
            if (i + 1 == argc) usage(stderr);
            int k = 0;
            while (k < 7 && strcmp(keys[k], argv[i])) k++;
            const char *s = argv[i+1];
            if (k == 7 || args[k] || !*s || strlen(s) > 20) usage(stderr);
            if (k == 0 && strcmp(s, "jpeg") && strcmp(s, "dng")) usage(stderr);
            if (k == 1) {
                size_t w = strspn(s, "0123456789");
                if (!w || s[w] != 'x' || !decimal(s+w+1, 0) || *s == '0' || s[w+1] == '0') usage(stderr);
            }
            if (k >= 2 && k <= 5 && (!decimal(s, k != 3) || (k != 5 && strtod(s, NULL) <= 0))) usage(stderr);
            if (k == 6 && strspn(s, "abcdefghijklmnopqrstuvwxyz") != strlen(s)) usage(stderr);
            args[k] = s;
        }
        if (!!args[3] != !!args[4]) usage(stderr);
        if (!capture) snprintf(request, sizeof(request), "info %s\n", argv[2]);
        else {
            if (isatty(STDOUT_FILENO)) fail("Redirect photo output to a file or pipe.");
            for (int k = 0; k < 7; ++k) if (!args[k]) args[k] = "-";
            snprintf(request, sizeof(request), "capture %s %s %s %s %s %s %s %s\n", argv[2],
                     args[0], args[1], args[2], args[3], args[4], args[5], args[6]);
        }
    }
    int sock = connect_host("SHELLCASE_CAMERA_SOCKET");
    write_all(sock, request, strlen(request));
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    if (capture) photo(sock);
    else stream(sock, REPLY);
    return 0;
}
