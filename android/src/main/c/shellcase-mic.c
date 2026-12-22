// Read the microphone grant selected on the phone. No command starts or extends sharing.
#define COMMAND "shellcase-mic"
#include "bridge.h"
#include <arpa/inet.h>

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-mic list | status | info\n"
                 "       shellcase-mic record --duration SEC [--rate HZ] [--channels 1|2]\n"
                 "       shellcase-mic stream [--duration SEC] [--rate HZ] [--channels 1|2]\n"
                 "       shellcase-mic levels [--duration SEC] [--interval MS] [--json]\n"
                 "Select the input, format and sharing in Access > Microphone. Rate and channels\n"
                 "must match the phone. Record writes WAV, stream writes raw signed 16-bit LE PCM.\n"
                 "Duration is 1-3600 seconds. Levels use 100-5000 ms in steps of 100 (default 100).\n"
                 "Stream and levels run until interrupted if no duration is given.\n");
    exit(out == stdout ? 0 : 2);
}

static void receive_exact(int sock, void *buffer, size_t count) {
    char *p = buffer;
    while (count) {
        ssize_t n = read(sock, p, count);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) fail("Microphone stream interrupted. Discard any partial recording.");
        p += n;
        count -= (size_t)n;
    }
}

static void frames(int sock) {
    char data[19200];  // 100 ms of stereo 48 kHz PCM16
    for (;;) {
        uint32_t size;
        receive_exact(sock, &size, sizeof(size));
        size = ntohl(size);
        if (!size) return;
        if (size > sizeof(data)) fail("Oversized microphone frame.");
        receive_exact(sock, data, size);
        write_all(STDOUT_FILENO, data, size);
    }
}

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "-h") || !strcmp(argv[1], "--help"))) usage(stdout);
    if (argc < 2) usage(stderr);
    const char *op = argv[1];
    int record = !strcmp(op, "record"), levels = !strcmp(op, "levels");
    int audio = record || !strcmp(op, "stream");
    int seconds = 0, rate = 0, channels = 0, interval = 0, json = 0;
    char request[96];
    if (!audio && !levels) {
        if (argc != 2 || (strcmp(op, "list") && strcmp(op, "status") && strcmp(op, "info"))) usage(stderr);
        snprintf(request, sizeof(request), "%s\n", op);
    } else {
        for (int i = 2; i < argc; ++i) {
            const char *key = argv[i];
            if (levels && !json && !strcmp(key, "--json")) {
                json = 1;
                continue;
            }
            if (++i >= argc) usage(stderr);
            if (!seconds && !strcmp(key, "--duration")) seconds = number(argv[i], 1, 3600);
            else if (audio && !channels && !strcmp(key, "--channels")) channels = number(argv[i], 1, 2);
            else if (audio && !rate && !strcmp(key, "--rate")) {
                rate = number(argv[i], 8000, 48000);
                if (rate != 8000 && rate != 16000 && rate != 24000 && rate != 32000 &&
                    rate != 44100 && rate != 48000) usage(stderr);
            } else if (levels && !interval && !strcmp(key, "--interval")) {
                interval = number(argv[i], 100, 5000);
                if (interval % 100) usage(stderr);
            } else usage(stderr);
        }
        if (record && !seconds) usage(stderr);
        if (audio && isatty(STDOUT_FILENO)) fail("Redirect audio to a file or pipe.");
        if (levels) snprintf(request, sizeof(request), "levels %d %d %s\n", seconds,
                             interval ? interval : 100, json ? "json" : "text");
        else snprintf(request, sizeof(request), "%s %d %d %d\n", op, seconds, rate, channels);
    }
    int sock = connect_host("SHELLCASE_MIC_SOCKET");
    write_all(sock, request, strlen(request));
    if (response(sock) >= 0) fail("Unexpected descriptor.");
    if (audio || levels) frames(sock);
    else stream(sock, REPLY);
    return 0;
}
