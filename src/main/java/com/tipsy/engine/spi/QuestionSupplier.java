package com.tipsy.engine.spi;

import java.util.List;

/**
 * 房间级不放回抽题与玩家现场匿名投稿供应器契约。
 */
public interface QuestionSupplier {

    PickedPrompt nextPrompt(String category, List<String> builtInPool);

    record PickedPrompt(String text, boolean customSubmitted) {
    }
}
