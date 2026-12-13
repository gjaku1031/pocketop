package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.Extensions;
import io.github.gjaku1031.pocketop.extension.Market;
import io.github.gjaku1031.pocketop.extension.MarketDesk;
import io.github.gjaku1031.pocketop.text.Texts;

/** 마켓 페이지와 홈의 마켓 타일이 보이는 글 (#38). 안드로이드 화면을 쓰지 않는다 (단위 시험) */
final class MarketWords {
    private MarketWords() { }

    static String tab(Market.Tab t) {
        return Texts.get(switch (t) {
            case OFFICIAL -> R.string.market_tab_official;
            case COMMUNITY -> R.string.market_tab_community;
            case INSTALLED -> R.string.market_tab_installed;
        });
    }

    /** 그 칸에 하나도 없을 때 */
    static String empty(Market.Tab t) {
        return Texts.get(switch (t) {
            case OFFICIAL -> R.string.market_empty_official;
            case COMMUNITY -> R.string.market_empty_community;
            case INSTALLED -> R.string.market_empty_installed;
        });
    }

    /** 깔린 확장의 상태. 깔려 있지 않으면 null */
    static String mark(Market.Item i) {
        return switch (i.mark) {
            case NONE -> null;
            case INSTALLED -> Texts.get(R.string.market_mark_installed, i.installed);
            case UPDATE -> Texts.get(R.string.market_mark_update, i.installed, i.version());
            case RESTING -> Texts.get(R.string.market_mark_resting);
            case BROKEN -> Texts.get(R.string.market_mark_broken);
            case GONE -> Texts.get(R.string.market_mark_gone);
        };
    }

    static String act(Market.Act a) {
        return Texts.get(switch (a) {
            case INSTALL -> R.string.market_install;
            case SWAP -> R.string.market_swap;
            case UPDATE -> R.string.market_update;
            case AGAIN -> R.string.market_again;
            case REMOVE -> R.string.market_remove;
        });
    }

    /** 하는 일 한 줄 */
    static String job(MarketDesk.Job j) {
        String doing = Texts.get(j.stage() == null || j.stage() == Extensions.Stage.GETTING ? R.string.market_stage_getting
                : j.stage() == Extensions.Stage.ASKING ? R.string.market_stage_asking
                : j.act() == Market.Act.REMOVE ? R.string.market_stage_removing
                : j.act() == Market.Act.UPDATE ? R.string.market_stage_updating : R.string.market_stage_installing);
        return j.of() == 1 ? Texts.get(R.string.market_job, j.name(), doing) : Texts.get(R.string.market_job_many, j.name(), j.at(), j.of(), doing);
    }

    /** 홈 타일의 부제. 알릴 것이 없으면 null */
    static String tileSub(MarketDesk.State s) { return s.market() == null ? null : tileSub(s.market().gone().size(), s.market().updates().size()); }

    /** 내려간 확장이 업데이트보다 먼저다 (결정 34) */
    static String tileSub(int gone, int updates) {
        return gone > 0 ? Texts.get(R.string.home_market_gone, gone) : updates > 0 ? Texts.get(R.string.home_market_updates, updates) : null;
    }

    /** 홈 타일에 테두리를 켠다: 내려간 확장이 깔려 있다 (결정 34) */
    static boolean alert(MarketDesk.State s) { return s.market() != null && !s.market().gone().isEmpty(); }
}
