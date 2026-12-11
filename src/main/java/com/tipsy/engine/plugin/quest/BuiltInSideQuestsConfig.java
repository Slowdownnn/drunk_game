package com.tipsy.engine.plugin.quest;

import com.tipsy.engine.spi.SideQuest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BuiltInSideQuestsConfig {

    @Bean public SideQuest questReally()     { return quest("q_really", "诱导 {targetName} 主动说出“真的假的”", 2); }
    @Bean public SideQuest questToastLate()  { return quest("q_toast_late", "下次大家碰杯时，故意最后一个举杯且不被当场拆穿", 3); }
    @Bean public SideQuest questPraise()     { return quest("q_praise", "自然地夸奖 {targetName} 一句，且不引起对方怀疑", 2); }
    @Bean public SideQuest questPassItem()   { return quest("q_pass_item", "找借口让 {targetName} 顺手递给你一样桌上的物品", 2); }
    @Bean public SideQuest questClapFirst()  { return quest("q_clap_first", "在任意一局游戏结算时，第一个带头鼓掌叫好", 2); }
    @Bean public SideQuest questSighTwice()  { return quest("q_sigh_twice", "在聊天间隙不动声色地叹气两次且不被追问原因", 2); }
    @Bean public SideQuest questAskTime()    { return quest("q_ask_time", "不看自己手机，自然地向 {targetName} 询问现在几点或玩了几局", 2); }
    @Bean public SideQuest questRepeatWord() { return quest("q_repeat_word", "顺着 {targetName} 刚说完的话，自然地重复他最后三个字", 2); }

    private static SideQuest quest(String id, String template, int minPlayers) {
        return new SimpleSideQuest(id, template, minPlayers, 0.5, 1.0);
    }

    private record SimpleSideQuest(
            String id,
            String descriptionTemplate,
            int minPlayers,
            double successRewardUnits,
            double caughtPenaltyUnits
    ) implements SideQuest {
    }
}
