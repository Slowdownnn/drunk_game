package com.tipsy.engine.room;

import java.util.Map;

public sealed interface RoomCommand permits
        RoomCommand.JoinCommand,
        RoomCommand.ReconnectCommand,
        RoomCommand.AwayCommand,
        RoomCommand.DisconnectCommand,
        RoomCommand.HostCommand,
        RoomCommand.GameActionCommand,
        RoomCommand.UseItemCommand,
        RoomCommand.QuestCommand,
        RoomCommand.SubmitPromptCommand,
        RoomCommand.RenameCommand,
        RoomCommand.SyncCommand,
        RoomCommand.TickCommand,
        RoomCommand.CloseRoomCommand {

    record JoinCommand(
            String sessionId,
            String reqId,
            String nickname,
            ClientRole role
    ) implements RoomCommand {
    }

    record ReconnectCommand(
            String sessionId,
            String reqId,
            String playerToken,
            ClientRole role
    ) implements RoomCommand {
    }

    record AwayCommand(
            String sessionId,
            String playerToken
    ) implements RoomCommand {
    }

    record DisconnectCommand(
            String sessionId
    ) implements RoomCommand {
    }

    record HostCommand(
            String sessionId,
            String reqId,
            String command,
            Map<String, Object> params
    ) implements RoomCommand {
    }

    record GameActionCommand(
            String sessionId,
            String reqId,
            Integer phaseVersion,
            String actionType,
            Map<String, Object> data
    ) implements RoomCommand {
    }

    record UseItemCommand(
            String sessionId,
            String reqId,
            Integer phaseVersion,
            String itemInstanceId,
            String targetPlayerId,
            boolean skipWindow
    ) implements RoomCommand {
    }

    record QuestCommand(
            String sessionId,
            String reqId,
            String action,
            String targetPlayerId,
            Boolean approve
    ) implements RoomCommand {
        public QuestCommand(String sessionId, String reqId, String action, String targetPlayerId) {
            this(sessionId, reqId, action, targetPlayerId, null);
        }
    }

    record SubmitPromptCommand(
            String sessionId,
            String reqId,
            String category,
            String text,
            boolean persist
    ) implements RoomCommand {
        public SubmitPromptCommand(String sessionId, String reqId, String category, String text) {
            this(sessionId, reqId, category, text, false);
        }
    }

    record RenameCommand(
            String sessionId,
            String reqId,
            String nickname
    ) implements RoomCommand {
    }

    record SyncCommand(
            String sessionId,
            String reqId
    ) implements RoomCommand {
    }

    record TickCommand() implements RoomCommand {
    }

    record CloseRoomCommand(String reason) implements RoomCommand {
    }
}
