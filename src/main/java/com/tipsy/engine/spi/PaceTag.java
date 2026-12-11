package com.tipsy.engine.spi;

public enum PaceTag {
    FAST_WARMUP("30秒快热场"),
    LIGHT_STRATEGY("轻博弈吹牛"),
    SOCIAL_ROAST("熟人互撕"),
    TEAM_BATTLE("阵营对抗");

    private final String label;

    PaceTag(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
