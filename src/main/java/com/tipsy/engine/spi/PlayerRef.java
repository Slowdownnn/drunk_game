package com.tipsy.engine.spi;

public record PlayerRef(
        String playerId,
        String nickname,
        int seatNumber,
        boolean online,
        boolean away
) {
    public PlayerRef(String playerId, String nickname, int seatNumber, boolean online) {
        this(playerId, nickname, seatNumber, online, false);
    }

    /** 玩家页面处于前台活跃连接状态（既在座且未切后台暂离）。 */
    public boolean activelyOnline() {
        return online && !away;
    }
}
