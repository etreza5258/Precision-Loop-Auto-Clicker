#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <signal.h>
#include <sched.h>
#include <sys/prctl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

static int ufd = -1;
static int max_x = 539, max_y = 959, hold_us = 100, interval_is_us = 0;
static int64_t start_at_ns = 0;
static volatile sig_atomic_t running = 1;
static int64_t total_late_ns = 0, max_late_ns = 0;
static int timing_samples = 0;

static void stop_now(int sig) { (void)sig; running = 0; }

static int64_t monotonic_ns(void) {
    struct timespec t;
    if (clock_gettime(CLOCK_MONOTONIC, &t)) return 0;
    return (int64_t)t.tv_sec * 1000000000LL + t.tv_nsec;
}

static int wait_until_ns(int64_t deadline) {
    if (deadline <= 0) return 0;
    const int64_t spin_ns = 5000000LL;
    int64_t sleep_deadline = deadline - spin_ns;
    if (sleep_deadline > monotonic_ns()) {
        struct timespec t = {
            (time_t)(sleep_deadline / 1000000000LL),
            (long)(sleep_deadline % 1000000000LL)
        };
        int r;
        do { r = clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &t, NULL); }
        while (r == EINTR && running);
        if (r && r != EINTR) return -1;
    }
    while (running && monotonic_ns() < deadline) {}
    return running ? 0 : -1;
}

static int emit(int type, int code, int value) {
    struct input_event ev;
    memset(&ev, 0, sizeof(ev));
    gettimeofday(&ev.time, NULL);
    ev.type = type; ev.code = code; ev.value = value;
    ssize_t n = write(ufd, &ev, sizeof(ev));
    return n == (ssize_t)sizeof(ev) ? 0 : -1;
}

static int sync_event(void) { return emit(EV_SYN, SYN_REPORT, 0); }

static int tap(int x, int y) {
    if (x < 0 || y < 0 || x > max_x || y > max_y) {
        fprintf(stderr, "مختصات خارج از محدوده است (x: 0-%d, y: 0-%d)\n", max_x, max_y);
        return -1;
    }
    if (emit(EV_KEY, BTN_TOUCH, 1) || emit(EV_KEY, BTN_TOOL_FINGER, 1) ||
        emit(EV_ABS, ABS_X, x) || emit(EV_ABS, ABS_Y, y) ||
        emit(EV_ABS, ABS_MT_SLOT, 0) ||
        emit(EV_ABS, ABS_MT_TRACKING_ID, 1) ||
        emit(EV_ABS, ABS_MT_POSITION_X, x) ||
        emit(EV_ABS, ABS_MT_POSITION_Y, y) ||
        emit(EV_ABS, ABS_MT_TOUCH_MAJOR, 5) || emit(EV_ABS, ABS_MT_PRESSURE, 30) || sync_event()) return -1;
    if (hold_us > 0) {
        int64_t release_at = monotonic_ns() + (int64_t)hold_us * 1000LL;
        while (running && monotonic_ns() < release_at) {}
    }
    if (emit(EV_ABS, ABS_MT_PRESSURE, 0) || emit(EV_ABS, ABS_MT_TOUCH_MAJOR, 0) ||
        emit(EV_ABS, ABS_MT_TRACKING_ID, -1) || emit(EV_KEY, BTN_TOUCH, 0) ||
        emit(EV_KEY, BTN_TOOL_FINGER, 0) || sync_event()) return -1;
    return 0;
}

static int create_device(void) {
    ufd = open("/dev/uinput", O_WRONLY);
    if (ufd < 0) { perror("open /dev/uinput"); return -1; }
    if (ioctl(ufd, UI_SET_EVBIT, EV_SYN) < 0 ||
        ioctl(ufd, UI_SET_EVBIT, EV_KEY) < 0 ||
        ioctl(ufd, UI_SET_KEYBIT, BTN_TOUCH) < 0 ||
        ioctl(ufd, UI_SET_KEYBIT, BTN_TOOL_FINGER) < 0 ||
        ioctl(ufd, UI_SET_EVBIT, EV_ABS) < 0 ||
        ioctl(ufd, UI_SET_ABSBIT, ABS_X) < 0 ||
        ioctl(ufd, UI_SET_ABSBIT, ABS_Y) < 0 ||
        ioctl(ufd, UI_SET_ABSBIT, ABS_MT_SLOT) < 0 ||
        ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID) < 0 ||
        ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_X) < 0 ||
        ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_Y) < 0 ||
        ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TOUCH_MAJOR) < 0 ||
        ioctl(ufd, UI_SET_ABSBIT, ABS_MT_PRESSURE) < 0) {
        perror("configure uinput"); return -1;
    }
#ifdef UI_SET_PROPBIT
    if (ioctl(ufd, UI_SET_PROPBIT, INPUT_PROP_DIRECT) < 0) {
        perror("set direct touchscreen property"); return -1;
    }
