package com.tipsy.engine.room;

/**
 * 玩家连接与在场三态：
 * - ONLINE：页面在前台活跃（WebSocket 在线或 HTTP 同步活跃）
 * - AWAY：手机切后台/锁屏主动上报暂离，保留座位且不推广播
 * - OFFLINE：异常掉线或超过暂离宽限期
 */
public enum PresenceStatus {
    ONLINE,
    AWAY,
    OFFLINE
}
