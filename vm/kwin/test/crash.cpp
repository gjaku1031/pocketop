// KWin 을 죽이는 효과. test.sh 가 우리 효과의 이름을 붙여, 게스트의 pocketop-cursor-blur 가 그만두는지 본다 (inside.sh 의 crashes)
// /tmp/crash-now 가 있으면 실리는 자리에서, 없으면 1초 뒤에 죽는다
#include "effect/effect.h"

#include <QTimer>

#include <cstdlib>
#include <unistd.h>

namespace KWin
{

class CrashEffect : public Effect
{
    Q_OBJECT

public:
    CrashEffect()
    {
        if (access("/tmp/crash-now", F_OK) == 0) {
            _exit(1);
        }
        QTimer::singleShot(1000, this, []() {
            _exit(1);
        });
    }
};

KWIN_EFFECT_FACTORY(CrashEffect, "../effect/metadata.json")

} // namespace KWin

#include "crash.moc"