#endif
    struct uinput_user_dev dev;
    memset(&dev, 0, sizeof(dev));
    snprintf(dev.name, UINPUT_MAX_NAME_SIZE, "PL Virtual Touch");
    dev.id.bustype = BUS_VIRTUAL;
    dev.id.vendor = 0x1209;
    dev.id.product = 0x504c;
    dev.id.version = 1;
    dev.absmin[ABS_X] = 0; dev.absmax[ABS_X] = max_x;
    dev.absmin[ABS_Y] = 0; dev.absmax[ABS_Y] = max_y;
    dev.absmin[ABS_MT_SLOT] = 0; dev.absmax[ABS_MT_SLOT] = 0;
    dev.absmin[ABS_MT_TRACKING_ID] = 0; dev.absmax[ABS_MT_TRACKING_ID] = 65535;
    dev.absmin[ABS_MT_POSITION_X] = 0; dev.absmax[ABS_MT_POSITION_X] = max_x;
    dev.absmin[ABS_MT_POSITION_Y] = 0; dev.absmax[ABS_MT_POSITION_Y] = max_y;
    dev.absmin[ABS_MT_TOUCH_MAJOR] = 0; dev.absmax[ABS_MT_TOUCH_MAJOR] = 10;
    dev.absmin[ABS_MT_PRESSURE] = 0; dev.absmax[ABS_MT_PRESSURE] = 255;
    if (write(ufd, &dev, sizeof(dev)) != (ssize_t)sizeof(dev)) {
        perror("write uinput device"); return -1;
    }
    if (ioctl(ufd, UI_DEV_CREATE) < 0) { perror("UI_DEV_CREATE"); return -1; }
    usleep(250000);
    return 0;
}

static void destroy_device(void) {
    if (ufd >= 0) {
        (void)ioctl(ufd, UI_DEV_DESTROY);
        close(ufd); ufd = -1;
    }
}

static void help(void) {
    puts("ورودی: X Y [COUNT] [INTERVAL]\n"
         "با --interval-us فاصله برحسب میکروثانیه است؛ در غیر این صورت میلی‌ثانیه.\n"
         "گزینه --start-at-ns زمان شروع مطلق CLOCK_MONOTONIC است.");
}

int main(int argc, char **argv) {
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--width") && i + 1 < argc) max_x = atoi(argv[++i]) - 1;
        else if (!strcmp(argv[i], "--height") && i + 1 < argc) max_y = atoi(argv[++i]) - 1;
        else if (!strcmp(argv[i], "--hold-ms") && i + 1 < argc) hold_us = atoi(argv[++i]) * 1000;
        else if (!strcmp(argv[i], "--hold-us") && i + 1 < argc) hold_us = atoi(argv[++i]);
        else if (!strcmp(argv[i], "--start-at-ns") && i + 1 < argc) start_at_ns = strtoll(argv[++i], NULL, 10);
        else if (!strcmp(argv[i], "--interval-us")) interval_is_us = 1;
        else { fprintf(stderr, "گزینه نامعتبر: %s\n", argv[i]); return 2; }
    }
    if (hold_us > 100) hold_us = 100;
    if (max_x < 1 || max_y < 1 || hold_us < 0 || hold_us > 100) {
        fputs("ابعاد یا زمان لمس نامعتبر است\n", stderr); return 2;
    }
    (void)prctl(PR_SET_TIMERSLACK, 1UL, 0, 0, 0);
    struct sched_param scheduling = { .sched_priority = 1 };
    (void)sched_setscheduler(0, SCHED_FIFO, &scheduling);
    signal(SIGINT, stop_now);
    signal(SIGTERM, stop_now);
    if (create_device()) { destroy_device(); return 1; }
    puts("READY");
    fflush(stdout);

    char line[256];
    while (running && fgets(line, sizeof(line), stdin)) {
        if (!strncmp(line, "quit", 4) || !strncmp(line, "exit", 4)) break;
        if (!strncmp(line, "help", 4)) { help(); continue; }
        int one_shot = !strncmp(line, "AT ", 3);
        int x, y, count = 1, interval = 0;
        int64_t command_deadline = 0;
        int fields;
        if (!strncmp(line, "AT ", 3)) {
            long long parsed_deadline = 0;
            fields = sscanf(line, "AT %lld %d %d %d %d",
                &parsed_deadline, &x, &y, &count, &interval);
            command_deadline = (int64_t)parsed_deadline;
        } else {
            fields = sscanf(line, "%d %d %d %d", &x, &y, &count, &interval);
        }
        if (fields < 2 || (!strncmp(line, "AT ", 3) && fields != 5)) {
            puts("فرمت: X Y [COUNT] [INTERVAL] یا AT NS X Y COUNT INTERVAL");
            continue;
        }
        if (count < 1 || count > 10000 || interval < 0 || interval > 60000000) {
            puts("تعداد یا فاصله نامعتبر است"); continue;
        }
        int64_t step_ns = (int64_t)interval * (interval_is_us ? 1000LL : 1000000LL);
        int64_t first = command_deadline ? command_deadline : (start_at_ns ? start_at_ns : monotonic_ns());
        int ok = 1;
        for (int k = 0; k < count && running; k++) {
            int64_t deadline = first + (int64_t)k * step_ns;
            if (wait_until_ns(deadline)) {
                if (running) perror("زمان‌بندی لمس");
                ok = 0;
                break;
            }
            int64_t late = monotonic_ns() - deadline;
            if (late > 0) {
                total_late_ns += late;
                if (late > max_late_ns) max_late_ns = late;
                timing_samples++;
            }
            if (tap(x, y)) {
                perror("ارسال رویداد لمس");
                ok = 0;
                break;
            }
        }
        if (ok) {
            int64_t avg_us = timing_samples ? total_late_ns / timing_samples / 1000LL : 0;
            printf("DONE %d %d %d SEND_LATE_AVG_US=%lld SEND_LATE_MAX_US=%lld\n",
                   x, y, count, (long long)avg_us, (long long)(max_late_ns / 1000LL));
            fflush(stdout);
        }
        if (!ok) { destroy_device(); return 1; }
        if (one_shot) break;
        start_at_ns = 0;
    }
    destroy_device();
    return 0;
}
