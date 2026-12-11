#define _XOPEN_SOURCE 600
#include <jni.h>
#include <android/log.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

#define LOG_TAG "OpenMausPTY"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static char **jstring_array_to_c(JNIEnv *env, jobjectArray arr) {
    if (!arr) return NULL;
    jsize len = (*env)->GetArrayLength(env, arr);
    char **out = (char **) calloc((size_t) len + 1, sizeof(char *));
    if (!out) return NULL;
    for (jsize i = 0; i < len; i++) {
        jstring s = (jstring) (*env)->GetObjectArrayElement(env, arr, i);
        if (s) {
            const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
            if (utf) {
                out[i] = strdup(utf);
                (*env)->ReleaseStringUTFChars(env, s, utf);
            }
            (*env)->DeleteLocalRef(env, s);
        }
    }
    out[len] = NULL;
    return out;
}

static void free_c_array(char **arr) {
    if (!arr) return;
    for (size_t i = 0; arr[i] != NULL; i++) {
        free(arr[i]);
    }
    free(arr);
}

static int create_subprocess(
        const char *cmd,
        const char *cwd,
        char *const argv[],
        char *const envp[],
        int *out_pid,
        int rows,
        int cols
) {
    int ptm = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    if (ptm < 0) {
        LOGE("open(/dev/ptmx) failed: %s", strerror(errno));
        return -1;
    }

    if (grantpt(ptm) != 0 || unlockpt(ptm) != 0) {
        LOGE("grantpt/unlockpt failed: %s", strerror(errno));
        close(ptm);
        return -1;
    }

    char devname[128];
    if (ptsname_r(ptm, devname, sizeof(devname)) != 0) {
        LOGE("ptsname_r failed: %s", strerror(errno));
        close(ptm);
        return -1;
    }

    struct termios tios;
    if (tcgetattr(ptm, &tios) == 0) {
        tios.c_iflag |= IUTF8;
        tios.c_iflag &= ~(IXON | IXOFF);
        tcsetattr(ptm, TCSANOW, &tios);
    }

    struct winsize sz;
    memset(&sz, 0, sizeof(sz));
    sz.ws_row = (unsigned short) (rows > 0 ? rows : 24);
    sz.ws_col = (unsigned short) (cols > 0 ? cols : 80);
    ioctl(ptm, TIOCSWINSZ, &sz);

    pid_t pid = fork();
    if (pid < 0) {
        LOGE("fork failed: %s", strerror(errno));
        close(ptm);
        return -1;
    }

    if (pid > 0) {
        *out_pid = (int) pid;
        return ptm;
    }

    // Child process
    sigset_t signals_to_unblock;
    sigfillset(&signals_to_unblock);
    sigprocmask(SIG_UNBLOCK, &signals_to_unblock, NULL);

    close(ptm);
    setsid();

    int pts = open(devname, O_RDWR);
    if (pts < 0) _exit(127);

    ioctl(pts, TIOCSCTTY, 0);
    dup2(pts, STDIN_FILENO);
    dup2(pts, STDOUT_FILENO);
    dup2(pts, STDERR_FILENO);
    if (pts > STDERR_FILENO) close(pts);

    DIR *self_fd = opendir("/proc/self/fd");
    if (self_fd) {
        int dir_fd = dirfd(self_fd);
        struct dirent *entry;
        while ((entry = readdir(self_fd)) != NULL) {
            int fd = atoi(entry->d_name);
            if (fd > STDERR_FILENO && fd != dir_fd) {
                close(fd);
            }
        }
        closedir(self_fd);
    }

    if (cwd && cwd[0] != '\0') {
        if (chdir(cwd) != 0) {
            // Best-effort fallback to /
            (void) chdir("/");
        }
    }

    if (envp) {
        execve(cmd, argv, envp);
    } else {
        execv(cmd, argv);
    }
    _exit(127);
}

JNIEXPORT jint JNICALL
Java_com_openmausbot_android_shell_PtyNative_createSubprocess(
        JNIEnv *env,
        jclass clazz,
        jstring cmd,
        jstring cwd,
        jobjectArray args,
        jobjectArray envVars,
        jintArray pidOut,
        jint rows,
        jint cols
) {
    (void) clazz;
    const char *c_cmd = (*env)->GetStringUTFChars(env, cmd, NULL);
    const char *c_cwd = cwd ? (*env)->GetStringUTFChars(env, cwd, NULL) : NULL;
    char **c_argv = jstring_array_to_c(env, args);
    char **c_envp = jstring_array_to_c(env, envVars);

    int pid = -1;
    int ptm = create_subprocess(c_cmd, c_cwd, c_argv, c_envp, &pid, rows, cols);

    if (pidOut && (*env)->GetArrayLength(env, pidOut) >= 1) {
        jint jpid = pid;
        (*env)->SetIntArrayRegion(env, pidOut, 0, 1, &jpid);
    }

    free_c_array(c_argv);
    free_c_array(c_envp);
    if (c_cwd) (*env)->ReleaseStringUTFChars(env, cwd, c_cwd);
    (*env)->ReleaseStringUTFChars(env, cmd, c_cmd);
    return ptm;
}

JNIEXPORT void JNICALL
Java_com_openmausbot_android_shell_PtyNative_setPtyWindowSize(
        JNIEnv *env,
        jclass clazz,
        jint fd,
        jint rows,
        jint cols
) {
    (void) env;
    (void) clazz;
    struct winsize sz;
    memset(&sz, 0, sizeof(sz));
    sz.ws_row = (unsigned short) (rows > 0 ? rows : 24);
    sz.ws_col = (unsigned short) (cols > 0 ? cols : 80);
    ioctl(fd, TIOCSWINSZ, &sz);
}

JNIEXPORT jint JNICALL
Java_com_openmausbot_android_shell_PtyNative_waitFor(
        JNIEnv *env,
        jclass clazz,
        jint pid
) {
    (void) env;
    (void) clazz;
    int status = 0;
    if (waitpid(pid, &status, 0) < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return -WTERMSIG(status);
    return 0;
}

JNIEXPORT void JNICALL
Java_com_openmausbot_android_shell_PtyNative_closeFd(
        JNIEnv *env,
        jclass clazz,
        jint fd
) {
    (void) env;
    (void) clazz;
    if (fd >= 0) close(fd);
}

JNIEXPORT void JNICALL
Java_com_openmausbot_android_shell_PtyNative_killProcess(
        JNIEnv *env,
        jclass clazz,
        jint pid,
        jint signal
) {
    (void) env;
    (void) clazz;
    if (pid > 0) {
        kill(-pid, signal);
        kill(pid, signal);
    }
}
