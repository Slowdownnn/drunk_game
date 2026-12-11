package com.tipsy.engine.plugin.modifier;

import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.PlayerRef;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Component
public class SoberTaxModifier implements ModifierHook {

    public static final String MODIFIER_ID = "sober_tax";

    @Override
    public String id() {
        return MODIFIER_ID;
    }

    @Override
    public String name() {
        return "清醒税";
    }

    @Override
    public String announcement() {
        return "本轮未受罚且整场喝得最少的人，自动陪喝 0.5 杯";
    }

    @Override
    public int order() {
        return 25;
    }

    @Override
    public PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snapshot) {
        if (plan.entries().isEmpty()) {
            return plan;
        }
        Optional<PlayerRef> mostSober = snapshot.players().stream()
                .filter(p -> p.online() && !plan.hasPenalizedPlayer(p.playerId()))
                .min(Comparator.comparingDouble((PlayerRef p) -> snapshot.totalUnitsOf(p.playerId()))
                        .thenComparingInt(PlayerRef::seatNumber));

        if (mostSober.isEmpty()) {
            return plan;
        }

        PlayerRef target = mostSober.get();
        List<PenaltyEntry> updated = new ArrayList<>(plan.entries());
        updated.add(new PenaltyEntry(
                target.playerId(),
                target.nickname(),
                0.5,
                "全场最清醒陪喝",
                List.of("MODIFIER", MODIFIER_ID)
        ));

        List<String> chain = new ArrayList<>(plan.causalChain());
        chain.add("清醒税 +0.5杯");
        return new PenaltyPlan(plan.planId(), plan.originEvents(), updated, chain, plan.interceptable());
    }
}
