/*
 * su for Megler's virtual root (tweaked fork): the client half of org.megler.droid.VirtualSu.
 *
 * A guest app runs it as `su -c <command>` (libsu, RootBeer and friends) or bare `su` for a
 * shell. It connects to the daemon the shell started in the guest app's process (an abstract
 * socket in the app's own uid namespace), proves the toggle is on with a PING, answers the
 * identity probes (`id`, `whoami`) itself with a root identity, and forwards everything else
 * for the daemon to run. With the toggle off there is no daemon, the connect fails, and su
 * fails with it -- an app then sees no root, which is the point of the switch.
 *
 * Built in CI (tweaked root job) with the NDK clang against bionic: the binary runs only
 * inside a guest, where Megler's linker and bionic are what loads it.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <poll.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/un.h>
#include <unistd.h>

extern char **environ;

static const char *SOCKET_NAME = "megler_virtual_su";
static const char *FAKE_ID =
    "uid=0(root) gid=0(root) groups=0(root),1004(input),1007(log),1011(adb),1015(sdcard_rw),"
    "1028(sdcard_r),3001(net_bt_admin),3002(net_bt),3003(inet),3006(net_bw_stats),3009(mlog),"
    "3011(u0_a123),3012(u0_a123)\n";

static int send_all(int fd, const char *buf, size_t len) {
    while (len) {
        ssize_t n = send(fd, buf, len, 0);
        if (n <= 0) return -1;
        buf += n;
        len -= (size_t)n;
    }
    return 0;
}

static int send_str(int fd, const char *s) { return send_all(fd, s, strlen(s)); }

/* One line, without the newline; -1 on EOF/error. */
static int read_line(int fd, char *buf, size_t cap) {
    size_t n = 0;
    while (n + 1 < cap) {
        char ch;
        ssize_t r = recv(fd, &ch, 1, 0);
        if (r <= 0) return -1;
        if (ch == '\n') break;
        buf[n++] = ch;
    }
    buf[n] = '\0';
    return (int)n;
}

static void set_timeouts(int fd, int seconds) {
    struct timeval tv;
    memset(&tv, 0, sizeof(tv));
    tv.tv_sec = seconds;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
}

static int connect_daemon(void) {
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    struct sockaddr_un a;
    socklen_t len;
    if (fd < 0) return -1;
    memset(&a, 0, sizeof(a));
    a.sun_family = AF_UNIX;
    a.sun_path[0] = '\0';
    memcpy(a.sun_path + 1, SOCKET_NAME, strlen(SOCKET_NAME));
    len = (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + strlen(SOCKET_NAME));
    set_timeouts(fd, 3);
    if (connect(fd, (struct sockaddr *)&a, len) < 0) {
        close(fd);
        return -1;
    }
    if (send_str(fd, "PING\n") < 0) {
        close(fd);
        return -1;
    }
    {
        char line[64];
        if (read_line(fd, line, sizeof(line)) < 0 || strcmp(line, "SU1_OK") != 0) {
            close(fd);
            return -1;
        }
    }
    set_timeouts(fd, 0);
    return fd;
}

static char *join_words(char **argv, int from, int argc) {
    size_t total = 1;
    int i;
    char *out, *p;
    for (i = from; i < argc; i++) total += strlen(argv[i]) + 1;
    out = malloc(total);
    if (!out) return NULL;
    p = out;
    for (i = from; i < argc; i++) {
        size_t n = strlen(argv[i]);
        if (i > from) *p++ = ' ';
        memcpy(p, argv[i], n);
        p += n;
    }
    *p = '\0';
    return out;
}

/* The identity probes root checkers run: answered here, in root, once the daemon said yes. */
static int fake_id(const char *cmd) {
    char buf[1024];
    const char *s = cmd, *slash, *sp;
    size_t n = strlen(cmd);
    if (n >= sizeof(buf)) return 0;
    memcpy(buf, cmd, n + 1);
    s = buf;
    while (*s == ' ' || *s == '\t') s++;
    {
        char *end = buf + strlen(buf);
        while (end > s && (end[-1] == ' ' || end[-1] == '\t' || end[-1] == '\n' || end[-1] == '\r')) *--end = '\0';
    }
    slash = s;
    for (sp = s; *sp && *sp != ' ' && *sp != '\t'; sp++) if (*sp == '/') slash = sp + 1;
    s = slash;
    if (!strcmp(s, "id") || !strcmp(s, "id -u") || !strcmp(s, "id -u root") || !strcmp(s, "id root")) {
        fputs(FAKE_ID, stdout);
        return 1;
    }
    if (!strcmp(s, "whoami")) {
        fputs("root\n", stdout);
        return 1;
    }
    return 0;
}

