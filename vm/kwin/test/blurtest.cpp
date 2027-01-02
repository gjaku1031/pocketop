// 가상 화면의 시험이 쓰는 효과. KWin 안에서 마우스를 움직이고, 커서까지 그려진 장을 그대로 그림으로 남긴다.
// 이 효과는 창 대신 바탕을 칠하고, 블러는 그 위에 그린다. 움직임의 대본은 환경 변수 BLUR_SCRIPT 의 파일이다:
//   shape <이름>         커서의 모양
//   warp x y             커서를 옮긴다
//   frame x,y x,y …      이번 장이 나오기 전까지 들어오는 마우스 입력 (모두 한 박자 안에 고르게). 비면 가만히 둔다
//   spin <장 수>         빠르게 원을 그린다
//   save <이름>          다음 frame 의 장을 BLUR_OUT/<이름>.png 로
//   grab                 창 하나를 띄워 끌기 시작한다
//   size 크기            커서의 크기를 바꾼다. 시스템 설정이 하듯 설정을 적고 알린다
//   scale 배율           화면을 모두 그 배율로 바꿔 나란히 놓는다
//   background <split|white|black|#rrggbb|그림 파일>
#include "compositor.h"
#include "core/backendoutput.h"
#include "core/inputdevice.h"
#include "core/output.h"
#include "core/outputbackend.h"
#include "core/outputconfiguration.h"
#include "core/renderbackend.h"
#include "core/rendertarget.h"
#include "core/renderviewport.h"
#include "effect/effect.h"
#include "effect/effecthandler.h"
#include "input.h"
#include "main.h"
#include "scene/workspacescene.h"
#include "window.h"
#include "workspace.h"

#include <QDBusConnection>
#include <QDBusMessage>
#include <QFile>
#include <QImage>
#include <QMap>
#include <QRasterWindow>
#include <QTimer>

#include <epoxy/gl.h>

using namespace KWin;

/** 마우스가 하나도 없으면 KWin 이 커서를 숨긴다 */
class TestMouse : public InputDevice
{
public:
    QString name() const override { return QStringLiteral("blur test"); }
    bool isEnabled() const override { return true; }
    void setEnabled(bool) override { }
    bool isKeyboard() const override { return false; }
    bool isPointer() const override { return true; }
    bool isTouchpad() const override { return false; }
    bool isTouch() const override { return false; }
    bool isTabletTool() const override { return false; }
    bool isTabletPad() const override { return false; }
    bool isTabletModeSwitch() const override { return false; }
    bool isLidSwitch() const override { return false; }
};

class BlurTestEffect : public Effect
{
    Q_OBJECT

public:
    BlurTestEffect()
        : m_out(qEnvironmentVariable("BLUR_OUT"))
    {
        QFile script(qEnvironmentVariable("BLUR_SCRIPT"));
        if (script.open(QIODevice::ReadOnly)) {
            m_lines = QString::fromUtf8(script.readAll()).split(QLatin1Char('\n'), Qt::SkipEmptyParts);
        }
        connect(Compositor::self()->scene(), &WorkspaceScene::frameRendered, this, &BlurTestEffect::rendered);
        input()->addInputDevice(&m_mouse);
        effects->startMouseInterception(this, Qt::ArrowCursor);
        // 장이 나오지 않는 것도 결과다: 가만히 있을 때는 나오지 않아야 한다
        m_silent.setSingleShot(true);
        m_silent.setInterval(300);
        connect(&m_silent, &QTimer::timeout, this, [this]() {
            fprintf(stderr, "BLURTEST %s none\n", qPrintable(m_name));
            next();
        });
        m_settle.setSingleShot(true);
        m_settle.setInterval(300);
        connect(&m_settle, &QTimer::timeout, this, &BlurTestEffect::next);
        QTimer::singleShot(1500, this, []() {
            fprintf(stderr, "BLURTEST ready\n");
        });
        QTimer::singleShot(2500, this, &BlurTestEffect::next);
    }

    ~BlurTestEffect() override
    {
        input()->removeInputDevice(&m_mouse);
    }

    int requestedEffectChainPosition() const override
    {
        return 99;
    }

    void prePaintScreen(ScreenPrePaintData &data, std::chrono::milliseconds presentTime) override
    {
        m_real = data.frame;
        effects->prePaintScreen(data, presentTime);
    }

