package com.tipsy.engine.pipeline;

import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.RoomSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Component
public class PenaltyPipeline {

    public PenaltyPlan evaluate(
            List<DrinkPenaltyEvent> events,
            RoomSnapshot snapshot,
            List<ModifierHook> activeModifiers
    ) {
        return evaluate(events, snapshot, activeModifiers, 0.0, null);
    }

    public PenaltyPlan evaluate(
            List<DrinkPenaltyEvent> events,
            RoomSnapshot snapshot,
            List<ModifierHook> activeModifiers,
            double proactiveBonusUnits,
            String proactiveBonusReason
    ) {
        if (events == null || events.isEmpty()) {
            return new PenaltyPlan(UUID.randomUUID().toString().substring(0, 8), List.of(), List.of(), List.of(), false);
        }

        List<PenaltyEntry> entries = new ArrayList<>();
        List<String> effectTags = new ArrayList<>();
        boolean anyInterceptable = false;

        for (DrinkPenaltyEvent ev : events) {
            if (ev.baseUnits() <= 0) {
                continue;
            }
            double units = ev.baseUnits();
            if (ev.interceptable() && proactiveBonusUnits > 0) {
                units = roundHalf(units + proactiveBonusUnits);
            }
            String nickname = snapshot.nicknameOf(ev.targetPlayerId());
            entries.add(new PenaltyEntry(
                    ev.targetPlayerId(),
                    nickname,
                    units,
                    ev.reason(),
                    List.of(ev.sourceType())
            ));
            if (ev.interceptable()) {
                anyInterceptable = true;
            }
        }

        if (anyInterceptable && proactiveBonusUnits > 0) {
            String label = (proactiveBonusReason != null && !proactiveBonusReason.isBlank())
                    ? proactiveBonusReason : "火上浇油";
            effectTags.add(label + " +" + formatUnits(proactiveBonusUnits) + "杯");
        }

        PenaltyPlan plan = new PenaltyPlan(
                UUID.randomUUID().toString().substring(0, 8),
                events,
                entries,
                effectTags,
                anyInterceptable
        );

        if (activeModifiers != null && !activeModifiers.isEmpty() && anyInterceptable) {
            List<ModifierHook> ordered = activeModifiers.stream()
                    .sorted(Comparator.comparingInt(ModifierHook::order))
                    .toList();
            for (ModifierHook hook : ordered) {
                plan = hook.onPenalty(plan, snapshot);
            }
        }

        if (!plan.entries().isEmpty() && !events.isEmpty()) {
            List<String> distinctBases = events.stream()
                    .filter(ev -> ev.baseUnits() > 0)
                    .map(ev -> formatUnits(ev.baseUnits()))
                    .distinct()
                    .toList();
            if (!distinctBases.isEmpty()) {
                List<String> chainWithBase = new ArrayList<>();
                chainWithBase.add("基础 " + String.join("/", distinctBases) + "杯");
                chainWithBase.addAll(plan.causalChain());
                plan = new PenaltyPlan(
                        plan.planId(),
                        plan.originEvents(),
                        plan.entries(),
                        chainWithBase,
                        plan.interceptable()
                );
            }
        }

        return plan;
    }

    public static double roundHalf(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    public static String formatUnits(double units) {
        if (Math.abs(units - Math.rint(units)) < 1e-6) {
            return String.valueOf((int) Math.rint(units));
        }
        return String.format("%.1f", units);
    }
}
