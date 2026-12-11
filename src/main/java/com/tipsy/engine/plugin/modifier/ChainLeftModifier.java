package com.tipsy.engine.plugin.modifier;

import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.PlayerRef;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Component
public class ChainLeftModifier implements ModifierHook {

    public static final String MODIFIER_ID = "chain_left";

    @Override
    public String id() {
        return MODIFIER_ID;
    }

    @Override
    public String name() {
        return "连坐法则";
    }

    @Override
    public String announcement() {
        return "谁受罚，座位顺时针下一位自动连坐陪喝 0.5 杯";
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snapshot) {
        List<PlayerRef> onlineRing = snapshot.players().stream()
                .filter(PlayerRef::online)
                .sorted(Comparator.comparingInt(PlayerRef::seatNumber))
                .toList();
        if (onlineRing.size() < 2 || plan.entries().isEmpty()) {
            return plan;
        }

        List<PenaltyEntry> updated = new ArrayList<>(plan.entries());
        List<String> chain = new ArrayList<>(plan.causalChain());
        Set<String> splashedTargets = new LinkedHashSet<>();

        for (PenaltyEntry primary : plan.entries()) {
            int idx = -1;
            for (int i = 0; i < onlineRing.size(); i++) {
                if (onlineRing.get(i).playerId().equals(primary.playerId())) {
                    idx = i;
                    break;
                }
            }
            if (idx >= 0) {
                PlayerRef neighbor = onlineRing.get((idx + 1) % onlineRing.size());
                if (!neighbor.playerId().equals(primary.playerId()) && splashedTargets.add(neighbor.playerId())) {
                    updated.add(new PenaltyEntry(
                            neighbor.playerId(),
                            neighbor.nickname(),
                            0.5,
                            "受 " + primary.nickname() + " 连坐牵连",
                            List.of("MODIFIER", MODIFIER_ID)
                    ));
                }
            }
        }
        if (!splashedTargets.isEmpty()) {
            chain.add("连坐法则 +0.5杯");
        }

        return new PenaltyPlan(plan.planId(), plan.originEvents(), updated, chain, plan.interceptable());
    }
}
