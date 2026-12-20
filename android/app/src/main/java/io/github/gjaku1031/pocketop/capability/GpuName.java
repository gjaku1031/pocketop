package io.github.gjaku1031.pocketop.capability;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.util.Log;

/** GPU 이름(GL_RENDERER, 예: "Adreno (TM) 750"). 화면 없는 1x1 pbuffer 로 한 번 읽어 간직한다. 메인이 아닌 스레드에서 */
public final class GpuName {
    private static String name;

    private GpuName() { }

    /**
     * GPU 이름을 읽는다. 처음 한 번만 EGL 을 띄우고 그 뒤로는 간직한 값. 메인이 아닌 스레드에서 부른다.
     *
     * @return GL_RENDERER 글. 읽지 못하면 빈 글 (null 아님)
     */
    public static synchronized String read() {
        if (name != null) return name;
        name = ask();
        Log.i(Capabilities.TAG, "GL 렌더러: " + name);
        return name;
    }

    private static String ask() {
        String name = "";
        try {
            EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] version = new int[2];
            if (EGL14.eglInitialize(display, version, 0, version, 1)) {
                EGLConfig[] configs = new EGLConfig[1];
                int[] count = new int[1];
                int[] want = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE};
                if (EGL14.eglChooseConfig(display, want, 0, configs, 0, 1, count, 0) && count[0] > 0) {
                    EGLContext context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                            new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
                    EGLSurface pbuffer = EGL14.eglCreatePbufferSurface(display, configs[0],
                            new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
                    if (EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
                        String s = GLES20.glGetString(GLES20.GL_RENDERER);
                        if (s != null) name = s;
                    }
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    EGL14.eglDestroySurface(display, pbuffer);
                    EGL14.eglDestroyContext(display, context);
                    // eglTerminate 는 부르지 않는다: 기본 디스플레이는 이 프로세스의 화면 그리기(HWUI)와 함께 쓴다
                }
            }
        } catch (RuntimeException e) {
            Log.w(Capabilities.TAG, "GL 렌더러 이름을 읽지 못함", e);
        }
        return name;
    }
}
