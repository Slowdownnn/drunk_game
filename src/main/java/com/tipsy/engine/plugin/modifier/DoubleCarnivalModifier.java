package com.tipsy.engine.plugin.modifier;

import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class DoubleCarnivalModifier implements ModifierHook {

    public static final String MODIFIER_ID = "double_carnival";

    @Override
    public String id() {
        return MODIFIER_ID;
    }

    @Override
    public String name() {
        return "双倍狂欢";
    }

    @Override
    public String announcement() {
        return "本轮所有罚酒杯数翻倍";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snapshot) {
        if (plan.entries().isEmpty()) {
            return plan;
        }
        List<PenaltyEntry> doubled = plan.entries().stream()
                .map(e -> new PenaltyEntry(
                        e.playerId(),
                        e.nickname(),
                        PenaltyPipeline.roundHalf(e.units() * 2.0),
                        e.reason(),
                        e.tags()
                ))
                .toList();
        List<String> chain = new ArrayList<>(plan.causalChain());
        chain.add("双倍狂欢 ×2");
        return new PenaltyPlan(plan.planId(), plan.originEvents(), doubled, chain, plan.interceptable());
    }
}
