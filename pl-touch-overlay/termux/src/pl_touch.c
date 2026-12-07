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
#include <sys/mman.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>
#include <dirent.h>
#include <poll.h>
#include <pthread.h>

static int ufd = -1;
static int max_x = 539, max_y = 959, hold_us = 0, interval_is_us = 0;
static int64_t start_at_ns = 0;
static volatile sig_atomic_t running = 1;
static int64_t total_late_ns = 0, max_late_ns = 0;
static int timing_samples = 0;
static int64_t min_gap_ns = INT64_MAX, max_gap_ns = 0, total_gap_ns = 0;
static int gap_samples = 0;

typedef struct {
    int64_t downs, ups, gap_sum, gap_min, gap_max;
    int64_t hold_sum, hold_min, hold_max, active_down, previous_down;
} evdev_stats_t;

static evdev_stats_t evstats = {.gap_min = INT64_MAX, .hold_min = INT64_MAX};
static volatile sig_atomic_t evdev_running = 0;
static pthread_t evdev_thread;
static int evdev_fd = -1;
static int evdev_thread_started = 0;
static int evdev_monotonic_clock = 0;
static int64_t evdev_expected_first_ns = 0, evdev_first_down_ns = 0;

static int64_t input_event_ns(const struct input_event *e) {
    return (int64_t)e->time.tv_sec * 1000000000LL +
           (int64_t)e->time.tv_usec * 1000LL;
}

static void *evdev_reader(void *unused) {
    (void)unused;
    struct pollfd pfd = {.fd = evdev_fd, .events = POLLIN};
    while (evdev_running) {
        int ready = poll(&pfd, 1, 100);
        if (ready <= 0) continue;
        struct input_event events[32];
        ssize_t bytes;
        while ((bytes = read(evdev_fd, events, sizeof(events))) > 0) {
            size_t n = (size_t)bytes / sizeof(struct input_event);
            for (size_t i = 0; i < n; i++) {
                struct input_event *e = &events[i];
                if (e->type != EV_KEY || e->code != BTN_TOUCH) continue;
                int64_t ts = input_event_ns(e);
                if (e->value == 1) {
                    if (evstats.downs == 0) evdev_first_down_ns = ts;
                    evstats.downs++;
                    if (evstats.previous_down) {
                        int64_t gap = ts - evstats.previous_down;
                        if (gap < evstats.gap_min) evstats.gap_min = gap;
                        if (gap > evstats.gap_max) evstats.gap_max = gap;
                        evstats.gap_sum += gap;
                    }
                    evstats.previous_down = ts;
                    evstats.active_down = ts;
                } else if (e->value == 0) {
                    evstats.ups++;
                    if (evstats.active_down) {
                        int64_t hold = ts - evstats.active_down;
                        if (hold < evstats.hold_min) evstats.hold_min = hold;
                        if (hold > evstats.hold_max) evstats.hold_max = hold;
                        evstats.hold_sum += hold;
                        evstats.active_down = 0;
                    }
                }
            }
        }
    }
    return NULL;
}

static int start_evdev_monitor(void) {
    for (int attempt = 0; attempt < 50 && evdev_fd < 0; attempt++) {
        DIR *dir = opendir("/dev/input");
        if (!dir) return -1;
        struct dirent *entry;
        while ((entry = readdir(dir)) != NULL) {
            if (strncmp(entry->d_name, "event", 5) != 0) continue;
            char path[128], name[256] = {0};
            snprintf(path, sizeof(path), "/dev/input/%s", entry->d_name);
            int fd = open(path, O_RDONLY | O_NONBLOCK);
            if (fd < 0) continue;
            if (ioctl(fd, EVIOCGNAME(sizeof(name)), name) >= 0 &&
                strcmp(name, "PL Virtual Touch") == 0) {
                evdev_fd = fd;
                break;
            }
            close(fd);
        }
        closedir(dir);
        if (evdev_fd < 0) usleep(10000);
    }
    if (evdev_fd < 0) return -1;
#ifdef EVIOCSCLOCKID
    int clock_id = CLOCK_MONOTONIC;
    evdev_monotonic_clock = ioctl(evdev_fd, EVIOCSCLOCKID, &clock_id) == 0;
#endif
    evdev_running = 1;
    int rc = pthread_create(&evdev_thread, NULL, evdev_reader, NULL);
    if (rc != 0) {
        evdev_running = 0;
        close(evdev_fd);
        evdev_fd = -1;
        return -1;
    }
    evdev_thread_started = 1;
    return 0;
}

