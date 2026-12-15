// ---- 로컬 PTY (예전 Termux terminal-emulator 의 libtermux.so 대신) ----
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static std::vector<std::string> pty_strings(JNIEnv *env, jobjectArray arr) {
  std::vector<std::string> out;
  if (!arr) return out;
  jsize n = env->GetArrayLength(arr);
  for (jsize i = 0; i < n; i++) {
    jstring s = (jstring)env->GetObjectArrayElement(arr, i);
    const char *c = s ? env->GetStringUTFChars(s, nullptr) : nullptr;
    out.emplace_back(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    if (s) env->DeleteLocalRef(s);
  }
  return out;
}

static void pty_winsize(int fd, int rows, int cols, int cw, int ch) {
  struct winsize sz = {(unsigned short)rows, (unsigned short)cols, (unsigned short)(cols * cw), (unsigned short)(rows * ch)};
  ioctl(fd, TIOCSWINSZ, &sz);
}

extern "C" {

JNIEXPORT jint JNICALL POCKETOP_JNI(vt_Pty_create)(JNIEnv *env, jclass, jstring jcmd, jstring jcwd,
    jobjectArray jargs, jobjectArray jenv, jintArray jpid, jint rows, jint cols, jint cw, jint ch) {
  const char *c = env->GetStringUTFChars(jcmd, nullptr);
  std::string cmd(c);
  env->ReleaseStringUTFChars(jcmd, c);
  c = env->GetStringUTFChars(jcwd, nullptr);
  std::string cwd(c);
  env->ReleaseStringUTFChars(jcwd, c);
  std::vector<std::string> args = pty_strings(env, jargs), envs = pty_strings(env, jenv);
  std::vector<char *> argv, envp;
  for (auto &a : args) argv.push_back(&a[0]);
  argv.push_back(nullptr);
  for (auto &e : envs) envp.push_back(&e[0]);
  envp.push_back(nullptr);

  int ptm = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
  if (ptm < 0) return -1;
  char dev[64];
  if (grantpt(ptm) || unlockpt(ptm) || ptsname_r(ptm, dev, sizeof(dev))) { close(ptm); return -1; }
  struct termios t;
  tcgetattr(ptm, &t);
  t.c_iflag |= IUTF8;
  t.c_iflag &= ~(IXON | IXOFF);
  tcsetattr(ptm, TCSANOW, &t);
  pty_winsize(ptm, rows, cols, cw, ch);

  pid_t pid = fork();
  if (pid < 0) { close(ptm); return -1; }
  if (pid > 0) {
    jint p = pid;
    env->SetIntArrayRegion(jpid, 0, 1, &p);
    return ptm;
  }
  // 자식
  sigset_t all;
  sigfillset(&all);
  sigprocmask(SIG_UNBLOCK, &all, nullptr);
  close(ptm);
  setsid();
  int pts = open(dev, O_RDWR);
  if (pts < 0) _exit(1);
  dup2(pts, 0);
  dup2(pts, 1);
  dup2(pts, 2);
  if (DIR *d = opendir("/proc/self/fd")) {
    int keep = dirfd(d);
    while (struct dirent *e = readdir(d)) {
      int fd = atoi(e->d_name);
      if (fd > 2 && fd != keep) close(fd);
    }
    closedir(d);
  }
  clearenv();
  for (char **e = envp.data(); *e; e++) putenv(*e);
  if (chdir(cwd.c_str()) != 0) chdir("/");
  execvp(cmd.c_str(), argv.data());
  dprintf(2, "exec(\"%s\"): %s\r\n", cmd.c_str(), strerror(errno));
  _exit(1);
}

JNIEXPORT void JNICALL POCKETOP_JNI(vt_Pty_resize)(JNIEnv *, jclass, jint fd, jint rows, jint cols, jint cw, jint ch) {
  pty_winsize(fd, rows, cols, cw, ch);
}

JNIEXPORT jint JNICALL POCKETOP_JNI(vt_Pty_waitFor)(JNIEnv *, jclass, jint pid) {
  int status = 0;
  while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
  if (WIFEXITED(status)) return WEXITSTATUS(status);
  if (WIFSIGNALED(status)) return -WTERMSIG(status);
  return 0;
}

JNIEXPORT void JNICALL POCKETOP_JNI(vt_Pty_close)(JNIEnv *, jclass, jint fd) { close(fd); }

}  // extern "C"
