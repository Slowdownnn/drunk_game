package com.tipsy.engine.spi;

public enum IntensityLevel {
    MILD("微醺破冰"),
    NORMAL("熟人互坑"),
    WILD("彻底放飞");

    private final String label;

    IntensityLevel(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
