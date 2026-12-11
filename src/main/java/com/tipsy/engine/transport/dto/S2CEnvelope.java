package com.tipsy.engine.transport.dto;

public record S2CEnvelope(
        String type,
        String reqId,
        long seq,
        int phaseVersion,
        long serverTime,
        Object payload
) {
}
