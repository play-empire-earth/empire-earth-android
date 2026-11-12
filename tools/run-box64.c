/* /opt/ee/run-box64: start Box64 with the glibc it was built against.
 * Box64 re-executes itself, by argv0, for every x86 program Wine starts, so argv0 must be this launcher.
 * Built static by tools/build_packs.py (aarch64-linux-gnu-gcc). */
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

int main(int argc, char **argv) {
    char **args = calloc((size_t)argc + 6, sizeof(char *));
    if (!args) return 120;
    args[0] = "/opt/ee/lib/ld-linux-aarch64.so.1";
    args[1] = "--library-path";
    args[2] = "/opt/ee/lib:/usr/lib/aarch64-linux-gnu:/lib/aarch64-linux-gnu";
    args[3] = "--argv0";
    args[4] = "/opt/ee/run-box64";
    args[5] = "/opt/ee/box64";
    for (int i = 1; i < argc; i++) args[5 + i] = argv[i];
    execv(args[0], args);
    perror("run-box64: execv");
    return 121;
}