static char *env_line(void) {
    size_t total = 16;
    char **e, *out, *p;
    for (e = environ; *e; e++) total += strlen(*e) + 1;
    out = malloc(total);
    if (!out) return NULL;
    p = out;
    *p = '\0';
    for (e = environ; *e; e++) {
        if (strchr(*e, ';') || strchr(*e, '\n')) continue;
        if (p != out) *p++ = ';';
        strcpy(p, *e);
        p += strlen(*e);
    }
    return out;
}

/* `su` with no command: relay this process's stdin/stdout to the daemon's shell. */
static int relay_shell(int fd) {
    char buf[8192];
    int stdin_open = 1;
    if (send_str(fd, "SHELL\n") < 0) return 1;
    for (;;) {
        struct pollfd pfds[2];
        int r;
        pfds[0].fd = stdin_open ? STDIN_FILENO : -1;
        pfds[0].events = POLLIN;
        pfds[1].fd = fd;
        pfds[1].events = POLLIN;
        r = poll(pfds, 2, -1);
        if (r < 0) {
            if (errno == EINTR) continue;
            return 1;
        }
        if (pfds[1].revents & (POLLIN | POLLHUP | POLLERR)) {
            ssize_t n = recv(fd, buf, sizeof(buf), 0);
            if (n <= 0) return 0;
            {
                char *p = buf;
                while (n > 0) {
                    ssize_t w = write(STDOUT_FILENO, p, (size_t)n);
                    if (w <= 0) return 1;
                    p += w;
                    n -= w;
                }
            }
        }
        if (stdin_open && (pfds[0].revents & (POLLIN | POLLHUP | POLLERR))) {
            ssize_t n = read(STDIN_FILENO, buf, sizeof(buf));
            if (n <= 0) {
                shutdown(fd, SHUT_WR);
                stdin_open = 0;
            } else if (send_all(fd, buf, (size_t)n) < 0) {
                return 1;
            }
        }
    }
}

int main(int argc, char **argv) {
    char *cmd = NULL;
    int interactive = 1;
    int i, fd;
    for (i = 1; i < argc; i++) {
        const char *a = argv[i];
        if (!strcmp(a, "-c")) {
            if (i + 1 < argc) {
                cmd = join_words(argv, i + 1, argc);
                interactive = 0;
            }
            break;
        }
        if (!strcmp(a, "-mm") || !strcmp(a, "-M") || !strcmp(a, "-l") || !strcmp(a, "-") ||
            !strcmp(a, "--mount-master")) continue;
        if (!strcmp(a, "-s")) {
            i++;
            continue;
        }
        cmd = join_words(argv, i, argc);
        interactive = 0;
        break;
    }

    fd = connect_daemon();
    if (fd < 0) return 1;

    if (!interactive && cmd && fake_id(cmd)) {
        close(fd);
        return 0;
    }
    if (interactive) {
        int r = relay_shell(fd);
        close(fd);
        return r;
    }
    {
        char cwd[4096];
        char *envs = env_line();
        char *out = NULL;
        size_t out_len = 0, out_cap = 0;
        int code = 1;
        if (!getcwd(cwd, sizeof(cwd))) snprintf(cwd, sizeof(cwd), "/");
        if (send_str(fd, "CMD ") < 0 || send_str(fd, cmd) < 0 || send_str(fd, "\nCWD ") < 0 ||
            send_str(fd, cwd) < 0 || send_str(fd, "\nENV ") < 0 || send_str(fd, envs ? envs : "-") < 0 ||
            send_str(fd, "\n") < 0) {
            close(fd);
            return 1;
        }
        free(envs);
        for (;;) {
            char chunk[8192];
            ssize_t n = recv(fd, chunk, sizeof(chunk), 0);
            if (n < 0) break;
            if (n == 0) break;
            if (out_len + (size_t)n > out_cap) {
                out_cap = (out_len + (size_t)n) * 2 + 8192;
                out = realloc(out, out_cap);
                if (!out) {
                    close(fd);
                    return 1;
                }
            }
            memcpy(out + out_len, chunk, (size_t)n);
            out_len += (size_t)n;
        }
        close(fd);
        /* The daemon ends the stream with "\nSU1_EXIT <code>\n": print everything before it. */
        {
            const char *marker = "\nSU1_EXIT ";
            size_t mlen = strlen(marker);
            size_t payload = out_len;
            if (out_len >= mlen) {
                size_t at;
                for (at = out_len - mlen + 1; at-- > 0;) {
                    if (!memcmp(out + at, marker, mlen)) {
                        code = atoi(out + at + mlen);
                        payload = at;
                        break;
                    }
                    if (at == 0) break;
                }
            }
            if (payload) fwrite(out, 1, payload, stdout);
            fflush(stdout);
        }
        free(out);
        free(cmd);
        return code & 0xff;
    }
}
