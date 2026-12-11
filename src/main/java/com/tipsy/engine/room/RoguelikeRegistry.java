package com.tipsy.engine.room;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.spi.ItemCard;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.SideQuest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.random.RandomGenerator;

@Component
public class RoguelikeRegistry {

    private static final Logger log = LoggerFactory.getLogger(RoguelikeRegistry.class);

    private final Map<String, ItemCard> itemCards = new LinkedHashMap<>();
    private final Map<String, ModifierHook> modifiers = new LinkedHashMap<>();
    private final List<SideQuest> sideQuests;

    public static RoguelikeRegistry empty() {
        return new RoguelikeRegistry(List.of(), List.of(), List.of());
    }

    @Autowired
    public RoguelikeRegistry(
            List<ItemCard> discoveredItems,
            List<ModifierHook> discoveredModifiers,
            List<SideQuest> discoveredQuests
    ) {
        if (discoveredItems != null) {
            discoveredItems.stream()
                    .sorted(Comparator.comparing(ItemCard::id))
                    .forEach(c -> itemCards.put(c.id(), c));
        }
        if (discoveredModifiers != null) {
            discoveredModifiers.stream()
                    .sorted(Comparator.comparingInt(ModifierHook::order).thenComparing(ModifierHook::id))
                    .forEach(m -> modifiers.put(m.id(), m));
        }
        this.sideQuests = discoveredQuests == null ? List.of() : List.copyOf(discoveredQuests);
        log.info("RoguelikeRegistry loaded: {} item cards, {} modifiers, {} side quests",
                itemCards.size(), modifiers.size(), sideQuests.size());
    }

    public List<ItemCard> listItemCards() {
        return List.copyOf(itemCards.values());
    }

    public ItemCard getRequiredItem(String cardId) {
        ItemCard card = itemCards.get(cardId);
        if (card == null) {
            throw new TipsyException(ErrorCode.ITEM_NOT_FOUND, "未知道具卡: " + cardId);
        }
        return card;
    }

    public Optional<ItemCard> drawRandomItem(RandomGenerator random) {
        List<ItemCard> all = listItemCards();
        if (all.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(all.get(random.nextInt(all.size())));
    }

    public List<ModifierHook> listModifiers() {
        return List.copyOf(modifiers.values());
    }

    public Optional<ModifierHook> findModifier(String id) {
        return Optional.ofNullable(modifiers.get(id));
    }

    public List<SideQuest> listSideQuests() {
        return sideQuests;
    }
}
