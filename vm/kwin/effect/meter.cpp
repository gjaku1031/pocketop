#include "meter.h"

#include "core/renderloop.h"
#include "effect/effecthandler.h"
#include "opengl/eglcontext.h"

#include <epoxy/gl.h>

#include <algorithm>

using namespace KWin;

namespace Pocketop
{

static double at(std::vector<double> &values, double part)
{
    if (values.empty()) {
        return 0;
    }
    const auto it = values.begin() + std::min(values.size() - 1, size_t(part * values.size()));
    std::nth_element(values.begin(), it, values.end());
    return *it;
}

void Meter::start()
{
    stop();
    effects->makeOpenGLContextCurrent();
    m_timer = EglContext::currentContext()->supportsTimerQueries();
    if (m_timer) {
        for (Query &query : m_queries) {
            glGenQueries(1, &query.from);
            glGenQueries(1, &query.to);
        }
    }
    m_sides = {};
    m_since = Clock::now();
    m_measuring = true;
}

QString Meter::stop()
{
    if (!m_measuring) {
        return QString();
    }
    effects->makeOpenGLContextCurrent();
    collect(true);
    for (Query &query : m_queries) {
        if (m_timer) {
            glDeleteQueries(1, &query.from);
            glDeleteQueries(1, &query.to);
        }
        query = {};
    }
    QObject::disconnect(m_presented);
    m_loop = nullptr;
    m_measuring = m_open = m_counted = false;
    QString out = QStringLiteral("gpu=%1").arg(m_timer ? 1 : 0);
    for (const int side : {0, 1}) {
        Side &s = m_sides[side];
        const QString name = side ? QStringLiteral("off") : QStringLiteral("on");
        out += QStringLiteral(" %1_frames=%2 %1_cpu50=%3 %1_cpu95=%4 %1_gpu50=%5 %1_gpu95=%6 %1_shown=%7 %1_late=%8")
                   .arg(name)
                   .arg(s.cpu.size())
                   .arg(at(s.cpu, 0.5), 0, 'f', 0)
                   .arg(at(s.cpu, 0.95), 0, 'f', 0)
                   .arg(at(s.gpu, 0.5), 0, 'f', 0)
                   .arg(at(s.gpu, 0.95), 0, 'f', 0)
                   .arg(s.shown)
                   .arg(s.late);
    }
    return out;
}

void Meter::begin(RenderLoop *loop, std::chrono::nanoseconds beat)
{
    if (!m_measuring) {
        return;
    }
    if (m_loop != loop) {
        QObject::disconnect(m_presented);
        m_loop = loop;
        m_last = {};
        m_presented = QObject::connect(loop, &RenderLoop::framePresented, loop, [this](RenderLoop *, std::chrono::nanoseconds when) {
            presented(when);
        });
    }
    m_beat = beat;
    m_open = true;
    m_began = Clock::now();
    m_plain = std::chrono::duration_cast<std::chrono::seconds>(m_began - m_since).count() % 2;
}

void Meter::beginPaint()
{
    if (!m_open || !m_timer) {
        return;
    }
    collect(false);
    Query &query = m_queries[m_next];
    if (!query.waiting) {
        glQueryCounter(query.from, GL_TIMESTAMP);
    }
}

void Meter::end()
{
    if (!m_open) {
        m_counted = false;
        return;
    }
    m_open = false;
    m_sides[m_plain].cpu.push_back(std::chrono::duration<double, std::micro>(Clock::now() - m_began).count());
    Query &query = m_queries[m_next];
    if (m_timer && !query.waiting) {
        glQueryCounter(query.to, GL_TIMESTAMP);
        query.plain = m_plain;
        query.waiting = true;
        m_next = (m_next + 1) % m_queries.size();
    }
    m_counted = true;
    m_countedPlain = m_plain;
}

/** 다 된 것만 읽는다. 기다리면 재는 일이 그리는 시간을 늘린다 */
void Meter::collect(bool wait)
{
    for (Query &query : m_queries) {
        if (!query.waiting) {
            continue;
        }
        GLuint ready = 0;
        glGetQueryObjectuiv(query.to, GL_QUERY_RESULT_AVAILABLE, &ready);
        if (!ready && !wait) {
            continue;
        }
        GLint64 from = 0, to = 0;
        glGetQueryObjecti64v(query.from, GL_QUERY_RESULT, &from);
        glGetQueryObjecti64v(query.to, GL_QUERY_RESULT, &to);
        m_sides[query.plain].gpu.push_back(double(to - from) / 1000);
        query.waiting = false;
    }
}

/** 화면에 나온 간격. 앞 장도 재는 장이었을 때만 센다: 쉬다 움직인 첫 장의 간격은 늦은 것이 아니다 */
void Meter::presented(std::chrono::nanoseconds when)
{
    if (m_counted && m_last.count()) {
        Side &side = m_sides[m_countedPlain];
        ++side.shown;
        if (when - m_last > m_beat * 3 / 2) {
            ++side.late;
        }
    }
    m_last = m_counted ? when : std::chrono::nanoseconds(0);
}

}
