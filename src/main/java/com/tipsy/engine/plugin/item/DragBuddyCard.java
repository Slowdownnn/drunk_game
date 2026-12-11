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
import java.util.List;

@Component
public class DragBuddyCard implements ItemCard {

    public static final String CARD_ID = "drag_buddy";

    @Override
    public String id() {
        return CARD_ID;
    }

    @Override
    public String name() {
        return "同甘共苦";
    }

    @Override
    public String description() {
        return "自己照喝，但当场点名拉一位在座好友陪喝 0.5 杯";
    }

    @Override
    public ItemTiming timing() {
        return ItemTiming.IN_PENALTY_WINDOW;
    }

    @Override
    public boolean requiresTargetPlayer() {
        return true;
    }

    @Override
    public PenaltyPlan applyOnPenalty(PenaltyPlan plan, String holderId, String targetId, RoomSnapshot snapshot) {
        if (!plan.hasPenalizedPlayer(holderId)) {
            throw new TipsyException(ErrorCode.ITEM_INVALID_TIMING, "你本轮未被罚酒，无需拉垫背");
        }
        if (targetId == null || targetId.isBlank() || targetId.equals(holderId)) {
            throw new TipsyException(ErrorCode.INVALID_TARGET, "请选择一位其他在座玩家陪喝");
        }
        PlayerRef buddy = snapshot.findPlayer(targetId)
                .filter(PlayerRef::online)
                .orElseThrow(() -> new TipsyException(ErrorCode.INVALID_TARGET, "目标玩家不在线"));

        String holderNick = snapshot.nicknameOf(holderId);
        List<PenaltyEntry> updated = new ArrayList<>(plan.entries());
        updated.add(new PenaltyEntry(
                buddy.playerId(),
                buddy.nickname(),
                0.5,
                "被 " + holderNick + " 拉下水陪喝",
                List.of("ITEM", CARD_ID)
        ));

        List<String> chain = new ArrayList<>(plan.causalChain());
        chain.add(holderNick + " 同甘共苦 → " + buddy.nickname());

        return new PenaltyPlan(plan.planId(), plan.originEvents(), updated, chain, false);
    }
}