static void stop_evdev_monitor(void) {
    if (evdev_thread_started) {
        evdev_running = 0;
        pthread_join(evdev_thread, NULL);
        evdev_thread_started = 0;
    }
    if (evdev_fd >= 0) {
        close(evdev_fd);
        evdev_fd = -1;
    }
    if (evstats.downs > 1) {
        printf("EVDEV_CLOCK=%s EVDEV_DOWN=%lld EVDEV_UP=%lld EVDEV_FIRST_LATE_US=%lld EVDEV_GAP_AVG_US=%lld EVDEV_GAP_MIN_US=%lld EVDEV_GAP_MAX_US=%lld EVDEV_HOLD_AVG_US=%lld EVDEV_HOLD_MIN_US=%lld EVDEV_HOLD_MAX_US=%lld\n",
            evdev_monotonic_clock ? "MONOTONIC" : "KERNEL_DEFAULT",
            (long long)evstats.downs, (long long)evstats.ups,
            (long long)(evdev_monotonic_clock && evdev_first_down_ns && evdev_expected_first_ns ? (evdev_first_down_ns - evdev_expected_first_ns) / 1000LL : -1LL),
            (long long)(evstats.gap_sum / (evstats.downs - 1) / 1000LL),
            (long long)(evstats.gap_min / 1000LL),
            (long long)(evstats.gap_max / 1000LL),
            (long long)(evstats.ups ? evstats.hold_sum / evstats.ups / 1000LL : 0),
            (long long)(evstats.hold_min == INT64_MAX ? 0 : evstats.hold_min / 1000LL),
            (long long)(evstats.hold_max / 1000LL));
    } else {
        printf("EVDEV_MONITOR=NO_DATA DOWN=%lld UP=%lld\n",
            (long long)evstats.downs, (long long)evstats.ups);
    }
    fflush(stdout);
}


static void stop_now(int sig) { (void)sig; running = 0; }

static int64_t monotonic_ns(void) {
    struct timespec t;
    if (clock_gettime(CLOCK_MONOTONIC, &t)) return 0;
    return (int64_t)t.tv_sec * 1000000000LL + t.tv_nsec;
}

