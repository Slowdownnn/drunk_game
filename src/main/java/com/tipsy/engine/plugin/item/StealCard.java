package com.tipsy.engine.plugin.item;

import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ItemCard;
import com.tipsy.engine.spi.ItemTiming;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

@Component
public class StealCard implements ItemCard {

    public static final String CARD_ID = "steal_card";

    @Override
    public String id() {
        return CARD_ID;
    }

    @Override
    public String name() {
        return "顺手牵羊";
    }

    @Override
    public String description() {
        return "主动打出，指定一名有手牌的在座玩家，随机顺走对方一张道具卡";
    }

    @Override
    public ItemTiming timing() {
        return ItemTiming.PROACTIVE;
    }

    @Override
    public boolean requiresTargetPlayer() {
        return true;
    }

    @Override
    public boolean isStealItemCard() {
        return true;
    }

    @Override
    public PenaltyPlan applyOnPenalty(PenaltyPlan plan, String holderId, String targetId, RoomSnapshot snapshot) {
        return plan;
    }
}
