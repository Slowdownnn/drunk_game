package com.tipsy.engine.plugin.item;

import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ItemCard;
import com.tipsy.engine.spi.ItemTiming;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

@Component
public class AddFuelCard implements ItemCard {

    public static final String CARD_ID = "add_fuel";

    @Override
    public String id() {
        return CARD_ID;
    }

    @Override
    public String name() {
        return "火上浇油";
    }

    @Override
    public String description() {
        return "开局或局内主动打出，使当前/下一局所有基础罚酒直接 +0.5 杯";
    }

    @Override
    public ItemTiming timing() {
        return ItemTiming.PROACTIVE;
    }

    @Override
    public double proactiveBonusUnits() {
        return 0.5;
    }

    @Override
    public PenaltyPlan applyOnPenalty(PenaltyPlan plan, String holderId, String targetId, RoomSnapshot snapshot) {
        return plan;
    }
}
