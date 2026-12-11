package com.tipsy.engine.plugin.item;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ItemCard;
import com.tipsy.engine.spi.ItemTiming;
import com.tipsy.engine.spi.PlayerRef;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Component
public class SharePainCard implements ItemCard {

    public static final String CARD_ID = "share_the_pain";

    @Override
    public String id() {
        return CARD_ID;
    }

    @Override
    public String name() {
        return "均贫富";
    }

    @Override
    public String description() {
        return "把自己的罚酒分摊给全桌：所有在线玩家每人陪喝 0.5 杯，自己也只喝 0.5 杯";
    }

    @Override
    public ItemTiming timing() {
        return ItemTiming.IN_PENALTY_WINDOW;
    }

    @Override
    public PenaltyPlan applyOnPenalty(PenaltyPlan plan, String holderId, String targetId, RoomSnapshot snapshot) {
        if (!plan.hasPenalizedPlayer(holderId)) {
            throw new TipsyException(ErrorCode.ITEM_INVALID_TIMING, "当前没有针对你的罚酒");
        }

        String holderNick = snapshot.nicknameOf(holderId);
        List<PenaltyEntry> updated = new ArrayList<>();
        Set<String> coveredPlayers = new LinkedHashSet<>();

        for (PenaltyEntry entry : plan.entries()) {
            if (!entry.playerId().equals(holderId)) {
                updated.add(entry);
                coveredPlayers.add(entry.playerId());
            }
        }

        for (PlayerRef p : snapshot.players()) {
            if (!p.online()) {
                continue;
            }
            if (p.playerId().equals(holderId)) {
                updated.add(new PenaltyEntry(
                        p.playerId(),
                        p.nickname(),
                        0.5,
                        "发起均贫富分摊",
                        List.of("ITEM", CARD_ID)
                ));
            } else if (!coveredPlayers.contains(p.playerId())) {
                updated.add(new PenaltyEntry(
                        p.playerId(),
                        p.nickname(),
                        0.5,
                        "被 " + holderNick + " 均贫富平摊",
                        List.of("ITEM", CARD_ID)
                ));
            }
        }

        List<String> chain = new ArrayList<>(plan.causalChain());
        chain.add(holderNick + " 均贫富 · 全桌0.5杯");
        return new PenaltyPlan(plan.planId(), plan.originEvents(), updated, chain, false);
    }
}