static int wait_until_ns(int64_t deadline) {
    if (deadline <= 0) return 0;
    const int64_t spin_ns = 2000000LL;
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

static int write_events(const struct input_event *events, size_t count) {
    const char *p = (const char *)events;
    size_t left = count * sizeof(*events);
    while (left && running) {
        ssize_t n = write(ufd, p, left);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
        p += n;
        left -= (size_t)n;
    }
    return left == 0 ? 0 : -1;
}

static int tap(int x, int y, int64_t *down_written_ns, int64_t *up_written_ns) {
    if (x < 0 || y < 0 || x > max_x || y > max_y) {
        fprintf(stderr, "مختصات خارج از محدوده است (x: 0-%d, y: 0-%d)\\n", max_x, max_y);
        return -1;
    }

    struct input_event down_events[5] = {
        {.type=EV_ABS, .code=ABS_X, .value=x},
        {.type=EV_ABS, .code=ABS_Y, .value=y},
        {.type=EV_KEY, .code=BTN_TOOL_FINGER, .value=1},
        {.type=EV_KEY, .code=BTN_TOUCH, .value=1},
        {.type=EV_SYN, .code=SYN_REPORT, .value=0}
    };
    struct input_event up_events[3] = {
        {.type=EV_KEY, .code=BTN_TOUCH, .value=0},
        {.type=EV_KEY, .code=BTN_TOOL_FINGER, .value=0},
        {.type=EV_SYN, .code=SYN_REPORT, .value=0}
    };

    if (down_written_ns) *down_written_ns = monotonic_ns();
    if (write_events(down_events, 5)) return -1;
    if (hold_us > 0 && wait_until_ns(monotonic_ns() + (int64_t)hold_us * 1000LL))
        return -1;
    int result = write_events(up_events, 3);
    if (!result && up_written_ns) *up_written_ns = monotonic_ns();
    return result;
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
        ioctl(ufd, UI_SET_ABSBIT, ABS_Y) < 0) {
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
         "--hold-us مدت DOWN تا UP را برحسب میکروثانیه تنظیم می‌کند (پیش‌فرض صفر).\n"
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
    if (max_x < 1 || max_y < 1 || hold_us < 0 || hold_us > 100000) {
        fputs("ابعاد یا زمان لمس نامعتبر است\n", stderr); return 2;
    }
    int slack_result = prctl(PR_SET_TIMERSLACK, 1UL, 0, 0, 0);
    int slack_error = slack_result == 0 ? 0 : errno;
    int lock_result = mlockall(MCL_CURRENT | MCL_FUTURE);
    int lock_error = lock_result == 0 ? 0 : errno;
    struct sched_param scheduling = { .sched_priority = 1 };
    int rt_result = sched_setscheduler(0, SCHED_FIFO, &scheduling);
    int rt_error = rt_result == 0 ? 0 : errno;
    signal(SIGINT, stop_now);
    signal(SIGTERM, stop_now);
    if (create_device()) { destroy_device(); return 1; }
    int evdev_ok = start_evdev_monitor() == 0;
    puts("READY");
    puts(evdev_ok ? "EVDEV_MONITOR=READY" : "EVDEV_MONITOR=UNAVAILABLE");
    if (slack_result == 0) puts("TIMER_SLACK=OK ns=1");
    else printf("TIMER_SLACK=FAIL errno=%d (%s)\\n", slack_error, strerror(slack_error));
    if (lock_result == 0) puts("MLOCKALL=OK");
    else printf("MLOCKALL=FAIL errno=%d (%s)\\n", lock_error, strerror(lock_error));
    if (rt_result == 0) puts("SCHED_FIFO=OK priority=1");
    else printf("SCHED_FIFO=FAIL errno=%d (%s)\\n", rt_error, strerror(rt_error));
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
        evdev_expected_first_ns = first;
        int ok = 1;
        int64_t previous_start_ns = 0, previous_down_ns = 0;
        int64_t down_gap_min = INT64_MAX, down_gap_max = 0, down_gap_total = 0;
        int64_t down_up_total = 0;
        int64_t down_up_min = INT64_MAX, down_up_max = 0;
        for (int k = 0; k < count && running; k++) {
            int64_t deadline = first + (int64_t)k * step_ns;
            if (wait_until_ns(deadline)) {
                if (running) perror("زمان‌بندی لمس");
                ok = 0;
                break;
            }
            int64_t actual_start = monotonic_ns();
            int64_t late = actual_start - deadline;
            if (late > 0) {
                total_late_ns += late;
                if (late > max_late_ns) max_late_ns = late;
                timing_samples++;
            }
            if (k > 0) {
                int64_t gap = actual_start - previous_start_ns;
                if (gap < min_gap_ns) min_gap_ns = gap;
                if (gap > max_gap_ns) max_gap_ns = gap;
                total_gap_ns += gap;
                gap_samples++;
            }
            previous_start_ns = actual_start;
            int64_t down_written_ns = 0, up_written_ns = 0;
            if (tap(x, y, &down_written_ns, &up_written_ns)) {
                perror("ارسال رویداد لمس");
                ok = 0;
                break;
            }
            int64_t down_up_ns = up_written_ns - down_written_ns;
            down_up_total += down_up_ns;
            if (down_up_ns < down_up_min) down_up_min = down_up_ns;
            if (down_up_ns > down_up_max) down_up_max = down_up_ns;
            if (k > 0) {
                int64_t down_gap = down_written_ns - previous_down_ns;
                if (down_gap < down_gap_min) down_gap_min = down_gap;
                if (down_gap > down_gap_max) down_gap_max = down_gap;
                down_gap_total += down_gap;
            }
            previous_down_ns = down_written_ns;
        }
        if (ok) {
            int64_t avg_us = timing_samples ? total_late_ns / timing_samples / 1000LL : 0;
            printf("DONE %d %d %d SEND_LATE_AVG_US=%lld SEND_LATE_MAX_US=%lld GAP_AVG_US=%lld GAP_MIN_US=%lld GAP_MAX_US=%lld DOWN_GAP_AVG_US=%lld DOWN_GAP_MIN_US=%lld DOWN_GAP_MAX_US=%lld DOWN_UP_AVG_US=%lld\\n",
                   x, y, count, (long long)avg_us, (long long)(max_late_ns / 1000LL),
                   (long long)(gap_samples ? total_gap_ns / gap_samples / 1000LL : 0),
                   (long long)(gap_samples ? min_gap_ns / 1000LL : 0),
                   (long long)(max_gap_ns / 1000LL),
                   (long long)(count > 1 ? down_gap_total / (count - 1) / 1000LL : 0),
                   (long long)(count > 1 ? down_gap_min / 1000LL : 0),
                   (long long)(down_gap_max / 1000LL),
                   (long long)(count ? down_up_total / count / 1000LL : 0));
            printf("WRITE_PAIR_MIN_US=%lld WRITE_PAIR_MAX_US=%lld\\n",
                   (long long)(down_up_min == INT64_MAX ? 0 : down_up_min / 1000LL),
                   (long long)(down_up_max / 1000LL));
            fflush(stdout);
        }
        if (!ok) { destroy_device(); return 1; }
        if (one_shot) break;
        start_at_ns = 0;
    }
    if (running) usleep(50000);
    stop_evdev_monitor();
    destroy_device();
    return 0;
}
