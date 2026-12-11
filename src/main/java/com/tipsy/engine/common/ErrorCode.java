package com.tipsy.engine.common;

public enum ErrorCode {
    ROOM_NOT_FOUND(1001, "房间不存在或已散场"),
    ROOM_FULL(1002, "房间人数已满（最多 12 人）"),
    INVALID_TOKEN(1003, "重连凭证无效或已过期，请重新入座"),
    HOST_ONLY(1004, "仅房主可执行该操作"),
    INVALID_NICKNAME(1005, "请输入 1~12 个字符的外号"),

    INVALID_STAGE(2001, "当前阶段不支持该操作"),
    PLAYER_COUNT_MISMATCH(2002, "当前在线玩家人数不满足该游戏要求"),
    STALE_PHASE_VERSION(2003, "局面已更新，刚才的操作已忽略"),
    INVALID_GAME_ACTION(2004, "当前无法执行该操作"),
    GAME_NOT_FOUND(2005, "未找到指定的小游戏"),

    ITEM_NOT_FOUND(3001, "道具不存在或已消耗"),
    ITEM_INVALID_TIMING(3002, "非当前道具可用时机"),
    INVALID_TARGET(3003, "目标玩家不可选"),
    QUEST_COOLDOWN(3004, "暗线举报冷却中"),

    PLUGIN_RUNTIME_ERROR(9001, "本局荷官开小差了，已安全回退到大厅"),
    BAD_PROTOCOL(9002, "消息协议格式非法"),
    INTERNAL_ERROR(9999, "系统内部开小差了");

    private final int code;
    private final String defaultMessage;

    ErrorCode(int code, String defaultMessage) {
        this.code = code;
        this.defaultMessage = defaultMessage;
    }

    public int code() {
        return code;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