    void paintScreen(const RenderTarget &renderTarget, const RenderViewport &viewport, int mask, const Region &deviceRegion, LogicalOutput *screen) override
    {
        effects->paintScreen(renderTarget, viewport, mask, deviceRegion, screen);
        if (!m_real) {
            return;
        }
        m_target = renderTarget.size();
        m_scale = viewport.scale();
        m_screen = screen->name();
        m_area = 0;
        if (!m_ground.isNull()) {
            paintGround(deviceRegion);
            return;
        }
        glEnable(GL_SCISSOR_TEST);
        const int half = m_target.width() / 2;
        for (const Rect &r : deviceRegion.rects()) {
            m_area += int64_t(r.width()) * r.height();
            fill(r & Rect(0, 0, half, m_target.height()), m_background == QLatin1String("black") ? 0 : 1);
            fill(r & Rect(half, 0, m_target.width() - half, m_target.height()), m_background == QLatin1String("white") ? 1 : 0);
        }
        glDisable(GL_SCISSOR_TEST);
    }

private:
    /** 그림이나 색을 바탕으로 깐다 */
    void paintGround(const Region &region)
    {
        GLint target = 0;
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &target);
        GLuint texture = 0, from = 0;
        glGenTextures(1, &texture);
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, m_ground.width(), m_ground.height(), 0, GL_RGBA, GL_UNSIGNED_BYTE, m_ground.constBits());
        glBindTexture(GL_TEXTURE_2D, 0);
        glGenFramebuffers(1, &from);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, from);
        glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        for (const Rect &r : region.rects()) {
            m_area += int64_t(r.width()) * r.height();
            glBlitFramebuffer(r.left(), r.top(), r.right(), r.bottom(), r.left(), r.top(), r.right(), r.bottom(), GL_COLOR_BUFFER_BIT, GL_NEAREST);
        }
        glBindFramebuffer(GL_FRAMEBUFFER, target);
        glDeleteFramebuffers(1, &from);
        glDeleteTextures(1, &texture);
    }

    void fill(const Rect &r, float gray)
    {
        if (r.isEmpty()) {
            return;
        }
        glScissor(r.x(), r.y(), r.width(), r.height());
        glClearColor(gray, gray, gray, 1);
        glClear(GL_COLOR_BUFFER_BIT);
    }

    void rendered()
    {
        if (!m_real) {
            return;
        }
        QImage image(m_target, QImage::Format_RGBA8888);
        glReadPixels(0, 0, m_target.width(), m_target.height(), GL_RGBA, GL_UNSIGNED_BYTE, image.bits());
        image.convertTo(QImage::Format_RGB32);
        m_shown[m_screen] = image;
        if (!m_waiting && !m_second) {
            return;
        }
        // 화면마다 첫 장만: 그 다음 장은 벌써 번짐을 지운 것이다
        if (!m_saved.contains(m_screen)) {
            save(m_screen);
        }
        if (m_second) {
            m_settle.start();
            return;
        }
        if (!m_name.isEmpty()) {
            fprintf(stderr, "BLURTEST %s repaint=%lld\n", qPrintable(m_name), (long long)m_area);
        }
        m_waiting = false;
        m_silent.stop();
        if (m_shown.size() < 2) {
            QTimer::singleShot(0, this, &BlurTestEffect::next);
            return;
        }
        // 화면이 둘이면 둘째의 장과 번짐을 지우는 장까지 나오고 나서. 둘째에는 장이 없을 수도 있으니, 장이 그친 것을 본다
        m_second = true;
        m_settle.start();
    }

    /** 그 화면에 지금 보이는 것 */
    void save(const QString &screen)
    {
        if (m_name.isEmpty()) {
            return;
        }
        const QString name = m_out + QLatin1Char('/') + (screen == QLatin1String("Virtual-0") ? m_name : m_name + QLatin1Char('-') + screen);
        // ppm 은 check.py 가, png 는 사람이 본다
        m_saved << screen;
        m_shown[screen].save(name + QStringLiteral(".ppm"));
        m_shown[screen].save(name + QStringLiteral(".png"));
    }

    void next()
    {
        m_silent.stop();
        m_settle.stop();
        m_waiting = m_second = false;
        for (const QString &screen : m_shown.keys()) {
            if (!m_saved.contains(screen)) {
                save(screen);
            }
        }
        m_saved.clear();
        m_name.clear();
        while (m_at < m_lines.size()) {
            const QStringList words = m_lines[m_at++].split(QLatin1Char(' '), Qt::SkipEmptyParts);
            const QString what = words.value(0);
            if (what == QLatin1String("spin")) {
                // 원을 그린다. 한 장에 60 남짓, 입력은 넷씩
                for (int i = words.value(1).toInt(); i > 0; --i) {
                    QString frame = QStringLiteral("frame");
                    for (int n = 3; n >= 0; --n) {
                        const double angle = (i * 4 + n) * -0.15;
                        frame += QStringLiteral(" %1,%2").arg(240 + 100 * std::cos(angle)).arg(135 + 100 * std::sin(angle));
                    }
                    m_lines.insert(m_at, frame);
                }
            } else if (what == QLatin1String("save")) {
                m_name = words.value(1);
            } else if (what == QLatin1String("background")) {
                m_background = words.value(1);
                m_ground = QImage();
                if (m_background.startsWith(QLatin1Char('#'))) {
                    m_ground = QImage(m_target, QImage::Format_RGBA8888);
                    m_ground.fill(QColor(m_background));
                } else if (m_background.startsWith(QLatin1Char('/'))) {
                    m_ground = QImage(m_background).convertToFormat(QImage::Format_RGBA8888);
                }
                effects->addRepaintFull();
            } else if (what == QLatin1String("shape")) {
                effects->defineCursor(words.value(1) == QLatin1String("text") ? Qt::IBeamCursor : words.value(1) == QLatin1String("hand") ? Qt::PointingHandCursor : Qt::ArrowCursor);
            } else if (what == QLatin1String("scale")) {
                OutputConfiguration config;
                int left = 0;
                for (BackendOutput *output : kwinApp()->outputBackend()->outputs()) {
                    const auto change = config.changeSet(output);
                    change->scale = change->scaleSetting = words.value(1).toDouble();
                    change->pos = QPoint(left, 0);
                    left += output->modeSize().width() / words.value(1).toDouble();
                }
                workspace()->applyOutputConfiguration(config);
            } else if (what == QLatin1String("size")) {
                QFile config(qEnvironmentVariable("HOME") + QStringLiteral("/.config/kcminputrc"));
                if (config.open(QIODevice::WriteOnly)) {
                    config.write("[Mouse]\ncursorTheme=" + qgetenv("XCURSOR_THEME") + "\ncursorSize=" + words.value(1).toUtf8() + "\n");
                }
                config.close();
                QDBusMessage changed = QDBusMessage::createSignal(QStringLiteral("/KGlobalSettings"), QStringLiteral("org.kde.KGlobalSettings"), QStringLiteral("notifyChange"));
                changed << 5 << 0;
                QDBusConnection::sessionBus().send(changed);
            } else if (what == QLatin1String("warp")) {
                input()->warpPointer(QPointF(words.value(1).toDouble(), words.value(2).toDouble()));
            } else if (what == QLatin1String("grab")) {
                m_window.setGeometry(40, 40, 60, 60);
                m_window.show();
                for (Window *window : workspace()->windows()) {
                    workspace()->performWindowOperation(window, Options::UnrestrictedMoveOp);
                }
                fprintf(stderr, "BLURTEST moving=%d\n", workspace()->moveResizeWindow() != nullptr);
            } else if (what == QLatin1String("frame")) {
                m_waiting = true;
                const auto gap = std::chrono::microseconds(16'667) / std::max<qsizetype>(1, words.size() - 1);
                for (const QString &word : words.sliced(1)) {
                    const QStringList xy = word.split(QLatin1Char(','));
                    m_time += gap;
                    Q_EMIT m_mouse.pointerMotionAbsolute(QPointF(xy.value(0).toDouble(), xy.value(1).toDouble()), m_time, &m_mouse);
                }
                m_silent.start();
                return;
            }
        }
        fprintf(stderr, "BLURTEST done\n");
    }

    QString m_out, m_name, m_screen, m_background = QStringLiteral("split");
    QStringList m_lines;
    QMap<QString, QImage> m_shown;
    qsizetype m_at = 0;
    bool m_waiting = false;
    /** 둘째 화면의 장을 기다린다 */
    bool m_second = false;
    QStringList m_saved;
    bool m_real = false;
    QSize m_target;
    QImage m_ground;
    double m_scale = 1;
    int64_t m_area = 0;
    std::chrono::microseconds m_time{1'000'000};
    QTimer m_silent, m_settle;
    TestMouse m_mouse;
    QRasterWindow m_window;
};

KWIN_EFFECT_FACTORY(BlurTestEffect, "../effect/metadata.json")

#include "blurtest.moc"
