package com.tipsy.engine.plugin.item;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ItemCard;
import com.tipsy.engine.spi.ItemTiming;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class ImmunityTokenCard implements ItemCard {

    public static final String CARD_ID = "immunity_token";
    public static final double SHIELD_UNITS = 1.0;

    @Override
    public String id() {
        return CARD_ID;
    }

    @Override
    public String name() {
        return "免死金牌";
    }

    @Override
    public String description() {
        return "直接抵消自己本次最多 1 杯罚酒";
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

        double remainingShield = SHIELD_UNITS;
        List<PenaltyEntry> updated = new ArrayList<>();

        for (PenaltyEntry entry : plan.entries()) {
            if (entry.playerId().equals(holderId) && remainingShield > 0) {
                double deducted = Math.min(entry.units(), remainingShield);
                remainingShield -= deducted;
                double left = PenaltyPipeline.roundHalf(entry.units() - deducted);
                if (left > 0) {
                    updated.add(new PenaltyEntry(
                            entry.playerId(),
                            entry.nickname(),
                            left,
                            entry.reason(),
                            entry.tags()
                    ));
                }
            } else {
                updated.add(entry);
            }
        }

        String holderNick = snapshot.nicknameOf(holderId);
        List<String> chain = new ArrayList<>(plan.causalChain());
        chain.add(holderNick + " 免死金牌 -1杯");

        return new PenaltyPlan(plan.planId(), plan.originEvents(), updated, chain, false);
    }
}
