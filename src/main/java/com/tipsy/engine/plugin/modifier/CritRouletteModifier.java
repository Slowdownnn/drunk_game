package com.tipsy.engine.plugin.modifier;

import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

@Component
public class CritRouletteModifier implements ModifierHook {

    public static final String MODIFIER_ID = "crit_roulette";

    @Override
    public String id() {
        return MODIFIER_ID;
    }

    @Override
    public String name() {
        return "暴击轮盘";
    }

    @Override
    public String announcement() {
        return "每次罚酒都有 50% 概率触发暴击，额外多喝 0.5 杯";
    }

    @Override
    public int order() {
        return 15;
    }

    @Override
    public PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snapshot) {
        if (plan.entries().isEmpty()) {
            return plan;
        }
        RandomGenerator rng = snapshot.random() != null ? snapshot.random() : ThreadLocalRandom.current();
        if (rng.nextInt(100) >= 50) {
            return plan;
        }

        List<PenaltyEntry> critEntries = plan.entries().stream()
                .map(e -> new PenaltyEntry(
                        e.playerId(),
                        e.nickname(),
                        PenaltyPipeline.roundHalf(e.units() + 0.5),
                        e.reason(),
                        e.tags()
                ))
                .toList();
        List<String> chain = new ArrayList<>(plan.causalChain());
        chain.add("暴击轮盘 +0.5杯");
        return new PenaltyPlan(plan.planId(), plan.originEvents(), critEntries, chain, plan.interceptable());
    }
}
