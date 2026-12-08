#include <jni.h>
#include <cerrno>
#include <fcntl.h>
#include <signal.h>
#include <stdlib.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <unistd.h>
#include <string>
#include <vector>

namespace {
void fail(JNIEnv *env, const char *message) {
    env->ThrowNew(env->FindClass("java/io/IOException"), message);
}

}

// Use byte arrays for paths and environments so filenames with non-BMP
// characters reach POSIX in standard UTF-8, rather than JNI modified UTF-8.
extern "C" JNIEXPORT jlong JNICALL
Java_com_bossleader_python_terminal_Pty_spawn(
        JNIEnv *env, jobject, jbyteArray directory, jobjectArray variables) {
    auto readBytes = [env](jbyteArray array) {
        std::string value(static_cast<size_t>(env->GetArrayLength(array)), '\0');
        env->GetByteArrayRegion(array, 0, static_cast<jsize>(value.size()),
                                 reinterpret_cast<jbyte *>(value.data()));
        return value;
    };
    const auto cwd = readBytes(directory);
    std::vector<std::string> values;
    for (jsize index = 0; index < env->GetArrayLength(variables); ++index) {
        auto value = static_cast<jbyteArray>(env->GetObjectArrayElement(variables, index));
        values.push_back(readBytes(value));
        env->DeleteLocalRef(value);
    }
    std::vector<char *> environment;
    for (auto &value : values) environment.push_back(value.data());
    environment.push_back(nullptr);

    int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    char slavePath[128];
    if (master < 0 || grantpt(master) < 0 || unlockpt(master) < 0 ||
            ptsname_r(master, slavePath, sizeof(slavePath)) != 0) {
        if (master >= 0) close(master);
        fail(env, "Could not allocate a pseudo-terminal");
        return -1;
    }
    // Keep the slave open from before fork until the child has opened its
    // controlling terminal. Otherwise an early read of the master can return
    // EIO and permanently stop the terminal's reader thread.
    const int standby = open(slavePath, O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (standby < 0) {
        close(master);
        fail(env, "Could not open the pseudo-terminal slave");
        return -1;
    }
    winsize size{24, 80, 0, 0};
    ioctl(master, TIOCSWINSZ, &size);

    const char *shell = "/system/bin/sh";
    char *const arguments[] = {const_cast<char *>(shell), const_cast<char *>("-i"), nullptr};
    const pid_t child = fork();
    if (child == 0) {
        if (setsid() < 0) _exit(126);
        const int slave = open(slavePath, O_RDWR);
        if (slave < 0) _exit(126);
        close(standby);
        for (int descriptor = 0; descriptor < 3; ++descriptor) {
            if (dup2(slave, descriptor) < 0) _exit(126);
        }
        if (slave > 2) close(slave);
        close(master);
        sigset_t signals;
        sigemptyset(&signals);
        sigprocmask(SIG_SETMASK, &signals, nullptr);
        signal(SIGHUP, SIG_DFL);
        signal(SIGINT, SIG_DFL);
        signal(SIGPIPE, SIG_DFL);
        signal(SIGTERM, SIG_DFL);
        signal(SIGTSTP, SIG_DFL);
        if (chdir(cwd.c_str()) == 0) execve(shell, arguments, environment.data());
        constexpr char message[] = "Could not start the Android shell.\r\n";
        write(STDERR_FILENO, message, sizeof(message) - 1);
        _exit(126);
    }
    close(standby);
    if (child < 0) {
        close(master);
        fail(env, "Could not start the terminal process");
        return -1;
    }
    return (static_cast<jlong>(child) << 32) | static_cast<unsigned int>(master);
}

extern "C" JNIEXPORT void JNICALL
Java_com_bossleader_python_terminal_Pty_resize(
        JNIEnv *, jobject, jint master, jint columns, jint rows) {
    winsize size{static_cast<unsigned short>(rows), static_cast<unsigned short>(columns), 0, 0};
    ioctl(master, TIOCSWINSZ, &size);
}

extern "C" JNIEXPORT void JNICALL
Java_com_bossleader_python_terminal_Pty_closeProcess(
        JNIEnv *, jobject, jint master, jint process) {
    pid_t foreground = tcgetpgrp(master);
    if (foreground > 0) kill(-foreground, SIGHUP);
    kill(-process, SIGHUP);
    kill(process, SIGTERM);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_bossleader_python_terminal_Pty_waitFor(JNIEnv *, jobject, jint process) {
    int status = 0;
    pid_t result;
    do {
        result = waitpid(process, &status, 0);
    } while (result < 0 && errno == EINTR);
    if (result < 0) return -1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_bossleader_python_terminal_Pty_foreground(JNIEnv *, jobject, jint master) {
    return tcgetpgrp(master);
}
