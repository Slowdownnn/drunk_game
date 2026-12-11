package com.tipsy.engine.plugin.modifier;

import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

@Component
public class UnderdogBlessingModifier implements ModifierHook {

    public static final String MODIFIER_ID = "underdog_blessing";

    @Override
    public String id() {
        return MODIFIER_ID;
    }

    @Override
    public String name() {
        return "非酋护体";
    }

    @Override
    public String announcement() {
        return "本局受罚喝得最多的人，喝完额外补偿抽取 1 张道具卡";
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public boolean grantsConsolationCard() {
        return true;
    }

    @Override
    public PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snapshot) {
        if (plan.entries().isEmpty()) {
            return plan;
        }
        return plan.withAppendedNote("非酋护体 · 赠1卡");
    }
}
