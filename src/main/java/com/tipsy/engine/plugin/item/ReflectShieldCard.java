package com.tipsy.engine.plugin.item;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.pipeline.DrinkPenaltyEvent;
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
public class ReflectShieldCard implements ItemCard {

    public static final String CARD_ID = "reflect_shield";

    @Override
    public String id() {
        return CARD_ID;
    }

    @Override
    public String name() {
        return "反射盾";
    }

    @Override
    public String description() {
        return "将本次落在自己身上的罚酒全额反弹给指定在座玩家（单轮结算不可再次反弹）";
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
            throw new TipsyException(ErrorCode.ITEM_INVALID_TIMING, "当前没有落到你身上的罚酒可反弹");
        }

        String resolvedTarget = resolveReflectTarget(plan, holderId, targetId, snapshot);
        String holderNick = snapshot.nicknameOf(holderId);
        String targetNick = snapshot.nicknameOf(resolvedTarget);

        List<PenaltyEntry> updated = new ArrayList<>();
        double reflectedTotal = 0.0;

        for (PenaltyEntry entry : plan.entries()) {
            if (entry.playerId().equals(holderId)) {
                reflectedTotal += entry.units();
                List<String> tags = new ArrayList<>(entry.tags());
                tags.add("REFLECTED");
                updated.add(new PenaltyEntry(
                        resolvedTarget,
                        targetNick,
                        entry.units(),
                        "被 " + holderNick + " 反弹",
                        tags
                ));
            } else {
                updated.add(entry);
            }
        }

        List<String> chain = new ArrayList<>(plan.causalChain());
        chain.add(holderNick + " 反射盾 → " + targetNick);

        // 反弹后置为不可继续拦截，杜绝死循环互弹
        return new PenaltyPlan(plan.planId(), plan.originEvents(), updated, chain, false);
    }

    private String resolveReflectTarget(PenaltyPlan plan, String holderId, String requestedTarget, RoomSnapshot snapshot) {
        if (requestedTarget != null && !requestedTarget.isBlank() && !requestedTarget.equals(holderId)) {
            PlayerRef found = snapshot.findPlayer(requestedTarget)
                    .filter(PlayerRef::online)
                    .orElseThrow(() -> new TipsyException(ErrorCode.INVALID_TARGET, "反弹目标不在线或不存在"));
            return found.playerId();
        }
        for (DrinkPenaltyEvent ev : plan.originEvents()) {
            if (holderId.equals(ev.targetPlayerId()) && ev.causedByPlayerId() != null && !ev.causedByPlayerId().equals(holderId)) {
                var candidate = snapshot.findPlayer(ev.causedByPlayerId()).filter(PlayerRef::online);
                if (candidate.isPresent()) {
                    return candidate.get().playerId();
                }
            }
        }
        return snapshot.players().stream()
                .filter(p -> p.online() && !p.playerId().equals(holderId))
                .map(PlayerRef::playerId)
                .findFirst()
                .orElseThrow(() -> new TipsyException(ErrorCode.INVALID_TARGET, "场上没有可反弹的其他在线玩家"));
    }
}
