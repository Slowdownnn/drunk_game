package com.tipsy.engine.plugin.modifier;

import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

@Component
public class ForbiddenWordModifier implements ModifierHook {

    public static final String MODIFIER_ID = "forbidden_word";

    @Override
    public String id() {
        return MODIFIER_ID;
    }

    @Override
    public String name() {
        return "禁语令";
    }

    @Override
    public String announcement() {
        return "线下聊天禁止说出指定口头禅，说漏嘴可被任何人一键抓包罚 0.5 杯";
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public boolean isForbiddenWordModifier() {
        return true;
    }

    @Override
    public PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snapshot) {
        return plan;
    }
}
